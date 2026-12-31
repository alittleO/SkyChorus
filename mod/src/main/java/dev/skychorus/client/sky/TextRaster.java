package dev.skychorus.client.sky;

import dev.skychorus.SkyChorus;
import dev.skychorus.client.config.Config;
import java.awt.Color;
import java.awt.Font;
import java.awt.FontFormatException;
import java.awt.Graphics2D;
import java.awt.GraphicsEnvironment;
import java.awt.RenderingHints;
import java.awt.font.FontRenderContext;
import java.awt.font.TextAttribute;
import java.awt.font.TextHitInfo;
import java.awt.font.TextLayout;
import java.awt.image.BufferedImage;
import java.awt.image.ConvolveOp;
import java.awt.image.DataBufferByte;
import java.awt.image.Kernel;
import java.io.File;
import java.io.IOException;
import java.io.InputStream;
import java.nio.ByteBuffer;
import java.text.AttributedString;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.Executor;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/**
 * 用 Java2D 排版和栅格化歌词。较慢，只在后台线程调用。
 * 自带十二套中文和四款西文 OFL 字体，都按原本的字重和笔锋画，不描边也不加粗。它们没有的字先由相近的自带字体补，再找系统字体。
 */
final class TextRaster {
    private static final float SMALLEST = 0.4f;
    /** 只超出一点的句子缩到这个程度就能留在一行，不折行。 */
    private static final float SNUG = 0.86f;
    /** 再长就不是歌词了。按最小字号算，这个长度的纹理所有显卡都放得下。 */
    private static final int MAX_LENGTH = 200;
    private static final int BLUR = 21;
    /** 西文衬线。只管西文字母和数字，中文标点仍用中文字体的全角样子。 */
    private static final String[] LATIN_SERIF = {"Palatino Linotype", "Book Antiqua", "Georgia", "Constantia", "Garamond", "Noto Serif"};
    private static final String[] LATIN_SANS = {"Segoe UI", "Helvetica Neue", "Noto Sans", "Arial", "DejaVu Sans"};
    /** 笔画有粗细对比、在天空里仍然清楚的字体在前。 */
    private static final String[] SERIF = {
        "Source Han Serif SC Medium", "Noto Serif CJK SC Medium", "Noto Serif SC Medium", "Source Han Serif SC", "Source Han Serif CN",
        "Noto Serif CJK SC", "Noto Serif SC", "Songti SC", "STZhongsong", "SimSun", "LXGW WenKai", "FangSong", "KaiTi",
        "Yu Mincho", "Batang"
    };
    /** 系统里的思源宋体常是可变字体，Java 只拿得到最细的一档，在天空里几乎看不见。竖笔不到字高的这个比例就换下一款。 */
    private static final float THINNEST = 0.04f;

    /**
     * 一套自带字体。
     *
     * @param latin 原本搭配的西文字体，为 null 时用 han 自己的字母
     * @param han   中日文字体
     * @param spare han 没有的标点、假名和繁体字由它补上，浓淡相近。为 null 时直接找系统字体
     */
    private record Face(Config.Latin latin, String han, String spare) {
        Face(String han, String spare) { this(null, han, spare); }
    }

    private static final String FANGSONG = "zhuque_fangsong/ZhuqueFangsong-CJKCommon.ttf", SONG = "noto_serif_sc/NotoSerifSC-Medium-CJKCommon.ttf";

    private static final Map<Config.Font, Face> FACES = Map.ofEntries(
            Map.entry(Config.Font.ZHUQUE, new Face(Config.Latin.INSTRUMENT, FANGSONG, null)),
            Map.entry(Config.Font.CINEMA, new Face(Config.Latin.INSTRUMENT, SONG, null)),
            Map.entry(Config.Font.WENKAI, new Face(Config.Latin.CORMORANT, "lxgw_wenkai/LXGWWenKai-Regular.ttf", null)),
            Map.entry(Config.Font.YOZAI, new Face("yozai/Yozai-Regular.ttf", FANGSONG)),
            Map.entry(Config.Font.SMILEY, new Face("smiley_sans/SmileySans-Oblique.ttf", null)),
            Map.entry(Config.Font.QIUHONG, new Face(Config.Latin.INSTRUMENT, "slidefont/Slideqiuhong-Regular.ttf", FANGSONG)),
            Map.entry(Config.Font.CHUNFENG, new Face(Config.Latin.CORMORANT, "slidefont/Slidechunfeng-Regular.ttf", FANGSONG)),
            Map.entry(Config.Font.FOXI, new Face(Config.Latin.INSTRUMENT, "slidefont/Slidefu-Regular.ttf", FANGSONG)),
            Map.entry(Config.Font.LONGCANG, new Face("long_cang/LongCang-Regular.ttf", FANGSONG)),
            Map.entry(Config.Font.ZHIMANG, new Face("zhi_mang_xing/ZhiMangXing-Regular.ttf", FANGSONG)),
            Map.entry(Config.Font.MASHAN, new Face("ma_shan_zheng/MaShanZheng-Regular.ttf", SONG)),
            Map.entry(Config.Font.LIUJIAN, new Face("liu_jian_mao_cao/LiuJianMaoCao-Regular.ttf", FANGSONG)));

