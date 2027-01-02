package dev.skychorus.client.play;

import dev.skychorus.client.audio.Inbox;
import dev.skychorus.client.audio.SongPlayer;
import dev.skychorus.client.audio.Speakers;
import dev.skychorus.client.audio.Track;
import dev.skychorus.client.compat.NetMusicDiscs;
import dev.skychorus.client.compat.NetMusicPlayers;
import dev.skychorus.client.config.Config;
import dev.skychorus.client.depot.Depot;
import dev.skychorus.client.depot.Parcel;
import dev.skychorus.client.desktop.Desktop;
import dev.skychorus.client.lyrics.LyricStore;
import dev.skychorus.client.online.Online;
import dev.skychorus.client.online.OnlineSong;
import dev.skychorus.client.sky.Cover;
import dev.skychorus.client.sky.Palette;
import dev.skychorus.client.sky.SkyRenderer;
import dev.skychorus.client.station.Follower;
import dev.skychorus.client.station.Follower.Order;
import dev.skychorus.client.station.StationClient;
import dev.skychorus.common.Told;
import dev.skychorus.common.library.LibraryAction;
import dev.skychorus.common.online.Sources;
import dev.skychorus.common.song.Song;
import dev.skychorus.common.station.Aim;
import dev.skychorus.common.station.Broadcast;
import dev.skychorus.common.station.SongRef;
import dev.skychorus.common.station.Target;
import dev.skychorus.common.timeline.DemoTimeline.Demo;
import dev.skychorus.server.library.LibraryServer;
import java.io.IOException;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Random;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CompletionException;
import java.util.function.BooleanSupplier;
import java.util.function.Consumer;
import java.util.function.Supplier;
import net.minecraft.Util;
import net.minecraft.client.Minecraft;
import net.minecraft.network.chat.Component;
import net.minecraft.util.Mth;
import net.minecraft.world.phys.Vec3;

/**
 * 天空和耳机只有一份，这里决定此刻给谁用：玩家自己的随身听，还是世界广播。
 * 两边的状态分开存。世界广播来时随身听停在原处，广播结束或玩家否决后从那里接着放。
 * 跟随电脑播放器和附近的唱片机也算随身听的一种：声音不在这里，只有天空跟着走，广播来了就先让开。
 */
public final class Stage {
    /** 对世界广播的态度：跟着听、在本机静音、不听广播只用随身听。只影响自己。 */
    public enum Listen { FOLLOW, MUTED, PERSONAL }

    /** 走出范围或停播时，以及换成另一场广播时，各用多久静下来。 */
    private static final double LEAVE_MS = 400, SWITCH_MS = 150;

    /** 被广播打断的个人播放。 */
    private record Bookmark(Song song, Cover cover, double positionMs, long totalMs, boolean paused) {}

    /** 播放单里的一首：自己收件箱里的，或者网上的，两者恰有一个不为 null。 */
    private record Item(Song own, OnlineSong online) {
        String title() { return own != null ? own.stem() : online.name(); }
    }

    /** 接连这么多首放不了就停下，不把整张单子一首首试过去。 */
    private static final int GIVE_UP = 5;

    private final SongPlayer songs;
    private final Program program;
    private final Desktop desktop;
    private final NetMusicPlayers discs;
    private final Online online;
    private final SkyRenderer sky;
    private final Speakers speakers;
    private final StationClient station;
    private final Inbox inbox;
    private final Depot depot;
    private final Lyricist words;
    private final LyricStore store;

    private Listen listen = Listen.FOLLOW;
    /** 只是因为玩家自己点了歌才不听广播。歌一停就恢复跟随。 */
    private boolean borrowed;
    private Bookmark bookmark;
    /** 正在听或正在载入的广播。 */
    private Broadcast heard;
    private int turn;
    private boolean loading;
    /** 放不了或已经听完的场次，以及当时是第几次改动。 */
    private final Map<Integer, Integer> skipped = new HashMap<>();
    private final Follower follower = new Follower();
    private String trouble;
    /** 听广播时玩家自己锁定了方位，这一场就按自己的来。 */
    private boolean locked;
    private final PlayRequests requests = new PlayRequests();

