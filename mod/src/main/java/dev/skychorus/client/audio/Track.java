package dev.skychorus.client.audio;

import dev.skychorus.client.sky.Cover;
import dev.skychorus.client.sky.Palette;
import dev.skychorus.common.Told;
import dev.skychorus.common.song.Sha256;
import dev.skychorus.common.song.Song;
import dev.skychorus.common.song.Tags;
import dev.skychorus.common.timeline.Lyrics;
import dev.skychorus.common.timeline.Show;
import dev.skychorus.common.timeline.SongTimeline;
import dev.skychorus.common.timeline.SongTimeline.Options;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.concurrent.CompletableFuture;

/**
 * 已经读进内存、可以马上开播的一首歌。只能播放一次，播完解码器随之释放。歌词可以中途换，只在主线程上换。
 * 电脑播放器在放的歌也用它表示，那时没有录音，source 为 null。
 */
public final class Track {
    private final Song song;
    private final Tags tags;
    private final Show show;
    private final List<String> notes;
    final PcmSource source;

    /** 从封面来的两样。电脑播放器的封面要晚一点才到。 */
    private volatile Palette palette;
    private volatile Cover cover;
    private volatile Song known;
    private long durationMs;
    private Lyrics lyrics;
    private String origin;
    private SongTimeline timeline;
    private CompletableFuture<SongTimeline> next;
    private boolean arranged;

    Track(Song song, PcmSource source, Tags tags, Palette palette, Cover cover, Lyrics lyrics, String origin, Show show, List<String> notes) {
        this.song = known = song;
        this.source = source;
        this.tags = tags;
        this.palette = palette;
        this.cover = cover;
        this.lyrics = lyrics;
        this.origin = origin;
        this.show = show;
        this.notes = List.copyOf(notes);
        durationMs = source == null ? 0 : source.frames() * 1000 / source.sampleRate();
        timeline = new SongTimeline(lyrics, show);
    }

    /** 别处在放的一首歌，这里只有它的名字。全长不知道时为 0。 */
    public static Track outside(Song song, Tags tags, Lyrics lyrics, String origin, long durationMs) {
        Track out = new Track(song, null, tags, null, null, lyrics, origin, Show.NONE, List.of());
        out.durationMs = durationMs;
        return out;
    }

    /** 声音不从这里出。 */
    public boolean isOutside() { return source == null; }

    /** 封面到了。读不懂的不换。 */
    public void dress(Palette palette, Cover cover) {
        if (palette != null) this.palette = palette;
        if (cover != null) this.cover = cover;
    }

    /** 收件箱里的同一首。歌词跟它共用一份，也就按它的录音认。 */
    public void same(Song file) { if (isOutside()) known = file; }

    /** 找歌词时该看哪一组文件。 */
    public Song known() { return known; }

    /** 知道了全长。 */
    public void length(long ms) { if (isOutside()) durationMs = ms; }

    /** 歌词按它存放。有录音时是录音的摘要，要读完整个文件，在后台线程调用。 */
    public String key() throws IOException { return key(known, tags); }

    static String key(Song song, Tags tags) throws IOException {
        return song.audio() != null ? Sha256.of(song.audio())
                : Sha256.of(("outside\n" + tags.title() + "\n" + tags.artist() + "\n" + tags.album()).getBytes(StandardCharsets.UTF_8));
    }

    /** 它来自收件箱里的哪一组文件。 */
    public Song song() { return song; }
    public String name() { return song.stem(); }
    public Tags tags() { return tags; }
    /** 从封面取的颜色。没有封面时为 null。 */
    public Palette palette() { return palette; }
    /** 界面里显示的封面。没有或读不懂时为 null。 */
    public Cover cover() { return cover; }
    public Lyrics lyrics() { return lyrics; }
    /** 歌词从哪里来。 */
    public String origin() { return origin; }
    public Show show() { return show; }

    /** 换一份歌词，播放不受影响。 */
    public void lyrics(Lyrics next, String origin) {
        lyrics = next;
        this.origin = origin;
        this.next = null;
        timeline = new SongTimeline(next, show, timeline.options());
    }

    /**
     * 按这些选项排好的时间轴，选项没变时重复使用同一份。第一次当场排好。之后再改选项就在后台重排，
     * 排好以前先给出旧的，拖着滑杆调的时候画面不会顿住。
     */
    public SongTimeline timeline(Options options) {
        if (next != null && next.isDone()) {
            var done = next;
            next = null;
            timeline = done.join();
        }
        if (timeline.options().equals(options)) return timeline;
        if (!arranged) {
            arranged = true;
            timeline = new SongTimeline(lyrics, show, options);
        } else if (next == null) {
            Lyrics words = lyrics;
            next = CompletableFuture.supplyAsync(() -> new SongTimeline(words, show, options));
        }
        return timeline;
    }

    /** 读取时发现的问题，不影响播放。 */
    public List<String> notes() { return notes; }
    public long durationMs() { return durationMs; }

    public String format() {
        return source == null ? Told.say("track.desktop") : Told.say("track.format", source.codec(), source.sampleRate(), source.channels() == 1 ? Told.say("track.mono") : Told.say("track.stereo"));
    }

    /** 没有播放就放弃时调用。 */
    public void discard() { if (source != null) source.close(); }
}
