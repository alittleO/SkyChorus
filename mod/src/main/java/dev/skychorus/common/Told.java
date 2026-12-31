package dev.skychorus.common;

import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import com.google.gson.JsonPrimitive;
import java.io.IOException;
import java.util.Collection;
import net.minecraft.network.chat.Component;
import net.minecraft.network.chat.ComponentUtils;
import net.minecraft.network.chat.contents.TranslatableContents;

/**
 * 说给玩家听的话。文字都在语言文件里，代码里只写键和要填进去的东西。
 * 出错的原因也带着键走，到了每个人的客户端才变成他那种语言的文字。
 */
public final class Told {
    private static final String PACKED = "\u0001";

    private Told() {}

    /** 可以原样发给别人的一句话。 */
    public static Component tr(String key, Object... args) {
        Object[] plain = args.clone();
        // 组件和文字以外的东西发不出去，先写成文字。
        for (int i = 0; i < plain.length; i++) if (!(plain[i] instanceof Component)) plain[i] = String.valueOf(plain[i]);
        return Component.translatable("skychorus." + key, plain);
    }

    /** 马上变成文字。只给玩家自己的客户端用，服务端要发 tr 给出的那一句。 */
    public static String say(String key, Object... args) { return tr(key, args).getString(); }

    /** 一串东西。中间的顿号也各看各的语言。 */
    public static Component list(Collection<String> items) { return ComponentUtils.formatList(items.stream().map(Component::literal).toList(), tr("comma")); }

    /** 做不成的原因。 */
    public static IOException io(String key, Object... args) { return io(tr(key, args)); }
    public static IOException io(Component text) { return new Failure(text); }

    /** 收到的东西不对。 */
    public static IllegalArgumentException bad(String key, Object... args) { return bad(tr(key, args)); }
    public static IllegalArgumentException bad(Component text) { return new Refusal(text); }

    /** 为什么出错。不是自己抛出的，就照系统给的说法。 */
    public static Component why(Throwable e) {
        if (e instanceof Reason r) return r.text();
        return Component.literal(e.getMessage() == null ? e.getClass().getSimpleName() : e.getMessage());
    }

    /** 存进文件里的一句话。以后读回来，仍然各看各的语言。写法和游戏自己的文字组件一样，只存键和填进去的东西。 */
    public static String pack(Component text) { return PACKED + write(text); }

    /** 读回 pack 写下的。别的文字是人手写的，照原样给出。手写的文字里去掉了控制字符，不会被当成打包过的。 */
    public static Component unpack(String text) {
        if (!text.startsWith(PACKED)) return Component.literal(text);
        try {
            return read(JsonParser.parseString(text.substring(PACKED.length())));
        } catch (RuntimeException e) {
            return Component.literal(text.substring(PACKED.length()));
        }
    }

    private static JsonElement write(Component text) {
        if (!(text.getContents() instanceof TranslatableContents t)) return new JsonPrimitive(text.getString());
        var with = new JsonArray();
        for (Object arg : t.getArgs()) with.add(arg instanceof Component c ? write(c) : new JsonPrimitive(String.valueOf(arg)));
        var out = new JsonObject();
        out.addProperty("translate", t.getKey());
        out.add("with", with);
        return out;
    }

    private static Component read(JsonElement json) {
        if (json.isJsonPrimitive()) return Component.literal(json.getAsString());
        JsonObject text = json.getAsJsonObject();
        JsonArray with = text.has("with") ? text.getAsJsonArray("with") : new JsonArray();
        return Component.translatable(text.getAsJsonPrimitive("translate").getAsString(), with.asList().stream().map(Told::read).toArray());
    }

    private interface Reason { Component text(); }

    private static final class Failure extends IOException implements Reason {
        private final transient Component text;

        Failure(Component text) { this.text = text; }

        @Override public Component text() { return text; }
        @Override public String getMessage() { return text.getString(); }
    }

    private static final class Refusal extends IllegalArgumentException implements Reason {
        private final transient Component text;

        Refusal(Component text) { this.text = text; }

        @Override public Component text() { return text; }
        @Override public String getMessage() { return text.getString(); }
    }
}