    private final PlayQueue<Item> queue = new PlayQueue<>(new Random());
    private final Supplier<PlayMode> mode;
    /** 随身听正放着，放完了要看接着放什么。 */
    private boolean rolling;
    /** 正在取或正在读的那一首，和它是不是玩家自己点的。没有时为 null。 */
    private Item coming;
    private boolean wanted;
    /** 正要接着放时来了世界广播，等广播过了再放。 */
    private boolean due;
    private int misses;

    public Stage(SongPlayer songs, Desktop desktop, NetMusicPlayers discs, Program program, SkyRenderer sky, Speakers speakers, StationClient station, Inbox inbox, Depot depot, Online online, Lyricist words, Supplier<PlayMode> mode) {
        this.songs = songs;
        this.desktop = desktop;
        this.discs = discs;
        this.program = program;
        this.online = online;
        this.sky = sky;
        this.speakers = speakers;
        this.station = station;
        this.inbox = inbox;
        this.depot = depot;
        this.words = words;
        this.mode = mode;
        store = words.store();
        words.connect(track -> online.cache().holds(track.song()), desktop::length);
        desktop.onSong(this::outside);
        discs.onSong(this::spinning);
    }

    public Inbox inbox() { return inbox; }
    /** 附近的 NetMusic 唱片机。 */
    public NetMusicPlayers discs() { return discs; }
    /** 听到的位置和世界时钟对得怎么样。 */
    public Follower follower() { return follower; }
    /** 正在把广播里的歌凑齐。 */
    public boolean loading() { return heard != null && loading; }
    public Listen listen() { return listen; }
    /** 正在收听的世界广播。没有在听时为 null。 */
    public Broadcast heard() { return heard; }
    /** 广播听不到的原因。没有问题时为 null。 */
    public String trouble() { return trouble; }

    /** 随身听里的那首歌。正在听广播时给出停在原处的那一首，没有时为 null。 */
    public Song mine() {
        if (bookmark != null) return bookmark.song;
        return heard == null && songs.track() != null ? songs.track().song() : null;
    }

    /** 随身听里正显示的那一首，自己放的或别处在放的。没有时为 null。 */
    private Track shown() { return heard == null ? program.track() : null; }

    /** 随身听那一格写什么。没有歌时为 null。 */
    public String mineTitle() { return bookmark != null ? bookmark.song.stem() : shown() != null ? shown().name() : null; }

    /** 随身听里这首歌的封面。没有时为 null。 */
    public Cover mineCover() { return bookmark != null ? bookmark.cover : shown() != null ? shown().cover() : null; }

    /** 随身听停在哪里。正在放时就是真正听到的位置。 */
    public double mineAt() { return bookmark != null ? bookmark.positionMs : heard == null ? program.positionMs() : 0; }

    /** 随身听里那首歌有多长，没有时为 0。 */
    public long mineLength() { return bookmark != null ? bookmark.totalMs : shown() != null ? shown().durationMs() : 0; }

    /** 随身听正在放，或者天空跟着的那边正在放。 */
    public boolean minePlaying() { return shown() != null && !program.paused(); }

    /** 天上现在跟着的是别处在放的歌，声音不从这里出。 */
    public boolean outside() { return program.outside(); }
    public boolean onDesktop() { return program.onDesktop(); }
    public boolean onDisc() { return program.onDisc(); }

    /** 正在取的那一首，前一首已经停了时才说。没有时为 null。 */
    public String coming() { return coming != null && heard == null && shown() == null ? coming.title() : null; }

    /** 播放键按不按得动。停下以后还能从刚才那一首重新放起。 */
    public boolean playable() { return mine() != null || heard == null && coming == null && !outside() && queue.now() != null; }

    /** 有没有上一首和下一首可去。 */
    public boolean steps() { return heard == null && !outside() && queue.size() > 1; }

