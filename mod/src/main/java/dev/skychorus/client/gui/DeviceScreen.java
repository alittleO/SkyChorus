package dev.skychorus.client.gui;

import static dev.skychorus.client.gui.Ui.FIELD_H;
import static dev.skychorus.client.gui.Ui.GAP;
import static dev.skychorus.client.gui.Ui.PAD;
import static dev.skychorus.client.gui.Ui.TIGHT;

import dev.skychorus.client.gui.Shapes.Icon;
import dev.skychorus.client.play.Say;
import java.util.Arrays;
import java.util.List;
import java.util.function.Consumer;
import java.util.function.Function;
import java.util.function.IntConsumer;
import java.util.function.Predicate;
import net.minecraft.Util;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.gui.components.AbstractWidget;
import net.minecraft.client.gui.components.EditBox;
import net.minecraft.client.gui.components.Renderable;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.network.chat.Component;
import net.minecraft.world.item.ItemStack;
import org.lwjgl.glfw.GLFW;

/** 三件道具界面的共同部分：一块半透明的底板，标题，正文，播放条，底部一行状态。背后的天空一直看得见，游戏也不暂停。 */
abstract class DeviceScreen extends Screen {
    /** 标题栏、播放条和状态行各占多高。 */
    private static final int HEADER = 32, BAR = 26, NOTE = 18;
    protected final Studio studio;
    private final ItemStack icon;
    private final int wide, tall;
    protected int left, top, w, h;
    /** 标题栏右端留给按钮的宽度。 */
    int reserve;
    /** 右上角写着的那句歌词，和它是什么时候换上的。 */
    private String written = "";
    private long since;
    private String note = "";
    private Component whole = Component.empty();
    private int noteColor = Ui.SOFT;
    /** 展开着的单子。没有时为 null。 */
    private Dropdown menu;
    private Scrubber scrubber;

    DeviceScreen(Component title, Studio studio, ItemStack icon, int wide, int tall) {
        super(title);
        this.studio = studio;
        this.icon = icon;
        this.wide = wide;
        this.tall = tall;
    }

    static Component tr(String key, Object... args) { return Component.translatable("skychorus." + key, args); }

    @Override
    protected void init() {
        font = Ui.font();
        menu = null;
        scrubber = null;
        w = Math.min(width - 10, wide);
        h = Math.min(height - 10, tall);
        left = (width - w) / 2;
        top = (height - h) / 2;
        build();
    }

    protected abstract void build();

    /** 正文从哪里开始。 */
    int body() { return top + HEADER; }
    /** 播放条的上沿。 */
    int bar() { return top + h - NOTE - BAR; }
    /** 正文到哪里为止。 */
    int foot(boolean playing) { return playing ? bar() - GAP : top + h - NOTE - 2; }

    protected EditBox input(int x, int y, int w, Component hint, int longest, String value, Consumer<String> changed) { return input(null, x, y, w, hint, longest, value, changed); }

    protected EditBox search(int x, int y, int w, Component hint, String value, Consumer<String> changed) { return input(Icon.SEARCH, x, y, w, hint, 60, value, changed); }

    private EditBox input(Icon mark, int x, int y, int w, Component hint, int longest, String value, Consumer<String> changed) {
        int lead = mark == null ? 7 : 18;
        var box = new EditBox(font, x + lead, y + 4, w - lead - 6, 10, hint);
        box.setBordered(false);
        box.setMaxLength(longest);
        box.setHint(hint.copy().withColor(Ui.FAINT & 0xFFFFFF));
        box.setTextColor(Ui.TEXT & 0xFFFFFF);
        box.setValue(value);
        box.setResponder(changed);
        addRenderableOnly((g, mx, my, p) -> {
            Shapes.round(g, x, y, w, FIELD_H, Ui.R_FIELD, box.isFocused() ? Ui.PICKED : Ui.FIELD);
            if (mark != null) Ui.icon(g, mark, x + 10, y + 8, 9, box.isFocused() ? Ui.TEXT : Ui.FAINT);
        });
        return addRenderableWidget(box);
    }

