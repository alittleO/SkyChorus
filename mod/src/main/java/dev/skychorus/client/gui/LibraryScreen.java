package dev.skychorus.client.gui;

import static dev.skychorus.client.gui.Ui.FIELD_H;
import static dev.skychorus.client.gui.Ui.GAP;
import static dev.skychorus.client.gui.Ui.PAD;
import static dev.skychorus.client.gui.Ui.TIGHT;

import dev.skychorus.common.content.SkyContent;
import dev.skychorus.common.library.Catalog;
import dev.skychorus.common.library.LibraryAction;
import dev.skychorus.common.online.Sources;
import dev.skychorus.common.station.SongRef;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Objects;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.network.chat.Component;

/** 公共曲库。看有哪些歌、审核投稿、发布 server/inbox 里的歌。只有台长和管理员打得开。 */
final class LibraryScreen extends DeviceScreen {
    private enum Tab { TRACKS, PENDING, INBOX }
    private static Tab tab = Tab.TRACKS;

    /** 列表里的一行，三页各用一项。 */
    private record Item(Catalog.Entry track, Catalog.Paper paper, String file) {
        String id() { return track != null ? track.song().track() : paper != null ? paper.id() : file; }
        String title() { return track != null ? track.song().title() : paper != null ? paper.song().title() : file; }
        String side() { return track != null ? track.artist() : paper != null ? paper.by() : ""; }
    }

    private final Screen back;
    private String picked = "", search = "", reason = "";
    private ListPane<Item> list;
    private int version = -1;
    /** 下架要按两次。 */
    private boolean sure;

    LibraryScreen(Studio studio, Screen back) {
        super(tr("library"), studio, SkyContent.FLICKER.get().getDefaultInstance(), 448, 240);
        this.back = back;
        note(tr("library.hint"));
    }

    /** 闪烁仪和智子右上角的入口。有稿子等着时说出来。 */
    static void entrance(DeviceScreen from) {
        from.corner(80, tr("library"), () -> from.getMinecraft().setScreen(new LibraryScreen(from.studio, from)))
                .label(() -> from.studio.station().catalog().pending().isEmpty() ? tr("library") : tr("library.waiting", from.studio.station().catalog().pending().size()))
                .when(from.studio.station()::control);
    }

    @Override
    protected void build() {
        int y = body(), foot = foot(false), half = (int)(w * 0.48f), x = left + PAD, right = x + half + GAP, rightWidth = left + w - PAD - right, step = FIELD_H + TIGHT;
        corner(44, tr("library.back"), this::onClose);
        tabs(x, y, half, List.of(Tab.values()), t -> tr("tab." + t.name().toLowerCase(Locale.ROOT)), t -> tab == t, t -> {
            tab = t;
            pick("");
            rebuildWidgets();
        });
        search(x, y + step, half, tr("songs.search"), search, text -> {
            search = text;
            browse();
            show();
        });
        list = place(new ListPane<>(x, y + 2 * step, half, foot - y - 2 * step, 16, item -> item.id().equals(picked), (g, item, left, top, width, on) -> {
            int side = Math.min(font.width(item.side()), width / 3);
            Ui.clipped(g, font, item.side(), left + width - side, top + 4, side, Ui.FAINT);
            Ui.clipped(g, font, item.title(), left, top + 4, width - 8 - side, on ? Ui.MAIN : Ui.TEXT);
        }, item -> {
            pick(item.id());
            rebuildWidgets();
        }));

        List<Row> rows = new ArrayList<>();
        Item item = current();
        int tall = foot - y;
        if (item == null) {
            rows.add(Row.note(() -> tr("library.pick." + tab.name().toLowerCase(Locale.ROOT)), Ui.SOFT));
        } else {
            rows.add(Row.note(() -> Component.literal(item.title()), Ui.TEXT));
            if (item.track != null) {
                about(rows, item.track.song(), item.track.artist());
                rows.add(Row.note(() -> tr("library.version", item.track.versions(), item.track.song().track()), Ui.SOFT));
                rows.add(preview(item.track.song()));
                rows.add(Row.button(() -> tr(sure ? "library.retire.sure" : "library.retire"), () -> {
                    if (sure) ask(new LibraryAction.Retire(item.id()));
                    sure = !sure;
                }).hint(tr("library.retire.hint")));
            } else if (item.paper != null) {
                about(rows, item.paper.song(), item.paper.artist());
                rows.add(Row.note(() -> tr(item.paper.wordsOnly() ? "library.by.words" : "library.by", item.paper.by()), Ui.SOFT));
                // 只写出来给人看，不能点开。
                if (!item.paper.source().isEmpty()) rows.add(Row.note(() -> tr("library.source", Objects.requireNonNullElse(Sources.host(item.paper.source()), "?")), Ui.WARN).hint(Component.literal(item.paper.source())));
                rows.add(preview(item.paper.song()));
                rows.add(Row.main(() -> tr("library.approve"), () -> ask(new LibraryAction.Approve(item.id()))));
                rows.add(Row.button(() -> tr("library.reject"), () -> ask(new LibraryAction.Reject(item.id(), reason))).when(() -> !reason.isBlank()));
                tall -= step;
                input(right, foot - FIELD_H, rightWidth, tr("library.reason"), 200, reason, text -> reason = text);
            } else {
                rows.add(Row.main(() -> tr("library.publish"), () -> ask(new LibraryAction.Publish(item.file))));
            }
        }
        if (tab == Tab.INBOX) {
            rows.add(Row.button(() -> tr("library.publish.all"), () -> items().forEach(i -> ask(new LibraryAction.Publish(i.file)))).when(() -> !items().isEmpty()));
            rows.add(Row.button(() -> tr("walkman.reload"), this::browse));
        }
        place(new RowPane(right, y, rightWidth, tall, rows));
        browse();
        show();
    }