    /** 字母取自哪个文件。几款中文字体里的字母也能单独拿来用。 */
    private static final Map<Config.Latin, String> LATIN = Map.ofEntries(
            Map.entry(Config.Latin.INSTRUMENT, "instrument_serif/InstrumentSerif-Regular.ttf"),
            Map.entry(Config.Latin.CORMORANT, "cormorant_garamond/CormorantGaramond-Medium.ttf"),
            Map.entry(Config.Latin.BODONI, "bodoni_moda/BodoniModa-Regular.ttf"),
            Map.entry(Config.Latin.DMSERIF, "dm_serif_display/DMSerifDisplay-Regular.ttf"),
            Map.entry(Config.Latin.WENKAI, FACES.get(Config.Font.WENKAI).han),
            Map.entry(Config.Latin.YOZAI, FACES.get(Config.Font.YOZAI).han),
            Map.entry(Config.Latin.SMILEY, FACES.get(Config.Font.SMILEY).han),
            Map.entry(Config.Latin.LONGCANG, FACES.get(Config.Font.LONGCANG).han),
            Map.entry(Config.Latin.ZHIMANG, FACES.get(Config.Font.ZHIMANG).han),
            Map.entry(Config.Latin.MASHAN, FACES.get(Config.Font.MASHAN).han),
            Map.entry(Config.Latin.LIUJIAN, FACES.get(Config.Font.LIUJIAN).han));
    /** 每款西文的字身大小不一。小写 x 和大写 H 的高度加起来调到字号的这么多，才和汉字相称，最多缩小或放大到这个范围。 */
    private static final float STATURE = 1.3f, LEAST = 0.85f, GREATEST = 1.35f;

    /** 读过的自带字体，换来换去时不必再读。 */
    private static final Map<String, Font> READ = new ConcurrentHashMap<>();

    /** 用到哪款才读哪款。读不到时为 null。 */
    private static Font bundled(String name) {
        return READ.computeIfAbsent(name, n -> {
            String path = "/assets/skychorus/fonts/" + n;
            try (InputStream in = TextRaster.class.getResourceAsStream(path)) {
                if (in == null) throw new IOException("安装包里没有 " + path);
                return Font.createFont(Font.TRUETYPE_FONT, in).deriveFont((float)TextBlock.FONT);
            } catch (IOException | FontFormatException | RuntimeException e) {
                SkyChorus.LOG.warn("[SkyChorus] 自带字体读不了，改用系统字体", e);
                return null;
            }
        });
    }

    /** 清晰的无衬线字体。后面的用来补韩文、符号等缺字，衬线风格缺字时也靠它们。 */
    private static final String[] SANS = {
        "Microsoft YaHei UI", "Microsoft YaHei", "PingFang SC", "Source Han Sans SC", "思源黑体", "Noto Sans CJK SC",
        "WenQuanYi Micro Hei", "Yu Gothic UI", "Malgun Gothic", "Segoe UI", "Noto Sans", "Leelawadee UI", "Nirmala UI",
        "Segoe UI Symbol", "Segoe UI Emoji", "Segoe UI Historic"
    };

    /**
     * @param custom      字体名或 .ttf、.otf 文件路径，只在 font 为 CUSTOM 时有用
     * @param latin       字母和数字用哪款
     * @param latinCustom 同样的写法，只在 latin 为 CUSTOM 时有用
     */
    record Style(Config.Font font, String custom, Config.Latin latin, String latinCustom) {
        Style(Config.Font font, String custom) { this(font, custom, Config.Latin.AUTO, ""); }
    }

