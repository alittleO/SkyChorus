package dev.skychorus.client.gui;

import static dev.skychorus.client.gui.DeviceScreen.tr;

import dev.skychorus.client.play.Stage.Submission;
import dev.skychorus.common.library.Catalog.Paper;
import dev.skychorus.common.library.Catalog.Stage;
import dev.skychorus.common.library.LibraryAction;
import dev.skychorus.common.online.Sources;
import dev.skychorus.common.song.Song;
import java.util.ArrayList;
import java.util.List;
import net.minecraft.network.chat.Component;

/** 随身听的“投稿”页。先说清楚会交出去什么，再按一次才发。 */
final class SubmitRows {
    private final Studio studio;
    private final DeviceScreen screen;
    private final Runnable rebuild;
    /** 正在确认的那一首，和是不是只投歌词。 */
    private Submission asking;
    private boolean sending;

    SubmitRows(Studio studio, DeviceScreen screen, Runnable rebuild) {
        this.studio = studio;
        this.screen = screen;
        this.rebuild = rebuild;
    }

    void open() { studio.station().ask(new LibraryAction.Browse("")); }

    List<Row> rows() {
        var station = studio.station();
        List<Row> out = new ArrayList<>();
        if (!station.ready() || !station.submits()) {
            out.add(Row.note(() -> tr(station.ready() ? "submit.closed" : "submit.absent"), Ui.WARN));
            out.add(Row.note(() -> tr("submit.closed.how"), Ui.SOFT));
        } else if (!station.uploadReceipts()) {
            out.add(Row.note(() -> tr("submit.upgrade"), Ui.WARN));
        } else if (asking != null) {
            confirm(out);
        } else {
            Song mine = studio.stage().mine();
            var limits = station.limits();
            out.add(Row.note(() -> mine == null ? tr("submit.pick") : Component.literal(mine.stem()), mine == null ? Ui.SOFT : Ui.TEXT));
            out.add(Row.main(() -> tr(sending ? "submit.preparing" : "submit.song"), () -> ask(mine, false)).when(() -> mine != null && !sending));
            out.add(Row.button(() -> tr("submit.words"), () -> ask(mine, true)).when(() -> mine != null && !sending).hint(tr("submit.words.hint")));
            if (limits != null) out.add(Row.note(() -> tr("submit.limits", limits.songMiB(), limits.minutes(), limits.textKiB()), Ui.FAINT));
        }
        List<Paper> mine = station.catalog().mine();
        if (!mine.isEmpty()) out.add(Row.note(() -> tr("submit.mine"), Ui.FAINT));
        for (Paper p : mine) {
            out.add(Row.button(() -> tr("submit.withdraw", p.song().title(), tr(p.stage() == Stage.UPLOADING ? "submit.uploading" : "submit.pending")),
                    () -> {
                        studio.depot().withdraw(p.id());
                        station.ask(new LibraryAction.Withdraw(p.id()));
                    }).hint(tr("submit.withdraw.hint")));
        }
        return out;
    }

    private void confirm(List<Row> out) {
        var sheet = asking.parcel().song().sheet();
        List<String> what = new ArrayList<>();
        if (!asking.wordsOnly()) what.add(tr("submit.part.audio").getString());
        if (sheet.lyrics().present()) what.add(tr("submit.part.lyrics").getString());
        if (sheet.translation().present()) what.add(tr("submit.part.translation").getString());
        if (sheet.show().present()) what.add(tr("submit.part.show").getString());
        if (sheet.cover().present()) what.add(tr("submit.part.cover").getString());
        String title = asking.parcel().song().title();
        out.add(Row.note(() -> Component.literal(title), Ui.TEXT));
        out.add(Row.note(() -> tr("submit.sends", String.join(tr("list.comma").getString(), what)), Ui.TEXT));
        // 网上取来的要说清楚取自哪里。服主放行的域名会随曲库一起发来。
        String source = asking.parcel().source();
        if (!source.isEmpty() && !asking.wordsOnly()) {
            boolean allowed = Sources.allowed(studio.station().catalog().sources(), source);
            out.add(Row.note(() -> tr(allowed ? "submit.source" : "submit.source.closed", Sources.host(source)), allowed ? Ui.SOFT : Ui.WARN).hint(tr("submit.source.hint")));
        }
        for (int i = 1; i <= 3; i++) {
            String key = "submit.warn." + i;
            out.add(Row.note(() -> tr(key), i == 3 ? Ui.SOFT : Ui.WARN));
        }
        out.add(Row.main(() -> tr("submit.confirm"), this::send));
        out.add(Row.button(() -> tr("submit.cancel"), () -> { asking = null; rebuild.run(); }));
    }

    private void ask(Song song, boolean words) {
        if (sending || song == null) return;
        sending = true;
        rebuild.run();
        studio.stage().prepare(song, words, ready -> {
            sending = false;
            if (words && ready.parcel().song().sheet().parts().isEmpty()) screen.note(tr("submit.empty"));
            else asking = ready;
            rebuild.run();
        }, reason -> {
            sending = false;
            screen.note(reason, Ui.WARN);
            rebuild.run();
        });
    }

    private void send() {
        Submission submission = asking;
        if (submission == null) return;
        asking = null;
        if (studio.stage().submit(submission)) screen.note(tr("submit.sent", submission.parcel().song().title()));
        else screen.note(tr("submit.expired"));
        rebuild.run();
    }
}
