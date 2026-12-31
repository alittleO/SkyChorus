package dev.skychorus.client.desktop;

import dev.skychorus.client.audio.Beat;
import dev.skychorus.client.audio.Playing;
import dev.skychorus.client.audio.SongPlayer;
import dev.skychorus.client.audio.Track;
import dev.skychorus.client.config.Config;
import dev.skychorus.client.sky.Cover;
import dev.skychorus.client.sky.Palette;
import dev.skychorus.common.Told;
import dev.skychorus.common.song.Song;
import dev.skychorus.common.song.Tags;
import dev.skychorus.common.timeline.Lyrics;
import java.io.IOException;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Locale;
import java.util.function.Consumer;

/**
 * 跟随电脑播放器。声音由那边自己出，这里只读它在放什么、放到哪里，让天空跟着走。
 * 开关关着或不在世界里时什么也不读。读到的东西只用在这台电脑上，不会进入世界广播。
 * 除了 Watch 里的一条后台线程，都在客户端主线程调用。
 */
public final class Desktop implements Playing {
    /** 打开系统接口。测试时换成假的。 */
    interface Opener { MediaSource open() throws IOException; }

    /** 界面里能选的一个播放器。 */
    public record Player(String app, String name) {}

    /** 后台读到的一次结果。 */
    private record Report(List<MediaState> all, MediaState picked, long wall, double nano, String trouble) {}
    /** 某一首的封面。 */
    private record Shot(String key, byte[] picture) {}

    private static final int POLL_MS = 250, SETTLE_MS = 120, REOPEN_MS = 5_000;
    /** 换歌后隔多久再看一次封面，毫秒。播放器常常先换歌名，过一会儿才换封面。 */
    private static final int[] PICTURES = {0, 900, 2_500, 6_000};
    /** 播放器连着这么久没有消息，才当作关掉了。换歌时常会空一下。 */
    private static final double GONE_MS = 1_500;

    private final Config config;
    private final Opener opener;
    private final MediaClock clock = new MediaClock();
    private Consumer<Track> started = track -> {};
    private Watch watch;
    private Report seen;
    private MediaState now;
    private double lastSeen;
    private Track track;
    private Shot dressed;
    /** 测试时没有真的系统，也照样走一遍。 */
    boolean testing;

    public Desktop(Config config) { this(config, WinMedia::new); }

    Desktop(Config config, Opener opener) {
        this.config = config;
        this.opener = opener;
    }

    /** 每换一首叫一次，由外面去找歌词。 */
    public void onSong(Consumer<Track> next) { started = next; }

    /** 这台电脑上能不能用。能用时为 null，不能时说明原因。 */
    public static String unsupported() {
        return System.getProperty("os.name", "").toLowerCase(Locale.ROOT).startsWith("windows") ? null : Told.say("follow.windows");
    }

    /** 每个客户端刻调用。inWorld 为假时停止读取。 */
    public void tick(boolean inWorld) {
        boolean wanted = inWorld && config.desktop.get();
        if (!wanted) {
            if (watch != null) stop();
            return;
        }
        if (watch == null) watch = new Watch();
        take(watch.report, watch.shot);
    }

    /** 不再读取，天上的也撤下来。 */
    public void stop() {
        if (watch != null) watch.quit();
        watch = null;
        seen = null;
        lose();
    }

    private void lose() {
        now = null;
        track = null;
        clock.forget();
    }

    private void take(Report r, Shot shot) {
        if (r != null && r != seen) {
            seen = r;
            if (r.picked != null) {
                boolean fresh = now == null || !now.key().equals(r.picked.key());
                clock.feed(r.picked, r.wall, r.nano);
                now = r.picked;
                lastSeen = r.nano;
                if (fresh) begin();
                if (now.durationMs() > 0) track.length(Math.round(clock.duration()));
            } else if (now != null && r.nano - lastSeen > GONE_MS) {
                lose();
            }
        }
        if (shot != null && track != null && now != null && shot.key.equals(now.key()) && shot != dressed) {
            dressed = shot;
            Track of = track;
            byte[] picture = shot.picture;
            Thread.ofVirtual().start(() -> of.dress(Palette.of(picture), Cover.of(picture)));
        }
    }

