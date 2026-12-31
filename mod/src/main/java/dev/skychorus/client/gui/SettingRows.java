package dev.skychorus.client.gui;

import static dev.skychorus.client.gui.DeviceScreen.tr;

import dev.skychorus.client.config.Config;
import dev.skychorus.client.config.Setting;
import dev.skychorus.client.config.Setting.Choice;
import dev.skychorus.client.config.Setting.Range;
import dev.skychorus.client.config.Setting.Toggle;
import java.util.List;
import net.minecraft.network.chat.Component;

/** 把个人设置变成界面里的行。改动立刻生效，和 /skychorus config 改的是同一份。 */
final class SettingRows {
    private final Config config;

    SettingRows(Config config) { this.config = config; }

    private static Component label(Setting<?> s) { return tr("setting." + s.key); }

    Row of(Toggle s) { return Row.toggle(label(s), s::get, s::set); }

    Row of(Range s, String unit) {
        return Row.slider(label(s), s.min, s.max, s::get, v -> {
            config.hold(true);
            s.set(v);
        }, v -> config.hold(false), v -> v + unit);
    }

    private static <E extends Enum<E>> List<E> options(Choice<E> s) { return List.of(s.get().getDeclaringClass().getEnumConstants()); }

    /** 在 screen 上展开一张单子来选，所有选项一眼看全。 */
    <E extends Enum<E>> Row menu(DeviceScreen screen, Choice<E> s) {
        List<E> all = options(s);
        return Row.menu(label(s), () -> new Dropdown.Entry(value(s.get())),
                at -> screen.drop(at, all.stream().map(v -> new Dropdown.Entry(value(v))).toList(), all.indexOf(s.get()), i -> s.set(all.get(i))));
    }

    static Component value(Enum<?> e) { return tr("value." + e.getDeclaringClass().getSimpleName().toLowerCase(java.util.Locale.ROOT) + "." + e.name().toLowerCase(java.util.Locale.ROOT)); }
}
