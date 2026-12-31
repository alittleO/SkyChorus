package dev.skychorus.client.gui;

import static dev.skychorus.client.gui.DeviceScreen.tr;
import static dev.skychorus.client.gui.Ui.FIELD_H;
import static dev.skychorus.client.gui.Ui.TIGHT;

import dev.skychorus.common.library.Catalog;
import dev.skychorus.common.library.LibraryAction;
import dev.skychorus.common.song.Song;
import dev.skychorus.common.station.SongRef;
import java.util.List;
import java.util.Locale;
import java.util.function.Consumer;
import java.util.function.Predicate;
import net.minecraft.client.Minecraft;
import net.minecraft.network.chat.Component;

/** 选歌的一栏：上面搜索，下面列表。随身听里只有自己的歌，开播时还可以换到公共曲库。 */
final class SongShelf {
    /** 自己收件箱里的一首，或公共曲库里的一首，两者恰有一个不为 null。 */
    record Pick(Song own, Catalog.Entry entry) {
        String title() { return own != null ? own.stem() : entry.song().title(); }
        private String searched() { return own != null ? own.stem() : entry.song().title() + " " + entry.artist(); }
        private boolean lyrics() { return own != null ? own.lyrics() != null : entry.song().sheet().lyrics().present(); }
        private boolean translation() { return own != null ? own.translation() != null : entry.song().sheet().translation().present(); }

        /** 曲库换了新版本以后，仍然认得是同一首。 */
        boolean same(Pick other) {
            return other != null && (own != null ? own.equals(other.own) : other.entry != null && entry.song().track().equals(other.entry.song().track()));
        }
    }

    /** 关掉界面再打开，选好的来源还在。为 null 时自己开的世界看自己的歌，别人的服务器看公共曲库。 */
    private static Boolean library;

    private final Studio studio;
    private final boolean both;
    private List<Song> all = List.of();
    private boolean read;
    private String search = "", problem;
    private ListPane<Pick> pane;
    private double scroll;
    private int version;

    /** @param both 能不能换到公共曲库 */
    SongShelf(Studio studio, boolean both) {
        this.studio = studio;
        this.both = both;
        if (library == null) library = !Minecraft.getInstance().hasSingleplayerServer();
        reload();
    }

    /** 收件箱里的全部歌，不管此刻搜着什么。 */
    List<Song> mine() { return all; }

    private boolean shared() { return both && library; }

    /** @param lit 哪一首亮着 */
    void build(DeviceScreen screen, int x, int y, int w, int h, Predicate<Pick> lit, Consumer<Pick> pick) {
        if (both) {
            screen.tabs(x, y, w, List.of(false, true), on -> tr(on ? "songs.library" : "songs.mine"), on -> library == on, on -> {
                library = on;
                if (on) browse();
                pane.scroll(0);
                show();
            });
            y += FIELD_H + TIGHT;
            h -= FIELD_H + TIGHT;
        }
        screen.search(x, y, w, tr("songs.search"), search, text -> {
            search = text;
            if (shared()) browse();
            show();
        });
        if (pane != null) scroll = pane.scroll();
        var font = Ui.font();
        pane = screen.place(new ListPane<>(x, y + FIELD_H + TIGHT, w, h - FIELD_H - TIGHT, 16, lit, (g, song, left, top, width, on) -> {
            String tags = (song.lyrics() ? tr("songs.tag.lyrics").getString() : "") + (song.translation() ? " " + tr("songs.tag.translation").getString() : "");
            int room = font.width(tags);
            g.drawString(font, tags, left + width - room, top + 4, Ui.FAINT, false);
            int used = Ui.clipped(g, font, song.title(), left, top + 4, width - 8 - room, on ? Ui.MAIN : Ui.TEXT);
            int rest = width - 16 - room - used;
            if (song.entry() != null && rest > 24) Ui.clipped(g, font, song.entry().artist(), left + 8 + used, top + 4, rest, Ui.FAINT);
        }, pick));
        if (shared()) browse();
        show();
        pane.scroll(scroll);
    }

    private void browse() { studio.station().ask(new LibraryAction.Browse(search)); }

    void reload() {
        studio.stage().songs(list -> {
            all = list;
            read = true;
            problem = null;
            show();
        }, reason -> {
            read = true;
            problem = reason;
            show();
        });
    }

    /** 每个客户端刻走一次。曲库有变化就换上新的。 */
    void tick() {
        if (version == studio.station().version()) return;
        version = studio.station().version();
        if (shared()) show();
    }

    private void show() {
        if (pane == null) return;
        String wanted = search.strip().toLowerCase(Locale.ROOT);
        List<Pick> rows = shared() ? studio.station().catalog().tracks().stream().map(e -> new Pick(null, e)).toList()
                : all.stream().map(s -> new Pick(s, null)).toList();
        pane.empty(shared() ? tr(rows.isEmpty() && wanted.isEmpty() ? "songs.library.empty" : "songs.none")
                : problem != null ? Component.literal(problem) : tr(!read ? "songs.reading" : all.isEmpty() ? "songs.empty" : "songs.none"));
        pane.rows(rows.stream().filter(p -> p.searched().toLowerCase(Locale.ROOT).contains(wanted)).toList());
    }

    /** 开播要用的信息。曲库里的只报编号，由服务端补全；自己的要先算摘要。 */
    void describe(Pick pick, Consumer<SongRef> then, Consumer<String> failed) {
        if (pick.own() != null) studio.stage().describe(pick.own(), then, failed);
        else then.accept(SongRef.track(pick.entry().song().track(), pick.title()));
    }
}