    private void begin() {
        String name = now.artist().isEmpty() ? now.title() : now.title() + " - " + now.artist();
        track = Track.outside(new Song(name, null, null, null, null, null), new Tags(now.title(), now.artist(), now.album(), null, null), Lyrics.NONE, Told.say("inbox.words"), Math.round(now.durationMs()));
        // 同一首消失一会儿又回来时，封面还是手上那一张，要再给它穿上。
        dressed = null;
        started.accept(track);
    }

    // ---- 给天空

    @Override public Track track() { return track; }
    @Override public boolean paused() { return now != null && !now.playing(); }

    /** 估计的位置，已经算上蓝牙延迟和这个播放器的微调。 */
    @Override
    public double positionMs() {
        if (track == null) return 0;
        double ms = Math.max(0, clock.at(System.nanoTime() / 1e6) - config.bluetooth.get() + offset());
        return track.durationMs() > 0 ? Math.min(ms, track.durationMs()) : ms;
    }

    /** 听不到它的声音，也就没有低音可跟。 */
    @Override public Beat.Level beat() { return null; }

    // ---- 给界面

    public boolean on() { return config.desktop.get(); }

    public void enable(boolean on) {
        config.desktop.set(on);
        if (!on) stop();
    }

    /** 正在跟的播放器叫什么。没有跟上时为 null。 */
    public String player() { return now == null ? null : Players.name(now.app()); }

    /** 正在跟的是浏览器。 */
    public boolean browser() { return now != null && Players.browser(now.app()); }

    /** 可以自动拿这个标题去找歌词。网页标题不一定是歌，玩家同意了才发出去。 */
    public boolean searchable() { return !browser() || config.desktopWeb.get(); }

    /** 读不到的原因。没有问题时为 null。 */
    public String trouble() { return seen == null ? null : seen.trouble; }

    /** 已经读过至少一次。 */
    public boolean ready() { return seen != null; }

    /** 此刻开着的播放器。指定过、但现在没有开的也列在里面。 */
    public List<Player> players() {
        List<Player> out = new ArrayList<>();
        if (seen != null) for (MediaState s : seen.all) if (out.stream().noneMatch(p -> p.app.equals(s.app()))) out.add(new Player(s.app(), Players.name(s.app())));
        String chosen = config.desktopPlayer.get();
        if (!chosen.isEmpty() && out.stream().noneMatch(p -> p.app.equalsIgnoreCase(chosen))) out.add(new Player(chosen, Players.name(chosen)));
        return out;
    }

    /** 播放器不报进度，时间是自己数的。 */
    public boolean guessed() { return track != null && clock.guessed(); }
    /** 自己数的，而且中途才跟上，需要玩家对一下。 */
    public boolean lost() { return track != null && clock.lost(); }

    /** 玩家说现在放到这里。只在播放器自己不报进度时有用。 */
    public void at(double ms) { clock.set(ms + config.bluetooth.get() - offset(), System.nanoTime() / 1e6); }

    /** 播放器没有报全长，从歌词库知道了。 */
    public void length(Track of, long ms) {
        if (of != track || ms <= 0 || clock.duration() > 0) return;
        clock.length(ms);
        track.length(ms);
    }

    /** 这个播放器的微调，正数让歌词提前。 */
    public int offset() { return now == null ? 0 : Offsets.get(config.desktopOffset.get(), now.app()); }

    public void offset(int ms) { if (now != null) config.desktopOffset.set(Offsets.with(config.desktopOffset.get(), now.app(), ms)); }

