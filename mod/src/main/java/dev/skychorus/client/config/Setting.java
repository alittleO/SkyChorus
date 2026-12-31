package dev.skychorus.client.config;

import com.google.gson.JsonElement;
import com.google.gson.JsonPrimitive;
import java.util.List;
import java.util.Locale;

/** 一项设置。知道自己的名字、说明、取值范围，以及怎么读写。 */
public abstract sealed class Setting<T> {
    public final String key, note;
    private final T fallback;
    private volatile T value;
    private final Runnable changed;

    private Setting(String key, String note, T fallback, Runnable changed) {
        this.key = key;
        this.note = note;
        this.fallback = value = fallback;
        this.changed = changed;
    }

    public final T get() { return value; }

    public final void set(T next) {
        if (next.equals(value)) return;
        value = next;
        changed.run();
    }

    final void reset() { set(fallback); }

    /** 按玩家输入的文字设置。认不出时抛出 IllegalArgumentException。 */
    public final void parse(String text) { set(read(text.strip())); }

    abstract T read(String text);

    /** 写进文件的样子。 */
    JsonElement json() { return new JsonPrimitive(show()); }

    public String show() { return value.toString(); }

    /** 可以填什么，用于补全。 */
    public abstract List<String> options();

    public static final class Toggle extends Setting<Boolean> {
        Toggle(String key, String note, boolean fallback, Runnable changed) { super(key, note, fallback, changed); }

        @Override
        Boolean read(String text) {
            return switch (text.toLowerCase(Locale.ROOT)) {
                case "on", "true", "开" -> true;
                case "off", "false", "关" -> false;
                default -> throw new IllegalArgumentException("只能是 on 或 off");
            };
        }

        @Override JsonElement json() { return new JsonPrimitive(get()); }
        @Override public String show() { return get() ? "on" : "off"; }
        @Override public List<String> options() { return List.of("on", "off"); }
    }

    public static final class Range extends Setting<Integer> {
        public final int min, max;

        Range(String key, String note, int fallback, int min, int max, Runnable changed) {
            super(key, note, fallback, changed);
            this.min = min;
            this.max = max;
        }

        /** 超出范围时收到边界上。 */
        @Override
        Integer read(String text) {
            try {
                return (int)Math.clamp(Math.round(Double.parseDouble(text)), min, max);
            } catch (NumberFormatException e) {
                throw new IllegalArgumentException("只能是 " + min + " 到 " + max + " 的数字");
            }
        }

        public float part() { return get() / 100f; }
        @Override JsonElement json() { return new JsonPrimitive(get()); }
        @Override public List<String> options() { return List.of(show()); }
    }

    public static final class Choice<E extends Enum<E>> extends Setting<E> {
        private final Class<E> type;

        Choice(String key, String note, E fallback, Runnable changed) {
            super(key, note, fallback, changed);
            type = fallback.getDeclaringClass();
        }

        @Override
        E read(String text) {
            for (E e : type.getEnumConstants()) if (name(e).equals(text.toLowerCase(Locale.ROOT))) return e;
            throw new IllegalArgumentException("只能是 " + String.join("、", options()));
        }

        private static String name(Enum<?> e) { return e.name().toLowerCase(Locale.ROOT); }
        @Override public String show() { return name(get()); }
        @Override public List<String> options() { return java.util.Arrays.stream(type.getEnumConstants()).map(Choice::name).toList(); }
    }

    public static final class Text extends Setting<String> {
        Text(String key, String note, Runnable changed) { super(key, note, "", changed); }

        @Override
        String read(String text) {
            // 从资源管理器复制来的路径两端带引号。
            if (text.length() > 1 && text.startsWith("\"") && text.endsWith("\"")) text = text.substring(1, text.length() - 1);
            if (text.length() > 500) throw new IllegalArgumentException("太长了");
            return text;
        }

        @Override public List<String> options() { return get().isEmpty() ? List.of() : List.of(get()); }
    }
}
