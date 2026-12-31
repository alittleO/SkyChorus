package dev.skychorus.client.desktop;

import java.util.Locale;
import java.util.Map;
import java.util.TreeMap;
import java.util.stream.Collectors;

/** 每个播放器各自的微调，写在一项设置里，样子是 cloudmusic.exe=200;spotify.exe=-100。正数让歌词提前。 */
final class Offsets {
    static final int MOST = 10_000;

    private Offsets() {}

    private static Map<String, Integer> read(String text) {
        Map<String, Integer> out = new TreeMap<>();
        for (String part : text.split(";")) {
            int eq = part.lastIndexOf('=');
            if (eq <= 0) continue;
            try {
                out.put(part.substring(0, eq).strip().toLowerCase(Locale.ROOT), Math.clamp(Integer.parseInt(part.substring(eq + 1).strip()), -MOST, MOST));
            } catch (NumberFormatException ignored) {
                // 手改坏的那一段当作没有写。
            }
        }
        return out;
    }

    static int get(String text, String app) { return read(text).getOrDefault(app.toLowerCase(Locale.ROOT), 0); }

    static String with(String text, String app, int ms) {
        Map<String, Integer> all = read(text);
        String key = app.toLowerCase(Locale.ROOT).replaceAll("[;=]", " ").strip();
        if (ms == 0) all.remove(key);
        else all.put(key, Math.clamp(ms, -MOST, MOST));
        // 设置最长 500 字，太多时丢掉别的。
        while (all.size() > 1 && join(all).length() > 480) all.remove(all.keySet().stream().filter(k -> !k.equals(key)).findFirst().orElseThrow());
        return join(all);
    }

    private static String join(Map<String, Integer> all) { return all.entrySet().stream().map(e -> e.getKey() + "=" + e.getValue()).collect(Collectors.joining(";")); }
}