    /** 读字体慢，界面和回响词用到的都在这里读，不耽误主句。 */
    static final ExecutorService READER = Executors.newSingleThreadExecutor(r -> {
        var thread = new Thread(r, "SkyChorus Fonts");
        thread.setDaemon(true);
        thread.setPriority(Thread.NORM_PRIORITY - 1);
        return thread;
    });
    /** 用过的都留着，天空和界面共用。 */
    private static final Map<Style, CompletableFuture<TextRaster>> READY = new ConcurrentHashMap<>();

    static CompletableFuture<TextRaster> of(Style style) { return of(style, READER); }
    /** @param on 还没读过时在哪个线程上读 */
    static CompletableFuture<TextRaster> of(Style style, Executor on) { return READY.computeIfAbsent(style, s -> CompletableFuture.supplyAsync(() -> new TextRaster(s), on)); }
    /** 字体文件换过了，下次重新读。 */
    static void forget(Style style) { READY.remove(style); }

    private final List<Font> fonts = new ArrayList<>();
    /** 排在最前、只画西文的那几种，以及它们放大多少。 */
    private int latin;
    private float latinScale = 1;
    private final ConvolveOp across, down;
    private String missing;

    TextRaster(Style style) {
        var environment = GraphicsEnvironment.getLocalGraphicsEnvironment();
        // 中文系统里同一种字体有本地名和英文名，两种都认。
        Set<String> installed = new HashSet<>(Arrays.asList(environment.getAvailableFontFamilyNames(Locale.ENGLISH)));
        installed.addAll(Arrays.asList(environment.getAvailableFontFamilyNames()));
        // 另选的西文排在最前。打不开时退回原本的搭配。
        west(style, installed);
        if (style.font == Config.Font.CUSTOM) custom(style.custom, "font.custom", installed);
        boolean chosen = !fonts.isEmpty();
        // 自选字体没有的汉字、打不开的自选字体，都用默认的一套补上。
        Face face = style.font == Config.Font.CUSTOM ? FACES.get(Config.Font.ZHUQUE) : FACES.get(style.font);
        if (face != null) {
            if (!chosen && face.latin != null) lead(face.latin);
            Font han = bundled(face.han), spare = face.spare == null ? null : bundled(face.spare);
            if (han != null) fonts.add(han);
            if (spare != null) fonts.add(spare);
            // 字母由手写体自己画，不再另找西文。
            chosen |= face.latin == null && han != null;
        }
        // 得意黑是黑体，缺的字也用黑体补。
        if (style.font != Config.Font.SANS && style.font != Config.Font.SMILEY) {
            if (!chosen && latin == 0) {
                addSturdy(LATIN_SERIF, installed);
                latin = fonts.size();
            }
            addSturdy(SERIF, installed);
        }
        addAll(SANS, installed);
        fonts.add(new Font(Font.SANS_SERIF, Font.PLAIN, TextBlock.FONT));
        float[] kernel = new float[2 * BLUR + 1];
        float total = 0;
        for (int i = -BLUR; i <= BLUR; i++) total += kernel[i + BLUR] = (float)Math.exp(-i * i / 98.0);
        for (int i = 0; i < kernel.length; i++) kernel[i] /= total;
        across = new ConvolveOp(new Kernel(kernel.length, 1, kernel));
        down = new ConvolveOp(new Kernel(1, kernel.length, kernel));
        // 先画一句长的，把字体、断行词典和图像处理都加载好，第一句真歌词就不用等。
        render("晚风把操场吹成了海 evening 树影沿着台阶游上来", 12);
    }

    private void addAll(String[] families, Set<String> installed) {
        for (String family : families) if (installed.contains(family)) fonts.add(new Font(family, Font.PLAIN, TextBlock.FONT));
    }

    /** 只要笔画够粗的。 */
    private void addSturdy(String[] families, Set<String> installed) {
        for (String family : families) {
            if (!installed.contains(family)) continue;
            Font font = new Font(family, Font.PLAIN, TextBlock.FONT);
            if (stem(font) >= THINNEST) fonts.add(font);
        }
    }

    /** 按单独选的英文字体，把画字母的那几种放到最前。 */
    private void west(Style style, Set<String> installed) {
        switch (style.latin) {
            case AUTO -> {}
            case SANS -> lead(Arrays.stream(LATIN_SANS).filter(installed::contains).findFirst().map(f -> new Font(f, Font.PLAIN, TextBlock.FONT)).orElse(null));
            case SYSTEM -> lead(Arrays.stream(LATIN_SERIF).filter(installed::contains).map(f -> new Font(f, Font.PLAIN, TextBlock.FONT)).filter(f -> stem(f) >= THINNEST).findFirst().orElse(null));
            case CUSTOM -> {
                custom(style.latinCustom, "font.latin.custom", installed);
                if (!fonts.isEmpty()) lead(fonts.removeLast());
            }
            default -> {
                Face face = FACES.get(style.font);
                lead(style.latin);
                // 和汉字本来就是同一款，大小照原样。
                if (face != null && LATIN.get(style.latin).equals(face.han)) latinScale = 1;
            }
        }
    }

