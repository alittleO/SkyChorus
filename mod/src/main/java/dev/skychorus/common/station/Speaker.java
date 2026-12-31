package dev.skychorus.common.station;

import com.mojang.serialization.Codec;
import com.mojang.serialization.codecs.RecordCodecBuilder;

/**
 * 总表里的一只实体音响。
 *
 * @param id    登记时分到的编号，不重复使用
 * @param name  玩家起的名字，空着时界面按编号称呼它
 * @param group 所在分组，空着表示没有编组
 * @param range 能传多少格
 */
public record Speaker(int id, Spot spot, String name, String group, int range, boolean enabled) {
    public static final Codec<Speaker> CODEC = RecordCodecBuilder.create(i -> i.group(
            Codec.INT.fieldOf("id").forGetter(Speaker::id),
            Spot.CODEC.fieldOf("spot").forGetter(Speaker::spot),
            Codec.STRING.optionalFieldOf("name", "").forGetter(Speaker::name),
            Codec.STRING.optionalFieldOf("group", "").forGetter(Speaker::group),
            Codec.INT.optionalFieldOf("range", Tuning.DEFAULT.range()).forGetter(Speaker::range),
            Codec.BOOL.optionalFieldOf("enabled", true).forGetter(Speaker::enabled)).apply(i, Speaker::new));

    Speaker named(String next) { return new Speaker(id, spot, next, group, range, enabled); }
    Speaker in(String next) { return new Speaker(id, spot, name, next, range, enabled); }
    Speaker reaching(int next) { return new Speaker(id, spot, name, group, Tuning.reach(next), enabled); }
    Speaker switched(boolean on) { return new Speaker(id, spot, name, group, range, on); }
}
