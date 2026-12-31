package dev.skychorus.client.gui;

import java.util.List;
import java.util.function.Consumer;
import java.util.function.Predicate;
import net.minecraft.client.gui.Font;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.gui.components.AbstractWidget;
import net.minecraft.client.gui.narration.NarrationElementOutput;
import net.minecraft.network.chat.Component;

/** 能滚动的列表。选中和指着的底色在这里画，行里的内容由使用者决定。 */
final class ListPane<T> extends AbstractWidget {
    /** x 和 w 已经让开了左右的边距。 */
    interface Painter<T> { void paint(GuiGraphics g, T row, int x, int y, int w, boolean on); }

    private static final int EDGE = 4, INSIDE = 6;
    private final int rowHeight;
    private final Predicate<T> lit;
    private final Painter<T> painter;
    private final Consumer<T> pick;
    private Component empty = Component.empty();
    private List<T> rows = List.of();
    private double scroll;
    private boolean bar;

    ListPane(int x, int y, int w, int h, int rowHeight, Predicate<T> lit, Painter<T> painter, Consumer<T> pick) {
        super(x, y, w, h, Component.empty());
        this.rowHeight = rowHeight;
        this.lit = lit;
        this.painter = painter;
        this.pick = pick;
    }

    void rows(List<T> next) {
        rows = next;
        scroll(scroll);
    }

    /** 列表为空时说一句话。 */
    void empty(Component text) { empty = text; }

    double scroll() { return scroll; }
    void scroll(double to) { scroll = Math.clamp(to, 0, Math.max(0, all() - room())); }
    private int all() { return rows.size() * rowHeight; }
    private int room() { return height - 2 * EDGE; }
    private boolean longer() { return all() > room(); }

    private int at(double mouseX, double mouseY) {
        if (!isMouseOver(mouseX, mouseY) || mouseY < getY() + EDGE || mouseY >= getY() + height - EDGE) return -1;
        int i = (int)((mouseY - getY() - EDGE + scroll) / rowHeight);
        return i < rows.size() ? i : -1;
    }

    @Override
    protected void renderWidget(GuiGraphics g, int mouseX, int mouseY, float partial) {
        Ui.card(g, getX(), getY(), width, height);
        Font font = Ui.font();
        if (rows.isEmpty()) {
            int y = getY() + 9;
            for (var line : Ui.wrap(font, empty.getString(), width - 20)) {
                g.drawString(font, line, getX() + 10, y, Ui.SOFT, false);
                y += 12;
            }
            return;
        }
        int x = getX() + EDGE, w = width - 2 * EDGE - (longer() ? 2 : 0), under = at(mouseX, mouseY);
        g.enableScissor(getX(), getY() + EDGE, getX() + width, getY() + height - EDGE);
        for (int i = (int)(scroll / rowHeight); i < rows.size() && i * rowHeight - scroll < room(); i++) {
            int y = getY() + EDGE + (int)Math.round(i * rowHeight - scroll);
            boolean on = lit.test(rows.get(i));
            if (on || i == under) Shapes.round(g, x, y, w, rowHeight, Ui.R_FIELD, on ? Ui.PICKED : Ui.HOVER);
            painter.paint(g, rows.get(i), x + INSIDE, y, w - 2 * INSIDE, on);
        }
        g.disableScissor();
        if (longer()) Ui.scrollbar(g, getX() + width, getY() + 6, height - 12, scroll / all(), room() / (double)all());
    }

    @Override
    public void onClick(double mouseX, double mouseY) {
        bar = longer() && mouseX >= getX() + width - 6;
        if (bar) return;
        int i = at(mouseX, mouseY);
        if (i >= 0) pick.accept(rows.get(i));
    }

    @Override
    protected void onDrag(double mouseX, double mouseY, double dx, double dy) {
        if (bar) scroll(scroll + dy * all() / room());
    }

    @Override
    public boolean mouseScrolled(double mouseX, double mouseY, double dx, double dy) {
        scroll(scroll - dy * rowHeight * 2);
        return true;
    }

    @Override
    protected void updateWidgetNarration(NarrationElementOutput out) {}
}
