package dev.skychorus.client.depot;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotEquals;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertThrows;
import static org.junit.Assert.assertTrue;

import com.sun.net.httpserver.HttpServer;
import dev.skychorus.Fixtures;
import dev.skychorus.client.audio.Inbox;
import dev.skychorus.client.config.Config;
import dev.skychorus.client.lyrics.LyricMatch;
import dev.skychorus.client.lyrics.LyricStore;
import dev.skychorus.client.online.OnlineCache;
import dev.skychorus.common.protocol.Courier;
import dev.skychorus.common.protocol.Line;
import dev.skychorus.common.protocol.Payloads;
import dev.skychorus.common.protocol.Transfer;
import dev.skychorus.common.song.Song;
import dev.skychorus.common.station.Part;
import dev.skychorus.common.station.Sheet;
import dev.skychorus.common.station.SongRef;
import java.io.IOException;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.LinkedBlockingQueue;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.TimeUnit;
import java.util.function.Consumer;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;
import org.junit.After;
import org.junit.Before;
import org.junit.Rule;
import org.junit.Test;
import org.junit.rules.TemporaryFolder;

/** 客户端凑歌。服务端用真正的 Courier 应对，只是中间没有网络。 */
public class DepotTest {
    private static final UUID WHO = UUID.randomUUID();
    @Rule public final TemporaryFolder temporary = new TemporaryFolder();
    private final ExecutorService pool = Executors.newCachedThreadPool();
    private final ScheduledExecutorService there = Executors.newSingleThreadScheduledExecutor();
    /** 服务端可以提供的，和它被要过的。 */
    private final Map<String, Path> served = new HashMap<>();
    private final List<String> asked = Collections.synchronizedList(new ArrayList<>());
    private Path game, server;
    private Config config;
    private Inbox inbox;
    private Depot depot;

    @Before
    public void open() {
        game = temporary.getRoot().toPath().resolve("game");
        server = temporary.getRoot().toPath().resolve("server");
        config = new Config(game);
        inbox = new Inbox(game, null);
        depot = new Depot(game, inbox, config, pool);
        join("play.example", "编号一", "", List.of());
    }

    @After
    public void close() {
        depot.leave();
        pool.shutdownNow();
        there.shutdownNow();
    }

    private record Pipe(Consumer<Transfer> end) implements Line {
        @Override public boolean open() { return true; }
        @Override public boolean writable() { return true; }
        @Override public void send(CustomPacketPayload payload) { end.accept((Transfer)payload); }
    }

    private void join(String host, String id, String mirror, List<String> purge) {
        var courier = new Courier(there, (who, hash) -> {
            asked.add(hash);
            return served.get(hash);
        }, 100 << 20, 100 << 20);
        depot.join(host, id, false, mirror, purge, new Pipe(m -> courier.receive(WHO, new Pipe(depot::receive), m)));
    }

    private Part serve(String name, byte[] data) throws IOException {
        Path file = Fixtures.put(server, name, data);
        Part part = Fixtures.part(file);
        served.put(part.hash(), file);
        return part;
    }

    private SongRef song(int seed, String words) throws IOException {
        Part audio = serve("song" + seed + ".wav", Fixtures.wav(20, seed)), lyrics = serve("song" + seed + ".lrc", words.getBytes(java.nio.charset.StandardCharsets.UTF_8));
        return new SongRef(audio.hash(), "操场.wav", "操场", 20_000, audio.size(), "0123abcd", 1, new Sheet(lyrics, Part.NONE, Part.NONE, Part.NONE));
    }

    private Song gather(SongRef song) throws Exception { return depot.gather(song).get(6, TimeUnit.SECONDS); }

