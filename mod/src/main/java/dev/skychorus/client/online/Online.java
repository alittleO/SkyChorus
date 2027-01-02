package dev.skychorus.client.online;

import dev.skychorus.client.config.Config;
import dev.skychorus.client.depot.Depot.Progress;
import dev.skychorus.client.online.OnlineSource.Barred;
import dev.skychorus.client.online.OnlineSource.Page;
import dev.skychorus.client.online.OnlineSource.Take;
import dev.skychorus.common.Told;
import dev.skychorus.common.online.OnlineLink;
import dev.skychorus.common.online.OnlineLink.Kind;
import dev.skychorus.common.online.OnlineLink.Site;
import dev.skychorus.common.song.AudioProbe;
import dev.skychorus.common.song.Song;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.EnumMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.Callable;
import java.util.concurrent.Executor;
import java.util.concurrent.Executors;
import java.util.function.Consumer;

/**
 * 在线找歌和取歌。只在玩家搜索、贴链接或点开一首时才联网。方法都在客户端主线程调用，等待网络的事另开线程做。
 * 同一时间只取一首，点了别的就放下手上这一首。
 */
public final class Online {
    private static final long MOST_AUDIO = 256L << 20;
    private static final int MOST_COVER = 8 << 20;
    /** 只看一眼的封面，手上留这么多张。 */
    private static final int PICTURES = 8;

    /** 正在取的一首。 */
    private static final class Fetch {
        final OnlineSong song;
        volatile boolean dropped;
        volatile long have, total;
        Fetch(OnlineSong song) { this.song = song; }
    }

    private final Config config;
    private final OnlineCache cache;
    private final Web web;
    private final Map<Site, OnlineSource> sources = new EnumMap<>(Site.class);
    private final Executor work = Executors.newVirtualThreadPerTaskExecutor(), main;
    private final Map<String, byte[]> pictures = new LinkedHashMap<>();
    private Fetch now;
    private int asked;

    /** @param main 把结果送回主线程 */
    public Online(OnlineCache cache, Config config, Web web, Executor main) {
        this(cache, config, web, main, Map.of(Site.NETEASE, new NetEase(web), Site.QQ, new QqMusic(web), Site.BILIBILI, new Bilibili(web)));
    }

    Online(OnlineCache cache, Config config, Web web, Executor main, Map<Site, OnlineSource> sources) {
        this.cache = cache;
        this.config = config;
        this.web = web;
        this.main = main;
        this.sources.putAll(sources);
    }

    public OnlineCache cache() { return cache; }

    /** 正在取的那一首。没有时为 null。 */
    public OnlineSong busy() { return now == null ? null : now.song; }

    public Progress progress() {
        Fetch f = now;
        return f == null || f.have <= 0 ? null : new Progress(f.song.title(), f.have, Math.max(f.have, f.total));
    }

    /** 不要手上这一首了。 */
    public void drop() {
        if (now != null) now.dropped = true;
        now = null;
    }

    /**
     * 按链接打开，不是链接就在 where 搜索。后一次会让前一次作废。
     *
     * @param failed 出了什么问题，可以直接给玩家看
     */
    public void find(String typed, Site where, Consumer<Page> then, Consumer<String> failed) {
        int mine = ++asked;
        run(() -> open(typed, where), page -> { if (mine == asked) then.accept(page); }, reason -> { if (mine == asked) failed.accept(reason); });
    }

    private Page open(String typed, Site where) throws IOException, InterruptedException {
        OnlineLink link = OnlineLink.of(typed);
        if (link == null) return new Page("", sources.get(where).search(typed.strip()));
        // 短链接展开一次就该到正题，多给一次余地。
        for (int i = 0; link.kind() == Kind.SHORT; i++) {
            String to = i < 3 ? web.next(link.link(), Map.of()) : null;
            link = to == null ? null : OnlineLink.of(to);
            if (link == null) throw Told.io("fetch.short");
        }
        return link.site() == Site.DIRECT ? Page.of(OnlineSong.direct(link)) : sources.get(link.site()).open(link);
    }

    /** 取来放进缓存。取过的直接给出。 */
    public void fetch(OnlineSong song, Consumer<Song> then, Consumer<String> failed) {
        drop();
        Fetch f = new Fetch(song);
        now = f;
        run(() -> take(f), got -> {
            if (f.dropped) return;
            now = null;
            then.accept(got);
        }, reason -> {
            if (f.dropped) return;
            now = null;
            failed.accept(reason);
        });
    }

