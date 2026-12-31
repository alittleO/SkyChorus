package dev.skychorus.common.song;

import java.io.IOException;
import java.io.InputStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.HexFormat;
import java.util.regex.Pattern;

/** 内容摘要。录音、歌词和封面都凭它认，与文件名和位置无关。 */
public final class Sha256 {
    private static final Pattern VALID = Pattern.compile("[0-9a-f]{64}");

    private Sha256() {}

    public static MessageDigest start() {
        try {
            return MessageDigest.getInstance("SHA-256");
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException(e);
        }
    }

    public static String hex(MessageDigest digest) { return HexFormat.of().formatHex(digest.digest()); }

    /** 要读完整个文件，在后台线程调用。 */
    public static String of(Path file) throws IOException {
        MessageDigest digest = start();
        try (InputStream in = Files.newInputStream(file)) {
            byte[] buffer = new byte[1 << 18];
            for (int n; (n = in.read(buffer)) > 0; ) digest.update(buffer, 0, n);
        }
        return hex(digest);
    }

    public static String of(byte[] data) {
        MessageDigest digest = start();
        digest.update(data);
        return hex(digest);
    }

    public static boolean valid(String hash) { return VALID.matcher(hash).matches(); }
}
