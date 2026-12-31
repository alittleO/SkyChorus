package dev.skychorus.client.gui;

import dev.skychorus.client.gui.Shapes.Icon;
import java.util.function.BooleanSupplier;
import java.util.function.Supplier;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.gui.components.AbstractButton;
import net.minecraft.client.gui.narration.NarrationElementOutput;
import net.minecraft.network.chat.Component;

/** 没有材质的平按钮。文字或图标，可以随状态变化。 */
final class FlatButton extends AbstractButton {
    private final Runnable press;
    private Supplier<Icon> icon;
    private Supplier<Component> label;
    private BooleanSupplier usable = () -> true, lit;
    private boolean main, told;

    FlatButton(int x, int y, int w, int h, Component text, Runnable press) {
        super(x, y, w, h, text);
        this.press = press;
        label = () -> text;
    }

    FlatButton icon(Supplier<Icon> next) { icon = next; return this; }
    FlatButton label(Supplier<Component> next) { label = next; return this; }
    /** 不满足时变灰，按不动。 */
    FlatButton when(BooleanSupplier next) { usable = next; return this; }
    /** 换页用的。选中时底下亮起一小段。 */
    FlatButton tab(BooleanSupplier next) { lit = next; return this; }
    /** 这个界面里最要紧的那个按钮。 */
    FlatButton main() { main = true; return this; }
    /** 只有图标的按钮，指着时写出名字。 */
    FlatButton told() { told = true; return this; }
    FlatButton tall(int h) { height = h; return this; }

    @Override
    public void onPress() { if (usable.getAsBoolean()) press.run(); }

    @Override
    protected void renderWidget(GuiGraphics g, int mouseX, int mouseY, float partial) {
        active = usable.getAsBoolean();
        // 没变就不换，名字才能一直浮在那里。
        Component now = label.get();
        if (!now.equals(getMessage())) setMessage(now);
        if (told && isHovered()) Ui.hint(getMessage());
        boolean hovered = active && isHoveredOrFocused(), on = lit != null && lit.getAsBoolean();
        if (main) {
            Ui.main(g, Ui.font(), getMessage(), getX(), getY(), width, height, active, hovered);
            return;
        }
        if (lit != null) Ui.tab(g, getX(), getY(), width, height, on, isHovered());
        else Ui.pressable(g, getX(), getY(), width, height, active, hovered);
        int color = !active ? Ui.FAINT : lit != null && !on ? Ui.SOFT : Ui.TEXT;
        if (icon != null) Ui.icon(g, icon.get(), getX() + width / 2f, getY() + height / 2f, 14, color);
        else Ui.centered(g, Ui.font(), getMessage(), getX(), getY() + (height - 8) / 2, width, color);
    }

    @Override
    protected void updateWidgetNarration(NarrationElementOutput out) { defaultButtonNarrationText(out); }
}