    private Song take(Fetch f) throws IOException, InterruptedException {
        Song had = cache.load(f.song);
        if (had != null) return had;
        OnlineSong song = whole(f.song);
        if (song.bar() != null) throw song.refusal(song.bar());
        Take take;
        try {
            take = song.site() == Site.DIRECT ? new Take(List.of(song.link()), Map.of(), null) : sources.get(song.site()).take(song);
        } catch (Barred e) {
            throw song.refusal(e.bar);
        }
        Path home = cache.home(song);
        Files.createDirectories(home);
        Path part = Files.createTempFile(home, "part", ".tmp");
        boolean kept = false;
        try {
            download(f, take, part);
            String type = check(song, part);
            Song got = cache.keep(song, part, type, take.lyrics(), cover(song));
            kept = true;
            return got;
        } finally {
            Files.deleteIfExists(part);
            if (!kept) OnlineCache.empty(home);
            cache.trim((long)config.onlineCache.get() << 30);
        }
    }

    /** 只要一首歌的封面，不取录音。取过这首就用手上的。要不到时不叫 then。 */
    public void picture(OnlineSong song, Consumer<byte[]> then) {
        if (song.site() == Site.DIRECT) return;
        String key = song.site() + "/" + song.id();
        byte[] had = pictures.get(key);
        if (had != null) {
            then.accept(had);
            return;
        }
        run(() -> {
            Song kept = cache.load(song);
            return kept != null && kept.cover() != null ? Files.readAllBytes(kept.cover()) : cover(whole(song));
        }, got -> {
            if (got == null) return;
            if (pictures.size() >= PICTURES) pictures.remove(pictures.keySet().iterator().next());
            pictures.put(key, got);
            then.accept(got);
        }, reason -> {});
    }

    /** 唱片上只写着歌名和歌手。向平台要一次完整的，才有封面，也知道是不是会员歌。 */
    private OnlineSong whole(OnlineSong song) throws InterruptedException {
        if (song.site() == Site.DIRECT || !song.cover().isEmpty()) return song;
        try {
            List<OnlineSong> found = sources.get(song.site()).open(OnlineLink.song(song.site(), song.id())).songs();
            return found.isEmpty() || !found.getFirst().id().equals(song.id()) ? song : found.getFirst();
        } catch (IOException e) {
            return song;
        }
    }

    private void download(Fetch f, Take take, Path part) throws IOException, InterruptedException {
        IOException last = null;
        for (String at : take.audio()) {
            try {
                web.download(at, take.headers(), part, MOST_AUDIO, (have, total) -> {
                    f.have = have;
                    f.total = total;
                }, () -> f.dropped);
                return;
            } catch (IOException e) {
                last = e;
                if (f.dropped) break;
            }
        }
        throw last == null ? Told.io("fetch.address") : last;
    }

    /** 收到的是不是能放的录音，是不是完整的一首。返回真正的格式。 */
    private static String check(OnlineSong song, Path file) throws IOException {
        byte[] head;
        try (var in = Files.newInputStream(file)) {
            head = in.readNBytes(256);
        }
        String text = new String(head, java.nio.charset.StandardCharsets.ISO_8859_1).stripLeading().toLowerCase(java.util.Locale.ROOT);
        if (text.startsWith("<") || text.startsWith("{") || text.startsWith("#extm3u")) throw Told.io("fetch.kind");
        AudioProbe probe = AudioProbe.read(file);
        if (song.durationMs() > 60_000 && probe.durationMs() < song.durationMs() * 0.7) throw Told.io("fetch.sample", song.title(), song.site().title());
        return probe.type();
    }

    /** 封面取不到不影响听歌。 */
    private byte[] cover(OnlineSong song) throws InterruptedException {
        if (song.cover().isEmpty()) return null;
        try {
            return web.bytes(song.cover(), Map.of(), MOST_COVER);
        } catch (IOException e) {
            return null;
        }
    }

    /** 在后台做完再回到主线程。 */
    public <T> void run(Callable<T> job, Consumer<T> then, Consumer<String> failed) {
        work.execute(() -> {
            try {
                T result = job.call();
                main.execute(() -> then.accept(result));
            } catch (Exception e) {
                String reason = reason(e);
                main.execute(() -> failed.accept(reason));
            }
        });
    }

    private static String reason(Exception e) {
        if (e instanceof java.net.http.HttpTimeoutException) return Told.say("fetch.slow");
        if (e instanceof java.net.ConnectException) return Told.say("fetch.offline");
        return e.getMessage() == null ? Told.say("fetch.failed", e.getClass().getSimpleName()) : e.getMessage();
    }
}
