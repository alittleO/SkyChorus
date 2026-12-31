package dev.skychorus.client.gui;

import java.util.function.BooleanSupplier;
import java.util.function.DoubleConsumer;
import java.util.function.DoubleSupplier;
import net.minecraft.client.gui.Font;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.gui.components.AbstractWidget;
import net.minecraft.client.gui.narration.NarrationElementOutput;
import net.minecraft.network.chat.Component;

/** 播放进度。拖动时只移动把手，松手才跳过去。 */
final class Scrubber extends AbstractWidget {
    /** 放到了几成。没有歌时为 -1。 */
    float part() {
        double total = duration.getAsDouble();
        return total <= 0 ? -1 : (float)Math.clamp(held >= 0 ? held : position.getAsDouble() / total, 0, 1);
    }

    /** 那一点此刻在哪里。面板上的落日跟着它。 */
    float sunX() { return from() + (to() - from()) * Math.max(0, part()); }
    float sunY() { return getY() + 6; }

    /** 两头的时间各占多宽。数字等宽，走动时不会晃。 */
    private static final int TIME = 28;
    private final DoubleSupplier position, duration;
    private final BooleanSupplier usable;
    private final DoubleConsumer seek;
    private double held = -1;

    Scrubber(int x, int y, int w, DoubleSupplier position, DoubleSupplier duration, BooleanSupplier usable, DoubleConsumer seek) {
        super(x, y, w, 12, Component.empty());
        this.position = position;
        this.duration = duration;
        this.usable = usable;
        this.seek = seek;
    }

    @Override
    protected void renderWidget(GuiGraphics g, int mouseX, int mouseY, float partial) {
        Font font = Ui.font();
        double total = duration.getAsDouble(), now = held >= 0 ? held * total : total > 0 ? Math.min(position.getAsDouble(), total) : position.getAsDouble();
        boolean any = total > 0, on = usable.getAsBoolean() && any;
        float part = any ? (float)(now / total) : 0;
        // 电脑播放器有时不说全长，那就只显示走到了哪里。
        String left = Ui.time(now), right = !any && now > 0 ? "--:--" : Ui.time(total);
        g.drawString(font, left, getX(), getY() + 2, any ? Ui.SOFT : Ui.FAINT, false);
        g.drawString(font, right, getX() + width - font.width(right), getY() + 2, any ? Ui.SOFT : Ui.FAINT, false);
        Ui.line(g, from(), getY() + 6, to() - from(), part, Ui.MAIN);
        // 落日。越到后面越白，最后像月亮。
        if (any) Ui.dot(g, sunX(), sunY(), on && (isHovered() || held >= 0) ? 8 : 6, Dusk.mix(0xFFF4F1FF, 0xFFFFD0AE, Dusk.light()));
    }

    private int from() { return getX() + TIME; }
    private int to() { return getX() + width - TIME; }

    private void hold(double mouseX) { held = Math.clamp((mouseX - from()) / (to() - from()), 0, 1); }

    @Override public void onClick(double mouseX, double mouseY) { if (usable.getAsBoolean() && duration.getAsDouble() > 0) hold(mouseX); }
    @Override protected void onDrag(double mouseX, double mouseY, double dx, double dy) { if (held >= 0) hold(mouseX); }

    @Override
    public void onRelease(double mouseX, double mouseY) {
        if (held >= 0) seek.accept(held * duration.getAsDouble());
        held = -1;
    }

    @Override
    protected void updateWidgetNarration(NarrationElementOutput out) {}
}