    /** 这时能不能拖进度。电脑播放器自己报进度时，只能在那边拖。唱片机拖不了。 */
    public boolean seekable() { return heard == null && (songs.track() != null || onDesktop() && desktop.guessed()); }

    public void seek(double ms) {
        if (onDesktop()) desktop.at(ms);
        else songs.seek(ms);
    }

    // ---- 个人随身听

    /**
     * 放收件箱里的一首歌。正有世界广播时，等于玩家选择先听自己的。
     *
     * @param list 它所在的一栏，放完以后按播放模式在里面接着放
     */
    public void play(Song song, List<Song> list, Say say) {
        queue.play(list.stream().map(s -> new Item(s, null)).toList(), new Item(song, null));
        pick(say);
    }

    /**
     * 先取来再放。取过的马上就放。
     *
     * @param list 它所在的歌单，别的放不了的不会排进去。搜到的一首不属于哪张单子，给空的，这时插进正在放的单子里
     */
    public void play(OnlineSong song, List<OnlineSong> list, Say say) {
        Item item = new Item(null, song);
        if (list.isEmpty()) queue.insert(item);
        else queue.play(list.stream().filter(s -> s.bar() == null || s.equals(song)).map(s -> new Item(null, s)).toList(), item);
        pick(say);
    }

    /** 玩家点了一首。放不了就说为什么，正放着的那首不受影响。 */
    private void pick(Say say) {
        misses = 0;
        start(queue.now(), true, say, say::line);
    }

    /** 上一首或下一首。放不了的跳过去。 */
    public void step(boolean back, Say say) {
        if (!steps()) return;
        misses = 0;
        advance(back ? queue.back(mode.get()) : queue.next(mode.get(), true), back, true, say);
    }

    /** 一首放完了，按播放模式接着放。 */
    private void ended() {
        rolling = false;
        misses = songs.broke() ? misses + 1 : 0;
        // 正有世界广播时点来听的，听完这一首就回到广播。
        if (borrowed && chosen() != null || misses >= GIVE_UP) return;
        advance(queue.next(mode.get(), false), false, false, text -> {});
    }

    private void advance(Item item, boolean back, boolean asked, Say say) {
        if (item == null) return;
        start(item, asked, say, reason -> {
            // 没有人在等着看时，只在画面下方提一句。
            if (asked) say.line(reason);
            else overlay(Component.literal(reason));
            if (++misses >= Math.min(GIVE_UP, queue.size()) || !asked && mode.get() == PlayMode.REPEAT) return;
            advance(back ? queue.back(mode.get()) : queue.next(mode.get(), asked), back, asked, say);
        });
    }

    /** @param missed 放不了时叫一次，说明原因 */
    private void start(Item item, boolean asked, Say say, Consumer<String> missed) {
        // 取歌要几秒，正放着的那首若在这时放完，不再另外接一首。
        rolling = due = false;
        online.drop();
        coming = item;
        wanted = asked;
        Consumer<String> failed = reason -> {
            coming = null;
            rolling = heard == null && songs.track() != null;
            missed.accept(reason);
        };
        if (item.own != null) {
            play(item.own, 0, false, true, true, say, failed);
            return;
        }
        say.line(Told.say("stage.fetching", item.title()));
        online.fetch(item.online, got -> play(got, 0, false, true, true, say, failed), failed);
    }

    /** 不要正在取的那一首了。 */
    private void forget() {
        online.drop();
        coming = null;
        rolling = due = false;
    }

    /** 把正在放的这首在线歌存一份到收件箱。 */
    public void keep(Say say, Runnable done) {
        Song mine = mine();
        if (!online.cache().holds(mine)) {
            say.line(Told.say("stage.local"));
            return;
        }
        online.run(() -> Optional.ofNullable(online.cache().save(mine, inbox.home())), name -> {
            say.line(name.isPresent() ? Told.say("stage.saved", name.get()) : Told.say("stage.had"));
            done.run();
        }, reason -> say.line(Told.say("stage.unsaved", reason)));
    }

