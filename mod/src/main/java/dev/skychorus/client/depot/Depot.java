package dev.skychorus.client.depot;

import dev.skychorus.SkyChorus;
import dev.skychorus.client.audio.Inbox;
import dev.skychorus.client.config.Config;
import dev.skychorus.common.Told;
import dev.skychorus.common.protocol.Courier;
import dev.skychorus.common.protocol.Fetcher;
import dev.skychorus.common.protocol.Line;
import dev.skychorus.common.protocol.Payloads;
import dev.skychorus.common.protocol.Transfer;
import dev.skychorus.common.song.Sha256;
import dev.skychorus.common.song.Song;
import dev.skychorus.common.station.Part;
import dev.skychorus.common.station.SongRef;
import dev.skychorus.server.library.LibraryServer;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.attribute.FileTime;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CompletionException;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.Executor;
import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.TimeUnit;
import java.util.function.BooleanSupplier;
import java.util.stream.Stream;

/**
 * 把广播里的一首歌凑齐。依次看同一台电脑上的曲库、本服的缓存、自己的收件箱、服主另设的网址，最后才向服务器要。
 * 不管从哪里来，摘要对得上才用。缓存放在 skychorus/client/cache 下，每个服务器一格，自己收件箱里的原件从不改动。
 */
public final class Depot {
    /** 投稿时每秒最多发多少字节，不抢游戏的带宽。 */
    private static final double UPLOAD = 2 << 20;
    private static final UUID SERVER = new UUID(0, 0);

    /** 正在接收的一首歌。 */
    public record Progress(String title, long have, long total) {
        public float part() { return total == 0 ? 0 : Math.clamp((float)have / total, 0, 1); }
    }

    /** 一次凑歌。换台或离开时作废。 */
    private static final class Gathering {
        final String title;
        /** 要从远处取的几份各有多大、收到多少。 */
        final Map<Part, Long> have = new ConcurrentHashMap<>();
        final List<CompletableFuture<Path>> remote = new ArrayList<>();
        volatile boolean dropped;

        Gathering(String title) { this.title = title; }

        synchronized void drop() {
            dropped = true;
            remote.forEach(f -> f.cancel(false));
        }

        synchronized CompletableFuture<Path> add(CompletableFuture<Path> next) {
            remote.add(next);
            if (dropped) next.cancel(false);
            return next;
        }
    }

    /** 和这个服务器之间的一切。 */
    private record Session(Path home, Fetcher fetcher, Line line, Mirror mirror, boolean local) {}

    private final Path root;
    private final Inbox inbox;
    private final Config config;
    private final Executor pool;
    private final ScheduledExecutorService worker = Executors.newSingleThreadScheduledExecutor(Thread.ofPlatform().name("SkyChorus transfer").daemon().factory());
    /** 每次确认只对应一份稿子。受理前不放行，切服后同名服务器也不能沿用旧授权。 */
    private final Map<Integer, Offer> offers = new HashMap<>();
    private int lastTicket;
    private record Offer(String submission, String audio, Map<String, Path> files) {}
    private final Courier courier = new Courier(worker, (who, hash) -> offered(hash), UPLOAD, UPLOAD);
    /** 收件箱里的文件算过的摘要，名字、大小和修改时间都没变就不再算。 */
    private final Map<String, String> known = new ConcurrentHashMap<>();
    private volatile Session session;
    private volatile Gathering current;

    public Depot(Path gameDirectory, Inbox inbox, Config config, Executor pool) {
        root = gameDirectory.resolve("skychorus").resolve("client").resolve("cache");
        this.inbox = inbox;
        this.config = config;
        this.pool = pool;
    }

    /** 联网找到的歌词要分享时写在这里。 */
    public Path shared() { return root.resolve("shared"); }

    // ---- 进出服务器

    /**
     * @param host   连的是哪台机器，不含端口。和服务器自报的编号一起决定用哪一格缓存
     * @param local  集成服务端就在同一个程序里，直接用它的文件
     * @param mirror 服主另外放歌的网址，没有时为空
     */
    public void join(String host, String server, boolean local, String mirror, List<String> purge, Line line) {
        leave();
        Path home = root.resolve("servers").resolve(Sha256.of((host + "\n" + server).getBytes(java.nio.charset.StandardCharsets.UTF_8)).substring(0, 16));
        session = new Session(home, new Fetcher(worker, line), line, mirror.isEmpty() || local ? null : new Mirror(mirror, host), local);
        purge(purge);
        pool.execute(this::trim);
    }

    public synchronized void leave() {
        Session s = session;
        session = null;
        offers.clear();
        courier.leave(SERVER);
        drop();
        if (s != null) s.fetcher.close();
    }

    /** 收到服务器的一条传输消息，在网络线程上调用。 */
    public void receive(Transfer message) {
        Session s = session;
        if (s == null) return;
        boolean asked = message instanceof Transfer.Fetch || message instanceof Transfer.Ack || message instanceof Transfer.Stop stop && !stop.refused();
        if (asked) courier.receive(SERVER, s.line, message);
        else s.fetcher.receive(message);
    }

