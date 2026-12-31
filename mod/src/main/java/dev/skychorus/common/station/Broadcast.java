package dev.skychorus.common.station;

import com.mojang.serialization.Codec;
import com.mojang.serialization.codecs.RecordCodecBuilder;

/**
 * 正在进行的一次世界广播。与任何玩家的个人随身听无关。
 *
 * @param session  每次开播都不同。换歌、重播后，晚到的旧结果据此作废
 * @param turn     开播、暂停、继续和拖动都会加一。听的人看到它变了就立刻重新对准
 * @param stars    建议的星空模式，空着表示用各自的设置
 * @param position at 这一刻放到哪里，单位为毫秒
 * @param at       世界时钟上的时刻。可以略晚于现在，好让每个人都来得及准备，再一起出声
 */
public record Broadcast(int session, int turn, Target target, SongRef song, String stars, Aim aim, boolean paused, long position, long at) {
    public static final Codec<Broadcast> CODEC = RecordCodecBuilder.create(i -> i.group(
            Codec.INT.fieldOf("session").forGetter(Broadcast::session),
            Codec.INT.fieldOf("turn").forGetter(Broadcast::turn),
            Target.CODEC.fieldOf("target").forGetter(Broadcast::target),
            SongRef.CODEC.fieldOf("song").forGetter(Broadcast::song),
            Codec.STRING.optionalFieldOf("stars", "").forGetter(Broadcast::stars),
            Aim.CODEC.optionalFieldOf("aim", Aim.OWN).forGetter(Broadcast::aim),
            Codec.BOOL.fieldOf("paused").forGetter(Broadcast::paused),
            Codec.LONG.fieldOf("position").forGetter(Broadcast::position),
            Codec.LONG.optionalFieldOf("at", 0L).forGetter(Broadcast::at)).apply(i, Broadcast::new));

    public String channel() { return target.channel(); }

    /** 世界时钟走到 now 时放到哪里。约定的时刻还没到就停在起点，放完了停在末尾。 */
    public double positionAt(double now) { return Math.clamp(headAt(now), position, Math.max(position, song.durationMs())); }

    /** 同上，但约定的时刻之前给出更早的位置，用来倒数。放完以后继续往前走。 */
    public double headAt(double now) { return paused ? position : position + now - at; }

    Broadcast move(long position, boolean paused, long at) {
        return new Broadcast(session, turn + 1, target, song, stars, aim, paused, position, at);
    }

    Broadcast to(Target next) { return new Broadcast(session, turn, next, song, stars, aim, paused, position, at); }

    /** 停在 now 这一刻，用来写存档。 */
    Broadcast frozen(long now) { return new Broadcast(session, turn, target, song, stars, aim, paused, Math.round(positionAt(now)), now); }
}
