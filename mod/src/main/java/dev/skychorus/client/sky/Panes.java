package dev.skychorus.client.sky;

import dev.skychorus.client.sky.PaneMesh.Patch;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.IdentityHashMap;
import java.util.List;
import java.util.Map;
import net.minecraft.client.Minecraft;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.client.renderer.RenderType;
import net.minecraft.client.renderer.block.BlockModelShaper;
import net.minecraft.client.renderer.block.model.BakedQuad;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.core.SectionPos;
import net.minecraft.core.Vec3i;
import net.minecraft.util.RandomSource;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.chunk.LevelChunk;
import net.minecraft.world.level.chunk.LevelChunkSection;
import net.minecraft.world.phys.Vec3;
import net.neoforged.neoforge.client.model.IQuadTransformer;
import net.neoforged.neoforge.client.model.data.ModelData;

/**
 * 找出附近的半透明方块，例如染色玻璃、冰和粘液块。光影开着时字在最后才叠上去，光影又已经把玻璃混进了画面，
 * 分不出哪里是窗框，只能自己记住玻璃在哪里。每帧只花一点点时间，一圈看完歇一会儿再看，敲掉或补上玻璃很快就跟上。
 */
final class Panes {
    /** 往外看几个区段。再远的窗框已经不到一个像素宽。 */
    private static final int REACH = 4;
    private static final long BUDGET = 300_000, REST = 150_000_000;
    private static final List<Vec3i> AROUND = around();
    private static final Direction[] SIDES = Direction.values();

    final PaneMesh mesh = new PaneMesh();
    private final Map<BlockState, Boolean> kinds = new IdentityHashMap<>();
    private final RandomSource random = RandomSource.create();
    private final int[] found = new int[LevelChunkSection.SECTION_SIZE];
    private ClientLevel level;
    private SectionPos center;
    private int next;
    private long rest;

    /** 由近到远。眼前的窗先看到。 */
    private static List<Vec3i> around() {
        List<Vec3i> all = new ArrayList<>();
        for (BlockPos p : BlockPos.betweenClosed(-REACH, -REACH, -REACH, REACH, REACH, REACH)) {
            if (p.distSqr(Vec3i.ZERO) <= REACH * REACH) all.add(new Vec3i(p.getX(), p.getY(), p.getZ()));
        }
        all.sort(Comparator.comparingDouble(p -> p.distSqr(Vec3i.ZERO)));
        return List.copyOf(all);
    }

    void look(ClientLevel level, Vec3 eye, long nanos) {
        if (level != this.level) {
            clear();
            this.level = level;
        }
        SectionPos here = SectionPos.of(BlockPos.containing(eye));
        if (!here.equals(center)) {
            center = here;
            next = 0;
            mesh.keep(at -> SectionPos.of(at).distSqr(here) <= REACH * REACH);
        } else if (next == AROUND.size()) {
            if (nanos < rest) return;
            next = 0;
        }
        long until = System.nanoTime() + BUDGET;
        do {
            Vec3i step = AROUND.get(next++);
            visit(SectionPos.of(here.x() + step.getX(), here.y() + step.getY(), here.z() + step.getZ()));
        }
        while (next < AROUND.size() && System.nanoTime() < until);
        if (next == AROUND.size()) rest = nanos + REST;
    }

    /** 离开世界、换资源包时忘掉一切。 */
    void clear() {
        mesh.keep(at -> false);
        kinds.clear();
        level = null;
        center = null;
        next = 0;
    }

    private void visit(SectionPos at) {
        LevelChunk chunk = level.getChunkSource().getChunkNow(at.x(), at.z());
        int index = level.getSectionIndexFromSectionY(at.y());
        LevelChunkSection section = chunk == null || index < 0 || index >= chunk.getSectionsCount() ? null : chunk.getSection(index);
        if (section == null || section.hasOnlyAir() || !section.maybeHas(this::seeThrough)) {
            mesh.put(at.asLong(), null);
            return;
        }
        var pos = new BlockPos.MutableBlockPos();
        var side = new BlockPos.MutableBlockPos();
        BlockState last = null;
        boolean clear = false;
        int count = 0;
        long mark = 1;
        for (int i = 0; i < found.length; i++) {
            int x = i & 15, y = i >> 8, z = i >> 4 & 15;
            BlockState state = section.getBlockState(x, y, z);
            if (state != last) clear = seeThrough(last = state);
            mark = mark * 31 + System.identityHashCode(state);
            if (!clear) continue;
            found[count++] = i;
            // 贴着区段边上的，还要看隔壁是什么，那决定了这一面露不露出来。
            if (x % 15 != 0 && y % 15 != 0 && z % 15 != 0) continue;
            pos.set(at.minBlockX() + x, at.minBlockY() + y, at.minBlockZ() + z);
            for (Direction d : SIDES) mark = mark * 31 + System.identityHashCode(level.getBlockState(side.setWithOffset(pos, d)));
        }
        if (mesh.same(at.asLong(), mark)) return;
        var patch = new Patch(mark);
        for (int k = 0; k < count; k++) {
            int i = found[k];
            pos.set(at.minBlockX() + (i & 15), at.minBlockY() + (i >> 8), at.minBlockZ() + (i >> 4 & 15));
            add(patch, level.getBlockState(pos), pos, side);
        }
        mesh.put(at.asLong(), patch);
    }

    /** 和游戏自己拼区块时用同样的面，两块玻璃之间的那一面不算。 */
    private void add(Patch patch, BlockState state, BlockPos pos, BlockPos.MutableBlockPos side) {
        var model = shapes().getBlockModel(state);
        ModelData data = model.getModelData(level, pos, state, level.getModelData(pos));
        Vec3 shift = state.getOffset(level, pos);
        long seed = state.getSeed(pos);
        for (int i = 0; i <= SIDES.length; i++) {
            Direction d = i < SIDES.length ? SIDES[i] : null;
            if (d != null && !Block.shouldRenderFace(state, level, pos, d, side.setWithOffset(pos, d))) continue;
            random.setSeed(seed);
            for (BakedQuad quad : model.getQuads(state, d, random, data, RenderType.translucent())) {
                patch.add(quad.getVertices(), IQuadTransformer.STRIDE, IQuadTransformer.POSITION, IQuadTransformer.UV0,
                        (pos.getX() & 15) + (float)shift.x, (pos.getY() & 15) + (float)shift.y, (pos.getZ() & 15) + (float)shift.z);
            }
        }
    }

    private boolean seeThrough(BlockState state) {
        Boolean known = kinds.get(state);
        if (known == null) {
            known = !state.isAir() && shapes().getBlockModel(state).getRenderTypes(state, random, ModelData.EMPTY).contains(RenderType.translucent());
            kinds.put(state, known);
        }
        return known;
    }

    private static BlockModelShaper shapes() { return Minecraft.getInstance().getBlockRenderer().getBlockModelShaper(); }
}