    /** 下架了。只清这个服务器的缓存，收件箱里的原件不动。 */
    public void purge(List<String> hashes) {
        Session s = session;
        if (s == null || hashes.isEmpty()) return;
        List<String> gone = hashes.stream().filter(Sha256::valid).toList();
        pool.execute(() -> {
            for (Path file : files(s.home)) {
                String name = file.getFileName().toString();
                if (name.length() > 64 && gone.contains(name.substring(0, 64))) delete(file);
            }
        });
    }

    /** 在主线程发起耗时操作时留一份连接凭据。即使重新进入同一服务器也算新连接。 */
    public BooleanSupplier connection() {
        Session start = session;
        return () -> start != null && start == session && start.line.open();
    }

    /** 只登记玩家确认的文件。录音摘要用来匹配曲库，投歌词时不登记本地录音路径。 */
    public synchronized int offer(Parcel parcel, boolean wordsOnly) {
        if (session == null) throw new IllegalStateException(Told.say("depot.none"));
        Map<String, Path> files = new HashMap<>();
        String audio = parcel.song().hash();
        for (Part part : parcel.song().parts()) {
            if (wordsOnly && part.hash().equals(audio)) continue;
            files.put(part.hash(), parcel.files().get(part.hash()));
        }
        int ticket = ++lastTicket;
        offers.put(ticket, new Offer("", audio, Map.copyOf(files)));
        // 对端没有正常结束上传时也不长期保留文件授权。
        worker.schedule(() -> finish(ticket), 15, TimeUnit.MINUTES);
        return ticket;
    }

    /** 回执只能缩小确认过的范围。旧回执和重复受理都不能重新打开授权。 */
    public synchronized void receipt(Payloads.Upload receipt) {
        int ticket = receipt.ticket();
        Offer offer = offers.get(ticket);
        if (offer == null) return;
        if (receipt.submission().isEmpty()) {
            finish(ticket);
        } else if (offer.submission.isEmpty()) {
            Map<String, Path> files = new HashMap<>(offer.files);
            if (receipt.wordsOnly()) files.remove(offer.audio);
            offers.put(ticket, new Offer(receipt.submission(), offer.audio, Map.copyOf(files)));
        }
    }

    private synchronized Path offered(String hash) {
        for (Offer offer : offers.values()) {
            if (!offer.submission.isEmpty() && offer.files.containsKey(hash)) return offer.files.get(hash);
        }
        return null;
    }

    /** 撤回时先停本机传输，不等服务器回信。 */
    public synchronized void withdraw(String submission) {
        if (submission.isEmpty()) return;
        for (int ticket : List.copyOf(offers.keySet())) {
            if (offers.get(ticket).submission.equals(submission)) finish(ticket);
        }
    }

    public synchronized void finish(int ticket) {
        Offer old = offers.remove(ticket);
        if (old == null || old.submission.isEmpty()) return;
        // 两份仍在传的稿子可能共用同一个封面。
        courier.revoke(old.files.keySet().stream().filter(hash -> offered(hash) == null).toList());
    }

    // ---- 凑歌

    /** 正在从远处取的那一首。没有时为 null。 */
    public Progress progress() {
        Gathering g = current;
        if (g == null || g.dropped || g.have.isEmpty()) return null;
        long total = g.have.keySet().stream().mapToLong(Part::size).sum(), have = g.have.values().stream().mapToLong(Long::longValue).sum();
        return have >= total ? null : new Progress(g.title, have, total);
    }

    /** 不要手上这一首了。已经收到的部分留着，下次接着收。 */
    public void drop() {
        Gathering g = current;
        current = null;
        if (g != null) g.drop();
    }

    /** 凑齐一首歌的全部文件。歌词或封面取不到时照样能听，录音取不到才算失败。 */
    public CompletableFuture<Song> gather(SongRef song) {
        drop();
        Session source = session;
        if (source == null) return CompletableFuture.failedFuture(Told.io("depot.waiting"));
        var g = new Gathering(song.title());
        current = g;
        return CompletableFuture.supplyAsync(() -> {
            try {
                // 小的先要，歌词不用等录音传完。
                Map<String, CompletableFuture<Path>> words = new HashMap<>();
                for (Part p : song.sheet().parts()) {
                    words.computeIfAbsent(p.hash(), hash -> obtain(p, song, g, source));
                }
                Path audio = obtain(song.audio(), song, g, source).join();
                Song own = song.sheet().lyrics().present() ? null : inbox.owner(audio);
                Map<String, Path> got = new HashMap<>();
                words.forEach((hash, file) -> {
                    try {
                        got.put(hash, file.join());
                    } catch (RuntimeException e) {
                        SkyChorus.LOG.warn("[SkyChorus] {} 的歌词或封面没有取到，{}", song.title(), reason(e));
                    }
                });
                if (g.dropped) throw Told.io("depot.switched");
                return new Song(song.title(), audio, own == null ? got.get(song.sheet().lyrics().hash()) : own.lyrics(),
                        own == null ? got.get(song.sheet().translation().hash()) : own.translation(),
                        got.get(song.sheet().show().hash()), got.get(song.sheet().cover().hash()));
            } catch (IOException e) {
                throw new CompletionException(e);
            } finally {
                if (current == g) current = null;
                trim();
            }
        }, pool);
    }