    /** 开始或不再跟随电脑播放器。自己放着的歌会停下，两边不会一起响。 */
    public void follow(boolean on, Say say) {
        if (!on) {
            desktop.enable(false);
            settle();
            say.line(Told.say("stage.unfollow"));
            return;
        }
        if (Desktop.unsupported() != null) {
            say.line(Desktop.unsupported());
            return;
        }
        if (requests.stopPersonal()) depot.drop();
        forget();
        bookmark = null;
        if (heard == null) songs.stop();
        desktop.enable(true);
        borrow();
        say.line(Told.say("stage.follow"));
    }

    /** 电脑播放器换了一首。 */
    private void outside(Track track) {
        sky.retry();
        words.outside(track, inbox, desktop.searchable());
    }

    /** 跟上了附近的一台唱片机。封面只向它自己的平台要。 */
    private void spinning(Track track, OnlineSong song) {
        sky.retry();
        words.disc(track, inbox, song);
        online.picture(song, picture -> Thread.ofVirtual().start(() -> track.dress(Palette.of(picture), Cover.of(picture))));
    }

    /** 把随身听里的这首刻进身上的一张空白唱片。唱片由服务端来写，结果也由它说。 */
    public void burn(Say say) {
        Song mine = mine();
        if (mine == null) {
            say.line(Told.say("disc.burn.idle"));
            return;
        }
        if (!station.burns()) {
            say.line(Told.say(station.ready() ? "disc.burn.old" : "disc.burn.alone"));
            return;
        }
        long ms = mineLength();
        BooleanSupplier connected = depot.connection();
        online.run(() -> NetMusicDiscs.inscribe(mine, online.cache(), ms), written -> { if (connected.getAsBoolean()) station.burn(written); }, say::line);
    }

    /** 正有世界广播时点了自己的歌，就先听自己的。 */
    private void borrow() {
        if (listen != Listen.FOLLOW || chosen() == null) return;
        release();
        listen = Listen.PERSONAL;
        borrowed = true;
    }

    /**
     * @param own  玩家自己点的歌。这时不再跟随电脑播放器
     * @param roll 放完以后按播放模式接着放
     */
    private void play(Song song, double at, boolean paused, boolean own, boolean roll, Say say, Consumer<String> missed) {
        if (requests.previewing()) depot.drop();
        long mine = requests.personal();
        rolling = false;
        load(song, track -> {
            if (!requests.personal(mine)) {
                track.discard();
                return;
            }
            borrow();
            release();
            if (own) desktop.enable(false);
            bookmark = null;
            coming = null;
            begin(track);
            rolling = roll;
            if (at > 0) songs.seek(at);
            songs.pause(paused);
            int lines = track.lyrics().lines().size(), events = track.show().events().size();
            say.line(Told.say("stage.playing", track.name(), SongPlayer.time(track.durationMs()), track.format(), lines == 0 ? Told.say("stage.words.none") : Told.say("stage.words", lines, (track.lyrics().worded() ? Told.say("stage.worded") : ""), (track.lyrics().translated() ? Told.say("stage.translated") : "")), events == 0 ? Told.say("stage.show.none") : Told.say("stage.show", events)));
            track.notes().forEach(say::line);
            if (lines == 0) words.missing(track, say);
        }, reason -> { if (requests.personal(mine)) missed.accept(Told.say("stage.failed", song.file(), reason)); });
    }

    private void begin(Track track) {
        sky.retry();
        ready();
        songs.play(track);
    }

    private void ready() {
        // 演示到此为止，不在歌放完后又冒出来。
        sky.state.play(Demo.OFF, 0);
        sky.state.anchorIfNeeded(Mth.wrapDegrees(Minecraft.getInstance().gameRenderer.getMainCamera().getYRot()));
    }

    /** 随身听的播放键。正在听世界广播时，按它就是切回自己的随身听。 */
    public void toggle(Say say) {
        if (heard != null) listen(Listen.PERSONAL);
        else if (songs.track() != null) songs.pause(!songs.paused());
        else if (bookmark != null) {
            bookmark = new Bookmark(bookmark.song, bookmark.cover, bookmark.positionMs, bookmark.totalMs, false);
            resume();
        } else if (playable()) advance(queue.now(), false, true, say);
    }