    @Test
    public void onlyWhatIsMissingIsFetched() throws Exception {
        SongRef first = song(1, Fixtures.WORDS);
        Song got = gather(first);
        assertEquals("操场", got.stem());
        assertEquals(first.audio(), Fixtures.part(got.audio()));
        assertEquals(Fixtures.WORDS, Files.readString(got.lyrics()));
        assertEquals(2, asked.size());
        asked.clear();
        assertEquals("第二次秒接", got, gather(first));
        assertTrue(asked.isEmpty());

        SongRef next = song(1, "[00:01.00]改过的歌词\n");
        gather(next);
        assertEquals("录音没变，只补歌词", List.of(next.sheet().lyrics().hash()), asked);
        assertNull(depot.progress());
    }

    @Test
    public void serversDoNotShareACache() throws Exception {
        SongRef song = song(1, Fixtures.WORDS);
        Path one = gather(song).audio();
        asked.clear();
        join("other.example", "编号一", "", List.of());
        assertNotEquals("别的地址自称同一个编号也分开放", one, gather(song).audio());
        assertEquals(2, asked.size());
        join("play.example", "编号一", "", List.of(song.hash()));
        for (int i = 0; i < 100 && Files.exists(one); i++) Thread.sleep(20);
        assertFalse("上次不在时下架的，进服后清掉", Files.exists(one));
        assertEquals("别的服务器的不动", 3, Files.walk(game.resolve("skychorus/client/cache/servers")).filter(Files::isRegularFile).count());
    }

    @Test
    public void damagedCacheIsFetchedAgain() throws Exception {
        SongRef song = song(1, Fixtures.WORDS);
        Path audio = gather(song).audio();
        Files.write(audio, new byte[] {1, 2, 3});
        asked.clear();
        assertEquals(song.audio(), Fixtures.part(gather(song).audio()));
        assertEquals(List.of(song.hash()), asked);
    }

    @Test
    public void myOwnCopyIsUsedWhateverItIsCalled() throws Exception {
        SongRef song = song(1, Fixtures.WORDS);
        Path mine = Fixtures.put(inbox.home(), "我起的名字.wav", Fixtures.wav(20, 1));
        Fixtures.put(inbox.home(), "我起的名字.lrc", "[00:01.00]我自己的歌词\n");
        Fixtures.put(inbox.home(), "一样大.wav", Fixtures.wav(20, 9));
        Song got = gather(song);
        assertEquals(mine, got.audio());
        assertEquals("大家看到的是同一份歌词", Fixtures.WORDS, Files.readString(got.lyrics()));
        assertEquals(List.of(song.sheet().lyrics().hash()), asked);
        var bare = new SongRef(song.hash(), "操场.wav", "操场", 20_000, song.size(), "", 0, Sheet.NONE);
        assertTrue("广播没有带歌词时，用自己的", Files.readString(gather(bare).lyrics()).contains("我自己的歌词"));
    }

    @Test
    public void missingWordsDoNotStopTheMusic() throws Exception {
        SongRef song = song(1, Fixtures.WORDS);
        served.remove(song.sheet().lyrics().hash());
        assertNull(gather(song).lyrics());
        SongRef gone = song(2, Fixtures.WORDS);
        served.remove(gone.hash());
        assertThrows("录音取不到才算失败", ExecutionException.class, () -> gather(gone));
    }

    @Test
    public void onlyOfferedFilesLeaveThisComputer() throws Exception {
        Path mine = Fixtures.put(inbox.home(), "我的.wav", Fixtures.wav(5, 5)), other = Fixtures.put(inbox.home(), "没投的.wav", Fixtures.wav(5, 6));
        List<Transfer> out = Collections.synchronizedList(new ArrayList<>());
        depot.join("a", "b", false, "", List.of(), new Pipe(out::add));
        int ticket = depot.offer(Parcel.of(inbox.find("我的"), new LyricStore(game), depot.shared(), new OnlineCache(game)), false);
        depot.receipt(new Payloads.Upload(ticket, "00000001", false));
        depot.receive(new Transfer.Fetch(1, Fixtures.part(other).hash(), 0));
        depot.receive(new Transfer.Fetch(2, Fixtures.part(mine).hash(), 0));
        for (int i = 0; i < 100 && out.size() < 3; i++) Thread.sleep(20);
        assertTrue(out.contains(new Transfer.Stop(1, true)));
        assertTrue(out.stream().anyMatch(m -> m instanceof Transfer.Chunk c && c.id() == 2));
        assertTrue(out.stream().noneMatch(m -> m instanceof Transfer.Chunk c && c.id() == 1));
    }