    public List<String> describe() {
        List<String> out = new ArrayList<>();
        if (!on()) out.add(Told.say("follow.off"));
        else if (trouble() != null) out.add(Told.say("follow.lost", trouble()));
        else if (track == null) out.add(ready() ? Told.say("follow.waiting") : Told.say("follow.looking"));
        else {
            out.add(Told.say("follow.now", player(), track.name(), SongPlayer.time(positionMs()), track.durationMs() > 0 ? " / " + SongPlayer.time(track.durationMs()) : "", paused() ? Told.say("status.paused") : ""));
            out.add(Told.say("follow.detail", clock.guessed() ? Told.say("follow.guessed") : Told.say("follow.reported"), "%+d".formatted(offset()), track.origin(), track.lyrics().lines().size()));
        }
        if (on() && !players().isEmpty()) out.add(Told.say("follow.players", String.join(Told.say("comma"), players().stream().map(p -> Told.say("follow.player", p.name, p.app)).toList())));
        return out;
    }

    /** 后台那条线程。系统接口的打开、读取和归还都在它上面。 */
    private final class Watch implements Runnable {
        private volatile boolean quit;
        volatile Report report;
        volatile Shot shot;
        private final Thread thread;
        private MediaState picked;
        private byte[] picture, before;
        private String album = "";
        private int looks;
        private long changed;

        Watch() {
            thread = new Thread(this, "SkyChorus desktop");
            thread.setDaemon(true);
            thread.start();
        }

        void quit() {
            quit = true;
            thread.interrupt();
        }

        @Override
        public void run() {
            while (!quit) {
                String trouble = unsupported();
                if (trouble == null || testing) {
                    try (MediaSource source = opener.open()) {
                        for (int failed = 0; !quit; ) {
                            try {
                                poll(source);
                                failed = 0;
                            } catch (IOException e) {
                                // 偶尔一次读不到很平常，接连几次才重新打开。
                                if (quit) return;
                                if (++failed >= 4) throw e;
                            }
                            Thread.sleep(POLL_MS);
                        }
                        return;
                    } catch (IOException e) {
                        trouble = e.getMessage();
                    } catch (InterruptedException e) {
                        return;
                    }
                }
                if (quit) return;
                report = new Report(List.of(), null, System.currentTimeMillis(), System.nanoTime() / 1e6, trouble);
                try {
                    Thread.sleep(REOPEN_MS);
                } catch (InterruptedException e) {
                    return;
                }
            }
        }

        private MediaState look(List<MediaState> all) { return Players.pick(all, config.desktopPlayer.get(), picked == null ? null : picked.app()); }

        private static List<MediaState> read(MediaSource source) throws IOException { return source.read().stream().map(Players::tidy).toList(); }

        private void poll(MediaSource source) throws IOException, InterruptedException {
            List<MediaState> all = read(source);
            MediaState next = look(all);
            if (next != null && !next.named()) next = null;
            if (next != null && (picked == null || !next.key().equals(picked.key()))) {
                // 歌名、歌手和专辑常常不是同时换好的，等两次读到一样的才算。
                Thread.sleep(SETTLE_MS);
                all = read(source);
                MediaState again = look(all);
                if (again == null || !again.key().equals(next.key())) return;
                next = again;
                before = picked != null && !picked.album().equals(next.album()) ? picture : null;
                picture = null;
                looks = 0;
                changed = System.nanoTime();
            }
            long wall = System.currentTimeMillis();
            double nano = System.nanoTime() / 1e6;
            if (next != null) picked = next;
            report = new Report(all, next, wall, nano, null);
            if (next == null || looks >= PICTURES.length || (System.nanoTime() - changed) / 1e6 < PICTURES[looks]) return;
            looks++;
            byte[] found = source.picture(next.app());
            // 换了专辑却还是上一首的封面，多半是播放器还没换好，过一会儿再看。
            if (found == null || Arrays.equals(found, picture) || looks < 3 && Arrays.equals(found, before)) return;
            picture = found;
            shot = new Shot(next.key(), found);
        }
    }
}
