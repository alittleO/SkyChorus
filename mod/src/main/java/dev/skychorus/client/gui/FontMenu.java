package dev.skychorus.client.gui;

import static dev.skychorus.client.gui.DeviceScreen.tr;

import dev.skychorus.client.config.Config;
import dev.skychorus.client.sky.FontFinder;
import dev.skychorus.client.sky.FontFolder;
import dev.skychorus.client.sky.Pen;
import java.io.IOException;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CompletableFuture;
import net.minecraft.Util;
import net.minecraft.client.Minecraft;
import net.minecraft.network.chat.Component;
import org.lwjgl.PointerBuffer;
import org.lwjgl.system.MemoryStack;
import org.lwjgl.util.tinyfd.TinyFileDialogs;

/**
 * 选中文字体或英文字体，各有一张单子。自带的、系统里的、自己导入的排在一起，最后一项打开文件窗口。每款字体的名字就用它自己写。
 * 单子可以搜索，这时电脑里装的字体也会找出来。
 */
final class FontMenu {
    /** 单子里的一款。font 是 Config.Font 或 Config.Latin 里的一项。file 是导入的文件名或自选的名字，自带和系统的为空。 */
    private record Choice(Enum<?> font, String file) {}

    /** 除了写出来的名字，还能用这些字找到：拼音、另一种叫法、是哪一类。 */
    private static final Map<String, String> ALSO = Map.ofEntries(
            Map.entry("ZHUQUE", "zhuque fangsong"), Map.entry("CINEMA", "dianying songti 思源宋体 noto serif source han"), Map.entry("WENKAI", "xiawu wenkai lxgw kaiti 楷体"),
            Map.entry("YOZAI", "youzai yozai shouxie 手写"), Map.entry("SMILEY", "deyihei smiley sans heiti 黑体"), Map.entry("QIUHONG", "yanshi qiuhong slide xingkai 行楷 毛笔 maobi"),
            Map.entry("CHUNFENG", "yanshi chunfeng slide xingkai 行楷 毛笔 maobi"), Map.entry("FOXI", "yanshi foxi slide fu 毛笔 maobi"), Map.entry("LONGCANG", "longcang xingshu 行书 毛笔 maobi"),
            Map.entry("ZHIMANG", "zhimang xingshu xingcao 行草 毛笔 maobi"), Map.entry("MASHAN", "mashanzheng kaishu shufa 书法 毛笔 maobi"), Map.entry("LIUJIAN", "liujian maocao caoshu 草书 毛笔 maobi"),
            Map.entry("INSTRUMENT", "衬线 chenxian"), Map.entry("CORMORANT", "衬线 chenxian"), Map.entry("BODONI", "衬线 chenxian"), Map.entry("DMSERIF", "衬线 chenxian"),
            Map.entry("SANS", "xitong heiti sans"), Map.entry("SYSTEM", "xitong songti serif"), Map.entry("AUTO", "sui auto"));

    private final Studio studio;
    private final DeviceScreen screen;
    /** 管字母的那一张。 */
    private final boolean latin;
    private final Enum<?> custom;
    /** 文件窗口开着时不再开第二个。 */
    private static boolean asking;

    FontMenu(Studio studio, DeviceScreen screen, boolean latin) {
        this.studio = studio;
        this.screen = screen;
        this.latin = latin;
        custom = latin ? Config.Latin.CUSTOM : Config.Font.CUSTOM;
    }

    private Choice now() {
        var c = studio.config();
        Enum<?> font = (latin ? c.latin : c.font).get();
        return new Choice(font, font == custom ? (latin ? c.latinCustom : c.fontCustom).get() : "");
    }

    private Component name(Choice c) {
        if (c.font != custom) return SettingRows.value(c.font);
        return c.file.isEmpty() ? tr("value.font.custom") : Component.literal(FontFolder.title(c.file.substring(Math.max(c.file.lastIndexOf('/'), c.file.lastIndexOf('\\')) + 1)));
    }

    private Pen.Look look(Choice c) {
        String file = c.file.isEmpty() ? "" : studio.sky().fonts.locate(c.file);
        if (c.font instanceof Config.Latin west) {
            // 取自中文字体的那几款，名字里的汉字也用那款写。
            Config.Font han = Arrays.stream(Config.Font.values()).filter(f -> f.bundled() && f.name().equals(west.name())).findFirst().orElse(Config.Font.ZHUQUE);
            return west.bundled() || !file.isEmpty() ? new Pen.Look(han, "", west, file) : null;
        }
        return ((Config.Font)c.font).bundled() || !file.isEmpty() ? new Pen.Look((Config.Font)c.font, file) : null;
    }

    Row row() {
        return Row.menu(tr(latin ? "setting.font.latin" : "setting.font"), () -> new Dropdown.Entry(name(now()), look(now()), false), this::open)
                .hint(tr(latin ? "walkman.latin.hint" : "walkman.font.hint"));
    }

