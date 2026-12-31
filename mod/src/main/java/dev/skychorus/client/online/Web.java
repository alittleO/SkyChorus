package dev.skychorus.client.online;

import com.google.gson.JsonObject;
import com.google.gson.JsonParseException;
import com.google.gson.JsonParser;
import dev.skychorus.common.online.Sources;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.InetAddress;
import java.net.URI;
import java.net.URLEncoder;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpRequest.BodyPublishers;
import java.net.http.HttpResponse;
import java.net.http.HttpResponse.BodyHandlers;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.util.Map;
import java.util.function.BooleanSupplier;
import java.util.function.Predicate;

/**
 * 在线取歌的全部请求都从这里出去，只在后台线程调用。每一跳都核对地址，只去公网；大小有上限，太久没有动静就放弃。
 * 不带账号、不存 Cookie。
 */
public final class Web {
    /** 收到多少字节，一共多少。总数不知道时为 -1。 */
    public interface Progress { void at(long have, long total); }

    private static final String AGENT = "music-client/1.0";
    private static final int MAX_REPLY = 8 << 20, HOPS = 5;
    private static final long STALL_NANOS = 30_000_000_000L;

    private final HttpClient client = HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(8)).followRedirects(HttpClient.Redirect.NEVER).build();
    private final Predicate<InetAddress> open;

    public Web() { this(Sources::open); }

    /** @param open 哪些地址可以去。测试时要连本机 */
    Web(Predicate<InetAddress> open) { this.open = open; }

    static String encode(String text) { return URLEncoder.encode(text, StandardCharsets.UTF_8); }

    JsonObject json(String url, Map<String, String> headers) throws IOException, InterruptedException { return parse(bytes(url, headers, MAX_REPLY)); }

    JsonObject post(String url, JsonObject body, Map<String, String> headers) throws IOException, InterruptedException {
        var request = request(url, headers).header("Content-Type", "application/json").POST(BodyPublishers.ofString(body.toString(), StandardCharsets.UTF_8)).build();
        try (InputStream in = good(client.send(request, BodyHandlers.ofInputStream()))) {
            return parse(limited(in, MAX_REPLY));
        }
    }

    private static JsonObject parse(byte[] reply) throws IOException {
        try {
            return JsonParser.parseString(new String(reply, StandardCharsets.UTF_8)).getAsJsonObject();
        } catch (JsonParseException | IllegalStateException e) {
            throw new IOException("对方的回复读不懂，可能是接口变了");
        }
    }

    byte[] bytes(String url, Map<String, String> headers, int most) throws IOException, InterruptedException {
        try (InputStream in = good(follow(url, headers))) {
            return limited(in, most);
        }
    }

    private static byte[] limited(InputStream in, int most) throws IOException {
        byte[] out = in.readNBytes(most + 1);
        if (out.length > most) throw new IOException("对方的回复过大");
        return out;
    }

    /** 只问下一跳去哪里，不跟过去。没有跳转时为 null。 */
    String next(String url, Map<String, String> headers) throws IOException, InterruptedException {
        HttpResponse<InputStream> reply = client.send(request(url, headers).build(), BodyHandlers.ofInputStream());
        reply.body().close();
        return hop(url, reply);
    }

    /** 边收边写进 file。中途停下时留下的半份由调用的人清掉。 */
    void download(String url, Map<String, String> headers, Path file, long most, Progress progress, BooleanSupplier dropped) throws IOException, InterruptedException {
        HttpResponse<InputStream> reply = follow(url, headers);
        try (InputStream in = good(reply); OutputStream out = Files.newOutputStream(file)) {
            long total = reply.headers().firstValueAsLong("Content-Length").orElse(-1), have = 0;
            if (total > most) throw new IOException("录音超过 " + (most >> 20) + " MiB");
            long[] moved = {System.nanoTime()};
            // 对方不说话时 read 会一直等。由旁边的人把流关掉，它才会醒。
            Thread watch = Thread.ofVirtual().start(() -> watch(in, moved, dropped));
            try {
                byte[] buffer = new byte[1 << 16];
                for (int n; (n = in.read(buffer)) >= 0; ) {
                    moved[0] = System.nanoTime();
                    have += n;
                    if (have > most) throw new IOException("录音超过 " + (most >> 20) + " MiB");
                    out.write(buffer, 0, n);
                    progress.at(have, total);
                    if (dropped.getAsBoolean()) throw new IOException("已经取消");
                }
            } catch (IOException e) {
                throw dropped.getAsBoolean() ? new IOException("已经取消") : System.nanoTime() - moved[0] > STALL_NANOS ? new IOException("对方半天没有动静，先不等了") : e;
            } finally {
                watch.interrupt();
            }
            if (total >= 0 && have != total) throw new IOException("录音没有传完");
        }
    }

    private static void watch(InputStream in, long[] moved, BooleanSupplier dropped) {
        try {
            while (!dropped.getAsBoolean() && System.nanoTime() - moved[0] < STALL_NANOS) Thread.sleep(200);
            in.close();
        } catch (InterruptedException | IOException ignored) {
            // 收完了，或者流已经关了。
        }
    }

    private HttpResponse<InputStream> follow(String url, Map<String, String> headers) throws IOException, InterruptedException {
        String at = url;
        for (int i = 0; i < HOPS; i++) {
            HttpResponse<InputStream> reply = client.send(request(at, headers).build(), BodyHandlers.ofInputStream());
            String next = hop(at, reply);
            if (next == null) return reply;
            reply.body().close();
            at = next;
        }
        throw new IOException("网址转来转去，没有尽头");
    }

    private static String hop(String from, HttpResponse<?> reply) throws IOException {
        if (reply.statusCode() / 100 != 3) return null;
        String to = reply.headers().firstValue("Location").orElse(null);
        if (to == null) return null;
        try {
            return URI.create(from).resolve(to).toString();
        } catch (IllegalArgumentException e) {
            throw new IOException("网址跳到了不认识的地方");
        }
    }

    private static InputStream good(HttpResponse<InputStream> reply) throws IOException {
        int code = reply.statusCode();
        if (code == 200) return reply.body();
        reply.body().close();
        throw new IOException(switch (code) {
            case 401, 403 -> "对方不让取，答复 " + code;
            case 404, 410 -> "这个地址已经没有东西了";
            case 412, 429 -> "对方说请求太频繁，过一会儿再试";
            default -> "对方答复 " + code;
        });
    }

    private HttpRequest.Builder request(String url, Map<String, String> headers) throws IOException {
        String host = Sources.host(url);
        if (host == null) throw new IOException("网址不对");
        URI uri;
        try {
            uri = URI.create(url);
            for (InetAddress a : InetAddress.getAllByName(host)) if (!open.test(a)) throw new IOException("这个网址指向内网，不去取");
        } catch (IllegalArgumentException e) {
            throw new IOException("网址不对");
        } catch (java.net.UnknownHostException e) {
            throw new IOException("找不到 " + host + "，看看网络通不通");
        }
        var request = HttpRequest.newBuilder(uri).timeout(Duration.ofSeconds(20)).header("User-Agent", AGENT);
        headers.forEach(request::header);
        return request;
    }
}
