package dev.skychorus.common.station;

import com.mojang.serialization.Codec;
import com.mojang.serialization.codecs.RecordCodecBuilder;

/**
 * 广播给出的歌词方位。
 *
 * @param fixed     false 表示不指定，每个人用自己锁定的方位
 * @param yaw       偏航，零度朝南
 * @param elevation 仰角
 */
public record Aim(boolean fixed, float yaw, float elevation) {
    public static final Aim OWN = new Aim(false, 0, 12);
    public static final Codec<Aim> CODEC = RecordCodecBuilder.create(i -> i.group(
            Codec.BOOL.optionalFieldOf("fixed", false).forGetter(Aim::fixed),
            Codec.FLOAT.optionalFieldOf("yaw", 0f).forGetter(Aim::yaw),
            Codec.FLOAT.optionalFieldOf("elevation", 12f).forGetter(Aim::elevation)).apply(i, Aim::new));

    public Aim {
        yaw = Float.isFinite(yaw) ? yaw % 360 : 0;
        elevation = Float.isFinite(elevation) ? Math.clamp(elevation, 0f, 80f) : 12;
    }

    public static Aim at(float yaw, float elevation) { return new Aim(true, yaw, elevation); }
}
