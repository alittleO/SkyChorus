package dev.skychorus.client.lyrics;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertThrows;
import static org.junit.Assert.assertTrue;

import com.sun.net.httpserver.HttpServer;
import dev.skychorus.Fixtures;
import dev.skychorus.common.song.Sha256;
import java.io.IOException;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.net.URLDecoder;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;
import org.junit.After;
import org.junit.Before;
import org.junit.Rule;
import org.junit.Test;
import org.junit.rules.TemporaryFolder;

/** 用本机上的假服务器代替真的歌词库，不联网。 */
public class LrcLibTest {
    static { Fixtures.speak("zh_cn"); }

    @Rule public final TemporaryFolder folder = new TemporaryFolder();
    private final List<String> asked = new ArrayList<>(), agents = new ArrayList<>();
    private final Map<String, String> replies = new TreeMap<>();
    private HttpServer server;
    private LrcLib library;

    @Before
    public void open() throws IOException {
        server = HttpServer.create(new InetSocketAddress(InetAddress.getLoopbackAddress(), 0), 0);
        server.createContext("/", e -> {
            String url = URLDecoder.decode(e.getRequestURI().toString(), StandardCharsets.UTF_8);
            asked.add(url);
            agents.add(e.getRequestHeaders().getFirst("User-Agent"));
            String reply = replies.entrySet().stream().filter(r -> url.startsWith(r.getKey())).map(Map.Entry::getValue).findFirst().orElse(null);
            int code = reply == null ? 404 : reply.startsWith("!") ? Integer.parseInt(reply.substring(1)) : 200;
            byte[] body = (reply == null ? "{}" : reply).getBytes(StandardCharsets.UTF_8);
            e.sendResponseHeaders(code, body.length);
            e.getResponseBody().write(body);
            e.close();
        });
        server.start();
        library = new LrcLib("http://127.0.0.1:" + server.getAddress().getPort());
    }

    @After
    public void close() { server.stop(0); }

    private static String song(int id, double seconds, String extra) {
        return "{\"id\":" + id + ",\"trackName\":\"晚风\",\"artistName\":\"某人\",\"albumName\":\"\",\"duration\":" + seconds
                + ",\"instrumental\":false," + extra + "}";
    }

    private static final String LRC = "\"syncedLyrics\":\"[00:01.00]普通\"";
    private static final String WORDS = "\"lyricsfile\":\"version: '1.0'\\nlines:\\n- text: 逐字\\n  start_ms: 1000\\n  end_ms: 2000\\n"
            + "  words:\\n  - text: 逐\\n    start_ms: 1000\\n  - text: 字\\n    start_ms: 1500\\n\"";

    @Test
    public void exactMatchNeedsOnlyOneRequest() throws Exception {
        replies.put("/api/get?", song(7, 200, LRC + "," + WORDS));
        var found = library.find(new LyricQuery("晚风", "某人", "专辑", 200.3));
        assertEquals(List.of("/api/get?track_name=晚风&artist_name=某人&album_name=专辑&duration=200"), asked);
        assertTrue("逐字的优先", found.get(0).worded() && found.get(0).text().startsWith("version"));
        assertFalse("请求头里没有个人或项目信息", agents.get(0).toLowerCase().contains("sky"));
    }

    @Test
    public void searchComesNextAndKeepsCandidates() throws Exception {
        replies.put("/api/search?track_name=晚风&artist_name=某人", "[" + song(1, 230, LRC) + "," + song(2, 201, LRC) + ","
                + song(3, 200, "\"plainLyrics\":\"没有时间\"") + "]");
        var q = new LyricQuery("晚风 (Live)", "某人", "", 200);
        var found = library.find(q);
        assertEquals("纯文本用不上", List.of(1L, 2L), found.stream().map(LyricMatch::id).toList());
        assertEquals(2, found.stream().filter(q::accepts).findFirst().orElseThrow().id());
        assertEquals("精确查询两种歌名，再搜索两种歌名", 4, asked.size());
    }

    @Test
    public void promisedWordsAreFetchedById() throws Exception {
        replies.put("/api/get?", song(5, 200, "\"hasWordSync\":true," + LRC));
        replies.put("/api/get/5", song(5, 200, LRC + "," + WORDS));
        var m = library.find(new LyricQuery("晚风", "某人", "", 200)).get(0);
        assertNull(m.text());
        assertTrue(library.complete(m).text().startsWith("version"));
    }

    @Test
    public void nothingFoundAndErrors() throws Exception {
        assertTrue(library.find(new LyricQuery("晚风", "", "", 200)).isEmpty());
        replies.put("/api/search", "!429");
        assertTrue(assertThrows(IOException.class, () -> library.find(new LyricQuery("晚风", "", "", 200))).getMessage().contains("频繁"));
        replies.put("/api/search", "<html>");
        assertThrows(IOException.class, () -> library.find(new LyricQuery("晚风", "", "", 200)));
    }

    @Test
    public void storeFollowsTheRecordingNotTheName() throws IOException {
        var store = new LyricStore(folder.getRoot().toPath());
        assertTrue(store.isEmpty());
        var a = folder.newFile("a.ogg").toPath();
        Files.writeString(a, "声音");
        String key = Sha256.of(a);
        var saved = new LyricStore.Saved(new LyricMatch("LRCLIB", 3, "晚风", "某人", "", 200, false, false, "[00:01.00]啊"), true);
        store.save(key, saved);
        assertEquals("改名后仍认得", saved, store.load(Sha256.of(Files.move(a, a.resolveSibling("b.ogg")))));
        assertNull(store.load("0".repeat(64)));
        assertThrows(IllegalArgumentException.class, () -> store.load("../../x"));
        assertTrue(store.forget(key));
        assertNull(store.load(key));
    }
}
