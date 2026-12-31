package dev.skychorus.client.audio;

import dev.skychorus.client.audio.SoundField.Ear;
import dev.skychorus.client.audio.SoundField.Source;
import dev.skychorus.client.config.Config;
import dev.skychorus.common.Told;
import dev.skychorus.common.station.Broadcast;
import dev.skychorus.common.station.SpeakerBook.Snapshot;
import dev.skychorus.common.station.Target;
import dev.skychorus.common.station.Tuning;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.resources.ResourceKey;
import net.minecraft.world.level.ClipContext;
import net.minecraft.world.level.Level;
import net.minecraft.world.phys.HitResult;
import net.minecraft.world.phys.Vec3;
import net.minecraft.world.phys.shapes.CollisionContext;

/**
 * 能出声的喇叭：世界音响总表里的实体音响，加上调试用的临时喇叭。临时的只存在内存里，离开世界就清空。
 * 每帧按耳朵的位置算出声场，遮挡隔几刻才重新采样一次。
 */
public final class Speakers {
    /** @param range 0 表示用个人设置里的范围 */
    public record Speaker(int id, ResourceKey<Level> dimension, Vec3 at, int range) {}

    static final int SAMPLE_TICKS = 4;
    public static final int MAX = 64;
    /** 实体音响的编号从这里往上，不和临时喇叭相撞。 */
    private static final int PLACED = 1 << 20;
    private static final int MAX_RANGE = Math.max(128, Tuning.MAX_RANGE);

    private final Config config;
    private final List<Speaker> temporary = new ArrayList<>();
    private final Map<Integer, Float> blocked = new HashMap<>();
    private Snapshot book = Snapshot.EMPTY;
    private Broadcast onAir;
    private int nextId = 1, ticks;

    public Speakers(Config config) { this.config = config; }

    /** 总表有了变化。拆掉的音响从下一帧起就不再出声。 */
    public void book(Snapshot next) {
        book = next;
        blocked.keySet().removeIf(id -> id >= PLACED && next.speakers().stream().noneMatch(s -> s.id() + PLACED == id));
    }

    /** 此刻放的是哪一次世界广播。为 null 表示是玩家自己在听。 */
    public void onAir(Broadcast broadcast) { onAir = broadcast; }

    public Speaker add(Level level, Vec3 at) {
        if (temporary.size() >= MAX) throw Told.bad("speaker.most", MAX);
        var speaker = new Speaker(nextId++, level.dimension(), at, 0);
        temporary.add(speaker);
        return speaker;
    }

    public boolean remove(int id) {
        blocked.remove(id);
        return temporary.removeIf(s -> s.id == id);
    }

    public int clear() {
        int n = temporary.size();
        temporary.clear();
        blocked.keySet().removeIf(id -> id < PLACED);
        nextId = 1;
        return n;
    }

    /** 离开世界。 */
    public void leave() {
        clear();
        blocked.clear();
        book = Snapshot.EMPTY;
        onAir = null;
    }

    /** 这个维度里的临时喇叭。 */
    public List<Speaker> in(Level level) { return temporary.stream().filter(s -> s.dimension.equals(level.dimension())).toList(); }

    /** 实体音响在总表里的编号。临时喇叭为 0。 */
    public static int placed(Speaker s) { return s.id >= PLACED ? s.id - PLACED : 0; }

    /** 此刻该从哪些喇叭出声。范围之外的先去掉，总表很长也不费事。 */
    public List<Speaker> active(Level level, Vec3 ear) {
        if (onAir != null && onAir.target().kind() != Target.Kind.SPEAKERS) return List.of();
        List<Speaker> out = new ArrayList<>();
        String here = level.dimension().location().toString();
        for (var s : book.speakers()) {
            if (onAir != null ? !onAir.target().drives(s) : !s.enabled()) continue;
            if (s.spot().distance(here, ear.x, ear.y, ear.z) >= s.range()) continue;
            out.add(new Speaker(s.id() + PLACED, level.dimension(), new Vec3(s.spot().x() + 0.5, s.spot().y() + 0.5, s.spot().z() + 0.5), s.range()));
        }
        if (onAir == null) out.addAll(in(level));
        return out;
    }

