package dev.skychorus.common.protocol;

import dev.skychorus.SkyChorus;
import dev.skychorus.common.Told;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.TimeUnit;

/**
 * 应对面的要求把内容发出去。每条连接和全部连接各有限速，还看窗口和发送缓冲，区块同步永远优先。
 * 全部状态只在 worker 这一条线程上读写，与游戏的刻无关。
 */
public final class Courier {
    /** 这个人能不能拿到这份内容。能时给出文件，不能时为 null。在 worker 线程上调用。 */
    public interface Shelf { Path find(UUID who, String hash); }

    private static final int PERIOD_MS = 5, MOST = 8;
    /** 对面这么久没有动静就放弃。 */
    private static final long PATIENCE = TimeUnit.SECONDS.toNanos(60);

    private static final class Job {
        final String hash;
        final ChunkSender sender;
        long touched = System.nanoTime();

        Job(String hash, ChunkSender sender) {
            this.hash = hash;
            this.sender = sender;
        }
    }

    private static final class Peer {
        final Line line;
        final RateLimit limit;
        final Map<Integer, Job> jobs = new LinkedHashMap<>();

        Peer(Line line, RateLimit limit) {
            this.line = line;
            this.limit = limit;
        }
    }

    private final ScheduledExecutorService worker;
    private final Shelf shelf;
    private final double each;
    private final RateLimit total;
    private final Map<UUID, Peer> peers = new LinkedHashMap<>();
    private boolean pumping;

    /** @param totalBytes 每秒一共最多发多少，each 是给一个人的上限 */
    public Courier(ScheduledExecutorService worker, Shelf shelf, double totalBytes, double each) {
        this.worker = worker;
        this.shelf = shelf;
        this.each = each;
        total = new RateLimit(totalBytes);
    }

    /** 收到对面的一条消息。 */
    public void receive(UUID who, Line line, Transfer message) {
        worker.execute(() -> {
            switch (message) {
                case Transfer.Fetch f -> begin(who, line, f);
                case Transfer.Ack a -> {
                    Job job = job(who, a.id());
                    if (job == null) return;
                    job.sender.confirm(a.upTo());
                    job.touched = System.nanoTime();
                    if (job.sender.done()) end(peers.get(who), a.id());
                    pump();
                }
                case Transfer.Stop s -> { if (job(who, s.id()) != null) end(peers.get(who), s.id()); }
                case Transfer.Chunk c -> { }
            }
        });
    }

    private Job job(UUID who, int id) {
        Peer peer = peers.get(who);
        return peer == null ? null : peer.jobs.get(id);
    }

    private void begin(UUID who, Line line, Transfer.Fetch f) {
        Peer peer = peers.computeIfAbsent(who, k -> new Peer(line, new RateLimit(each)));
        end(peer, f.id());
        Path file = peer.jobs.size() >= MOST ? null : shelf.find(who, f.hash());
        try {
            if (file == null) throw Told.io("send.none");
            peer.jobs.put(f.id(), new Job(f.hash(), new ChunkSender(Files.newByteChannel(file), f.from())));
            pump();
        } catch (IOException e) {
            line.send(new Transfer.Stop(f.id(), true));
        }
    }

    private static void end(Peer peer, int id) {
        Job job = peer.jobs.remove(id);
        try {
            if (job != null) job.sender.close();
        } catch (IOException ignored) {
            // 只读打开的文件，关不上也没有内容会丢。
        }
    }

    /** 断开连接时调用。 */
    public void leave(UUID who) {
        worker.execute(() -> {
            Peer peer = peers.remove(who);
            if (peer != null) List.copyOf(peer.jobs.keySet()).forEach(id -> end(peer, id));
        });
    }

    /** 下架后立刻停止这些内容的发送。 */
    public void revoke(List<String> hashes) {
        worker.execute(() -> peers.values().forEach(peer -> {
            List<Integer> gone = new ArrayList<>();
            peer.jobs.forEach((id, job) -> { if (hashes.contains(job.hash)) gone.add(id); });
            gone.forEach(id -> {
                end(peer, id);
                peer.line.send(new Transfer.Stop(id, true));
            });
        }));
    }

    private void pump() {
        if (pumping) return;
        pumping = true;
        worker.execute(this::turn);
    }

    /** 轮流给每个人发一块，直到谁都不能再发。 */
    private void turn() {
        boolean any = false, waiting = false;
        long now = System.nanoTime();
        peers.values().removeIf(peer -> {
            if (peer.line.open()) return false;
            List.copyOf(peer.jobs.keySet()).forEach(id -> end(peer, id));
            return true;
        });
        for (Peer peer : peers.values()) {
            for (int id : List.copyOf(peer.jobs.keySet())) {
                Job job = peer.jobs.get(id);
                if (now - job.touched > PATIENCE) {
                    end(peer, id);
                    continue;
                }
                waiting = true;
                if (!total.ready(now) || !peer.limit.ready(now) || !peer.line.writable()) continue;
                try {
                    ChunkSender.Chunk chunk = job.sender.next();
                    if (chunk == null) continue;
                    peer.line.send(new Transfer.Chunk(id, chunk.offset(), chunk.data()));
                    total.spend(chunk.data().length);
                    peer.limit.spend(chunk.data().length);
                    any = true;
                } catch (IOException e) {
                    SkyChorus.LOG.warn("[SkyChorus] 发送中断，{}", e.getMessage());
                    end(peer, id);
                    peer.line.send(new Transfer.Stop(id, true));
                }
            }
        }
        pumping = waiting;
        if (any) worker.execute(this::turn);
        else if (waiting) worker.schedule(this::turn, PERIOD_MS, TimeUnit.MILLISECONDS);
    }
}
