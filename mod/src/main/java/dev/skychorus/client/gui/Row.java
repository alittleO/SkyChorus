package dev.skychorus.client.gui;

import dev.skychorus.client.gui.Shapes.Icon;
import java.util.List;
import java.util.function.BooleanSupplier;
import java.util.function.Consumer;
import java.util.function.Function;
import java.util.function.IntConsumer;
import java.util.function.IntFunction;
import java.util.function.IntSupplier;
import java.util.function.Supplier;
import net.minecraft.Util;
import net.minecraft.client.gui.Font;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.network.chat.Component;

/** 设置面板里的一行。坐标都相对这一行的左边，左右各留 EDGE。 */
abstract class Row {
    static final int EDGE = 8;
    /** 单行设置、按钮、说明各占多高。 */
    private static final int LINE = 18, BUTTON = Ui.FIELD_H + 4, NOTE = 14;
    private static final int VALUE = 34;
    private static final float CONTROL = 0.44f;
    BooleanSupplier usable = () -> true;
    Component hint;

    abstract void draw(GuiGraphics g, Font font, int x, int y, int w, boolean hovered);
    void press(double x, int w, boolean back) {}
    void drag(double x, int w) {}
    void release() {}
    int height() { return LINE; }

    /** 不满足时变灰，点不动。 */
    Row when(BooleanSupplier next) { usable = next; return this; }
    Row hint(Component next) { hint = next; return this; }

    private static int control(int w) { return (int)(w * CONTROL); }

    private static void label(GuiGraphics g, Font font, Component label, int x, int y, int w, boolean on) { name(g, font, label, x, y, control(w) - EDGE - 4, on); }

    private static void name(GuiGraphics g, Font font, Component label, int x, int y, int room, boolean on) {
        Ui.clipped(g, font, label.getString(), x + EDGE, y + 5, room, on ? Ui.TEXT : Ui.FAINT);
    }

    /** @param done 松手时调用一次，拖动途中只改显示。为 null 时每动一下都调用 set */
    static Row slider(Component label, int min, int max, IntSupplier get, IntConsumer set, IntConsumer done, IntFunction<String> show) {
        return new Row() {
            private Integer held;

            @Override
            void draw(GuiGraphics g, Font font, int x, int y, int w, boolean hovered) {
                boolean on = usable.getAsBoolean();
                label(g, font, label, x, y, w, on);
                int from = x + control(w), to = x + w - EDGE - VALUE, value = held == null ? get.getAsInt() : held;
                float part = Math.clamp((value - min) / (float)(max - min), 0f, 1f);
                Ui.line(g, from, y + 9, to - from, part, on ? Ui.SOFT : 0x40E2D8FF);
                Ui.dot(g, from + (to - from) * part, y + 9, on && (hovered || held != null) ? 8 : 6, on ? Ui.TEXT : Ui.FAINT);
                String text = show.apply(value);
                g.drawString(font, text, x + w - EDGE - font.width(text), y + 5, on ? Ui.SOFT : Ui.FAINT, false);
            }

            @Override
            void press(double x, int w, boolean back) { if (x > control(w) - 4) drag(x, w); }

            @Override
            void drag(double x, int w) {
                double from = control(w), to = w - EDGE - VALUE;
                held = (int)Math.round(min + (max - min) * Math.clamp((x - from) / (to - from), 0, 1));
                if (set != null) set.accept(held);
            }

            @Override
            void release() {
                if (held != null && done != null) done.accept(held);
                held = null;
            }
        };
    }

    /** 开关是一枚月亮。关着是一弯细月牙，打开就慢慢圆起来。 */
    static Row toggle(Component label, BooleanSupplier get, Consumer<Boolean> set) {
        return new Row() {
            private float full = get.getAsBoolean() ? 1 : 0;
            private long last = Util.getMillis();

            @Override
            void draw(GuiGraphics g, Font font, int x, int y, int w, boolean hovered) {
                boolean on = usable.getAsBoolean(), value = get.getAsBoolean();
                Component state = DeviceScreen.tr(value ? "on" : "off");
                // 右边只有一枚月亮，名字可以写得比别的行长。
                name(g, font, label, x, y, w - 2 * EDGE - 24 - font.width(state), on);
                long now = Util.getMillis();
                float step = Math.min(1, (now - last) / 220f);
                last = now;
                full = value ? Math.min(1, full + step) : Math.max(0, full - step);
                int right = x + w - EDGE;
                if (on && full > 0) Shapes.glow(g, right - 5, y + 9, 15, 15, Math.round(70 * full) << 24 | 0xFFDCC0);
                Shapes.moon(g, right - 5, y + 9, 10, full, !on ? 0x60B9B4C9 : value ? 0xFFFFF1DF : hovered ? Ui.TEXT : Ui.SOFT);
                g.drawString(font, state, right - 16 - font.width(state), y + 5, on && value ? Ui.TEXT : Ui.FAINT, false);
            }

            @Override
            void press(double x, int w, boolean back) { set.accept(!get.getAsBoolean()); }
        };
    }

