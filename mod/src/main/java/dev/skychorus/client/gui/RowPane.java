package dev.skychorus.client.gui;

import java.util.List;
import net.minecraft.client.gui.Font;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.gui.components.AbstractWidget;
import net.minecraft.client.gui.narration.NarrationElementOutput;
import net.minecraft.network.chat.Component;

/** 一叠设置行，放不下就滚动。每次滚动都是整行，放不完整的那一行先不画，任何时候都不会露出半行字。 */
final class RowPane extends AbstractWidget {
    private static final int EDGE = 4;
    private final boolean bare;
    private List<Row> rows;
    private Row held;
    /** 最上面露出的是第几行。 */
    private int first;

    RowPane(int x, int y, int w, int h, List<Row> rows) { this(x, y, w, h, rows, false); }

    /** @param bare 不画底，直接放在底板上 */
    RowPane(int x, int y, int w, int h, List<Row> rows, boolean bare) {
        super(x, y, w, h, Component.empty());
        this.bare = bare;
        rows(rows);
    }

    void rows(List<Row> next) {
        rows = next;
        scroll(first);
    }

    /** 让第几行露在最上面。 */
    void scroll(int to) {
        // 最多滚到最后一行正好露出来为止。
        int most = 0;
        while (most < rows.size() && tall(most) > room()) most++;
        first = Math.clamp(to, 0, most);
    }

    private int room() { return height - 2 * EDGE; }
    private int tall(int from) { return rows.stream().skip(from).mapToInt(Row::height).sum(); }
    private boolean longer() { return tall(0) > room(); }
    private int inner() { return width - (longer() ? 4 : 0); }

    /** 从上往下走一遍正露着的行。最下面一行可能只露出一截，看得出后面还有。 */
    private interface Visit { void row(Row row, int y); }

    private void each(Visit visit) {
        int y = getY() + EDGE;
        for (Row row : rows.subList(first, rows.size())) {
            if (y >= getY() + height - EDGE) return;
            visit.row(row, y);
            y += row.height();
        }
    }

    private Row at(double mouseX, double mouseY) {
        if (!isMouseOver(mouseX, mouseY)) return null;
        var found = new Row[1];
        each((row, y) -> { if (mouseY >= y && mouseY < y + row.height()) found[0] = row; });
        return found[0];
    }

    @Override
    protected void renderWidget(GuiGraphics g, int mouseX, int mouseY, float partial) {
        if (!bare) Ui.card(g, getX(), getY(), width, height);
        Font font = Ui.font();
        Row under = held != null ? held : at(mouseX, mouseY);
        boolean cut = tall(first) > room();
        if (cut) g.enableScissor(getX(), getY(), getX() + width, getY() + height - 2);
        each((row, y) -> row.draw(g, font, getX(), y, inner(), row == under));
        if (cut) g.disableScissor();
        if (longer()) {
            double all = tall(0);
            Ui.scrollbar(g, getX() + width, getY() + 6, height - 12, (all - tall(first)) / all, Math.min(1, room() / all));
        }
        if (under != null && held == null && under.hint != null) Ui.hint(under.hint);
    }

    @Override
    public boolean mouseClicked(double mouseX, double mouseY, int button) {
        if (button > 1 || !isMouseOver(mouseX, mouseY)) return false;
        Row row = at(mouseX, mouseY);
        if (row == null || !row.usable.getAsBoolean()) return true;
        if (button == 0) held = row;
        row.press(mouseX - getX(), inner(), button == 1);
        return true;
    }

    @Override
    protected void onDrag(double mouseX, double mouseY, double dx, double dy) { if (held != null) held.drag(mouseX - getX(), inner()); }

    @Override
    public void onRelease(double mouseX, double mouseY) {
        if (held != null) held.release();
        held = null;
    }

    @Override
    public boolean mouseScrolled(double mouseX, double mouseY, double dx, double dy) {
        scroll(first - (int)Math.signum(dy) * 2);
        return true;
    }

    @Override
    protected void updateWidgetNarration(NarrationElementOutput out) {}
}
