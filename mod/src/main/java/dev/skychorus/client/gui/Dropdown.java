package dev.skychorus.client.gui;

import dev.skychorus.client.gui.Shapes.Icon;
import dev.skychorus.client.sky.Pen;
import java.util.List;
import java.util.function.Function;
import java.util.function.IntConsumer;
import net.minecraft.client.gui.Font;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.gui.components.EditBox;
import net.minecraft.network.chat.Component;
import org.lwjgl.glfw.GLFW;

/**
 * 从一行设置上展开的单子，盖在界面最上面。放不下时滚动，每次滚整行。长的单子顶上有一格搜索，展开就能直接打字。
 * 开着的时候鼠标和键盘都归它，下面的控件碰不到。
 * 选中、点外面、按 ESC 都会收起来，由 DeviceScreen 决定。
 */
final class Dropdown {
    /** 展开它的那个按钮的位置。 */
    record Anchor(int x, int y, int w, int h) {}

    /**
     * 单子里的一项。
     *
     * @param look  名字用哪款字体写。为 null 时用界面的字体
     * @param apart 和上一项之间隔一条线
     */
    record Entry(Component name, Pen.Look look, boolean apart) {
        Entry(Component name) { this(name, null, false); }
    }

    /** 单子的内容。chosen 是现在用着的那一项，不在里面时为 -1。 */
    record Page(List<Entry> entries, int chosen) {}

    /** 搜索用的一格占多高。能搜索的单子至少这么宽，搜出来的名字长短不一，宽度不跟着变。 */
    private static final int ROW = 18, EDGE = 5, MOST = 9, FIND = Ui.FIELD_H + 4, LEAST = 168;
    /** 最宽到这里。导入的字体用文件名当名字，可以很长，放不下的指上去看全名。 */
    private static final int WIDEST = 232;
    /** 名字左右留出来的地方，右边是打勾的位置。 */
    private static final int SIDES = 24;
    private final Function<String, Page> find;
    private final Component hint;
    private final EditBox box;
    private final IntConsumer pick;
    private final int x, y, w, h, head, shown;
    private List<Entry> names;
    private int chosen, first, under;
    /** 正按着滚动条。 */
    private boolean bar;
    /** 键盘挪过以后以它为准，直到鼠标再动。 */
    private double lastX = -1, lastY = -1;

    /**
     * 单子只在 low 到 high 之间展开，左边不超过 left。下面放不下几行时改为往上。
     *
     * @param find 按打进去的字给出内容，空着时给出全部
     * @param hint 搜索那一格里的提示。为 null 时没有搜索
     */
    Dropdown(Anchor from, Function<String, Page> find, Component hint, IntConsumer pick, int left, int low, int high) {
        this.find = find;
        this.hint = hint;
        this.pick = pick;
        Page all = find.apply("");
        names = all.entries;
        chosen = all.chosen;
        under = Math.max(0, chosen);
        head = hint == null ? 0 : FIND;
        // 用自己字体写的名字可能比界面的字宽一些。
        int widest = names.stream().mapToInt(n -> Ui.font().width(n.name) * (n.look == null ? 100 : 118) / 100).max().orElse(0) + 2 * Ui.GAP + 22;
        w = Math.clamp(hint == null ? widest : Math.max(widest, LEAST), from.w, Math.max(from.w, Math.min(WIDEST, from.x + from.w - left)));
        // 右边和按钮对齐，往左伸。
        x = from.x + from.w - w;
        int below = high - (from.y + from.h + 2), above = from.y - 2 - low;
        boolean down = below >= Math.min(names.size(), 5) * ROW + 2 * EDGE + head || below >= above;
        shown = Math.clamp(((down ? below : above) - 2 * EDGE - head) / ROW, 1, Math.min(names.size(), MOST));
        h = shown * ROW + 2 * EDGE + head;
        y = down ? from.y + from.h + 2 : from.y - 2 - h;
        box = hint == null ? null : new EditBox(Ui.font(), x + EDGE + 18, y + EDGE + 4, w - 2 * EDGE - 24, 10, hint);
        if (box != null) {
            box.setBordered(false);
            box.setMaxLength(40);
            box.setTextColor(Ui.TEXT & 0xFFFFFF);
            box.setFocused(true);
            box.setResponder(text -> refresh());
        }
        scroll(chosen - shown / 2);
    }

    /** 重新找一遍。打字以后，或者又多出可以找的东西时调用。 */
    void refresh() {
        if (box == null) return;
        String wanted = box.getValue().strip();
        Page page = find.apply(wanted);
        names = page.entries;
        chosen = page.chosen;
        // 找到了就停在第一项上，直接按回车。最后一项不是字体，不停在那里。
        under = wanted.isEmpty() ? Math.max(0, chosen) : names.size() > 1 ? 0 : -1;
        scroll(wanted.isEmpty() ? chosen - shown / 2 : 0);
    }

    private boolean longer() { return names.size() > shown; }
    private void scroll(int to) { first = Math.clamp(to, 0, Math.max(0, names.size() - shown)); }
    /** 第一行从哪里开始。 */
    private int list() { return y + EDGE + head; }