    private void lead(Config.Latin latin) {
        lead(bundled(LATIN.get(latin)));
        // 这两款是照着汉字一眼一眼调出来的，不用算的。
        if (latin == Config.Latin.INSTRUMENT) latinScale = 1.1f;
        if (latin == Config.Latin.CORMORANT) latinScale = 1.14f;
    }

    /** 让这一款专画西文。为 null 时照旧。 */
    private void lead(Font font) {
        if (font == null) return;
        fonts.addFirst(font);
        latin = 1;
        double tall = (height(font, "x") + height(font, "H")) / font.getSize2D();
        latinScale = tall <= 0 ? 1 : Math.clamp((float)(STATURE / tall), LEAST, GREATEST);
    }

    private static double height(Font font, String letter) { return font.createGlyphVector(new FontRenderContext(null, true, true), letter).getVisualBounds().getHeight(); }

    private void custom(String name, String key, Set<String> installed) {
        String lower = name.toLowerCase(Locale.ROOT);
        if (lower.endsWith(".ttf") || lower.endsWith(".otf") || lower.endsWith(".ttc")) {
            try {
                fonts.add(Font.createFont(Font.TRUETYPE_FONT, new File(name)).deriveFont((float)TextBlock.FONT));
            } catch (IOException | FontFormatException | RuntimeException e) {
                missing = "字体文件打不开，" + name;
            }
        } else if (installed.contains(name)) {
            fonts.add(new Font(name, Font.PLAIN, TextBlock.FONT));
        } else {
            missing = name.isEmpty() ? "还没有用 " + key + " 指定字体" : "系统里没有字体“" + name + "”";
        }
    }

    /** 自选字体用不了的原因。没有问题时为 null。 */
    String missing() { return missing; }

    /** 实际使用的字体。西文另有字体时一起写出。 */
    String mainFont() {
        String main = fonts.get(latin).getFontName();
        return latin == 0 ? main : main + " + " + fonts.get(0).getFontName();
    }

    /** 第 at 个字用哪种字体画。 */
    String fontOf(String text, int at) { return pick(text.codePointAt(at), hasWide(text)).getFamily(Locale.ENGLISH); }

    /** 照这个大小直接画一行，不带遮罩，界面里用。 */
    Pen.Line line(String text, int size) {
        var layout = new TextLayout(styled(text.isEmpty() ? " " : text, size).getIterator(), new FontRenderContext(null, true, true));
        int pad = size / 2, width = (int)Math.ceil(layout.getAdvance()) + 2 * pad, height = size * 3 / 2 + 2 * pad;
        float baseline = pad + size * 1.1f;
        var image = new BufferedImage(width, height, BufferedImage.TYPE_BYTE_GRAY);
        Graphics2D g = canvas(image);
        layout.draw(g, pad, baseline);
        g.dispose();
        return new Pen.Line(image, layout.getAdvance(), pad, baseline);
    }

