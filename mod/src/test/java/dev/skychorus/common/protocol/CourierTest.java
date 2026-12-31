package dev.skychorus.common.protocol;

import static org.junit.Assert.assertArrayEquals;
import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertThrows;
import static org.junit.Assert.assertTrue;

import dev.skychorus.Fixtures;
import dev.skychorus.common.station.Part;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicLong;
import java.util.function.Consumer;
import java.util.function.Predicate;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;
import org.junit.After;
import org.junit.Before;
import org.junit.Rule;
import org.junit.Test;
import org.junit.rules.TemporaryFolder;

/** 发送和接收两端接在一起，中间是一条会延迟、会堵、会断的线。 */
public class CourierTest {
    static { Fixtures.speak("zh_cn"); }

    private static final UUID WHO = UUID.randomUUID();
    @Rule public final TemporaryFolder folder = new TemporaryFolder();
    private final ScheduledExecutorService here = Executors.newSingleThreadScheduledExecutor(), there = Executors.newSingleThreadScheduledExecutor(), wire = Executors.newSingleThreadScheduledExecutor();
    private final AtomicInteger chunks = new AtomicInteger();
    private final AtomicLong flying = new AtomicLong(), most = new AtomicLong();
    private volatile boolean clogged, open = true;
    private volatile Predicate<Transfer> lost = m -> false;
    private volatile Predicate<String> allowed = h -> true;
    private final byte[] data = Fixtures.wav(120, 1);
    private Path source, cache;
    private Part part;
    private Courier courier;
    private Fetcher fetcher;

    private final class Wire implements Line {
        private final Consumer<Transfer> end;
        Wire(Consumer<Transfer> end) { this.end = end; }
        @Override public boolean open() { return open; }
        @Override public boolean writable() { return !clogged; }

        @Override
        public void send(CustomPacketPayload payload) {
            Transfer m = (Transfer)payload;
            if (m instanceof Transfer.Chunk c) {
                chunks.incrementAndGet();
                most.accumulateAndGet(flying.addAndGet(c.data().length), Math::max);
            }
            wire.schedule(() -> {
                if (m instanceof Transfer.Chunk c) flying.addAndGet(-c.data().length);
                if (open && !lost.test(m)) end.accept(m);
            }, 2, TimeUnit.MILLISECONDS);
        }
    }

    @Before
    public void connect() throws IOException {
        source = Fixtures.put(folder.getRoot().toPath(), "a.wav", data);
        part = Fixtures.part(source);
        cache = folder.getRoot().toPath().resolve("cache");
        speed(100 << 20);
    }

    private void speed(double bytes) {
        courier = new Courier(there, (who, hash) -> allowed.test(hash) && hash.equals(part.hash()) ? source : null, bytes, bytes);
        var back = new Wire(m -> fetcher.receive(m));
        fetcher = new Fetcher(here, new Wire(m -> courier.receive(WHO, back, m)));
    }

    @After
    public void disconnect() {
        for (var e : List.of(here, there, wire)) e.shutdownNow();
    }

    private Path get(CompletableFuture<Path> f) throws Exception { return f.get(6, TimeUnit.SECONDS); }

    @Test
    public void aWholeSongArrives() throws Exception {
        var seen = new AtomicLong();
        Path got = get(fetcher.fetch(part, cache, seen::set));
        assertArrayEquals(data, Files.readAllBytes(got));
        assertEquals("按摘要命名", part.file(), got.getFileName().toString());
        assertEquals(data.length, seen.get());
        assertEquals("一块也没有多发", (data.length + ChunkSender.CHUNK - 1) / ChunkSender.CHUNK, chunks.get());
        assertTrue("路上最多一个窗口", most.get() <= ChunkSender.WINDOW);
    }

    @Test
    public void chunksGiveWayToTheGame() throws Exception {
        clogged = true;
        var f = fetcher.fetch(part, cache, n -> {});
        Thread.sleep(150);
        assertEquals("区块还在同步，歌先等着", 0, chunks.get());
        clogged = false;
        get(f);
    }

    @Test
    public void theSpeedLimitHolds() throws Exception {
        speed(1 << 20);
        long start = System.nanoTime();
        get(fetcher.fetch(part, cache, n -> {}));
        double seconds = (System.nanoTime() - start) / 1e9, expected = (data.length - (1 << 18)) / (double)(1 << 20);
        assertTrue("用了 " + seconds + " 秒", seconds > expected * 0.9);
        assertTrue("用了 " + seconds + " 秒", seconds < expected + 1);
    }

    @Test
    public void refusedCancelledAndRevoked() throws Exception {
        allowed = h -> false;
        var e = assertThrows(ExecutionException.class, () -> get(fetcher.fetch(part, cache, n -> {})));
        assertTrue(e.getCause().getMessage(), e.getCause().getMessage().contains("没有提供"));

        allowed = h -> true;
        speed(1 << 20);
        var cancelled = new CompletableFuture<Void>();
        var f = fetcher.fetch(part, cache, n -> { if (n > 200_000) cancelled.complete(null); });
        cancelled.get(6, TimeUnit.SECONDS);
        f.cancel(false);
        Thread.sleep(150);
        int count = chunks.get();
        Thread.sleep(150);
        assertEquals("换台以后立刻停发", count, chunks.get());
        assertTrue("收到的部分留着", Files.size(cache.resolve(part.file() + ".part")) > 200_000);

        var again = fetcher.fetch(part, cache, n -> {});
        Thread.sleep(100);
        courier.revoke(List.of(part.hash()));
        assertThrows("下架时正在传的也停", ExecutionException.class, () -> get(again));
        assertFalse(Files.exists(cache.resolve(part.file())));
    }

    @Test
    public void aDroppedConnectionResumesWhereItStopped() throws Exception {
        var half = new CompletableFuture<Void>();
        var f = fetcher.fetch(part, cache, n -> { if (n > data.length / 2) half.complete(null); });
        half.get(6, TimeUnit.SECONDS);
        open = false;
        fetcher.close();
        assertThrows(ExecutionException.class, () -> get(f));
        Thread.sleep(60);
        open = true;
        chunks.set(0);
        speed(100 << 20);
        assertArrayEquals(data, Files.readAllBytes(get(fetcher.fetch(part, cache, n -> {}))));
        assertTrue("重连后只补剩下的，又发了 " + chunks.get() + " 块", chunks.get() <= data.length / 2 / ChunkSender.CHUNK + 2);
    }
}
