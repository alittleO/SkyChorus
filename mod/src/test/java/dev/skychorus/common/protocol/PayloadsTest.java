package dev.skychorus.common.protocol;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertThrows;
import static org.junit.Assert.assertTrue;

import dev.skychorus.common.library.Catalog;
import dev.skychorus.common.library.Catalog.Entry;
import dev.skychorus.common.library.Catalog.Paper;
import dev.skychorus.common.library.Catalog.Stage;
import dev.skychorus.common.library.LibraryAction;
import dev.skychorus.common.station.Aim;
import dev.skychorus.common.station.Broadcast;
import dev.skychorus.common.station.Part;
import dev.skychorus.common.station.Sheet;
import dev.skychorus.common.station.SongRef;
import dev.skychorus.common.station.SpeakerBook;
import dev.skychorus.common.station.Target;
import com.mojang.serialization.Codec;
import com.mojang.serialization.codecs.RecordCodecBuilder;
import io.netty.buffer.ByteBuf;
import io.netty.buffer.Unpooled;
import java.util.Collections;
import java.util.List;
import java.util.Optional;
import net.minecraft.network.codec.ByteBufCodecs;
import net.minecraft.network.codec.StreamCodec;
import org.junit.Test;

/** 每种消息编成字节再读回来，并确认最大的也装得进一个包。 */
public class PayloadsTest {
    private static final int CLIENTBOUND = 1 << 20, SERVERBOUND = 32_767;

    private static <T> int trip(StreamCodec<ByteBuf, T> codec, T message) {
        ByteBuf b = Unpooled.buffer();
        codec.encode(b, message);
        int size = b.readableBytes();
        assertEquals(message, codec.decode(b));
        assertEquals(0, b.readableBytes());
        return size;
    }

    private static Part part(String type) { return new Part("5f".repeat(32), type, 25L << 20); }
    private static SongRef song(int name) {
        return new SongRef("ab".repeat(32), "歌".repeat(name) + ".flac", "歌".repeat(name), 600_000, 25 << 20, "0123abcd", 3, new Sheet(part("ttml"), part("lrc"), part("json"), part("jpg")));
    }

    @Test
    public void theLargestCatalogFits() {
        var entry = new Entry(song(200), "人".repeat(200), 12);
        var paper = new Paper("0123abcd", "投稿人", Stage.PENDING, song(200), "人".repeat(200), true, "因".repeat(200), "https://songs.example/" + "x".repeat(470));
        var full = new Catalog(Collections.nCopies(Catalog.MOST, entry), 5_000, Collections.nCopies(100, paper), Collections.nCopies(Catalog.MOST, "名".repeat(100) + ".flac"), Collections.nCopies(20, paper), Collections.nCopies(50, "songs.example"));
        int size = trip(Payloads.Shelf.CODEC, new Payloads.Shelf(full));
        assertTrue("满的一份有 " + size + " 字节", size < CLIENTBOUND);
    }

    /** 0.7.2 的写法，没有管理员和上限这两项。 */
    private record Old(SpeakerBook.Snapshot book, List<Broadcast> air, boolean control, boolean submit) {
        static final StreamCodec<ByteBuf, Old> CODEC = ByteBufCodecs.fromCodec(RecordCodecBuilder.create(i -> i.group(SpeakerBook.Snapshot.CODEC.fieldOf("book").forGetter(Old::book),
                Broadcast.CODEC.listOf().fieldOf("air").forGetter(Old::air), Codec.BOOL.fieldOf("control").forGetter(Old::control), Codec.BOOL.fieldOf("submit").forGetter(Old::submit)).apply(i, Old::new)));
    }

    @Test
    public void olderVersionsStillUnderstandTheState() {
        ByteBuf b = Unpooled.buffer();
        Payloads.State.CODEC.encode(b, new Payloads.State(SpeakerBook.Snapshot.EMPTY, List.of(), true, true, true, Optional.of(new Payloads.Limits(64, 10, 256))));
        assertEquals("旧客户端跳过不认识的两项", new Old(SpeakerBook.Snapshot.EMPTY, List.of(), true, true), Old.CODEC.decode(b));
        Old.CODEC.encode(b, new Old(SpeakerBook.Snapshot.EMPTY, List.of(), true, true));
        assertEquals("旧服务端不说，就当不能改", new Payloads.State(SpeakerBook.Snapshot.EMPTY, List.of(), true, true, false, Optional.empty()), Payloads.State.CODEC.decode(b));
    }

