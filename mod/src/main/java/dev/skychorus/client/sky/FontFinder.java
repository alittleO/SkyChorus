package dev.skychorus.client.sky;

import java.awt.Font;
import java.awt.GraphicsEnvironment;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.CompletableFuture;

/** 按名字找字体，包括电脑里装的。 */
public final class FontFinder {
    /**
     * 电脑里装的一款字体。
     *
     * @param name    中文名，没有中文名时和 english 一样
     * @param english 英文名，中文字体的英文名多半是拼音
     */
    public record Family(String name, String english, boolean han, boolean latin) {}

    /** Java 自己的几个别名，不是真的字体。 */
    private static final Set<String> LOGICAL = Set.of("Dialog", "DialogInput", "Monospaced", "SansSerif", "Serif");
    private static CompletableFuture<List<Family>> installed;

    private FontFinder() {}

    /** 第一次要翻一遍系统字体，约零点几秒，在后台做。之后立刻就有。 */
    public static synchronized CompletableFuture<List<Family>> installed() {
        if (installed == null) installed = CompletableFuture.supplyAsync(FontFinder::read);
        return installed;
    }

    private static List<Family> read() {
        Map<String, Family> found = new LinkedHashMap<>();
        for (Font f : GraphicsEnvironment.getLocalGraphicsEnvironment().getAllFonts()) {
            String english = f.getFamily(Locale.ENGLISH);
            if (LOGICAL.contains(english) || found.containsKey(english)) continue;
            found.put(english, new Family(f.getFamily(Locale.SIMPLIFIED_CHINESE), english, FontFolder.han(f), f.canDisplay('a') && f.canDisplay('Z')));
        }
        return List.copyOf(found.values());
    }

    /** 用空格隔开的每一段都要在某个名字里出现。不分大小写，名字里的空格和横线不算数。 */
    public static boolean matches(String wanted, String... names) {
        for (String part : wanted.strip().toLowerCase(Locale.ROOT).split("\\s+")) {
            String key = plain(part);
            boolean hit = key.isEmpty();
            for (String name : names) hit |= plain(name).contains(key);
            if (!hit) return false;
        }
        return true;
    }

    private static String plain(String s) { return s.toLowerCase(Locale.ROOT).replaceAll("[\\s_.\\-]", ""); }
}
