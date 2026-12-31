package dev.skychorus.client.config;

import com.google.gson.JsonElement;
import com.google.gson.JsonPrimitive;
import dev.skychorus.common.Told;
import java.util.List;
import java.util.Locale;

/** 一项设置。知道自己的名字、说明、取值范围，以及怎么读写。 */
public abstract sealed class Setting<T> {
    public final String key;
    private final T fallback;
    private volatile T value;
    private final Runnable changed;

    private Setting(String key, T fallback, Runnable changed) {
        this.key = key;
        this.fallback = value = fallback;
        this.changed = changed;
    }

    /** 给玩家看的说明，写在语言文件里。 */
    public final String note() { return Told.say("note." + key); }

    public final T get() { return value; }

    public final void set(T next) {
        if (next.equals(value)) return;
        value = next;
        changed.run();
    }

    final void reset() { set(fallback); }

    /** 按玩家输入的文字设置。认不出时抛出 IllegalArgumentException。 */
    public final void parse(String text) { set(read(text.strip())); }

    /** 现在的值是不是 text 写的那个。认不出的不算。 */
    final boolean is(String text) {
        try {
            return read(text.strip()).equals(value);
        } catch (IllegalArgumentException e) {
            return false;
        }
    }

    abstract T read(String text);

    /** 写进文件的样子。 */
    JsonElement json() { return new JsonPrimitive(show()); }

    public String show() { return value.toString(); }

    /** 可以填什么，用于补全。 */
    public abstract List<String> options();

    public static final class Toggle extends Setting<Boolean> {
        Toggle(String key, boolean fallback, Runnable changed) { super(key, fallback, changed); }

        @Override
        Boolean read(String text) {
            return switch (text.toLowerCase(Locale.ROOT)) {
                case "on", "true", "开" -> true;
                case "off", "false", "关" -> false;
                default -> throw Told.bad("config.toggle");
            };
        }

        @Override JsonElement json() { return new JsonPrimitive(get()); }
        @Override public String show() { return get() ? "on" : "off"; }
        @Override public List<String> options() { return List.of("on", "off"); }
    }

    public static final class Range extends Setting<Integer> {
        public final int min, max;

        Range(String key, int fallback, int min, int max, Runnable changed) {
            super(key, fallback, changed);
            this.min = min;
            this.max = max;
        }

        /** 超出范围时收到边界上。 */
        @Override
        Integer read(String text) {
            try {
                return (int)Math.clamp(Math.round(Double.parseDouble(text)), min, max);
            } catch (NumberFormatException e) {
                throw Told.bad("config.number", min, max);
            }
        }

        public float part() { return get() / 100f; }
        @Override JsonElement json() { return new JsonPrimitive(get()); }
        @Override public List<String> options() { return List.of(show()); }
    }

    public static final class Choice<E extends Enum<E>> extends Setting<E> {
        private final Class<E> type;

        Choice(String key, E fallback, Runnable changed) {
            super(key, fallback, changed);
            type = fallback.getDeclaringClass();
        }

        @Override
        E read(String text) {
            for (E e : type.getEnumConstants()) if (name(e).equals(text.toLowerCase(Locale.ROOT))) return e;
            throw Told.bad("config.choice", String.join(Told.say("comma"), options()));
        }

        private static String name(Enum<?> e) { return e.name().toLowerCase(Locale.ROOT); }
        @Override public String show() { return name(get()); }
        @Override public List<String> options() { return java.util.Arrays.stream(type.getEnumConstants()).map(Choice::name).toList(); }
    }

    public static final class Text extends Setting<String> {
        Text(String key, Runnable changed) { super(key, "", changed); }

        @Override
        String read(String text) {
            // 从资源管理器复制来的路径两端带引号。
            if (text.length() > 1 && text.startsWith("\"") && text.endsWith("\"")) text = text.substring(1, text.length() - 1);
            if (text.length() > 500) throw Told.bad("config.long");
            return text;
        }

        @Override public List<String> options() { return get().isEmpty() ? List.of() : List.of(get()); }
    }
}
