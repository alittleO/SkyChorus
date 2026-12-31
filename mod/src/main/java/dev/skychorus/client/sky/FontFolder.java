package dev.skychorus.client.sky;

import dev.skychorus.SkyChorus;
import java.awt.Font;
import java.awt.FontFormatException;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Locale;

/** 玩家自己的字体，放在 skychorus/client/fonts 里。直接把文件放进去，或者从界面导入，都一样。 */
public final class FontFolder {
    private static final List<String> KINDS = List.of(".ttf", ".otf", ".ttc");
    private final Path home;

    FontFolder(Path home) { this.home = home; }

    public Path home() { return home; }

    public static boolean font(String name) { return KINDS.stream().anyMatch(name.toLowerCase(Locale.ROOT)::endsWith); }

    /** 去掉扩展名，给人看的名字。 */
    public static String title(String file) { return font(file) ? file.substring(0, file.length() - 4) : file; }

    /** 已有的字体文件，按名字排序。 */
    public List<String> names() {
        if (!Files.isDirectory(home)) return List.of();
        try (var list = Files.list(home)) {
            return list.filter(Files::isRegularFile).map(f -> f.getFileName().toString()).filter(FontFolder::font).sorted(String.CASE_INSENSITIVE_ORDER).toList();
        } catch (IOException e) {
            SkyChorus.LOG.warn("[SkyChorus] 字体文件夹读不了", e);
            return List.of();
        }
    }

    /** 一款字体里有没有汉字。裁剪过的中文字体可能只剩歌里用到的那些字，所以不认某一个字，数出这么多就算有。 */
    static boolean han(Font font) {
        int found = 0;
        for (char c = '\u4E00'; c <= '\u9FFF' && found < 10; c++) if (font.canDisplay(c)) found++;
        return found == 10;
    }

    /** 这个文件里有没有汉字。只有字母的字体当英文字体用。 */
    public boolean han(String name) {
        try {
            return han(Font.createFont(Font.TRUETYPE_FONT, home.resolve(name).toFile()));
        } catch (IOException | FontFormatException | RuntimeException e) {
            return true;
        }
    }

    /** 设置里写的是这个文件夹里的文件名时，换成完整路径。别的照旧。 */
    public String locate(String name) {
        if (!font(name) || name.indexOf('/') >= 0 || name.indexOf('\\') >= 0 || name.indexOf(':') >= 0) return name;
        Path file = home.resolve(name);
        return Files.isRegularFile(file) ? file.toString() : name;
    }

    /**
     * 抄一份进来，原文件不动。已经有一模一样的就用原来那份，重名而内容不同时在后面加编号。
     *
     * @return 放好以后的文件名
     * @throws IOException 不是能用的字体，或者存不下来。话是说给玩家听的
     */
    public String add(Path file) throws IOException {
        String name = file.getFileName().toString();
        if (!font(name)) throw new IOException("“" + name + "”不是字体文件，要 .ttf、.otf 或 .ttc");
        try {
            Font.createFont(Font.TRUETYPE_FONT, file.toFile());
        } catch (FontFormatException | RuntimeException e) {
            throw new IOException("“" + name + "”读不出来，文件可能坏了，或者是不支持的字体", e);
        }
        Files.createDirectories(home);
        String stem = title(name), kind = name.substring(name.length() - 4);
        for (int i = 1; ; i++) {
            Path place = home.resolve(i == 1 ? name : stem + " " + i + kind);
            if (Files.exists(place)) {
                if (Files.isSameFile(place, file) || Files.mismatch(place, file) < 0) return place.getFileName().toString();
                continue;
            }
            Files.copy(file, place);
            return place.getFileName().toString();
        }
    }
}
