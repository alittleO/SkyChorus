package dev.skychorus.client.gui;

import static dev.skychorus.client.gui.DeviceScreen.tr;
import static dev.skychorus.client.gui.Ui.PAD;

import dev.skychorus.client.gui.Shapes.Icon;
import dev.skychorus.common.station.Action;
import dev.skychorus.common.station.Broadcast;
import java.util.function.BooleanSupplier;
import java.util.function.Supplier;
import net.minecraft.network.chat.Component;

/** 宇宙闪烁仪和智子底部的一条：这个频道正在广播什么，暂停、停止和拖动。 */
final class AirBar {
    /** 两个按钮占去的宽度，右边是歌名和进度。 */
    static final int LEAD = 60;

    private AirBar() {}

    /**
     * @param now   这个频道此刻的广播，没有时给 null
     * @param idle  没有广播时说什么
     * @param ready 选好了歌、随时可以开播时给歌名，否则给 null。这时播放键就是开播
     * @param start 开播
     */
    static void build(DeviceScreen screen, Supplier<String> channel, Supplier<Broadcast> now, Supplier<Component> idle, Supplier<String> ready, Runnable start) {
        var station = screen.studio.station();
        transport(screen, () -> {
            Broadcast b = now.get();
            if (b != null) station.send(new Action.Hold(channel.get(), !b.paused()));
            else if (ready.get() != null) start.run();
        }, () -> now.get() != null && !now.get().paused(), () -> now.get() != null && station.control() || ready.get() != null,
                () -> station.send(new Action.Cease(channel.get())), () -> now.get() != null && station.control());
        int x = screen.left + PAD + LEAD, w = screen.w - 2 * PAD - LEAD, bar = screen.bar();
        screen.place(new Scrubber(x, bar + 14, w, () -> now.get() == null ? 0 : station.positionOf(now.get()), () -> now.get() == null ? 0 : now.get().song().durationMs(),
                () -> now.get() != null && station.control(), ms -> station.send(new Action.Seek(channel.get(), Math.round(ms)))));
        screen.only((g, mx, my, p) -> {
            Broadcast b = now.get();
            String chosen = b == null ? ready.get() : null;
            Component text = b != null ? tr(b.paused() ? "air.paused" : "air.playing", b.song().title()) : chosen != null ? tr("air.ready", chosen) : idle.get();
            if (b != null) Ui.dot(g, x + 3, bar + 7, 5, b.paused() ? Ui.WARN : Ui.GOOD);
            Ui.clipped(g, Ui.font(), text.getString(), b == null ? x : x + 11, bar + 3, w - 11, b == null && chosen == null ? Ui.SOFT : Ui.TEXT);
        });
    }

    /** 播放和停止两个按钮，三个界面里都在同一处。 */
    static void transport(DeviceScreen screen, Runnable play, BooleanSupplier playing, BooleanSupplier playable, Runnable stop, BooleanSupplier stoppable) {
        int x = screen.left + PAD, bar = screen.bar();
        screen.button(x, bar + 1, 24, tr("play"), play).tall(24).icon(() -> playing.getAsBoolean() ? Icon.PAUSE : Icon.PLAY).when(playable);
        screen.button(x + 28, bar + 1, 24, tr("stop"), stop).tall(24).icon(() -> Icon.STOP).when(stoppable);
    }
}