    /** 停下随身听，播放单留着。正在听的世界广播不受影响。没有在放自己的歌时，就是不再跟随电脑播放器，或者不看这张唱片。 */
    public void stop() {
        if (requests.stopPersonal()) depot.drop();
        if (mine() == null && coming == null) {
            if (onDisc()) discs.dismiss();
            else desktop.enable(false);
        }
        forget();
        bookmark = null;
        if (heard == null) songs.stop();
        settle();
    }

    /** 离开世界。 */
    public void leave() {
        requests.leave();
        songs.stop();
        forget();
        queue.clear();
        desktop.stop();
        discs.leave();
        depot.leave();
        heard = null;
        bookmark = null;
        loading = borrowed = locked = false;
        listen = Listen.FOLLOW;
        trouble = null;
        skipped.clear();
        program.air(false);
        sky.guide(null, null);
        speakers.onAir(null);
    }

    private void settle() {
        if (borrowed && songs.track() == null && bookmark == null && !(desktop.on() && !station.air().isEmpty())) {
            borrowed = false;
            listen = Listen.FOLLOW;
        }
    }

    // ---- 世界广播

    /** 玩家对世界广播的否决权。立即生效，只影响自己。 */
    public void listen(Listen next) {
        listen = next;
        borrowed = false;
        skipped.clear();
        trouble = null;
        if (next != Listen.FOLLOW) release();
        if (next == Listen.PERSONAL) resume();
    }

    /** 每个客户端刻调用。 */
    public void tick() {
        if (outside()) ready();
        if (requests.previewing()) return;
        if (rolling && heard == null && songs.track() == null) ended();
        // 随身听放完了一首，借来的安静就还回去。
        settle();
        if (trouble != null && station.air().isEmpty()) trouble = null;
        Broadcast next = listen == Listen.FOLLOW ? chosen() : null;
        if (next == null) {
            if (heard == null) return;
            release();
            resume();
            return;
        }
        if (heard == null || heard.session() != next.session()) tuneIn(next);
        else if (!loading && turn != next.turn()) align(next);
        // 自己这边已经放完，等服务端收场。
        else if (!loading && songs.track() == null) skipped.put(next.session(), next.turn());
        if (heard != null && heard.session() == next.session()) {
            heard = next;
            guide(next);
        }
    }

    /** 每帧走一次，让听到的位置跟上世界时钟。表还没对好，或者暂停着，就先不出声。 */
    public void frame() {
        if (heard == null || loading || turn != heard.turn() || heard.paused() || songs.track() == null) return;
        double now = station.now(), target = Double.isNaN(now) ? Double.NaN : heard.headAt(now);
        if (Double.isNaN(target) || target > songs.track().durationMs()) return;
        Order order = follower.step(target, songs.live(), songs.heardMs(), System.nanoTime() / 1e6);
        switch (order.kind()) {
            case CUE -> songs.cue(order.ms());
            case OPEN -> {
                songs.shift(order.shift());
                songs.open(heard.position(), order.ms());
            }
            case HUSH -> songs.hush(order.ms());
            case NONE -> { }
        }
    }

    /** 几个广播都听得到时，跟最近开播的那个。 */
    private Broadcast chosen() {
        var mc = Minecraft.getInstance();
        if (mc.player == null || mc.level == null) return null;
        Vec3 at = mc.player.position();
        String dimension = mc.level.dimension().location().toString();
        Broadcast best = null;
        for (Broadcast b : station.air()) {
            boolean inside = heard != null && heard.channel().equals(b.channel());
            // 放不了或听完的不再试，除非有人又动了进度。
            if (Integer.valueOf(b.turn()).equals(skipped.get(b.session()))) continue;
            if (!b.target().reaches(dimension, at.x, at.y, at.z, station.book().speakers(), inside)) continue;
            if (best == null || b.session() > best.session()) best = b;
        }
        return best;
    }

