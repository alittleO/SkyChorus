package dev.skychorus.client.online;

import com.sun.net.httpserver.HttpServer;
import java.io.IOException;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.net.URLDecoder;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.Executors;

/** 本机上的假平台。按网址开头给出写好的回复，测试从不联网。 */
public final class FakeSite implements AutoCloseable {
    private record Reply(int code, byte[] body, String to, long pause) {}
    private final Map<String, Reply> replies = new LinkedHashMap<>();
    private final HttpServer server;
    public final List<String> asked = Collections.synchronizedList(new ArrayList<>()), agents = Collections.synchronizedList(new ArrayList<>());

    public FakeSite() throws IOException {
        server = HttpServer.create(new InetSocketAddress(InetAddress.getLoopbackAddress(), 0), 0);
        server.setExecutor(Executors.newVirtualThreadPerTaskExecutor());
        server.createContext("/", e -> {
            String url = URLDecoder.decode(e.getRequestURI().toString(), StandardCharsets.UTF_8);
            String body = new String(e.getRequestBody().readAllBytes(), StandardCharsets.UTF_8);
            asked.add(url + (body.isEmpty() ? "" : " " + body));
            agents.add(e.getRequestHeaders().getFirst("User-Agent") + "|" + e.getRequestHeaders().getFirst("Referer"));
            Reply r = replies.entrySet().stream().filter(x -> (url + body).contains(x.getKey())).map(Map.Entry::getValue).findFirst().orElse(new Reply(404, new byte[0], null, 0));
            if (r.to != null) e.getResponseHeaders().add("Location", r.to);
            try (e) {
                e.sendResponseHeaders(r.code, r.body.length == 0 ? -1 : r.body.length);
                if (r.pause > 0) {
                    // 先给一半，再没有动静。
                    e.getResponseBody().write(r.body, 0, r.body.length / 2);
                    e.getResponseBody().flush();
                    Thread.sleep(r.pause);
                }
                e.getResponseBody().write(r.body, r.pause > 0 ? r.body.length / 2 : 0, r.pause > 0 ? r.body.length - r.body.length / 2 : r.body.length);
            } catch (InterruptedException ignored) {
                Thread.currentThread().interrupt();
            }
        });
        server.start();
    }

    /** 域名解析在各台电脑上不同，直接写地址。 */
    public String at(String path) { return "http://127.0.0.1:" + server.getAddress().getPort() + path; }

    public FakeSite reply(String part, String text) { return reply(part, text.getBytes(StandardCharsets.UTF_8)); }
    public FakeSite reply(String part, byte[] body) { replies.put(part, new Reply(200, body, null, 0)); return this; }
    public FakeSite slow(String part, byte[] body, long ms) { replies.put(part, new Reply(200, body, null, ms)); return this; }
    public FakeSite code(String part, int code) { replies.put(part, new Reply(code, new byte[0], null, 0)); return this; }
    public FakeSite jump(String part, String to) { replies.put(part, new Reply(302, new byte[0], to, 0)); return this; }

    @Override public void close() { server.stop(0); }
}