    /** 点右半边换下一个，点左半边或按右键换上一个。 */
    static <T> Row cycle(Component label, List<T> options, Supplier<T> get, Consumer<T> set, Function<T, Component> show) {
        return new Row() {
            @Override
            void draw(GuiGraphics g, Font font, int x, int y, int w, boolean hovered) {
                boolean on = usable.getAsBoolean();
                label(g, font, label, x, y, w, on);
                int from = x + control(w), wide = x + w - EDGE - from;
                Ui.pressable(g, from, y + 2, wide, LINE - 4, on, hovered);
                Ui.icon(g, Icon.LEFT, from + 8, y + 9, 9, on ? Ui.SOFT : Ui.FAINT);
                Ui.icon(g, Icon.RIGHT, from + wide - 8, y + 9, 9, on ? Ui.SOFT : Ui.FAINT);
                Ui.centered(g, font, show.apply(get.get()), from + 11, y + 5, wide - 22, on ? Ui.TEXT : Ui.FAINT);
            }

            @Override
            void press(double x, int w, boolean back) {
                if (x < control(w)) return;
                int step = back || x < (control(w) + w - EDGE) / 2.0 ? options.size() - 1 : 1;
                set.accept(options.get((Math.max(0, options.indexOf(get.get())) + step) % options.size()));
            }
        };
    }

    /** 左右两个箭头，点一下往那边挪一格。右键和点左半边一样。 */
    static Row step(Component label, Supplier<Component> value, IntConsumer move) {
        return new Row() {
            @Override
            void draw(GuiGraphics g, Font font, int x, int y, int w, boolean hovered) {
                boolean on = usable.getAsBoolean();
                label(g, font, label, x, y, w, on);
                int from = x + control(w), wide = x + w - EDGE - from;
                Ui.pressable(g, from, y + 2, wide, LINE - 4, on, hovered);
                Ui.icon(g, Icon.LEFT, from + 8, y + 9, 9, on ? Ui.SOFT : Ui.FAINT);
                Ui.icon(g, Icon.RIGHT, from + wide - 8, y + 9, 9, on ? Ui.SOFT : Ui.FAINT);
                Ui.centered(g, font, value.get(), from + 11, y + 5, wide - 22, on ? Ui.TEXT : Ui.FAINT);
            }

            @Override
            void press(double x, int w, boolean back) { if (x >= control(w)) move.accept(back || x < (control(w) + w - EDGE) / 2.0 ? -1 : 1); }
        };
    }

    /** 点一下就地展开一张单子。选项多、换一次又要等一等的设置用它。 */
    static Row menu(Component label, Supplier<Dropdown.Entry> now, Consumer<Dropdown.Anchor> open) {
        return new Row() {
            private Dropdown.Anchor field;

            @Override
            void draw(GuiGraphics g, Font font, int x, int y, int w, boolean hovered) {
                boolean on = usable.getAsBoolean();
                label(g, font, label, x, y, w, on);
                int from = x + control(w), wide = x + w - EDGE - from;
                field = new Dropdown.Anchor(from, y + 2, wide, LINE - 4);
                Ui.pressable(g, from, y + 2, wide, LINE - 4, on, hovered);
                Dropdown.entry(g, font, now.get(), from + 7, y + 5, wide - 22, on ? Ui.TEXT : Ui.FAINT);
                Ui.icon(g, Icon.DOWN, from + wide - 8, y + 9, 9, on ? Ui.SOFT : Ui.FAINT);
            }

            @Override
            void press(double x, int w, boolean back) { if (x >= control(w) && field != null) open.accept(field); }
        };
    }