    /** 用真正的收发线程核对文件授权，按请求编号等待响应，避免依赖线程调度。 */
    private final LinkedBlockingQueue<Transfer> replies = new LinkedBlockingQueue<>();

    private Parcel submission() throws Exception {
        Fixtures.put(inbox.home(), "投稿.wav", Fixtures.wav(1, 9));
        Fixtures.put(inbox.home(), "投稿.lrc", Fixtures.WORDS);
        depot.join("a", "b", false, "", List.of(), new Pipe(replies::add));
        return Parcel.of(inbox.find("投稿"), new LyricStore(game), depot.shared(), new OnlineCache(game));
    }

    private void allowed(int id, Part part, boolean expected) throws Exception {
        depot.receive(new Transfer.Fetch(id, part.hash(), 0));
        Transfer message;
        do {
            message = replies.poll(3, TimeUnit.SECONDS);
            assertTrue("没有收到请求 " + id + " 的应答", message != null);
        } while (message.id() != id);
        if (expected) {
            assertTrue(message instanceof Transfer.Chunk);
            depot.receive(new Transfer.Ack(id, part.size()));
        } else assertEquals(new Transfer.Stop(id, true), message);
    }

    @Test
    public void wordsOnlyNeverOffersTheRecording() throws Exception {
        Parcel parcel = submission();
        int ticket = depot.offer(parcel, true);
        allowed(1, parcel.song().sheet().lyrics(), false);
        // 服务端即使回了整首受理，也不能放宽用户选择的范围。
        depot.receipt(new Payloads.Upload(ticket, "00000001", false));
        allowed(2, parcel.song().audio(), false);
        allowed(3, parcel.song().sheet().lyrics(), true);
        depot.receipt(new Payloads.Upload(ticket, "", true));
        depot.receipt(new Payloads.Upload(ticket, "00000001", false));
        allowed(4, parcel.song().sheet().lyrics(), false);
    }

    @Test
    public void duplicateRecordingAndWithdrawalNarrowTheGrant() throws Exception {
        Parcel parcel = submission();
        int ticket = depot.offer(parcel, false);
        depot.receipt(new Payloads.Upload(ticket, "00000002", true));
        allowed(1, parcel.song().audio(), false);
        allowed(2, parcel.song().sheet().lyrics(), true);
        depot.withdraw("00000002");
        allowed(3, parcel.song().sheet().lyrics(), false);
    }

    @Test
    public void rejectionAndReconnectInvalidateOldWork() throws Exception {
        Parcel parcel = submission();
        var connected = depot.connection();
        int ticket = depot.offer(parcel, false);
        depot.receipt(new Payloads.Upload(ticket, "", true));
        depot.receipt(new Payloads.Upload(ticket, "00000003", false));
        allowed(1, parcel.song().audio(), false);
        int next = depot.offer(parcel, false);
        assertTrue(connected.getAsBoolean());
        depot.join("a", "b", false, "", List.of(), new Pipe(replies::add));
        assertFalse(connected.getAsBoolean());
        depot.receipt(new Payloads.Upload(next, "00000004", false));
        allowed(2, parcel.song().audio(), false);
        var rejoined = depot.connection();
        depot.leave();
        assertFalse(rejoined.getAsBoolean());
    }