    /** 单子里现在列着的，最后那项导入不算在内。 */
    private List<Choice> listed = List.of();

    private void open(Dropdown.Anchor at) {
        // 翻完系统字体时单子可能已经开着，还打了几个字。
        var system = FontFinder.installed();
        if (!system.isDone()) system.thenRunAsync(screen::refind, Minecraft.getInstance());
        List<Choice> all = new ArrayList<>();
        for (Enum<?> f : latin ? Config.Latin.values() : Config.Font.values()) if (f != custom) all.add(new Choice(f, ""));
        int own = all.size();
        for (String file : studio.sky().fonts.names()) all.add(new Choice(custom, file));
        // 从系统里选的，或者用命令指定的，不在文件夹里，也列出来。
        if (!all.contains(now())) all.add(now());
        screen.drop(at, text -> find(all, own, text), tr("font.search"), i -> {
            if (i == listed.size()) ask();
            else use(listed.get(i));
        });
    }

    /** @param own 自己导入的从第几款开始 */
    private Dropdown.Page find(List<Choice> all, int own, String text) {
        List<Choice> found = new ArrayList<>();
        List<Dropdown.Entry> entries = new ArrayList<>();
        for (int i = 0; i < all.size(); i++) {
            Choice c = all.get(i);
            if (!text.isEmpty() && !FontFinder.matches(text, name(c).getString(), ALSO.getOrDefault(c.font.name(), ""))) continue;
            entries.add(new Dropdown.Entry(name(c), look(c), i >= own && (found.isEmpty() || all.indexOf(found.getLast()) < own)));
            found.add(c);
        }
        if (!text.isEmpty()) {
            boolean first = true;
            for (var f : FontFinder.installed().getNow(List.of())) {
                Choice c = new Choice(custom, f.name());
                if (!(latin ? f.latin() : f.han()) || found.contains(c) || !FontFinder.matches(text, f.name(), f.english())) continue;
                entries.add(new Dropdown.Entry(name(c), look(c), first));
                found.add(c);
                first = false;
            }
        }
        entries.add(new Dropdown.Entry(tr(found.isEmpty() ? "font.none" : "font.import"), null, true));
        listed = found;
        return new Dropdown.Page(entries, found.indexOf(now()));
    }

    private void use(Choice c) {
        var config = studio.config();
        if (c.font == custom) (latin ? config.latinCustom : config.fontCustom).set(c.file);
        if (c.font instanceof Config.Latin west) config.latin.set(west);
        else config.font.set((Config.Font)c.font);
        studio.sky().restyle(text -> Minecraft.getInstance().execute(() -> screen.note(text, Ui.SOFT)));
    }

    /** 系统的文件窗口会一直等到选好，不能放在画面的线程上。 */
    private void ask() {
        if (asking) return;
        asking = true;
        screen.note(tr("font.asking"));
        String title = tr("font.import").getString(), kinds = tr("font.kinds").getString();
        CompletableFuture.supplyAsync(() -> {
            try (MemoryStack stack = MemoryStack.stackPush()) {
                PointerBuffer filters = stack.mallocPointer(3);
                for (String kind : new String[] {"*.ttf", "*.otf", "*.ttc"}) filters.put(stack.UTF8(kind));
                return TinyFileDialogs.tinyfd_openFileDialog(title, "", filters.flip(), kinds, false);
            }
        }, Util.ioPool()).whenComplete((path, e) -> Minecraft.getInstance().execute(() -> {
            asking = false;
            if (e != null) screen.note(tr("font.nowindow", studio.sky().fonts.home().toString()).getString(), Ui.WARN);
            else if (path == null) screen.note("", Ui.SOFT);
            else add(List.of(Path.of(path)));
        }));
    }

    /** 导入这些文件，并换上最后一款。里面没有汉字的换到英文字体那边。 */
    void add(List<Path> files) {
        screen.note(tr("font.reading"));
        var fonts = studio.sky().fonts;
        CompletableFuture.supplyAsync(() -> {
            String last = null, trouble = null;
            for (Path file : files) {
                try {
                    last = fonts.add(file);
                } catch (IOException e) {
                    trouble = e.getMessage();
                }
            }
            return new String[] {last, trouble, last != null && fonts.han(last) ? "" : null};
        }, Util.ioPool()).thenAcceptAsync(done -> {
            if (done[0] != null) {
                studio.sky().refreshFonts();
                FontMenu to = latin || done[2] != null ? this : new FontMenu(studio, screen, true);
                to.use(new Choice(to.custom, done[0]));
            }
            if (done[1] != null) screen.note(done[1], Ui.WARN);
        }, Minecraft.getInstance());
    }
}