    @Test
    public void aDiscToBurnFits() {
        trip(Payloads.Burn.CODEC, new Payloads.Burn("https://songs.example/a.mp3", "晚风", List.of(), 200));
        var most = new Payloads.Burn("https://songs.example/" + "x".repeat(Payloads.Burn.URL - 22), "歌".repeat(Payloads.Burn.NAME), Collections.nCopies(Payloads.Burn.ARTISTS, "人".repeat(Payloads.Burn.ARTIST)), 86_400);
        assertTrue(trip(Payloads.Burn.CODEC, most) < SERVERBOUND);
        assertThrows("写得太长的不收", RuntimeException.class, () -> trip(Payloads.Burn.CODEC, new Payloads.Burn("u", "歌".repeat(Payloads.Burn.NAME + 1), List.of(), 1)));
    }

    @Test
    public void everythingElseSurvives() {
        var b = new Broadcast(7, 2, Target.speakers("操场"), song(5), "reactive", Aim.at(10, 20), false, 12_345, 99_999);
        trip(Payloads.State.CODEC, new Payloads.State(SpeakerBook.Snapshot.EMPTY, List.of(b), true, false, true, Optional.of(new Payloads.Limits(512, 10, 256))));
        trip(Payloads.State.CODEC, new Payloads.State(SpeakerBook.Snapshot.EMPTY, List.of(), false, false, false, Optional.empty()));
        trip(Payloads.Welcome.CODEC, new Payloads.Welcome("编号", "https://songs.example/", new Payloads.Limits(25, 10, 256), List.of("ab".repeat(32))));
        assertTrue(trip(Payloads.Purge.CODEC, new Payloads.Purge(Collections.nCopies(3_000, "ab".repeat(32)))) < CLIENTBOUND);
        for (LibraryAction a : List.of(new LibraryAction.Browse("操场"), new LibraryAction.Submit(song(200), "人".repeat(200), true), new LibraryAction.Withdraw("a"),
                new LibraryAction.Approve("a"), new LibraryAction.Reject("a", "因".repeat(200)), new LibraryAction.Publish("操场.flac"), new LibraryAction.Retire("a"), new LibraryAction.Limit(512))) {
            assertTrue(trip(Payloads.Ask.CODEC, new Payloads.Ask(a)) < SERVERBOUND);
        }
        trip(Clock.Ping.CODEC, new Clock.Ping(Long.MAX_VALUE));
        trip(Payloads.Ask.CODEC, new Payloads.Ask(new LibraryAction.Submit(song(24), "", true, 92, "https://music.163.com/song?id=1")));
        trip(Payloads.Upload.CODEC, new Payloads.Upload(92, "0123abcd", true));
        trip(Payloads.Upload.CODEC, new Payloads.Upload(92, "", true));
        trip(Clock.Pong.CODEC, new Clock.Pong(-5, 1234.5678));
        trip(Transfer.Fetch.CODEC, new Transfer.Fetch(3, "ab".repeat(32), 1L << 40));
        trip(Transfer.Ack.CODEC, new Transfer.Ack(3, 1L << 40));
        trip(Transfer.Stop.CODEC, new Transfer.Stop(3, true));
        ByteBuf chunk = Unpooled.buffer();
        Transfer.Chunk.CODEC.encode(chunk, new Transfer.Chunk(3, 1L << 40, new byte[ChunkSender.CHUNK]));
        assertTrue("投稿时要从客户端发出，一包不能超过 32 KiB", chunk.readableBytes() < SERVERBOUND);
        assertEquals(ChunkSender.CHUNK, Transfer.Chunk.CODEC.decode(chunk).data().length);
    }
}
