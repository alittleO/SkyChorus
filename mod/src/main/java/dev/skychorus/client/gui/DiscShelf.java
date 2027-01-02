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
import net.minecraft.network.chat.Component;

/** 随身听的“唱片”一栏，装了 NetMusic 才有：跟着附近的唱片机，放身上的唱片和它歌单里的歌，把在线歌刻进空白唱片。 */
final class DiscShelf {
    private final Studio studio;
    private final DeviceScreen screen;
    private final SettingRows rows;
    /** 跟着唱片机的那两行有多高。 */
    private static final int FOLLOW = 40;
    private List<Disc> all = List.of(), held = List.of();
    private int ticks;
    /** 点过一次、等着再点一次确认的那张。 */
    private Disc asked;
    private ListPane<Disc> list;

    DiscShelf(Studio studio, DeviceScreen screen, SettingRows rows) {
        this.studio = studio;
        this.screen = screen;
        this.rows = rows;
    }

    void build(int x, int y, int w, int h) {
        var font = Ui.font();
        screen.place(new RowPane(x, y, w, FOLLOW, List.of(rows.of(studio.config().netMusic).hint(tr("disc.follow.hint")), Row.note(this::near, Ui.SOFT))));
        int from = y + FOLLOW + TIGHT;
        list = screen.place(new ListPane<>(x, from, w, y + h - FIELD_H - TIGHT - from, 16, d -> d.equals(asked), (g, d, left, top, width, on) -> {
            String side = tr(d.refuse() != null ? "disc.file" : d.listed() ? "disc.listed" : "disc.held").getString();
            int room = font.width(side);
            g.drawString(font, side, left + width - room, top + 4, Ui.FAINT, false);
            int used = Ui.clipped(g, font, d.song().title(), left, top + 4, width - 8 - room, d.refuse() != null ? Ui.FAINT : on ? Ui.MAIN : Ui.TEXT), rest = width - 16 - room - used;
            if (rest > 24) Ui.clipped(g, font, d.song().artist(), left + 8 + used, top + 4, rest, Ui.FAINT);
        }, this::pick));
        int each = (w - TIGHT) / 2;
        screen.button(x, y + h - FIELD_H, each, tr("disc.reload"), this::reload);
        screen.button(x + w - each, y + h - FIELD_H, each, tr("disc.burn"), () -> studio.stage().burn(screen.say())).when(() -> studio.stage().mine() != null);
        reload();
    }

    /** 附近的唱片机放得怎么样。放的是什么，底下的播放条写着。 */
    private Component near() {
        if (!studio.config().netMusic.get()) return tr("disc.follow.off");
        var discs = studio.stage().discs();
        if (!studio.stage().onDisc()) return tr(!discs.near() ? "disc.follow.none" : discs.dismissed() ? "disc.follow.dismissed" : "disc.follow.waiting");
        if (studio.words().searching()) return tr("desktop.searching");
        var track = studio.program().track();
        return track.lyrics().lines().isEmpty() ? tr("walkman.lyrics.none") : tr("walkman.lyrics.from", track.origin(), track.lyrics().lines().size());
    }

    private void reload() {
        asked = null;
        var mc = Minecraft.getInstance();
        held = NetMusicDiscs.carried(mc.player);
        List<Disc> found = new ArrayList<>(held);
        try {
            found.addAll(NetMusicDiscs.listed(mc.gameDirectory.toPath()));
        } catch (IOException e) {
            screen.note(e.getMessage(), Ui.WARN);
        }
        all = found;
        list.empty(tr("disc.empty"));
        list.rows(all);
    }

    /** 刻好一张、捡起或丢掉唱片时，单子自己跟着变。 */
    void tick() { if (++ticks % 10 == 0 && !held.equals(NetMusicDiscs.carried(Minecraft.getInstance().player))) reload(); }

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
