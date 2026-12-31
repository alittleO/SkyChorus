package dev.skychorus.common.station;

import com.mojang.serialization.Codec;
import com.mojang.serialization.codecs.RecordCodecBuilder;

/** 一格方块的位置，连同它所在的维度。不引用任何游戏类。 */
public record Spot(String dimension, int x, int y, int z) {
    public static final Codec<Spot> CODEC = RecordCodecBuilder.create(i -> i.group(
            Codec.STRING.fieldOf("dimension").forGetter(Spot::dimension),
            Codec.INT.fieldOf("x").forGetter(Spot::x),
            Codec.INT.fieldOf("y").forGetter(Spot::y),
            Codec.INT.fieldOf("z").forGetter(Spot::z)).apply(i, Spot::new));

    /** 到方块中心有多远。不在同一维度时为无穷大。 */
    public double distance(String dimension, double x, double y, double z) {
        if (!this.dimension.equals(dimension)) return Double.POSITIVE_INFINITY;
        double dx = this.x + 0.5 - x, dy = this.y + 0.5 - y, dz = this.z + 0.5 - z;
        return Math.sqrt(dx * dx + dy * dy + dz * dz);
    }
}