    <T extends AbstractWidget> T place(T widget) {
        if (widget instanceof Scrubber s) scrubber = s;
        return addRenderableWidget(widget);
    }

    void only(Renderable drawn) { addRenderableOnly(drawn); }

    protected FlatButton button(int x, int y, int w, Component text, Runnable press) { return addRenderableWidget(new FlatButton(x, y, w, FIELD_H, text, press)); }

    /** 并排的几页，下面一条细线，选中的那页底下亮着。 */
    <T> void tabs(int x, int y, int w, List<T> options, Function<T, Component> name, Predicate<T> lit, Consumer<T> pick) {
        only((g, mx, my, p) -> Ui.rule(g, x, y + FIELD_H - 2, w));
        // 平分放得下就平分，有一页的名字太长时按字的长短分，英文的才写得全。
        int n = options.size(), all = 0;
        int[] text = new int[n];
        for (int i = 0; i < n; i++) all += text[i] = font.width(name.apply(options.get(i)));
        boolean even = Arrays.stream(text).max().orElse(0) + 2 * TIGHT <= w / n;
        for (int i = 0, before = 0; i < n; before += text[i++]) {
            T option = options.get(i);
            int from = x + (even ? w * i / n : before + (w - all) * i / n), to = x + (even ? w * (i + 1) / n : before + text[i] + (w - all) * (i + 1) / n);
            button(from, y, to - from, name.apply(option), () -> pick.accept(option)).tab(() -> lit.test(option));
        }
    }

    /** 从 at 处展开一张单子，盖住下面的控件。选好就生效并收起。 */
    void drop(Dropdown.Anchor at, List<Dropdown.Entry> options, int chosen, IntConsumer pick) {
        drop(at, text -> new Dropdown.Page(options, chosen), null, pick);
    }

    /** 同上，顶上多一格搜索。 */
    void drop(Dropdown.Anchor at, Function<String, Dropdown.Page> find, Component hint, IntConsumer pick) {
        menu = new Dropdown(at, find, hint, pick, left + 4, top + 4, top + h - 4);
    }

    /** 有单子正展开着，键盘归它。 */
    boolean dropped() { return menu != null; }

    /** 可以找的东西变多了，展开着的单子跟着更新。 */
    void refind() { if (menu != null) menu.refresh(); }

    /** 标题栏右端的按钮。 */
    FlatButton corner(int wide, Component text, Runnable press) {
        reserve = wide + GAP;
        return button(left + w - PAD - wide, top + 8, wide, text, press);
    }

    /** 状态行。下一条会把它换掉。 */
    protected void note(String text, int color) {
        note = text;
        whole = Component.literal(text);
        noteColor = color;
    }

    protected void note(Component text) { note(text.getString(), Ui.SOFT); }

    protected Say say() {
        return new Say() {
            @Override public void line(String text) { note(text, Ui.SOFT); }
            /** 聊天栏里那句是点一下就打开，这里改说到哪一页去开。 */
            @Override public void offline(String text) { note(tr("walkman.offline")); }
        };
    }

