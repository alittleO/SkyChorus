package dev.skychorus.client.sky;

import net.minecraft.client.DeltaTracker;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.gui.LayeredDraw;
import net.minecraft.network.chat.Component;
import net.minecraft.network.chat.Style;

/** 手动选择的小字幕。不会自动顶替天空层。 */
public final class SubtitleLayer implements LayeredDraw.Layer {
    private final SkyRenderer sky;

    public SubtitleLayer(SkyRenderer sky) { this.sky = sky; }

    @Override
    public void render(GuiGraphics graphics, DeltaTracker delta) {
        Minecraft mc = Minecraft.getInstance();
        String line = sky.subtitle();
        if (line == null || mc.options.hideGui) return;
        var rows = mc.font.getSplitter().splitLines(line, graphics.guiWidth() * 4 / 5, Style.EMPTY);
        // 最后一行在快捷栏提示文字上方，不挡准星。
        int y = graphics.guiHeight() - 88 - (rows.size() - 1) * (mc.font.lineHeight + 2);
        for (var row : rows) {
            Component text = Component.literal(row.getString());
            int width = mc.font.width(text);
            graphics.drawStringWithBackdrop(mc.font, text, (graphics.guiWidth() - width) / 2, y, width, 0xFFFFF2E2);
            y += mc.font.lineHeight + 2;
        }
    }
}
