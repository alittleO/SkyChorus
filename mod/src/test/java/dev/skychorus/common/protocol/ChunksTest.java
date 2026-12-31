package dev.skychorus.common.protocol;

import static org.junit.Assert.assertArrayEquals;
import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertThrows;
import static org.junit.Assert.assertTrue;

import dev.skychorus.Fixtures;
import dev.skychorus.common.station.Part;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import org.junit.Before;
import org.junit.Rule;
import org.junit.Test;
import org.junit.rules.TemporaryFolder;

public class ChunksTest {
    @Rule public final TemporaryFolder folder = new TemporaryFolder();
    private final byte[] data = Fixtures.wav(60, 1);
    private Path source, partial, target;
    private Part part;

    @Before
    public void open() throws IOException {
        Path root = folder.getRoot().toPath();
        source = Fixtures.put(root, "a.wav", data);
        part = Fixtures.part(source);
        partial = root.resolve("cache/a.part");
        target = root.resolve("cache/a.wav");
    }

    private ChunkSender sender(long from) throws IOException { return new ChunkSender(Files.newByteChannel(source), from); }

    @Test
    public void nothingBeyondTheWindowIsSent() throws IOException {
        try (var out = sender(0)) {
            long sent = 0;
            for (ChunkSender.Chunk c; (c = out.next()) != null; sent += c.data().length) assertEquals(sent, c.offset());
            assertEquals("没有确认就停在一个窗口", ChunkSender.WINDOW, sent);
            assertNull(out.next());
            out.confirm(ChunkSender.CHUNK / 2);
            assertNull("零头不够一块，先等着", out.next());
            out.confirm(ChunkSender.CHUNK);
            assertNotNull("确认了一块，才再发一块", out.next());
            assertNull(out.next());
            out.confirm(data.length);
            assertNull("还没发过的不能算确认", out.next());
            out.confirm(0);
            assertNull("晚到的旧确认不管", out.next());
            assertFalse(out.done());
        }
    }

    @Test
    public void onlyTheNextChunkIsAccepted() throws IOException {
        List<ChunkSender.Chunk> chunks = new ArrayList<>();
        try (var out = sender(0)) {
            while (!out.done()) for (ChunkSender.Chunk c; (c = out.next()) != null; out.confirm(c.offset() + c.data().length)) chunks.add(c);
        }
        try (var in = new ChunkReceiver(partial, part)) {
            assertFalse("跳号的不要", in.accept(chunks.get(1).offset(), chunks.get(1).data()));
            assertTrue(in.accept(0, chunks.get(0).data()));
            assertFalse("重复的不要", in.accept(0, chunks.get(0).data()));
            assertEquals(chunks.get(0).data().length, in.have());
            for (var c : chunks.subList(1, chunks.size())) assertTrue(in.accept(c.offset(), c.data()));
            assertTrue(in.complete());
            assertFalse("多出来的不要", in.accept(data.length, new byte[] {1}));
            in.finish(target);
        }
        assertArrayEquals(data, Files.readAllBytes(target));
        assertFalse(Files.exists(partial));
    }

    @Test
    public void anInterruptedTransferGoesOn() throws IOException {
        try (var in = new ChunkReceiver(partial, part); var out = sender(0)) {
            for (int i = 0; i < 5; i++) in.accept(i * (long)ChunkSender.CHUNK, out.next().data());
        }
        try (var in = new ChunkReceiver(partial, part); var out = sender(in.have())) {
            assertEquals(5L * ChunkSender.CHUNK, in.have());
            for (ChunkSender.Chunk c; (c = out.next()) != null; out.confirm(in.have())) assertTrue(in.accept(c.offset(), c.data()));
            assertTrue(out.done());
            in.finish(target);
        }
        assertArrayEquals(data, Files.readAllBytes(target));
        assertThrows(IOException.class, () -> sender(data.length + 1));
    }

    @Test
    public void damagedContentIsThrownAway() throws IOException {
        byte[] damaged = data.clone();
        damaged[1234] ^= 1;
        try (var in = new ChunkReceiver(partial, part)) {
            assertTrue(in.accept(0, damaged));
            assertThrows(IOException.class, () -> in.finish(target));
        }
        assertFalse(Files.exists(target));
        assertFalse("坏了的不能接着用", Files.exists(partial));
    }
}