    /** @param widest 一行最多排多少个字宽，放得下就只排一行 */
    TextBlock render(String text, int widest) {
        if (text.length() > MAX_LENGTH) throw new IllegalArgumentException("一句超过 " + MAX_LENGTH + " 个字符");
        var context = new FontRenderContext(null, true, true);
        float size = TextBlock.FONT, room = widest * size;
        float[] x = carets(new TextLayout(styled(text, size).getIterator(), context), text.length());
        int[] split = x[text.length()] * SNUG <= room ? null : LineBreaker.split(text, x, room);
        float longest = split == null ? x[text.length()] : Math.max(x[split[0]], x[text.length()] - x[split[1]]);
        // 两行还放不下就缩小字号。再长的极少见，缩到下限后按实际宽度画。
        if (longest > room) size *= Math.max(SMALLEST, room / longest);

        AttributedString styled = styled(text, size);
        int[] starts = split == null ? new int[] {0} : new int[] {0, split[1]};
        int[] ends = split == null ? new int[] {text.length()} : new int[] {split[0], text.length()};
        TextLayout[] rows = new TextLayout[starts.length];
        float[] widths = new float[starts.length];
        float max = 0;
        for (int i = 0; i < rows.length; i++) {
            rows[i] = new TextLayout(styled.getIterator(null, starts[i], ends[i]), context);
            widths[i] = rows[i].getAdvance();
            max = Math.max(max, widths[i]);
        }
        int width = (int)Math.ceil(max / 4) * 4 + 2 * TextBlock.MARGIN, height = TextBlock.ROW * rows.length;
        int[] unit = units(text, starts, ends);
        // 完整的一张用来算模糊遮罩。另外两张把相邻的字分开，双数一张，单数一张。
        BufferedImage image = new BufferedImage(width, height, BufferedImage.TYPE_BYTE_GRAY);
        BufferedImage[] half = {new BufferedImage(width, height, BufferedImage.TYPE_BYTE_GRAY), new BufferedImage(width, height, BufferedImage.TYPE_BYTE_GRAY)};
        AttributedString[] apart = {hidden(styled(text, size), unit, 1), hidden(styled(text, size), unit, 0)};
        float[] left = new float[text.length() + 1], right = new float[text.length() + 1];
        Graphics2D g = canvas(image);
        Graphics2D[] halves = {canvas(half[0]), canvas(half[1])};
        try {
            for (int i = 0; i < rows.length; i++) {
                float origin = (width - widths[i]) / 2;
                // 基线固定，不随字形高矮跳动。汉字的视觉中心约在基线上方 0.36 个字。
                float baseline = i * TextBlock.ROW + TextBlock.ROW / 2f + 0.36f * size;
                rows[i].draw(g, origin, baseline);
                for (int k = 0; k < 2; k++) new TextLayout(apart[k].getIterator(null, starts[i], ends[i]), context).draw(halves[k], origin, baseline);
                float[] caret = carets(rows[i], ends[i] - starts[i]);
                for (int k = starts[i]; k < ends[i]; k++) {
                    left[k] = origin + caret[k - starts[i]];
                    right[k] = origin + caret[k - starts[i] + 1];
                }
                // 断行处被略去的空格算在上一行末尾。
                int next = i + 1 < rows.length ? starts[i + 1] : text.length() + 1;
                for (int k = ends[i]; k < next; k++) left[k] = right[k] = origin + widths[i];
            }
        } finally {
            g.dispose();
            for (Graphics2D h : halves) h.dispose();
        }
        BufferedImage halo = down.filter(across.filter(image, null), null);
        byte[] even = bytes(half[0]), blur = bytes(halo), odd = bytes(half[1]);
        ByteBuffer pixels = ByteBuffer.allocateDirect(even.length * 3);
        for (int i = 0; i < even.length; i++) pixels.put(even[i]).put(blur[i]).put(odd[i]);
        return new TextBlock(text, width, height, size / TextBlock.FONT, starts, widths, left, right, unit, pixels.flip());
    }

    private static byte[] bytes(BufferedImage image) { return ((DataBufferByte)image.getRaster().getDataBuffer()).getData(); }

