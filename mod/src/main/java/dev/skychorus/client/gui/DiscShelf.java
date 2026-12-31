package dev.skychorus.client.gui;

import static dev.skychorus.client.gui.DeviceScreen.tr;
import static dev.skychorus.client.gui.Ui.FIELD_H;
import static dev.skychorus.client.gui.Ui.TIGHT;

import dev.skychorus.client.compat.NetMusicDiscs;
import dev.skychorus.client.compat.NetMusicDiscs.Disc;
import java.io.IOException;
import java.util.ArrayList;
import java.util.List;
import net.minecraft.client.Minecraft;

/** 随身听的“唱片”一栏，装了 NetMusic 才有：身上的唱片，和它自己歌单里的歌。 */
final class DiscShelf {
    private final Studio studio;
    private final DeviceScreen screen;
    private List<Disc> all = List.of();
    /** 点过一次、等着再点一次确认的那张。 */
    private Disc asked;
    private ListPane<Disc> list;

    DiscShelf(Studio studio, DeviceScreen screen) {
        this.studio = studio;
        this.screen = screen;
    }

    void build(int x, int y, int w, int h) {
        var font = Ui.font();
        list = screen.place(new ListPane<>(x, y, w, h - FIELD_H - TIGHT, 16, d -> d.equals(asked), (g, d, left, top, width, on) -> {
            String side = tr(d.refuse() != null ? "disc.file" : d.listed() ? "disc.listed" : "disc.held").getString();
            int room = font.width(side);
            g.drawString(font, side, left + width - room, top + 4, Ui.FAINT, false);
            int used = Ui.clipped(g, font, d.song().title(), left, top + 4, width - 8 - room, d.refuse() != null ? Ui.FAINT : on ? Ui.MAIN : Ui.TEXT), rest = width - 16 - room - used;
            if (rest > 24) Ui.clipped(g, font, d.song().artist(), left + 8 + used, top + 4, rest, Ui.FAINT);
        }, this::pick));
        screen.button(x, y + h - FIELD_H, w, tr("disc.reload"), this::reload);
        reload();
    }

    private void reload() {
        asked = null;
        var mc = Minecraft.getInstance();
        List<Disc> found = new ArrayList<>(NetMusicDiscs.carried(mc.player));
        try {
            found.addAll(NetMusicDiscs.listed(mc.gameDirectory.toPath()));
        } catch (IOException e) {
            screen.note(e.getMessage(), Ui.WARN);
        }
        all = found;
        list.empty(tr("disc.empty"));
        list.rows(all);
    }

    private void pick(Disc d) {
        if (d.refuse() != null) {
            screen.note(d.refuse(), Ui.WARN);
        } else if (d.host() != null && !d.equals(asked)) {
            // 唱片可能是别人给的，连到陌生网站以前先说清楚。
            asked = d;
            screen.note(tr("disc.sure", d.host()).getString(), Ui.WARN);
        } else {
            asked = null;
            studio.stage().play(d.song(), NetMusicDiscs.list(all, d), screen.say());
        }
    }
}
