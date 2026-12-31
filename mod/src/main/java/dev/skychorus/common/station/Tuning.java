package dev.skychorus.common.station;

import com.mojang.serialization.Codec;
import com.mojang.serialization.codecs.RecordCodecBuilder;

/**
 * 一组音响怎么响，歌词挂在哪里。
 *
 * @param range  能传多少格。改它时组里每只音响一起改
 * @param blend  喇叭占的比例，其余是四面八方那一层，百分比
 * @param muffle 隔墙发闷的程度，百分比
 * @param reverb 开阔余响，百分比
 * @param aim    歌词挂在天空哪个方位
 */
public record Tuning(int range, int blend, int muffle, int reverb, Aim aim) {
    public static final int MIN_RANGE = 8, MAX_RANGE = 256;
    public static final Tuning DEFAULT = new Tuning(48, 80, 80, 20, Aim.OWN);

    public static final Codec<Tuning> CODEC = RecordCodecBuilder.create(i -> i.group(
            Codec.INT.optionalFieldOf("range", DEFAULT.range).forGetter(Tuning::range),
            Codec.INT.optionalFieldOf("blend", DEFAULT.blend).forGetter(Tuning::blend),
            Codec.INT.optionalFieldOf("muffle", DEFAULT.muffle).forGetter(Tuning::muffle),
            Codec.INT.optionalFieldOf("reverb", DEFAULT.reverb).forGetter(Tuning::reverb),
            Aim.CODEC.optionalFieldOf("aim", Aim.OWN).forGetter(Tuning::aim)).apply(i, Tuning::new));

    /** 存档和网络里来的数值都收进允许的范围。 */
    public Tuning {
        range = reach(range);
        blend = Math.clamp(blend, 0, 100);
        muffle = Math.clamp(muffle, 0, 100);
        reverb = Math.clamp(reverb, 0, 100);
    }

    static int reach(int range) { return Math.clamp(range, MIN_RANGE, MAX_RANGE); }

    public Tuning range(int next) { return new Tuning(next, blend, muffle, reverb, aim); }
    public Tuning blend(int next) { return new Tuning(range, next, muffle, reverb, aim); }
    public Tuning muffle(int next) { return new Tuning(range, blend, next, reverb, aim); }
    public Tuning reverb(int next) { return new Tuning(range, blend, muffle, next, aim); }
    public Tuning aim(Aim next) { return new Tuning(range, blend, muffle, reverb, next); }
}
