package dev.skychorus.client.depot;

import dev.skychorus.common.song.Sha256;
import dev.skychorus.common.station.Part;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.InetAddress;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.security.MessageDigest;
import java.time.Duration;
import java.util.function.BooleanSupplier;
import java.util.function.LongConsumer;

/**
 * 服主在自己的设置里写的静态网址。只取“网址 + 录音摘要”这一种地址，不跟随跳转，也不接受玩家给的链接。
 * 收到的内容大小和摘要都对得上才算数。
 */
final class Mirror {
    private final String base, game;
    private HttpClient client;

    /** @param game 游戏服务器所在的机器 */
    Mirror(String base, String game) {
        this.base = base;
        this.game = game;
    }

    /** 在后台线程调用，取完才返回。 */
    Path fetch(Part part, Path folder, LongConsumer progress, BooleanSupplier dropped) throws IOException, InterruptedException {
        URI uri;
        try {
            uri = URI.create(base + part.file());
        } catch (IllegalArgumentException e) {
            throw new IOException("网址不对");
        }
        if (!"http".equals(uri.getScheme()) && !"https".equals(uri.getScheme()) || uri.getHost() == null) throw new IOException("网址不对");
        // 公网上的服务器不能借玩家的手去碰玩家家里的设备。
        if (inside(uri.getHost()) && !inside(game)) throw new IOException("网址指向内网");
        if (client == null) client = HttpClient.newBuilder().followRedirects(HttpClient.Redirect.NEVER).connectTimeout(Duration.ofSeconds(8)).build();
        HttpResponse<InputStream> response = client.send(HttpRequest.newBuilder(uri).timeout(Duration.ofSeconds(20)).build(), HttpResponse.BodyHandlers.ofInputStream());
        Files.createDirectories(folder);
        Path copy = Files.createTempFile(folder, "mirror", ".part");
        try (InputStream in = response.body(); OutputStream out = Files.newOutputStream(copy)) {
            if (response.statusCode() != 200) throw new IOException("网站答复 " + response.statusCode());
            MessageDigest digest = Sha256.start();
            byte[] buffer = new byte[1 << 16];
            long have = 0;
            for (int n; (n = in.read(buffer)) > 0; ) {
                have += n;
                if (dropped.getAsBoolean()) throw new IOException("已经换台");
                if (have > part.size()) throw new IOException("内容比说好的长");
                digest.update(buffer, 0, n);
                out.write(buffer, 0, n);
                progress.accept(have);
            }
            out.close();
            if (have != part.size() || !Sha256.hex(digest).equals(part.hash())) throw new IOException("内容和摘要对不上");
            Path target = folder.resolve(part.file());
            Files.move(copy, target, StandardCopyOption.REPLACE_EXISTING);
            return target;
        } finally {
            Files.deleteIfExists(copy);
        }
    }

    private static boolean inside(String host) {
        try {
            InetAddress at = InetAddress.getByName(host);
            return at.isLoopbackAddress() || at.isSiteLocalAddress() || at.isLinkLocalAddress() || at.isAnyLocalAddress();
        } catch (IOException e) {
            return false;
        }
    }
}
