package dev.skychorus.client.online;

import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import java.util.ArrayList;
import java.util.List;

/** 读平台回复时用的几个小工具。缺了哪一项都当作没有，不抛异常。 */
final class Json {
    private Json() {}

    /** 按点号往里走。中途断了为 null。 */
    static JsonElement at(JsonElement from, String path) {
        for (String key : path.split("\\.")) {
            if (from instanceof JsonArray list && key.matches("\\d+")) from = Integer.parseInt(key) < list.size() ? list.get(Integer.parseInt(key)) : null;
            else from = from instanceof JsonObject o ? o.get(key) : null;
        }
        return from == null || from.isJsonNull() ? null : from;
    }

    /** 看不见的零宽字符去掉，歌名里偶尔混着，画出来是个方块。 */
    static String text(JsonElement from, String path) { return at(from, path) instanceof JsonElement e && e.isJsonPrimitive() ? e.getAsString().replaceAll("[\u200B\u2060\uFEFF]", "").strip() : ""; }

    static long number(JsonElement from, String path, long none) {
        try {
            return at(from, path) instanceof JsonElement e && e.isJsonPrimitive() ? e.getAsBigDecimal().longValue() : none;
        } catch (NumberFormatException e) {
            return none;
        }
    }

    static List<JsonObject> list(JsonElement from, String path) {
        List<JsonObject> out = new ArrayList<>();
        if (at(from, path) instanceof JsonArray all) for (JsonElement e : all) if (e instanceof JsonObject o) out.add(o);
        return out;
    }

    /** 几位歌手连成一串。 */
    static String names(JsonElement from, String path) { return String.join("/", list(from, path).stream().map(a -> text(a, "name")).filter(s -> !s.isEmpty()).toList()); }
}
