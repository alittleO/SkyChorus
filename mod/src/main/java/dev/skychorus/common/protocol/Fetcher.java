package dev.skychorus.common.protocol;

import dev.skychorus.common.Told;
import dev.skychorus.common.station.Part;
import java.io.IOException;
import java.nio.file.Path;
import java.util.ArrayDeque;
import java.util.Deque;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.TimeUnit;
import java.util.function.LongConsumer;

/** 向对面要内容并收下来。同时最多两份，其余排队。状态只在 worker 线程上读写。 */
public final class Fetcher {
    private static final int TOGETHER = 2, TRIES = 3;
    private static final long PATIENCE_MS = 15_000;

    private static final class Job {
        final Part part;
        final Path folder;
        final LongConsumer progress;
        final CompletableFuture<Path> done = new CompletableFuture<>();
        ChunkReceiver receiver;
        int id, tries;
        long touched;

        Job(Part part, Path folder, LongConsumer progress) {
            this.part = part;
            this.folder = folder;
            this.progress = progress;
        }
    }

    private final ScheduledExecutorService worker;
    private final Line line;
    private final Deque<Job> queue = new ArrayDeque<>();
    private final Map<Integer, Job> active = new HashMap<>();
    private int last;
    private boolean watching, closed;

    public Fetcher(ScheduledExecutorService worker, Line line) {
        this.worker = worker;
        this.line = line;
    }

    /**
     * 要一份内容，存成 folder 里以摘要命名的文件。取消返回的结果就不再接收，已经收到的留着下次接上。
     *
     * @param progress 已经收到多少字节，在 worker 线程上调用
     */
    public CompletableFuture<Path> fetch(Part part, Path folder, LongConsumer progress) {
        var job = new Job(part, folder, progress);
        job.done.whenComplete((path, error) -> { if (job.done.isCancelled()) worker.execute(() -> drop(job)); });
        worker.execute(() -> {
            if (closed || part.size() <= 0 || !part.sane()) {
                job.done.completeExceptionally(closed ? Told.io("send.gone") : Told.io("send.info"));
                return;
            }
            queue.add(job);
            next();
        });
        return job.done;
    }

    /** 收到对面的一条消息。 */
    public void receive(Transfer message) {
        worker.execute(() -> {
            Job job = active.get(message.id());
            // 已经取消的旧请求，晚到的都不要。
            if (job == null) return;
            switch (message) {
                case Transfer.Chunk c -> accept(job, c);
                case Transfer.Stop s -> { if (s.refused()) fail(job, Told.io("send.refused")); }
                default -> { }
            }
        });
    }

    private void accept(Job job, Transfer.Chunk c) {
        try {
            if (!job.receiver.accept(c.offset(), c.data())) return;
            job.touched = System.nanoTime();
            job.progress.accept(job.receiver.have());
            if (job.receiver.complete()) {
                Path target = job.folder.resolve(job.part.file());
                job.receiver.finish(target);
                line.send(new Transfer.Ack(job.id, job.part.size()));
                active.remove(job.id);
                job.done.complete(target);
                next();
            } else {
                line.send(new Transfer.Ack(job.id, job.receiver.have()));
            }
        } catch (IOException e) {
            line.send(new Transfer.Stop(job.id, false));
            retry(job, e);
        }
    }

    private void next() {
        while (active.size() < TOGETHER && !queue.isEmpty()) {
            Job job = queue.poll();
            if (!job.done.isDone()) begin(job);
        }
        if (watching || active.isEmpty()) return;
        watching = true;
        worker.schedule(this::watch, 1, TimeUnit.SECONDS);
    }

    private void begin(Job job) {
        job.id = ++last;
        job.tries++;
        job.touched = System.nanoTime();
        try {
            job.receiver = new ChunkReceiver(job.folder.resolve(job.part.file() + ".part"), job.part);
            active.put(job.id, job);
            job.progress.accept(job.receiver.have());
            line.send(new Transfer.Fetch(job.id, job.part.hash(), job.receiver.have()));
        } catch (IOException | RuntimeException e) {
            fail(job, e);
        }
    }

    /** 太久没有动静就重新要一次，从断开的地方接上。 */
    private void watch() {
        watching = false;
        long now = System.nanoTime();
        for (Job job : List.copyOf(active.values())) {
            if (now - job.touched < TimeUnit.MILLISECONDS.toNanos(PATIENCE_MS)) continue;
            line.send(new Transfer.Stop(job.id, false));
            retry(job, Told.io("send.slow"));
        }
        next();
    }

    private void retry(Job job, IOException why) {
        if (job.tries >= TRIES) {
            fail(job, why);
            return;
        }
        release(job);
        begin(job);
    }

    private void fail(Job job, Exception why) {
        release(job);
        job.done.completeExceptionally(why);
        next();
    }

    private void drop(Job job) {
        queue.remove(job);
        if (active.get(job.id) != job) return;
        line.send(new Transfer.Stop(job.id, false));
        release(job);
        next();
    }

    private void release(Job job) {
        active.remove(job.id, job);
        try {
            if (job.receiver != null) job.receiver.close();
        } catch (IOException ignored) {
            // 临时文件，下次会重新核对。
        }
    }

    /** 断开连接时调用。没收完的都算失败。 */
    public void close() {
        worker.execute(() -> {
            closed = true;
            queue.addAll(active.values());
            for (Job job : List.copyOf(queue)) {
                release(job);
                job.done.completeExceptionally(Told.io("send.gone"));
            }
            queue.clear();
        });
    }
}
