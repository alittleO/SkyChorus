package dev.skychorus.common.protocol;

import dev.skychorus.common.Told;
import dev.skychorus.common.song.Sha256;
import dev.skychorus.common.station.Part;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.nio.file.StandardOpenOption;
import java.security.MessageDigest;

/** 按序收下一份内容，先写进临时文件，摘要对得上才改成正式的名字。中断后留着临时文件，下次接着收。 */
final class ChunkReceiver implements AutoCloseable {
    private final Path partial;
    private final Part part;
    private final MessageDigest digest = Sha256.start();
    private final OutputStream out;
    private long have;

    ChunkReceiver(Path partial, Part part) throws IOException {
        this.partial = partial;
        this.part = part;
        Files.createDirectories(partial.getParent());
        if (Files.exists(partial) && Files.size(partial) < part.size()) {
            try (InputStream in = Files.newInputStream(partial)) {
                byte[] buffer = new byte[1 << 16];
                for (int n; (n = in.read(buffer)) > 0; have += n) digest.update(buffer, 0, n);
            }
        }
        out = Files.newOutputStream(partial, StandardOpenOption.CREATE, have > 0 ? StandardOpenOption.APPEND : StandardOpenOption.TRUNCATE_EXISTING, StandardOpenOption.WRITE);
    }

    long have() { return have; }
    boolean complete() { return have == part.size(); }

    /** @return 正好接得上。重复、跳号和超出长度的一块都不要，返回 false */
    boolean accept(long offset, byte[] data) throws IOException {
        if (offset != have || data.length == 0 || data.length > part.size() - have) return false;
        out.write(data);
        digest.update(data);
        have += data.length;
        return true;
    }

    /** 收齐以后核对摘要，再放到 target。内容不对时丢掉。 */
    void finish(Path target) throws IOException {
        out.close();
        if (!complete() || !Sha256.hex(digest).equals(part.hash())) {
            Files.deleteIfExists(partial);
            throw Told.io("send.digest");
        }
        Files.move(partial, target, StandardCopyOption.REPLACE_EXISTING);
    }

    @Override
    public void close() throws IOException { out.close(); }
}