    private void tuneIn(Broadcast next) {
        if (heard == null && songs.track() != null) {
            bookmark = new Bookmark(songs.track().song(), songs.track().cover(), songs.positionMs(), songs.track().durationMs(), songs.paused());
        }
        // 自动接着放的一首还没取来，就等广播过了再说。玩家自己点的照旧，取来就先听它。
        boolean later = due || coming != null && !wanted;
        if (later) {
            requests.personal();
            forget();
        }
        due = later;
        rolling = false;
        songs.fade(heard == null ? LEAVE_MS : SWITCH_MS);
        heard = next;
        program.air(true);
        turn = next.turn();
        loading = true;
        trouble = null;
        speakers.onAir(next);
        long mine = requests.broadcast();
        SongRef wanted = next.song();
        String origin = !wanted.sheet().lyrics().present() ? null : wanted.track().isEmpty() ? Told.say("stage.shared") : Told.say("stage.version", wanted.version());
        depot.gather(wanted).thenApplyAsync(song -> {
            try {
                return Inbox.load(song, store, origin);
            } catch (IOException e) {
                throw new CompletionException(e);
            }
        }, Util.ioPool()).whenCompleteAsync((track, error) -> {
            if (!requests.broadcast(mine)) {
                if (track != null) track.discard();
                return;
            }
            loading = false;
            Broadcast now = station.on(next.channel());
            if (now == null || now.session() != next.session()) now = next;
            if (error != null) {
                trouble = Lyricist.reason(error);
                skipped.put(now.session(), now.turn());
                overlay(Component.translatable("skychorus.air.missing", wanted.title(), trouble));
                return;
            }
            begin(track);
            align(now);
            overlay(Component.translatable(bookmark != null ? "skychorus.air.interrupted" : desktop.track() != null && !desktop.paused() ? "skychorus.air.joined.desktop" : "skychorus.air.joined", wanted.title()));
        }, Minecraft.getInstance());
    }

    /** 开播、继续和拖动以后，丢掉已经在路上的声音，悄悄从头对准。 */
    private void align(Broadcast now) {
        turn = now.turn();
        follower.restart();
        songs.cue(now.position());
        songs.pause(now.paused());
    }

    private void guide(Broadcast b) {
        Aim aim = b.target().kind() == Target.Kind.SPEAKERS ? station.book().tuning(b.target().group()).aim() : b.aim();
        Config.Stars stars = null;
        for (Config.Stars s : Config.Stars.values()) if (s.name().equalsIgnoreCase(b.stars())) stars = s;
        if (!locked) sky.guide(aim, stars);
        speakers.onAir(b);
    }

    /** 把歌词锁定在此刻的朝向。 */
    public void anchor(float yaw, float elevation) {
        sky.anchor(Mth.wrapDegrees(yaw), elevation);
        locked = heard != null;
    }

    /** 不再听这场广播。走出范围、停播和自己不想听，都慢慢静下来。 */
    private void release() {
        if (heard == null) return;
        requests.broadcast();
        depot.drop();
        songs.fade(LEAVE_MS);
        heard = null;
        program.air(false);
        loading = locked = false;
        sky.guide(null, null);
        speakers.onAir(null);
    }

    /** 随身听从被打断的地方接着放。 */
    private void resume() {
        // 玩家刚点的一首就要来了。
        if (coming != null) return;
        if (bookmark == null) {
            if (due) advance(queue.now(), false, false, text -> {});
            return;
        }
        Bookmark b = bookmark;
        bookmark = null;
        play(b.song, b.positionMs, b.paused, false, true, text -> {}, reason -> {});
    }

    private static void overlay(Component text) { Minecraft.getInstance().gui.setOverlayMessage(text, false); }

    // ---- 读歌