    private static Graphics2D canvas(BufferedImage image) {
        Graphics2D g = image.createGraphics();
        g.setColor(Color.WHITE);
        g.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON);
        g.setRenderingHint(RenderingHints.KEY_TEXT_ANTIALIASING, RenderingHints.VALUE_TEXT_ANTIALIAS_ON);
        g.setRenderingHint(RenderingHints.KEY_FRACTIONALMETRICS, RenderingHints.VALUE_FRACTIONALMETRICS_ON);
        return g;
    }

    /** 把单数或双数的单元画成透明的，排版不受影响。 */
    private static AttributedString hidden(AttributedString styled, int[] unit, int odd) {
        for (int i = 0, j; i < unit.length; i = j) {
            for (j = i + 1; j < unit.length && unit[j] == unit[i]; ) j++;
            if ((unit[i] & 1) == odd) styled.addAttribute(TextAttribute.FOREGROUND, new Color(0, true), i, j);
        }
        return styled;
    }

    /** 每个字符属于自己那一行的第几个单元。音标跟着字母，连着的破折号、互相牵连的文字不拆开，从右往左写的整行不拆。 */
    static int[] units(String text, int[] starts, int[] ends) {
        int[] unit = new int[text.length()];
        for (int row = 0; row < starts.length; row++) {
            int next = row + 1 < starts.length ? starts[row + 1] : text.length(), at = 0;
            boolean whole = java.text.Bidi.requiresBidi(text.toCharArray(), starts[row], ends[row]);
            for (int i = starts[row]; i < next; i++) {
                if (i > starts[row] && i < ends[row] && !whole && parted(text, i)) at++;
                unit[i] = at;
            }
        }
        return unit;
    }

    /** 第 i 个字符和前一个能不能拉开。 */
    private static boolean parted(String text, int i) {
        if (Character.isLowSurrogate(text.charAt(i)) && Character.isHighSurrogate(text.charAt(i - 1))) return false;
        int before = text.codePointBefore(i), point = text.codePointAt(i), type = Character.getType(point);
        if (type == Character.NON_SPACING_MARK || type == Character.COMBINING_SPACING_MARK || type == Character.ENCLOSING_MARK || type == Character.FORMAT
                || Character.getType(before) == Character.FORMAT || Character.getType(point) == Character.MODIFIER_SYMBOL && point > 0xFFFF) return false;
        if (point == before && (point == 0x2014 || point == 0x2015 || point == 0x2500)) return false;
        return !joined(before) || !joined(point);
    }

    /** 字母之间会变形或连写的文字，比如天城文和泰文。 */
    private static boolean joined(int point) {
        if (!Character.isLetter(point)) return false;
        return switch (Character.UnicodeScript.of(point)) {
            case HAN, HIRAGANA, KATAKANA, HANGUL, BOPOMOFO, LATIN, GREEK, CYRILLIC, ARMENIAN, GEORGIAN, COMMON, INHERITED -> false;
            default -> true;
        };
    }

    /** 量一下竖笔有多粗。汉字看“十”的下半截，只有西文的字体看“l”的中段。 */
    static float stem(Font font) {
        int size = TextBlock.FONT;
        boolean wide = font.canDisplay('十');
        var image = new BufferedImage(2 * size, 2 * size, BufferedImage.TYPE_BYTE_GRAY);
        Graphics2D g = image.createGraphics();
        g.setRenderingHint(RenderingHints.KEY_TEXT_ANTIALIASING, RenderingHints.VALUE_TEXT_ANTIALIAS_ON);
        g.setFont(font);
        g.setColor(Color.WHITE);
        g.drawString(wide ? "十" : "l", size / 2, size * 3 / 2);
        g.dispose();
        int y = size * 3 / 2 - (int)(size * (wide ? 0.12f : 0.35f)), sum = 0;
        for (int x = 0; x < image.getWidth(); x++) sum += image.getRaster().getSample(x, y, 0);
        return sum / 255f / size;
    }

    private static boolean hasWide(String text) { return text.chars().anyMatch(c -> c >= 0x2E80); }

    /** 第一种有这个字的字体。汉字，以及中文句子里的引号、间隔号、省略号和破折号都用中文字体，宽度才对。 */
    private Font pick(int point, boolean wide) {
        for (int i = point >= 0x2E80 || wide && (point == 0xB7 || point >= 0x2010) ? latin : 0; i < fonts.size(); i++) {
            if (fonts.get(i).canDisplay(point)) return fonts.get(i);
        }
        return fonts.get(latin);
    }

    /** 逐字选字体，相邻同字体的合成一段。 */
    private AttributedString styled(String text, float size) {
        var styled = new AttributedString(text);
        boolean wide = hasWide(text);
        Font run = null;
        int from = 0;
        for (int i = 0; i < text.length(); i += Character.charCount(text.codePointAt(i))) {
            int point = text.codePointAt(i);
            // 空格和附加符号跟着前一个字，不单独换字体。
            boolean follows = run != null && (point == ' ' || Character.getType(point) == Character.NON_SPACING_MARK
                    || Character.getType(point) == Character.FORMAT);
            Font font = follows ? run : pick(point, wide);
            if (font == run) continue;
            if (run != null) styled.addAttribute(TextAttribute.FONT, sized(run, size), from, i);
            run = font;
            from = i;
        }
        styled.addAttribute(TextAttribute.FONT, sized(run, size), from, text.length());
        return styled;
    }

    private Font sized(Font font, float size) {
        return font.deriveFont(fonts.indexOf(font) < latin ? size * latinScale : size);
    }

    private static float[] carets(TextLayout layout, int length) {
        float[] x = new float[length + 1];
        for (int i = 0; i < length; i++) x[i] = layout.getCaretInfo(TextHitInfo.leading(i))[0];
        x[length] = layout.getAdvance();
        return x;
    }
}
