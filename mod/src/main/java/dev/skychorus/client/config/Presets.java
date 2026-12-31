package dev.skychorus.client.config;

import com.google.gson.JsonObject;
import com.google.gson.JsonParseException;
import com.google.gson.JsonParser;
import com.google.gson.JsonPrimitive;
import dev.skychorus.SkyChorus;
import dev.skychorus.common.Told;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * 存下来的几套样子，放在 skychorus/client/presets.json。一套记着字体、色盘、仰角和回响词，换上时只动这几项，别的设置照旧。
 * 只在客户端主线程使用。第一次用到时才读文件，那时语言文件已经在了，出错的原因说得清楚。
 */
public final class Presets {
    /** 最多存几套，名字最长几个字。 */
    public static final int MOST = 40, LONGEST = 24;

    private final Config config;
    private final Path file;
    /** 按存下的先后排着。 */
    private Map<String, JsonObject> all;
    private String now = "", problem;

    Presets(Config config) {
        this.config = config;
        file = config.file().resolveSibling("presets.json");
    }

    /** 一套里记着哪些设置。 */
    private List<Setting<?>> kept() {
        return List.of(config.font, config.fontCustom, config.latin, config.latinCustom, config.theme, config.height,
                config.wings, config.wingCount, config.spread, config.wingUneven, config.wingFonts);
    }

    /** 没有用自选字体时，那一项里剩着的旧名字和样子无关。 */
    private boolean matters(Setting<?> s) {
        return s == config.fontCustom ? config.font.get() == Config.Font.CUSTOM : s != config.latinCustom || config.latin.get() == Config.Latin.CUSTOM;
    }

    public Path file() { return file; }
    public List<String> names() { return List.copyOf(all().keySet()); }

    /** 最近换上或存下的那一套。没有时为空。 */
    public String now() { return all().containsKey(now) ? now : ""; }

    /** 换上以后又动过其中哪一项。 */
    public boolean changed() {
        JsonObject look = all().get(now);
        return look != null && kept().stream().anyMatch(s -> look.get(s.key) instanceof JsonPrimitive v && !s.is(v.getAsString()));
    }

    /** 名字里去掉控制字符和颜色代码，太长就截断。 */
    public static String clean(String name) {
        var out = new StringBuilder();
        name.strip().codePoints().filter(c -> !Character.isISOControl(c) && c != '\u00a7').limit(LONGEST).forEach(out::appendCodePoint);
        return out.toString().strip();
    }

    /** 把现在的样子存成一套。同名的换成新的，次序不变。名字空着或存满时抛出 IllegalArgumentException。返回存下的名字。 */
    public String save(String name) {
        String key = clean(name);
        if (key.isEmpty()) throw Told.bad("preset.nameless");
        if (!all().containsKey(key) && all.size() >= MOST) throw Told.bad("preset.full", MOST);
        var look = new JsonObject();
        for (Setting<?> s : kept()) if (matters(s)) look.add(s.key, s.json());
        all.put(key, look);
        now = key;
        write();
        return key;
    }

    /** 换上一套。返回字体变了没有，变了要重新准备字形。没有这一套时抛出 IllegalArgumentException。 */
    public boolean use(String name) {
        JsonObject look = all().get(name);
        if (look == null) throw Told.bad("preset.missing", name);
        String before = fonts();
        // 十来项一起换，只写一次盘。
        config.hold(true);
        for (Setting<?> s : kept()) {
            if (!(look.get(s.key) instanceof JsonPrimitive value)) continue;
            try {
                s.parse(value.getAsString());
            } catch (IllegalArgumentException e) {
                note(Told.say("preset.wrong", name, s.key, e.getMessage()));
            }
        }
        config.hold(false);
        if (!name.equals(now)) {
            now = name;
            write();
        }
        return !before.equals(fonts());
    }

    private String fonts() { return config.font.show() + '\n' + config.fontCustom.get() + '\n' + config.latin.show() + '\n' + config.latinCustom.get(); }

    /** 删掉一套，现在的样子不变。没有这一套时抛出 IllegalArgumentException。 */
    public void remove(String name) {
        if (all().remove(name) == null) throw Told.bad("preset.missing", name);
        if (name.equals(now)) now = "";
        write();
    }

    /** 上次读写遇到的问题，取走后清空。没有时为 null。 */
    public String problem() {
        String p = problem;
        problem = null;
        return p;
    }

    /** 下次用到时重新读文件。 */
    public void reload() { all = null; }

    private Map<String, JsonObject> all() {
        if (all != null) return all;
        all = new LinkedHashMap<>();
        now = "";
        try {
            if (!Files.exists(file)) return all;
            JsonObject root = JsonParser.parseString(Files.readString(file)).getAsJsonObject();
            for (var entry : root.getAsJsonObject("presets").entrySet()) {
                String name = clean(entry.getKey());
                if (!name.isEmpty() && entry.getValue() instanceof JsonObject look) all.put(name, look);
            }
            if (root.get("now") instanceof JsonPrimitive last) now = last.getAsString();
        } catch (IOException e) {
            note(Told.say("preset.unread", e.getMessage()));
        } catch (JsonParseException | IllegalStateException | ClassCastException | NullPointerException e) {
            note(Told.say("preset.json", JsonFile.aside(file).getFileName()));
        }
        return all;
    }

    private void write() {
        var looks = new JsonObject();
        all.forEach(looks::add);
        var root = new JsonObject();
        root.addProperty("now", now);
        root.add("presets", looks);
        try {
            JsonFile.write(file, root);
        } catch (IOException e) {
            note(Told.say("preset.unsaved", e.getMessage()));
        }
    }

    private void note(String text) {
        problem = text;
        SkyChorus.LOG.warn("[SkyChorus] {}", text);
    }
}
