package dev.skychorus.client.gui;

import static dev.skychorus.client.gui.DeviceScreen.tr;
import static dev.skychorus.client.gui.Ui.FIELD_H;
import static dev.skychorus.client.gui.Ui.TIGHT;

import dev.skychorus.client.depot.Depot.Progress;
import dev.skychorus.client.online.OnlineSong;
import dev.skychorus.client.online.OnlineSource.Page;
import dev.skychorus.common.online.OnlineLink.Site;
import dev.skychorus.common.song.Song;
import java.util.List;
import net.minecraft.client.gui.components.EditBox;
import net.minecraft.network.chat.Component;
import org.lwjgl.glfw.GLFW;

/** 随身听的“在线”一栏：贴链接或搜索，点一首就取来放。只在按下“找”或回车时才联网，打字时不会。 */
final class OnlineShelf {
    private static final int SITE = 40, FIND = 26, LONGEST = 2000;
    /** 关掉界面再打开，找到的还在。 */
    private static String typed = "";
    private static Site site = Site.NETEASE;
    private static Page page;
    private static double scroll;

    private final Studio studio;
    private final DeviceScreen screen;
    private final Runnable saved;
    private EditBox box;
    private ListPane<OnlineSong> list;
    private Component empty = tr("online.empty");
    private Song of;
    private String playing = "";

    /** @param saved 存进收件箱以后叫一次 */
    OnlineShelf(Studio studio, DeviceScreen screen, Runnable saved) {
        this.studio = studio;
        this.screen = screen;
        this.saved = saved;
    }

    void build(int x, int y, int w, int h) {
        // 英文的名字长一些，按钮跟着放宽。
        int wide = Math.max(SITE, 10 + Math.max(Ui.font().width(tr("online.site.netease")), Ui.font().width(tr("online.site.qq"))));
        box = screen.input(x, y, w - wide - FIND - 2 * TIGHT, tr("online.type"), LONGEST, typed, text -> typed = text);
        screen.button(x + w - FIND - TIGHT - wide, y, wide, Component.empty(), () -> site = site == Site.NETEASE ? Site.QQ : Site.NETEASE)
                .label(() -> tr("online.site." + (site == Site.QQ ? "qq" : "netease")));
        screen.button(x + w - FIND, y, FIND, tr("online.find"), this::find);
        if (list != null) scroll = list.scroll();
        var font = Ui.font();
        int step = FIELD_H + TIGHT;
        list = screen.place(new ListPane<>(x, y + step, w, h - 2 * step, 16, s -> s.link().equals(playing()), (g, s, left, top, width, on) -> {
            String side = side(s);
            int room = font.width(side);
            g.drawString(font, side, left + width - room, top + 4, s.bar() != null ? Ui.WARN & 0xB0FFFFFF : Ui.FAINT, false);
            int used = Ui.clipped(g, font, s.title(), left, top + 4, width - 8 - room, on ? Ui.MAIN : s.bar() != null ? Ui.FAINT : Ui.TEXT), rest = width - 16 - room - used;
            if (rest > 24) Ui.clipped(g, font, s.artist(), left + 8 + used, top + 4, rest, Ui.FAINT);
        }, s -> studio.stage().play(s, page.list(), screen.say())));
        screen.button(x, y + h - FIELD_H, w, tr("online.save"), () -> studio.stage().keep(screen.say(), saved)).when(() -> studio.online().cache().holds(studio.stage().mine()));
        show();
        list.scroll(scroll);
    }

    /** 右边写时长，正在取的写到了几成，放不了的写原因。 */
    private String side(OnlineSong s) {
        OnlineSong busy = studio.online().busy();
        if (busy != null && busy.link().equals(s.link())) {
            Progress p = studio.online().progress();
            return p == null ? "…" : Math.round(p.part() * 100) + "%";
        }
        return s.bar() != null ? s.bar().tag() : s.durationMs() > 0 ? Ui.time(s.durationMs()) : "";
    }

    /** 正在放的那首在线歌的网址。换歌时才去看一次缓存里的说明。 */
    private String playing() {
        Song now = studio.stage().mine();
        if (now != of) {
            of = now;
            var about = studio.online().cache().about(now);
            playing = about == null ? "" : about.link();
        }
        return playing;
    }

    private void find() {
        if (typed.isBlank()) return;
        page = null;
        empty = tr("online.finding");
        show();
        studio.online().find(typed, site, found -> {
            page = found;
            scroll = 0;
            empty = tr("online.none");
            show();
            list.scroll(0);
            if (!found.songs().isEmpty()) screen.note(found.title().isEmpty() ? tr("online.found", found.songs().size()) : tr("online.list", found.title(), found.songs().size()));
        }, reason -> {
            empty = Component.literal(reason);
            show();
        });
    }

    private void show() {
        list.empty(empty);
        list.rows(page == null ? List.of() : page.songs());
    }

    /** 在输入框里按回车就是找。 */
    boolean key(int key) {
        if (box == null || !box.isFocused() || key != GLFW.GLFW_KEY_ENTER && key != GLFW.GLFW_KEY_KP_ENTER) return false;
        find();
        return true;
    }
}