    @Override
    public void renderBackground(GuiGraphics g, int mouseX, int mouseY, float partial) {
        g.fill(0, 0, width, height, 0x30050712);
        var track = studio.program().track();
        boolean still = studio.config().calm.get();
        Dusk.render(g, left, top, w, h, scrubber == null ? -1 : scrubber.part(), scrubber == null ? left : scrubber.sunX(), scrubber == null ? top + h : scrubber.sunY(),
                track == null || track.palette() == null ? Ui.MAIN & 0xFFFFFF : track.palette().wing(), still);
        g.renderItem(icon, left + PAD - 1, top + 8);
        String name = title.getString();
        Lettering.draw(g, Lettering.TITLE, name, left + PAD + 21, top + 20.5f, 13, w, Ui.TEXT);
        float from = left + PAD + 21 + Math.max(0, Lettering.width(Lettering.TITLE, name, 13)) + 2 * GAP;
        String line = headline();
        if (line.isEmpty()) murmur(g, from, still);
        else Ui.clipped(g, font, line, Math.round(from), top + 13, Math.round(left + w - PAD - reserve - from), Ui.FAINT);
        Ui.clipped(g, font, note, left + PAD, top + h - 14, w - 2 * PAD, noteColor);
        // 一行写不下的，指着它就看得到全文。
        if (menu == null && font.width(note) > w - 2 * PAD && mouseX >= left + PAD && mouseX < left + w - PAD && mouseY >= top + h - 16 && mouseY < top + h - 3) Ui.hint(whole);
    }

    /** 右上角轻轻写着正在唱的那一句。没有在放歌、间奏里和没有歌词时都空着。 */
    private void murmur(GuiGraphics g, float from, boolean still) {
        String sung = studio.config().titleLyric.get() ? studio.sky().singing() : null, now = sung == null ? "" : sung;
        if (!now.equals(written)) {
            written = now;
            since = Util.getMillis();
        }
        if (now.isEmpty()) return;
        float right = left + w - PAD - reserve, wide = Lettering.width(Lettering.TITLE, now, 10);
        if (wide < 0) {
            since = Util.getMillis();
            return;
        }
        float shown = still ? 1 : Math.min(1, (Util.getMillis() - since) / 900f);
        Lettering.draw(g, Lettering.TITLE, now, Math.max(from, right - wide), top + 20, 10, right - from, Math.round(shown * 215) << 24 | Ui.MAIN & 0xFFFFFF);
    }

    @Override
    public void render(GuiGraphics g, int mouseX, int mouseY, float partial) {
        // 单子开着时，下面的控件当作指针不在。
        super.render(g, menu == null ? mouseX : -1, menu == null ? mouseY : -1, partial);
        if (menu != null) menu.render(g, mouseX, mouseY);
        Ui.hints(g, mouseX, mouseY, width, height);
    }

    @Override
    public boolean mouseClicked(double mouseX, double mouseY, int button) {
        if (menu == null) return super.mouseClicked(mouseX, mouseY, button);
        // 点在外面只收起单子，不会落到下面的按钮上。
        if (!menu.over(mouseX, mouseY) || button == 0 && menu.click(mouseX, mouseY)) menu = null;
        return true;
    }

    @Override
    public boolean mouseDragged(double mouseX, double mouseY, int button, double dx, double dy) {
        if (menu == null) return super.mouseDragged(mouseX, mouseY, button, dx, dy);
        menu.drag(mouseY);
        return true;
    }

    @Override
    public boolean mouseReleased(double mouseX, double mouseY, int button) {
        if (menu != null) menu.release();
        return super.mouseReleased(mouseX, mouseY, button);
    }

    @Override
    public boolean mouseScrolled(double mouseX, double mouseY, double dx, double dy) {
        if (menu == null) return super.mouseScrolled(mouseX, mouseY, dx, dy);
        menu.wheel(dy);
        return true;
    }

    @Override
    public boolean keyPressed(int key, int scan, int modifiers) {
        if (menu == null) return super.keyPressed(key, scan, modifiers);
        if (key == GLFW.GLFW_KEY_ESCAPE || menu.key(key, scan, modifiers)) menu = null;
        return true;
    }

    @Override
    public boolean charTyped(char typed, int modifiers) {
        if (menu == null) return super.charTyped(typed, modifiers);
        menu.typed(typed, modifiers);
        return true;
    }

    /** 标题右边的一句话。为空时换成正在唱的歌词。 */
    protected String headline() { return ""; }

    /** 拖着滑块时按了 ESC，也要把设置存下来。 */
    @Override
    public void removed() { studio.config().hold(false); }

    @Override
    public boolean isPauseScreen() { return false; }
}