    boolean over(double mouseX, double mouseY) { return mouseX >= x && mouseX < x + w && mouseY >= y && mouseY < y + h; }

    private int at(double mouseX, double mouseY) {
        if (!over(mouseX, mouseY) || mouseY < list() || mouseY >= y + h - EDGE) return -1;
        int i = first + (int)((mouseY - list()) / ROW);
        return i < names.size() ? i : -1;
    }

    void render(GuiGraphics g, int mouseX, int mouseY) {
        if (mouseX != lastX || mouseY != lastY) {
            lastX = mouseX;
            lastY = mouseY;
            int i = at(mouseX, mouseY);
            if (i >= 0) under = i;
        }
        Font font = Ui.font();
        g.pose().pushPose();
        // 高过下面所有的字和图标。
        g.pose().translate(0, 0, 250);
        Shapes.round(g, x - 1, y - 1, w + 2, h + 2, Ui.R_CARD + 1, 0x55000008);
        Shapes.round(g, x, y, w, h, Ui.R_CARD, Ui.POPUP);
        if (box != null) {
            Shapes.round(g, x + EDGE, y + EDGE, w - 2 * EDGE, Ui.FIELD_H, Ui.R_THUMB, Ui.FIELD);
            Ui.icon(g, Icon.SEARCH, x + EDGE + 10, y + EDGE + 8, 9, Ui.SOFT);
            box.render(g, mouseX, mouseY, 0);
            if (box.getValue().isEmpty()) Ui.clipped(g, font, hint.getString(), x + EDGE + 25, y + EDGE + 4, w - 2 * EDGE - 31, Ui.FAINT);
        }
        int room = w - 2 * EDGE - (longer() ? 3 : 0);
        for (int i = first; i < Math.min(names.size(), first + shown); i++) {
            int top = list() + (i - first) * ROW;
            if (i == chosen || i == under) Shapes.round(g, x + EDGE, top, room, ROW, Ui.R_THUMB, i == under ? Ui.PICKED : Ui.HOVER);
            Entry entry = names.get(i);
            if (entry.apart && i > first) Ui.rule(g, x + EDGE + 6, top, room - 12);
            entry(g, font, entry, x + EDGE + 7, top + 5, room - SIDES, i == chosen || i == under ? Ui.TEXT : Ui.SOFT);
            if (i == at(mouseX, mouseY) && wide(font, entry) > room - SIDES) Ui.hint(entry.name);
            if (i == chosen) Ui.icon(g, Icon.CHECK, x + EDGE + room - 9, top + ROW / 2f, 9, Ui.TEXT);
        }
        if (longer()) Ui.scrollbar(g, x + w, list(), shown * ROW, first / (double)names.size(), shown / (double)names.size());
        g.pose().popPose();
    }

    /** 名字尽量用它自己那款字体写。还没读好时先用界面的。 */
    static void entry(GuiGraphics g, Font font, Entry entry, int x, int y, int w, int color) {
        if (entry.look == null || !Lettering.draw(g, entry.look, entry.name.getString(), x, y + 7.5f, 9.5f, w, color)) Ui.clipped(g, font, entry.name.getString(), x, y, w, color);
    }

    private static float wide(Font font, Entry entry) { return entry.look == null ? font.width(entry.name) : Lettering.width(entry.look, entry.name.getString(), 9.5f); }

    /** 点在单子里面。返回是否选好了，选好就该收起来。 */
    boolean click(double mouseX, double mouseY) {
        if (box != null && mouseY < list()) {
            box.mouseClicked(mouseX, mouseY, 0);
            return false;
        }
        bar = longer() && mouseX >= x + w - 7;
        int i = bar ? -1 : at(mouseX, mouseY);
        if (i >= 0) pick.accept(i);
        return i >= 0;
    }

    void drag(double mouseY) { if (bar) scroll((int)Math.round((mouseY - list()) / (shown * ROW) * names.size() - shown / 2.0)); }
    void release() { bar = false; }
    void wheel(double by) { scroll(first - (int)Math.signum(by) * 2); }

    void typed(char letter, int modifiers) { if (box != null) box.charTyped(letter, modifiers); }

    /** 上下键挪动，回车选定，别的键归搜索那一格。返回是否选好了。 */
    boolean key(int key, int scan, int modifiers) {
        if (key == GLFW.GLFW_KEY_ENTER || key == GLFW.GLFW_KEY_KP_ENTER) {
            if (under >= 0) pick.accept(under);
            return under >= 0 || box == null;
        }
        int step = key == GLFW.GLFW_KEY_DOWN ? 1 : key == GLFW.GLFW_KEY_UP ? -1 : 0;
        if (step == 0) {
            if (box != null) box.keyPressed(key, scan, modifiers);
            return false;
        }
        under = Math.clamp(under + step, 0, names.size() - 1);
        if (under < first) scroll(under);
        if (under >= first + shown) scroll(under - shown + 1);
        return false;
    }
}