    private void about(List<Row> rows, SongRef song, String artist) {
        String about = (artist.isEmpty() ? "" : artist + " · ") + String.join(" · ", Ui.time(song.durationMs()), song.audio().type().toUpperCase(Locale.ROOT), Ui.size(song.size()));
        rows.add(Row.note(() -> Component.literal(about), Ui.SOFT));
        List<String> with = new ArrayList<>();
        if (song.sheet().lyrics().present()) with.add(tr("submit.part.lyrics").getString());
        if (song.sheet().translation().present()) with.add(tr("submit.part.translation").getString());
        if (song.sheet().show().present()) with.add(tr("submit.part.show").getString());
        if (song.sheet().cover().present()) with.add(tr("submit.part.cover").getString());
        rows.add(Row.note(() -> with.isEmpty() ? tr("library.sheet.none") : tr("library.sheet", String.join(tr("list.comma").getString(), with)), Ui.SOFT));
    }

    private Row preview(SongRef song) { return Row.button(() -> tr("library.preview"), () -> studio.stage().preview(song, say())).hint(tr("library.preview.hint")); }

    private void pick(String id) {
        picked = id;
        reason = "";
        sure = false;
    }

    private void ask(LibraryAction action) { studio.station().ask(action); }
    private void browse() { ask(new LibraryAction.Browse(tab == Tab.TRACKS ? search : "")); }

    private List<Item> items() {
        Catalog c = studio.station().catalog();
        String wanted = search.strip().toLowerCase(Locale.ROOT);
        List<Item> all = switch (tab) {
            case TRACKS -> c.tracks().stream().map(e -> new Item(e, null, null)).toList();
            case PENDING -> c.pending().stream().map(p -> new Item(null, p, null)).toList();
            case INBOX -> c.inbox().stream().map(f -> new Item(null, null, f)).toList();
        };
        return all.stream().filter(i -> (i.title() + " " + i.side()).toLowerCase(Locale.ROOT).contains(wanted)).toList();
    }

    private Item current() { return items().stream().filter(i -> i.id().equals(picked)).findFirst().orElse(null); }

    private void show() {
        list.empty(tr("library.empty." + tab.name().toLowerCase(Locale.ROOT)));
        list.rows(items());
    }

    @Override
    protected String headline() {
        Catalog c = studio.station().catalog();
        return tr("library.count", c.total(), c.pending().size(), c.inbox().size()).getString();
    }

    @Override
    public void tick() {
        if (version == studio.station().version()) return;
        version = studio.station().version();
        // 正在写原因时，只要这份稿子还在就不去动输入框。
        if (!picked.isEmpty() && current() == null) {
            pick("");
            rebuildWidgets();
        }
        show();
    }

    @Override
    public void onClose() { minecraft.setScreen(back); }
}
