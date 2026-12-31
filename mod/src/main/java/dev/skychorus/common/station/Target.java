package dev.skychorus.common.station;

import com.mojang.serialization.Codec;
import com.mojang.serialization.codecs.RecordCodecBuilder;
import java.util.Collection;
import java.util.Locale;

/**
 * 一次广播给谁听。前三种由宇宙闪烁仪发出，不需要音响。SPEAKERS 由智子发出，只在音响附近听得见。
 *
 * @param center DIMENSION 只看它的维度，RADIUS 以它为中心
 * @param group  SPEAKERS 的分组，空着表示全世界的音响
 */
public record Target(Kind kind, Spot center, int radius, String group) {
    public enum Kind { WORLD, DIMENSION, RADIUS, SPEAKERS }

    public static final int MIN_RADIUS = 16, MAX_RADIUS = 1024;
    /** 宇宙闪烁仪的频道。同一时间只有一个。 */
    public static final String SKY = "sky";
    private static final String SPEAKERS = "speakers/";
    /** 走进范围的这个比例以内才接上，离开整个范围才断开。站在边界上不会反复重开。 */
    static final double ENTER = 0.8;
    private static final Spot NOWHERE = new Spot("", 0, 0, 0);

    private static final Codec<Kind> KIND = Codec.STRING.xmap(
            s -> { try { return Kind.valueOf(s.toUpperCase(Locale.ROOT)); } catch (IllegalArgumentException e) { return Kind.WORLD; } },
            k -> k.name().toLowerCase(Locale.ROOT));
    public static final Codec<Target> CODEC = RecordCodecBuilder.create(i -> i.group(
            KIND.fieldOf("kind").forGetter(Target::kind),
            Spot.CODEC.optionalFieldOf("center", NOWHERE).forGetter(Target::center),
            Codec.INT.optionalFieldOf("radius", MIN_RADIUS).forGetter(Target::radius),
            Codec.STRING.optionalFieldOf("group", "").forGetter(Target::group)).apply(i, Target::new));

    public Target {
        radius = Math.clamp(radius, MIN_RADIUS, MAX_RADIUS);
    }

    public static Target world() { return new Target(Kind.WORLD, NOWHERE, 0, ""); }
    public static Target dimension(Spot at) { return new Target(Kind.DIMENSION, at, 0, ""); }
    public static Target radius(Spot at, int radius) { return new Target(Kind.RADIUS, at, radius, ""); }
    public static Target speakers(String group) { return new Target(Kind.SPEAKERS, NOWHERE, 0, group); }

    /** 同一频道里新的广播会顶替旧的。 */
    public String channel() { return kind == Kind.SPEAKERS ? channelOf(group) : SKY; }

    /** 智子里一个分组的频道。空名是全世界的音响。 */
    public static String channelOf(String group) { return SPEAKERS + group; }

    /** 这只音响归不归它管。 */
    public boolean drives(Speaker s) {
        return kind == Kind.SPEAKERS && s.enabled() && (group.isEmpty() || group.equals(s.group()));
    }

    /**
     * 站在这里能不能听到。
     *
     * @param inside 上一刻就已经在听
     */
    public boolean reaches(String dimension, double x, double y, double z, Collection<Speaker> speakers, boolean inside) {
        double slack = inside ? 1 : ENTER;
        return switch (kind) {
            case WORLD -> true;
            case DIMENSION -> center.dimension().equals(dimension);
            case RADIUS -> center.distance(dimension, x, y, z) <= radius * slack;
            case SPEAKERS -> speakers.stream().anyMatch(s -> drives(s) && s.spot().distance(dimension, x, y, z) <= s.range() * slack);
        };
    }
}