    /** 算出一首歌的摘要，用来开播。自己是房主时顺便登记文件，同在这个世界里的人才取得到。较慢，结果在主线程给出。 */
    public void describe(Song song, Consumer<SongRef> then, Consumer<String> failed) {
        parcel(song, p -> {
            if (!p.source().isEmpty()) {
                // 网上取来的歌不能绕过审核直接传给别人，存进收件箱以后也一样。
                failed.accept(Told.say("stage.disc", p.song().title(), Sources.host(p.source())));
                return;
            }
            LibraryServer.lend(p.files());
            then.accept(p.song());
        }, failed);
    }

    /** 先整理实际会发送的文件，再让玩家确认。确认页也只在当前连接内有效。 */
    public record Submission(Parcel parcel, boolean wordsOnly, BooleanSupplier connected) {}

    public void prepare(Song song, boolean wordsOnly, Consumer<Submission> ready, Consumer<String> failed) {
        BooleanSupplier connected = depot.connection();
        parcel(song, p -> ready.accept(new Submission(p, wordsOnly, connected)), failed);
    }

    public boolean submit(Submission submission) {
        if (!submission.connected.getAsBoolean() || !station.submits() || !station.uploadReceipts()) return false;
        Parcel p = submission.parcel;
        int ticket = depot.offer(p, submission.wordsOnly);
        try {
            station.ask(new LibraryAction.Submit(p.song(), p.artist(), submission.wordsOnly, ticket, p.source()));
            return true;
        } catch (RuntimeException e) {
            depot.finish(ticket);
            return false;
        }
    }

    private void parcel(Song song, Consumer<Parcel> then, Consumer<String> failed) {
        BooleanSupplier connected = depot.connection();
        if (!connected.getAsBoolean()) {
            failed.accept(Told.say("stage.cut"));
            return;
        }
        CompletableFuture.supplyAsync(() -> {
            try {
                return Parcel.of(song, store, depot.shared(), online.cache());
            } catch (IOException e) {
                throw new CompletionException(e);
            }
        }, Util.ioPool()).whenCompleteAsync((parcel, error) -> {
            // 房主借出的文件和投稿都不能跟着异步回调进入下一个世界。
            if (!connected.getAsBoolean()) return;
            if (error != null) failed.accept(Lyricist.reason(error));
            else then.accept(parcel);
        }, Minecraft.getInstance());
    }

    /** 管理员试听一份还没公开的歌，或者公共曲库里的一首。只有自己听得见，和随身听一样停和暂停。 */
    public void preview(SongRef song, Say say) {
        // 试听和广播共用一个收件位置，先退出旧广播。试听失败或取消后下一刻重新选台。
        release();
        online.drop();
        coming = null;
        due = false;
        long mine = requests.preview();
        say.line(Told.say("stage.fetching", song.title()));
        depot.gather(song).whenCompleteAsync((found, error) -> {
            if (!requests.endPreview(mine)) return;
            if (error != null) say.line(Told.say("stage.failed", song.title(), Lyricist.reason(error)));
            else play(found, 0, false, false, false, say, say::line);
        }, Minecraft.getInstance());
    }

    private void load(Song song, Consumer<Track> then, Consumer<String> failed) {
        CompletableFuture.supplyAsync(() -> {
            try {
                return Inbox.load(song, store);
            } catch (IOException e) {
                throw new CompletionException(e);
            }
        }, Util.ioPool()).whenCompleteAsync((track, error) -> {
            if (error != null) failed.accept(Lyricist.reason(error));
            else then.accept(track);
        }, Minecraft.getInstance());
    }

    /** 收件箱里的歌。读目录很快，但仍在后台做，界面不会卡。 */
    public void songs(Consumer<List<Song>> then, Consumer<String> failed) {
        CompletableFuture.supplyAsync(() -> {
            try {
                return List.copyOf(inbox.songs());
            } catch (IOException e) {
                throw new CompletionException(e);
            }
        }, Util.ioPool()).whenCompleteAsync((list, error) -> {
            if (error != null) failed.accept(Told.say("stage.inbox", Lyricist.reason(error)));
            else then.accept(list);
        }, Minecraft.getInstance());
    }
}
