package dev.skychorus.client.gui;

import dev.skychorus.client.depot.Depot;
import java.util.function.Supplier;
import net.minecraft.client.DeltaTracker;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.Font;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.gui.LayeredDraw;

/** 正在接收广播里的歌，或者正从网上取歌时，左上角一行小字和一条细线。很快就收完的不打扰。 */
public final class FetchLayer implements LayeredDraw.Layer {
    private static final long QUIET = 500_000_000L;
    private static final int WIDTH = 128;
    private final Supplier<Depot.Progress> progress;
    private String title;
    private long since;

    public FetchLayer(Supplier<Depot.Progress> progress) { this.progress = progress; }

    @Override
    public void render(GuiGraphics g, DeltaTracker delta) {
        Depot.Progress p = progress.get();
        long now = System.nanoTime();
        if (p == null) {
            title = null;
            return;
        }
        if (!p.title().equals(title)) {
            title = p.title();
            since = now;
        }
        Minecraft mc = Minecraft.getInstance();
        if (now - since < QUIET || mc.options.hideGui || mc.getDebugOverlay().showDebugScreen()) return;
        Font font = Ui.font();
        int x = 14, y = 14;
        String percent = Math.round(p.part() * 100) + "%";
        int room = font.width("100%");
        Shapes.round(g, x - 8, y - 6, WIDTH + 16, 27, Ui.R_CARD, Ui.PANEL);
        Ui.clipped(g, font, DeviceScreen.tr("fetch", p.title()).getString(), x, y, WIDTH - room - 6, Ui.TEXT);
        g.drawString(font, percent, x + WIDTH - font.width(percent), y, Ui.SOFT, false);
        Ui.line(g, x, y + 14, WIDTH, p.part(), Ui.MAIN);
    }
}
