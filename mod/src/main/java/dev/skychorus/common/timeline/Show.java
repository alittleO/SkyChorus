package dev.skychorus.common.timeline;

import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParseException;
import com.google.gson.JsonParser;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Locale;

/** 演出标记。时间从录音起点算起，不受歌词偏移影响。只接受预设动作、时刻、时长和强度。 */
public final class Show {
    public static final Show NONE = new Show(List.of(), List.of());
    private static final int MAX_EVENTS = 2_000, MIN_DURATION = 50, MAX_DURATION = 60_000;

    public enum Kind {
        DIM("starDim", 1_000, 0.15f), BLOOM("starBloom", 2_000, 0.55f);

        public final String id;
        public final int duration;
        public final float strength;

        Kind(String id, int duration, float strength) {
            this.id = id;
            this.duration = duration;
            this.strength = strength;
        }
    }

    public record Event(Kind kind, long atMs, long durationMs, float strength) {}

    private final List<Event> events;
    private final List<String> notes;

    private Show(List<Event> events, List<String> notes) {
        this.events = events;
        this.notes = notes;
    }

    public static Show of(List<Event> events) {
        return new Show(events.stream().sorted(Comparator.comparingLong(Event::atMs)).toList(), List.of());
    }

    public List<Event> events() { return events; }
    /** 被忽略或改动过的内容，提示给制作者。 */
    public List<String> notes() { return notes; }

    /** 整份文件读不懂时抛出 IllegalArgumentException。单个标记有问题只跳过它。 */
    public static Show parse(String json) {
        JsonObject root;
        try {
            root = JsonParser.parseString(json).getAsJsonObject();
        } catch (JsonParseException | IllegalStateException e) {
            throw new IllegalArgumentException("不是有效的 JSON 对象");
        }
        if (root.has("version") && number(root, "version", -1) != 1) {
            throw new IllegalArgumentException("只认识 version 1");
        }
        if (!root.has("events")) return NONE;
        if (!root.get("events").isJsonArray()) throw new IllegalArgumentException("events 应当是列表");
        var list = root.getAsJsonArray("events");
        if (list.size() > MAX_EVENTS) throw new IllegalArgumentException("标记超过 " + MAX_EVENTS + " 个");
        List<Event> events = new ArrayList<>();
        List<String> notes = new ArrayList<>();
        for (int i = 0; i < list.size(); i++) {
            JsonElement item = list.get(i);
            String problem = item.isJsonObject() ? read(item.getAsJsonObject(), events) : "不是对象";
            if (problem != null) notes.add("第 " + (i + 1) + " 个标记" + problem);
        }
        events.sort(Comparator.comparingLong(Event::atMs));
        return new Show(List.copyOf(events), List.copyOf(notes));
    }

    private static String read(JsonObject item, List<Event> events) {
        String type = item.has("type") && item.get("type").isJsonPrimitive() ? item.get("type").getAsString() : "";
        Kind kind = null;
        for (Kind k : Kind.values()) if (k.id.equals(type)) kind = k;
        if (kind == null) return "类型 \"" + type + "\" 不认识，已跳过";
        double at = number(item, "atMs", Double.NaN);
        if (!(at >= 0) || at > Integer.MAX_VALUE) return "没有可用的 atMs，已跳过";
        double duration = number(item, "durationMs", kind.duration), strength = number(item, "strength", kind.strength);
        if (Double.isNaN(duration) || Double.isNaN(strength)) return "时长或强度不是数字，已跳过";
        double d = Math.clamp(duration, MIN_DURATION, MAX_DURATION), s = Math.clamp(strength, 0.0, 1.0);
        events.add(new Event(kind, Math.round(at), Math.round(d), (float)s));
        return d == duration && s == strength ? null : "超出范围，已收进允许的时长和强度";
    }

    /** 没写时用默认值，写了但不是数字时返回 NaN。 */
    private static double number(JsonObject o, String key, double fallback) {
        if (!o.has(key)) return fallback;
        JsonElement e = o.get(key);
        if (!e.isJsonPrimitive() || !e.getAsJsonPrimitive().isNumber()) return Double.NaN;
        double v = e.getAsDouble();
        return Double.isInfinite(v) ? Double.NaN : v;
    }

    float level(Kind kind, long ms) {
        float level = 0;
        for (Event e : events) {
            if (e.atMs > ms) break;
            if (e.kind != kind) continue;
            float t = ms - e.atMs;
            float shape = kind == Kind.DIM ? Curves.hush(t, e.durationMs) : Curves.accent(t, e.durationMs);
            level = Math.max(level, shape * e.strength);
        }
        return level;
    }

    public String toJson() {
        var out = new StringBuilder("{\n  \"version\": 1,\n  \"events\": [");
        for (int i = 0; i < events.size(); i++) {
            Event e = events.get(i);
            out.append(i == 0 ? "\n" : ",\n").append(String.format(Locale.ROOT,
                    "    { \"atMs\": %d, \"type\": \"%s\", \"durationMs\": %d, \"strength\": %.2f }",
                    e.atMs, e.kind.id, e.durationMs, e.strength));
        }
        return out.append(events.isEmpty() ? "]\n}\n" : "\n  ]\n}\n").toString();
    }
}