    private CompletableFuture<Path> obtain(Part part, SongRef song, Gathering g, Session s) {
        return CompletableFuture.supplyAsync(() -> {
            try {
                if (g.dropped || session != s) throw Told.io("depot.switched");
                Path here = nearby(part, song, s);
                if (here != null) return here;
                if (g.dropped) throw Told.io("depot.switched");
                g.have.put(part, 0L);
                Path file = null;
                if (s.mirror != null && config.mirror.get() && Part.AUDIO.contains(part.type())) {
                    try {
                        file = s.mirror.fetch(part, s.home, have -> g.have.put(part, have), () -> g.dropped);
                    } catch (IOException e) {
                        SkyChorus.LOG.warn("[SkyChorus] 服主另设的网址没有取到，改由服务器直接发，{}", e.getMessage());
                    }
                }
                if (file == null) file = g.add(s.fetcher.fetch(part, s.home, have -> g.have.put(part, have))).get();
                g.have.put(part, part.size());
                return file;
            } catch (IOException e) {
                throw new CompletionException(e);
            } catch (ExecutionException e) {
                throw new CompletionException(e.getCause());
            } catch (InterruptedException e) {
                throw new CompletionException(Told.io("depot.interrupted"));
            }
        }, pool);
    }

    /** 不用联网就拿得到的。没有时为 null。 */
    private Path nearby(Part part, SongRef song, Session s) throws IOException {
        if (s.local) {
            Path file = LibraryServer.local(part.hash());
            if (file != null && Files.exists(file)) return file;
        }
        for (Path file : List.of(s.home.resolve(part.file()), shared().resolve(part.file()))) {
            if (!Files.exists(file)) continue;
            if (Sha256.of(file).equals(part.hash())) {
                Files.setLastModifiedTime(file, FileTime.fromMillis(System.currentTimeMillis()));
                return file;
            }
            // 磁盘上坏了的一份，重新取。
            delete(file);
        }
        Path own = own(part);
        // 从存档恢复的广播没有登记过文件。房主自己找到以后补上，别人才取得到。
        if (own != null && s.local && session == s && song.track().isEmpty()) LibraryServer.lend(Map.of(part.hash(), own));
        return own;
    }

    /** 自己收件箱里内容完全一样的文件，叫什么名字都行。 */
    private Path own(Part part) throws IOException {
        for (Path file : inbox.files()) {
            if (!Part.type(file.getFileName().toString()).equals(part.type())) continue;
            long size = Files.size(file);
            if (part.size() > 0 && size != part.size()) continue;
            String key = file + "|" + size + "|" + Files.getLastModifiedTime(file).toMillis(), hash = known.get(key);
            if (hash == null) known.put(key, hash = Sha256.of(file));
            if (hash.equals(part.hash())) return file;
        }
        return null;
    }

    // ---- 整理

    private static List<Path> files(Path folder) {
        if (!Files.isDirectory(folder)) return List.of();
        try (Stream<Path> all = Files.walk(folder, 2)) {
            return all.filter(Files::isRegularFile).toList();
        } catch (IOException e) {
            return List.of();
        }
    }

    /** 超过上限时，先删最久没听的。 */
    private synchronized void trim() {
        record Kept(Path file, long size, long used) {}
        List<Kept> all = new ArrayList<>();
        for (Path file : files(root.resolve("servers"))) {
            try {
                all.add(new Kept(file, Files.size(file), Files.getLastModifiedTime(file).toMillis()));
            } catch (IOException ignored) {
                // 刚好被删掉的，不用算。
            }
        }
        long left = all.stream().mapToLong(Kept::size).sum(), most = (long)config.cache.get() << 30;
        all.sort(Comparator.comparingLong(Kept::used));
        for (Kept k : all) {
            // 刚用过的多半正在读，超一点也先留着。
            if (left <= most || System.currentTimeMillis() - k.used < 600_000) break;
            if (delete(k.file)) left -= k.size;
        }
    }

    private static boolean delete(Path file) {
        try {
            return Files.deleteIfExists(file);
        } catch (IOException e) {
            SkyChorus.LOG.warn("[SkyChorus] 缓存 {} 删不掉，{}", file.getFileName(), e.getMessage());
            return false;
        }
    }

    private static String reason(Throwable error) {
        Throwable cause = error instanceof CompletionException && error.getCause() != null ? error.getCause() : error;
        return cause.getMessage() == null ? cause.toString() : cause.getMessage();
    }
}