    /** 这只喇叭能传多少格。 */
    public int range(Speaker s) { return s.range == 0 ? config.range.get() : Math.min(s.range, MAX_RANGE); }

    /** 最近一次采样时被挡住的比例。 */
    public float blocked(Speaker s) { return blocked.getOrDefault(s.id, 0f); }

    /** 每个客户端刻调用，错开采样各个喇叭的遮挡。 */
    public void tick(ClientLevel level, Vec3 ear) {
        ticks++;
        for (Speaker s : active(level, ear)) {
            boolean unknown = !blocked.containsKey(s.id);
            if ((unknown || (ticks + s.id) % SAMPLE_TICKS == 0) && s.at.distanceToSqr(ear) < range(s) * range(s)) {
                blocked.put(s.id, sample(level, ear, s.at));
            }
        }
    }

    /** 从两耳附近向喇叭周围连五条线。声音会绕过墙角，所以擦边时只挡住一部分。 */
    private static float sample(ClientLevel level, Vec3 ear, Vec3 speaker) {
        Vec3 way = speaker.subtract(ear);
        double flat = Math.hypot(way.x, way.z);
        Vec3 side = flat < 1e-3 ? new Vec3(1, 0, 0) : new Vec3(-way.z / flat, 0, way.x / flat);
        double[][] spread = {{0, 0}, {-1, 0}, {1, 0}, {0, 1}, {0, -0.6}};
        int hits = 0;
        for (double[] d : spread) {
            Vec3 from = ear.add(side.scale(0.35 * d[0])).add(0, 0.25 * d[1], 0);
            Vec3 to = speaker.add(side.scale(1.1 * d[0])).add(0, 0.9 * d[1], 0);
            var hit = level.clip(new ClipContext(from, to, ClipContext.Block.COLLIDER, ClipContext.Fluid.NONE, CollisionContext.empty()));
            // 喇叭自己就是方块，也可能嵌在墙面里，最后一格不算遮挡。
            if (hit.getType() != HitResult.Type.MISS && hit.getLocation().distanceToSqr(to) > 1.2 * 1.2) hits++;
        }
        return hits / (float)spread.length;
    }

    /** 此刻的声场。active 是上一刻正在响的喇叭。 */
    public SoundField field(ClientLevel level, Vec3 ear, float yaw, List<SoundField.Voice> voices) {
        float width = config.width.part(), reverb = config.reverb.part(), muffle = config.muffle.part(), blend = config.blend.part();
        // 直通时，没有喇叭在响就什么都不加。
        SoundField open = config.hifi.get() ? SoundField.PLAIN : SoundField.omni(width, reverb);
        boolean broadcast = onAir != null && onAir.target().kind() == Target.Kind.SPEAKERS;
        if (broadcast) {
            // 世界广播按智子给这一组定的声场走，不受个人设置影响。
            Tuning tuning = book.tuning(onAir.target().group());
            reverb = tuning.reverb() / 100f;
            muffle = tuning.muffle() / 100f;
            blend = tuning.blend() / 100f;
        } else {
            if (onAir != null || config.field.get() == Config.Field.OMNI) return open;
            if (config.field.get() == Config.Field.SPEAKERS) blend = 1;
        }
        List<Speaker> here = active(level, ear);
        if (here.isEmpty() && !broadcast) return open;
        List<Source> sources = here.stream().map(s -> new Source(s.id, s.at.x, s.at.y, s.at.z, blocked(s), range(s))).toList();
        return SoundField.around(new Ear(ear.x, ear.y, ear.z, yaw), sources, blend, muffle, broadcast, width, reverb, voices);
    }
}
