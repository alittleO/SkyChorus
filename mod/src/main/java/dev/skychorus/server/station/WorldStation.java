package dev.skychorus.server.station;

import com.mojang.serialization.DynamicOps;
import dev.skychorus.SkyChorus;
import dev.skychorus.common.station.Desk;
import dev.skychorus.common.station.Desk.Saved;
import java.util.UUID;
import net.minecraft.core.HolderLookup;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.NbtOps;
import net.minecraft.nbt.Tag;
import net.minecraft.server.MinecraftServer;
import net.minecraft.world.level.saveddata.SavedData;

/**
 * 世界音响总表和广播状态的存档。放在主世界的 data/skychorus_station.dat，里面按维度记坐标，
 * 所以不需要加载任何区块就能列出和调度全部音响。
 */
public final class WorldStation extends SavedData {
    private static final String FILE = "skychorus_station", CONTENT = "station", WORLD = "world";

    public final Desk desk = new Desk();
    /** 这个存档的编号。存档改名或搬走后，备份仍认得是同一个世界。 */
    private String world = UUID.randomUUID().toString().substring(0, 8);
    private int kept = desk.revision();

    public static WorldStation of(MinecraftServer server) {
        return server.overworld().getDataStorage().computeIfAbsent(new Factory<>(WorldStation::new, (tag, registries) -> load(tag, StationServer.now())), FILE);
    }

    static WorldStation load(CompoundTag tag, long now) {
        var station = new WorldStation();
        if (tag.getString(WORLD).matches("[0-9a-f]{8}")) station.world = tag.getString(WORLD);
        DynamicOps<Tag> ops = NbtOps.INSTANCE;
        Saved.CODEC.parse(ops, tag.getCompound(CONTENT))
                .resultOrPartial(problem -> SkyChorus.LOG.error("[SkyChorus] 世界音响总表有一部分读不出来：{}", problem))
                .ifPresent(saved -> station.desk.restore(saved, now));
        station.kept = station.desk.revision();
        return station;
    }

    @Override
    public CompoundTag save(CompoundTag tag, HolderLookup.Provider registries) { return save(tag, StationServer.now()); }

    CompoundTag save(CompoundTag tag, long now) {
        tag.putString(WORLD, world);
        tag.put(CONTENT, Saved.CODEC.encodeStart(NbtOps.INSTANCE, desk.save(now)).getOrThrow());
        return tag;
    }

    String world() { return world; }

    /** 改过总表，或正在广播、进度一直在走时，都要写。 */
    @Override
    public boolean isDirty() { return super.isDirty() || kept != desk.revision() || !desk.air.isEmpty(); }

    @Override
    public void setDirty(boolean dirty) {
        super.setDirty(dirty);
        if (!dirty) kept = desk.revision();
    }
}