    @Test
    public void finishingOneSubmissionKeepsTheOther() throws Exception {
        Parcel parcel = submission();
        int first = depot.offer(parcel, false), second = depot.offer(parcel, true);
        depot.receipt(new Payloads.Upload(first, "00000005", false));
        depot.receipt(new Payloads.Upload(second, "00000006", true));
        depot.finish(first);
        allowed(1, parcel.song().audio(), false);
        allowed(2, parcel.song().sheet().lyrics(), true);
        depot.finish(second);
        allowed(3, parcel.song().sheet().lyrics(), false);
    }

    @Test
    public void aMirrorIsCheckedLikeEverythingElse() throws Exception {
        SongRef good = song(1, Fixtures.WORDS), wrong = song(2, Fixtures.WORDS), away = song(3, Fixtures.WORDS);
        var web = HttpServer.create(new InetSocketAddress(InetAddress.getLoopbackAddress(), 0), 0);
        List<String> paths = Collections.synchronizedList(new ArrayList<>());
        web.createContext("/", x -> {
            String path = x.getRequestURI().getPath();
            paths.add(path);
            byte[] body = path.contains(away.hash()) ? new byte[0] : Files.readAllBytes(served.get(good.hash()));
            if (path.contains(away.hash())) x.getResponseHeaders().add("Location", "http://127.0.0.1/别处");
            x.sendResponseHeaders(path.contains(away.hash()) ? 302 : 200, body.length == 0 ? -1 : body.length);
            if (body.length > 0) x.getResponseBody().write(body);
            x.close();
        });
        web.start();
        try {
            String base = "http://127.0.0.1:" + web.getAddress().getPort() + "/songs/";
            join("192.168.1.5", "内网服", base, List.of());
            assertEquals(good.audio(), Fixtures.part(gather(good).audio()));
            assertEquals(List.of("/songs/" + good.audio().file()), paths);
            assertFalse("录音没有占用游戏连接", asked.contains(good.hash()));

            assertEquals("网站给错了内容，改由服务器发", wrong.audio(), Fixtures.part(gather(wrong).audio()));
            assertEquals("不跟着跳转", away.audio(), Fixtures.part(gather(away).audio()));
            assertTrue(asked.containsAll(List.of(wrong.hash(), away.hash())));
            assertTrue(paths.toString(), paths.stream().allMatch(p -> p.startsWith("/songs/")));
            paths.clear();

            join("8.8.8.8", "公网服", base, List.of());
            gather(good);
            assertTrue("公网服务器不能指向玩家的内网", paths.isEmpty());
            join("192.168.1.5", "另一个", base, List.of());
            config.mirror.set(false);
            gather(good);
            assertTrue("玩家关掉就不去", paths.isEmpty());
        } finally {
            web.stop(0);
        }
    }

    @Test
    public void aParcelCarriesTheWordsIHear() throws Exception {
        Path audio = Fixtures.put(inbox.home(), "操场.wav", Fixtures.wav(5, 1));
        Fixtures.put(inbox.home(), "操场.zh.lrc", "[00:01.00]translation\n");
        Path local = Fixtures.put(inbox.home(), "操场.lrc", Fixtures.WORDS);
        var store = new LyricStore(game);
        Parcel p = Parcel.of(inbox.find("操场"), store, depot.shared(), new OnlineCache(game));
        assertTrue(p.song().sane());
        assertEquals(5_000, p.song().durationMs());
        assertEquals(Fixtures.part(local), p.song().sheet().lyrics());
        assertEquals(3, p.files().size());

        var found = new LyricMatch("LRCLIB", 1, "操场", "谁", "", 5, false, false, "[00:01.00]网上找来、我确认过的\n");
        store.save(Fixtures.part(audio).hash(), new LyricStore.Saved(found, true));
        p = Parcel.of(inbox.find("操场"), store, depot.shared(), new OnlineCache(game));
        assertEquals(found.text(), Files.readString(p.files().get(p.song().sheet().lyrics().hash())));
        assertFalse("译文是配原来那份的", p.song().sheet().translation().present());
        assertEquals("自己的收件箱里没有多出文件", 3, inbox.files().size());
    }
}
