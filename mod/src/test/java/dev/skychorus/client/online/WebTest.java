package dev.skychorus.client.online;

import static org.junit.Assert.assertArrayEquals;
import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertThrows;
import static org.junit.Assert.assertTrue;

import dev.skychorus.Fixtures;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Map;
import java.util.Random;
import org.junit.After;
import org.junit.Before;
import org.junit.Rule;
import org.junit.Test;
import org.junit.function.ThrowingRunnable;
import org.junit.rules.TemporaryFolder;

public class WebTest {
    static { Fixtures.speak("zh_cn"); }

    @Rule public final TemporaryFolder folder = new TemporaryFolder();
    private final Web web = new Web(a -> true);
    private FakeSite site;

    @Before public void open() throws IOException { site = new FakeSite(); }
    @After public void close() { site.close(); }

    private static void refused(String why, ThrowingRunnable work) {
        String said = assertThrows(IOException.class, work).getMessage();
        assertTrue(said, said.contains(why));
    }

    @Test
    public void followsJumpsButNotForever() throws Exception {
        site.reply("/end", "{\"a\":1}").jump("/start", "/middle").jump("/middle", site.at("/end")).jump("/loop", "/loop");
        assertEquals("{\"a\":1}", new String(web.bytes(site.at("/start"), Map.of(), 100)));
        assertEquals("只问下一跳时不跟过去", site.at("/middle"), web.next(site.at("/start"), Map.of()));
        refused("没有尽头", () -> web.bytes(site.at("/loop"), Map.of(), 100));
        assertFalse("请求头里没有个人或项目信息", String.join(" ", site.agents).toLowerCase().contains("sky"));
    }

    @Test
    public void neverTouchesTheHomeNetwork() throws Exception {
        // 用真的规矩。本机就是内网的一种。
        refused("内网", () -> new Web().bytes(site.at("/x"), Map.of(), 100));
        assertTrue(site.asked.isEmpty());
        // 第一跳是公网，第二跳绕回来，同样要拦住。
        var strict = new Web(a -> a.getAddress()[3] == 1);
        site.jump("/start", site.at("/secret").replace("127.0.0.1", "127.0.0.2"));
        refused("内网", () -> strict.bytes(site.at("/start"), Map.of(), 100));
        assertEquals("[/start]", site.asked.toString());
        refused("网址不对", () -> web.bytes("file:///C:/x.mp3", Map.of(), 100));
    }

    @Test
    public void sizesAreLimited() throws Exception {
        site.reply("/big", new byte[2000]).code("/no", 403).code("/gone", 404).reply("/html", "<html>");
        refused("过大", () -> web.bytes(site.at("/big"), Map.of(), 1000));
        refused("403", () -> web.bytes(site.at("/no"), Map.of(), 1000));
        refused("没有东西", () -> web.bytes(site.at("/gone"), Map.of(), 1000));
        refused("读不懂", () -> web.json(site.at("/html"), Map.of()));
        Path file = folder.newFile().toPath();
        refused("超过", () -> web.download(site.at("/big"), Map.of(), file, 1000, (h, t) -> {}, () -> false));
    }

    @Test
    public void downloadsReportAndCanBeDropped() throws Exception {
        byte[] data = new byte[300_000];
        new Random(1).nextBytes(data);
        site.reply("/song", data).slow("/slow", data, 20_000);
        Path file = folder.newFile().toPath();
        long[] last = new long[2];
        web.download(site.at("/song"), Map.of("Referer", "https://x.example/"), file, 1 << 20, (h, t) -> { last[0] = h; last[1] = t; }, () -> false);
        assertArrayEquals(data, Files.readAllBytes(file));
        assertEquals(data.length, last[0]);
        assertEquals(data.length, last[1]);
        assertTrue(site.agents.getFirst().endsWith("|https://x.example/"));
        long from = System.nanoTime();
        refused("已经取消", () -> web.download(site.at("/slow"), Map.of(), file, 1 << 20, (h, t) -> {}, () -> System.nanoTime() - from > 300_000_000L));
        assertTrue("对方不说话时也能马上放手", System.nanoTime() - from < 5_000_000_000L);
    }
}
