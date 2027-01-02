package dev.skychorus.client.gui;

import static dev.skychorus.client.gui.DeviceScreen.tr;

import dev.skychorus.client.desktop.Desktop;
import dev.skychorus.client.desktop.Desktop.Player;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.network.chat.Component;

/** 随身听的“电脑”一栏：跟随电脑上的播放器。声音在那边，这里只管天空。 */
final class DesktopRows {
    private static final int STEP = 100, FAST = 500;
    private final Studio studio;
    private final DeviceScreen screen;
    private final SettingRows rows;

    DesktopRows(Studio studio, DeviceScreen screen, SettingRows rows) {
        this.studio = studio;
        this.screen = screen;
        this.rows = rows;
    }

    /** 哪几行该出现，全看这几样。变了才重排。 */
    Object state() {
        Desktop d = studio.desktop();
        return Arrays.asList(d.on(), d.trouble(), d.ready(), d.player(), d.track() != null, d.guessed(), d.lost(), d.browser());
    }

    List<Row> rows(int w) {
        Desktop d = studio.desktop();
        List<Row> out = new ArrayList<>();
        out.add(Row.toggle(tr("desktop.follow"), d::on, on -> studio.stage().follow(on, screen.say())).when(() -> Desktop.unsupported() == null));
        if (Desktop.unsupported() != null) {
            Row.words(out, tr("desktop.windows"), Ui.WARN, w);
            return out;
        }
        if (!d.on()) {
            Row.words(out, tr("desktop.about"), Ui.SOFT, w);
            Row.words(out, tr("desktop.about.privacy"), Ui.FAINT, w);
            return out;
        }
        out.add(Row.menu(tr("desktop.player"), () -> new Dropdown.Entry(chosen()), this::choose));
        if (d.trouble() != null) {
            Row.words(out, Component.literal(d.trouble()), Ui.WARN, w);
            return out;
        }
        if (d.track() == null) {
            Row.words(out, tr(d.ready() ? "desktop.waiting" : "desktop.looking"), Ui.SOFT, w);
            return out;
        }
        out.add(Row.note(() -> tr(d.paused() ? "desktop.paused" : "desktop.playing", d.player() == null ? "" : d.player()), Ui.TEXT));
        out.add(Row.note(this::words, Ui.SOFT));
        out.add(Row.step(tr("desktop.offset"), () -> offset(d.offset()), way -> d.offset(d.offset() + way * (Screen.hasShiftDown() ? FAST : STEP))).hint(tr("desktop.offset.hint")));
        out.add(Row.button(() -> tr("desktop.words"), () -> studio.words().fetch(screen.say())).when(() -> studio.stage().onDesktop() && !studio.words().searching()));
        if (d.browser()) out.add(rows.of(studio.config().desktopWeb).hint(tr("desktop.web.hint")));
        if (d.guessed()) {
            Row.words(out, tr(d.lost() ? "desktop.lost" : "desktop.guessed"), d.lost() ? Ui.WARN : Ui.FAINT, w);
            out.add(Row.button(() -> tr("desktop.start"), () -> d.at(0)).hint(tr("desktop.start.hint")));
        }
        return out;
    }

    private Component words() {
        var track = studio.desktop().track();
        if (track == null) return Component.empty();
        if (!track.lyrics().lines().isEmpty()) return tr("walkman.lyrics.from", track.origin(), track.lyrics().lines().size());
        return tr(studio.words().searching() ? "desktop.searching" : studio.desktop().searchable() ? "walkman.lyrics.none" : "desktop.web.off");
    }

    private static Component offset(int ms) { return ms == 0 ? tr("desktop.offset.none") : tr(ms > 0 ? "desktop.offset.early" : "desktop.offset.late", "%.1f".formatted(Math.abs(ms) / 1000.0)); }

    private Component chosen() {
        String app = studio.config().desktopPlayer.get();
        if (app.isEmpty()) return tr("desktop.auto");
        return Component.literal(studio.desktop().players().stream().filter(p -> p.app().equalsIgnoreCase(app)).map(Player::name).findFirst().orElse(app));
    }

    private void choose(Dropdown.Anchor at) {
        var setting = studio.config().desktopPlayer;
        List<String> apps = new ArrayList<>(List.of(""));
        List<Dropdown.Entry> names = new ArrayList<>(List.of(new Dropdown.Entry(tr("desktop.auto"))));
        int now = 0;
        for (Player p : studio.desktop().players()) {
            if (p.app().equalsIgnoreCase(setting.get())) now = apps.size();
            names.add(new Dropdown.Entry(Component.literal(p.name()), null, apps.size() == 1));
            apps.add(p.app());
        }
        screen.drop(at, names, now, i -> setting.set(apps.get(i)));
    }
}
