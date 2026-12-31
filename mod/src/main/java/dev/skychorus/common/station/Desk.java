package dev.skychorus.common.station;

import com.mojang.serialization.Codec;
import com.mojang.serialization.codecs.RecordCodecBuilder;
import dev.skychorus.common.station.Airwaves.Lead;
import java.util.List;

/** 世界电台的调度台。总表和正在进行的广播都在这里，动作只从一个入口进来。 */
public final class Desk {
    /** 存进世界的内容。 */
    public record Saved(SpeakerBook.Snapshot book, List<Broadcast> air) {
        public static final Saved EMPTY = new Saved(SpeakerBook.Snapshot.EMPTY, List.of());
        public static final Codec<Saved> CODEC = RecordCodecBuilder.create(i -> i.group(
                SpeakerBook.Snapshot.CODEC.optionalFieldOf("book", SpeakerBook.Snapshot.EMPTY).forGetter(Saved::book),
                Broadcast.CODEC.listOf().optionalFieldOf("air", List.of()).forGetter(Saved::air)).apply(i, Saved::new));
    }

    /** 动作没有生效的原因，也是语言文件里的键尾。 */
    public enum Refusal { NO_SPEAKERS, BAD_NAME, BAD_SONG, GONE, NOT_SHARED }

    public final SpeakerBook book = new SpeakerBook();
    public final Airwaves air = new Airwaves();

    public int revision() { return 31 * book.revision() + air.revision(); }

    /**
     * @param lead 开播和改动提前多少约定
     * @return 没有生效的原因，正常时为 null
     */
    public Refusal apply(Action action, long now, Lead lead) {
        return switch (action) {
            case Action.Name a -> book.get(a.speaker()) == null ? Refusal.GONE : done(book.rename(a.speaker(), a.name()));
            case Action.Assign a -> a.group().isEmpty() || !SpeakerBook.clean(a.group()).isEmpty() ? done(book.assign(a.speakers(), a.group())) : Refusal.BAD_NAME;
            case Action.Enable a -> done(book.enable(a.speakers(), a.on()));
            case Action.Reach a -> done(book.reach(a.speakers(), a.range()));
            case Action.AddGroup a -> book.addGroup(a.name()) ? null : Refusal.BAD_NAME;
            case Action.RenameGroup a -> {
                String to = SpeakerBook.clean(a.to());
                if (to.equals(a.from())) yield null;
                if (!book.renameGroup(a.from(), to)) yield Refusal.BAD_NAME;
                air.rename(a.from(), to);
                yield null;
            }
            case Action.DropGroup a -> {
                if (!book.dropGroup(a.name())) yield Refusal.GONE;
                air.stop(Target.channelOf(a.name()));
                yield null;
            }
            case Action.Tune a -> done(book.tune(a.group(), a.tuning()));
            case Action.Air a -> {
                if (!a.song().sane()) yield Refusal.BAD_SONG;
                if (a.target().kind() == Target.Kind.SPEAKERS && book.speakers().stream().noneMatch(a.target()::drives)) yield Refusal.NO_SPEAKERS;
                air.start(a.target(), a.song(), a.stars().length() > 16 ? "" : a.stars(), a.aim(), a.position(), now, lead);
                yield null;
            }
            case Action.Hold a -> done(air.pause(a.channel(), a.paused(), now, lead));
            case Action.Seek a -> done(air.seek(a.channel(), a.position(), now, lead));
            case Action.Cease a -> done(air.stop(a.channel()));
        };
    }

    /** 本来就是那样，不算出错。 */
    private static Refusal done(boolean changed) { return null; }

    public Saved save(long now) { return new Saved(book.snapshot(), air.frozen(now)); }

    public void restore(Saved saved, long now) {
        book.restore(saved.book);
        air.restore(saved.air, now);
    }
}