    static Row button(Supplier<Component> label, Runnable press) {
        return new Row() {
            @Override
            void draw(GuiGraphics g, Font font, int x, int y, int w, boolean hovered) {
                boolean on = usable.getAsBoolean();
                Ui.pressable(g, x + EDGE, y + 2, w - 2 * EDGE, Ui.FIELD_H, on, hovered);
                Ui.centered(g, font, label.get(), x + EDGE, y + 6, w - 2 * EDGE, on ? Ui.TEXT : Ui.FAINT);
            }

            @Override
            void press(double x, int w, boolean back) { press.run(); }

            @Override int height() { return BUTTON; }
        };
    }

    /** 这个面板里最要紧的一步，比别的行高，也亮得多。 */
    static Row main(Supplier<Component> label, Runnable press) {
        return new Row() {
            @Override
            void draw(GuiGraphics g, Font font, int x, int y, int w, boolean hovered) {
                Ui.main(g, font, label.get(), x + EDGE, y + 4, w - 2 * EDGE, Ui.MAIN_H, usable.getAsBoolean(), hovered);
            }

            @Override
            void press(double x, int w, boolean back) { press.run(); }

            @Override int height() { return Ui.MAIN_H + 8; }
        };
    }

    /** 一排选项，选中的亮着。 */
    static <T> Row choice(List<T> options, Supplier<T> get, Consumer<T> set, Function<T, Component> show) {
        return new Row() {
            @Override
            void draw(GuiGraphics g, Font font, int x, int y, int w, boolean hovered) {
                boolean on = usable.getAsBoolean();
                int all = w - 2 * EDGE, n = options.size();
                Ui.track(g, x + EDGE, y + 2, all, Ui.FIELD_H);
                for (int i = 0; i < n; i++) {
                    boolean picked = options.get(i).equals(get.get());
                    int from = x + EDGE + all * i / n, wide = x + EDGE + all * (i + 1) / n - from;
                    Ui.thumb(g, from, y + 2, wide, Ui.FIELD_H, picked, false);
                    Ui.centered(g, font, show.apply(options.get(i)), from, y + 6, wide, on ? picked ? Ui.TEXT : Ui.SOFT : Ui.FAINT);
                }
            }

            @Override
            void press(double x, int w, boolean back) {
                int at = (int)Math.floor((x - EDGE) * options.size() / (w - 2 * EDGE));
                if (at >= 0 && at < options.size()) set.accept(options.get(at));
            }

            @Override int height() { return BUTTON; }
        };
    }

    /** 一段设置的小标题，后面拖着一条细线。 */
    static Row heading(Component text) {
        return new Row() {
            @Override
            void draw(GuiGraphics g, Font font, int x, int y, int w, boolean hovered) {
                String s = text.getString();
                float wide = Lettering.width(Lettering.TITLE, s, 9.5f);
                Lettering.draw(g, Lettering.TITLE, s, x + EDGE, y + 14, 9.5f, w, Ui.SOFT);
                if (wide > 0) Ui.rule(g, x + EDGE + wide + 8, y + 11, w - 2 * EDGE - wide - 8);
            }

            @Override int height() { return 20; }
        };
    }

    /** 点一下展开或收起后面的几行。 */
    static Row fold(Component text, BooleanSupplier open, Runnable toggle) {
        return new Row() {
            @Override
            void draw(GuiGraphics g, Font font, int x, int y, int w, boolean hovered) {
                String s = text.getString();
                int color = hovered ? Ui.TEXT : Ui.SOFT;
                Ui.icon(g, open.getAsBoolean() ? Icon.DOWN : Icon.RIGHT, x + EDGE + 4, y + 11, 9, color);
                float wide = Lettering.width(Lettering.TITLE, s, 10.5f);
                Lettering.draw(g, Lettering.TITLE, s, x + EDGE + 13, y + 15, 10.5f, w, color);
                if (wide > 0) Ui.rule(g, x + EDGE + wide + 21, y + 11, w - 2 * EDGE - wide - 21);
            }

            @Override
            void press(double x, int w, boolean back) { toggle.run(); }

            @Override int height() { return 23; }
        };
    }

    /** 一段说明，按面板的宽度折成几行。 */
    static void words(List<Row> out, Component text, int color, int w) {
        for (String line : Ui.wrap(Ui.font(), text.getString(), w - 2 * EDGE - 4)) {
            Component part = Component.literal(line);
            out.add(note(() -> part, color));
        }
    }

    static Row note(Supplier<Component> text, int color) {
        return new Row() {
            @Override
            void draw(GuiGraphics g, Font font, int x, int y, int w, boolean hovered) { Ui.clipped(g, font, text.get().getString(), x + EDGE, y + 3, w - 2 * EDGE, color); }

            @Override int height() { return NOTE; }
        };
    }
}
