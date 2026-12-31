package dev.skychorus.client.config;

import com.google.gson.GsonBuilder;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParseException;
import com.google.gson.JsonParser;
import com.google.gson.JsonPrimitive;
import dev.skychorus.SkyChorus;
import dev.skychorus.client.config.Setting.Choice;
import dev.skychorus.client.config.Setting.Range;
import dev.skychorus.client.config.Setting.Text;
import dev.skychorus.client.config.Setting.Toggle;
import dev.skychorus.client.play.PlayMode;
import dev.skychorus.common.Told;
import dev.skychorus.common.song.Loudness;
import dev.skychorus.common.timeline.SongTimeline.Below;
import dev.skychorus.common.timeline.SongTimeline.Sparkle;
import dev.skychorus.common.timeline.SongTimeline.Spread;
import java.io.IOException;
import java.nio.file.AtomicMoveNotSupportedException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.util.ArrayList;
import java.util.List;

/**
 * 全部个人设置，保存在 skychorus/client/config.json。改动立即写盘。
 * 在客户端主线程修改，其他线程可以随时读取。
 */
public final class Config {
    /**
     * 前四款随模组自带：朱雀仿宋、演示春风楷、龙藏体、悠哉。后面是系统里的楷体、宋体和黑体，以及 font.custom 指定的字体。
     */
    public enum Font { ZHUQUE, CHUNFENG, LONGCANG, YOZAI, KAI, SYSTEM, SANS, CUSTOM;
        public boolean bundled() { return ordinal() < KAI.ordinal(); }
    }
    /**
     * 字母和数字单独用哪款字体。AUTO 照中文字体原本的搭配。接着四款是西文衬线，再后面两款取自中文字体里的字母，最后是系统里的无衬线和衬线，以及 font.latin.custom 指定的字体。
     */
    public enum Latin { AUTO, INSTRUMENT, CORMORANT, BODONI, DMSERIF, YOZAI, LONGCANG, SANS, SYSTEM, CUSTOM;
        public boolean bundled() { return this != AUTO && ordinal() < SANS.ordinal(); }
    }
    /** 封面取色、四套固定色盘，或随昼夜变化。 */
    public enum Theme { COVER, ROSE, SUNSET, NIGHT, PLAIN, DAYLIGHT }
    /** 只听演出标记、跟着低音呼吸、安静常驻、不要星星。 */
    public enum Stars { MARKED, REACTIVE, AMBIENT, OFF }
    /** 四面八方、只从喇叭出声、两者混合。 */
    public enum Field { OMNI, SPEAKERS, HYBRID }
    /** 到哪里找歌词。AUTO 时中文歌先问网易云，别的先问 LRCLIB，没有再问另一家。 */
    public enum Words { AUTO, NETEASE, LRCLIB }

    /** 设置文件的版本。以前每次保存都把默认值一起写下，默认值改了以后要认得出来。 */
    private static final int VERSION = 8;

    private final List<Setting<?>> all = new ArrayList<>();
    private final Path file;
    private boolean loading, held, waiting;
    private JsonObject unknown = new JsonObject();
    private String problem;

    public final Choice<Font> font = choice("font", Font.ZHUQUE);
    public final Text fontCustom = add(new Text("font.custom", this::save));
    public final Choice<Latin> latin = choice("font.latin", Latin.AUTO);
    public final Text latinCustom = add(new Text("font.latin.custom", this::save));
    public final Range size = range("font.size", 100, 50, 250);
    public final Range widest = range("line.width", 24, 8, 40);
    public final Range curve = range("curve", 100, 0, 150);
    public final Range distance = range("distance", 32, 8, 96);
    public final Range height = range("height", 12, 0, 80);
    public final Range follow = range("follow", 0, 0, 100);
    public final Range sides = range("sides", 1, 1, 4);
    public final Range dust = range("dust", 100, 0, 200);
    public final Choice<Sparkle> sparkle = choice("dust.style", Sparkle.DUST);
    public final Toggle wings = toggle("wings", true);
    public final Range wingCount = range("wings.count", 12, 1, 14);
    public final Toggle wingUneven = toggle("wings.uneven", true);
    public final Toggle wingFonts = toggle("wings.fonts", false);
    public final Choice<Spread> spread = choice("wings.spread", Spread.LAYERED);
    public final Choice<Theme> theme = choice("theme", Theme.COVER);
    public final Choice<Stars> stars = choice("stars", Stars.MARKED);
    public final Range starBrightness = range("stars.brightness", 100, 0, 200);
    public final Range starDensity = range("stars.density", 100, 0, 200);
    public final Toggle starTint = toggle("stars.tint", true);
    public final Toggle calm = toggle("calm", false);
    public final Choice<Below> below = choice("below", Below.NEXT);
    public final Toggle credits = toggle("credits", true);
    public final Toggle titleLyric = toggle("title.lyric", true);

    public final Range volume = range("volume", 80, 0, 100);
    public final Choice<PlayMode> playMode = choice("play.mode", PlayMode.LOOP);
    public final Toggle hifi = toggle("hifi", false);
    public final Choice<Loudness.Mode> replayGain = choice("replaygain", Loudness.Mode.OFF);
    public final Choice<Field> field = choice("field", Field.OMNI);
    public final Range blend = range("field.blend", 65, 0, 100);
    public final Range width = range("field.width", 50, 0, 100);
    public final Range reverb = range("field.reverb", 20, 0, 100);
    public final Range muffle = range("field.muffle", 80, 0, 100);
    public final Range range = range("field.range", 48, 8, 128);
    public final Range bluetooth = range("bluetooth", 0, -200, 1000);
    public final Toggle duck = toggle("bgm.duck", true);
    public final Range duckTo = range("bgm.level", 15, 0, 100);

    public final Toggle online = toggle("online", false);
    public final Choice<Words> words = choice("lyrics.source", Words.AUTO);
    public final Toggle desktop = toggle("desktop", false);
    public final Text desktopPlayer = add(new Text("desktop.player", this::save));
    public final Toggle desktopWeb = toggle("desktop.web", false);
    public final Text desktopOffset = add(new Text("desktop.offset", this::save));
    public final Range onlineCache = range("cache.online", 2, 1, 64);
    public final Toggle mirror = toggle("mirror", true);
    public final Range cache = range("cache", 2, 1, 64);

    public Config(Path gameDirectory) {
        file = gameDirectory.resolve("skychorus").resolve("client").resolve("config.json");
        load();
    }

    public List<Setting<?>> all() { return all; }
    public Path file() { return file; }

    /** 上次读写遇到的问题，取走后清空。没有时为 null。 */
    public String problem() {
        String p = problem;
        problem = null;
        return p;
    }

    /** 重新读取文件。没写到的设置用默认值。 */
    public void load() {
        loading = true;
        try {
            all.forEach(Setting::reset);
            unknown = new JsonObject();
            if (!Files.exists(file)) return;
            JsonObject root = JsonParser.parseString(Files.readString(file)).getAsJsonObject();
            upgrade(root);
            for (var entry : root.entrySet()) {
                Setting<?> setting = all.stream().filter(s -> s.key.equals(entry.getKey())).findFirst().orElse(null);
                JsonElement value = entry.getValue();
                // 新版本写的设置，旧版本读到时原样留着。
                if (setting == null) {
                    unknown.add(entry.getKey(), value);
                    continue;
                }
                try {
                    setting.parse(value.isJsonPrimitive() ? value.getAsString() : value.toString());
                } catch (IllegalArgumentException e) {
                    note(Told.say("config.wrong", setting.key, e.getMessage()));
                }
            }
        } catch (IOException e) {
            note(Told.say("config.unread", e.getMessage()));
        } catch (JsonParseException | IllegalStateException e) {
            // 手改坏的文件留一份，下次保存才不会把内容弄丢。
            Path kept = file.resolveSibling("config.damaged.json");
            try {
                Files.copy(file, kept, StandardCopyOption.REPLACE_EXISTING);
            } catch (IOException ignored) {
                // 备份不了也不影响使用默认设置。
            }
            note(Told.say("config.json", kept.getFileName()));
        } finally {
            loading = false;
        }
    }

    /** 0.7.0 起不再自带的字体。中文和英文两项里都可能写着。 */
    private static final List<String> RETIRED = List.of("cinema", "wenkai", "smiley", "qiuhong", "foxi", "zhimang", "mashan", "liujian");

    /** 旧文件里仍是当时默认值的项换成新的默认值，改过的照旧。 */
    private static void upgrade(JsonObject root) {
        JsonElement written = root.remove("version");
        int version = written instanceof JsonPrimitive p && p.isNumber() ? p.getAsInt() : 1;
        if (version < 2) {
            if (is(root, "font", "serif")) root.remove("font");
            if (is(root, "wings.count", "6")) root.remove("wings.count");
        }
        if (version < 3) {
            if (is(root, "wings.count", "8")) root.remove("wings.count");
            // 以前只有开和关。
            if (is(root, "dust", "false")) root.addProperty("dust", 0);
            else root.remove("dust");
            root.remove("translation");
        }
        if (version < 4) {
            // 大小改为以 48 格远处为准，以前的数字对不上了。
            root.remove("distance");
            root.remove("font.size");
        }
        if (version < 5 && is(root, "distance", "48")) root.remove("distance");
        if (version < 6 && is(root, "wings.fonts", "true")) root.remove("wings.fonts");
        if (version < 7 && is(root, "distance", "24")) root.remove("distance");
        if (version < 8 && is(root, "dust.style", "bars")) root.remove("dust.style");
        // 写着已经拿掉的字体时，不声不响地换回默认的。
        for (String gone : RETIRED) for (String key : List.of("font", "font.latin")) if (is(root, key, gone)) root.remove(key);
    }

    private static boolean is(JsonObject root, String key, String old) {
        return root.get(key) instanceof JsonPrimitive value && value.getAsString().equalsIgnoreCase(old);
    }

    public void resetAll() {
        loading = true;
        all.forEach(Setting::reset);
        loading = false;
        save();
    }

    /** 拖动滑块时先不写盘，松手后写一次。值照样立刻生效。 */
    public void hold(boolean on) {
        held = on;
        if (on || !waiting) return;
        waiting = false;
        save();
    }

    private void save() {
        if (loading) return;
        if (held) {
            waiting = true;
            return;
        }
        JsonObject root = new JsonObject();
        root.addProperty("version", VERSION);
        for (Setting<?> s : all) root.add(s.key, s.json());
        unknown.entrySet().forEach(e -> root.add(e.getKey(), e.getValue()));
        Path next = file.resolveSibling("config.json.tmp");
        try {
            Files.createDirectories(file.getParent());
            Files.writeString(next, new GsonBuilder().setPrettyPrinting().disableHtmlEscaping().create().toJson(root) + "\n");
            try {
                Files.move(next, file, StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING);
            } catch (AtomicMoveNotSupportedException e) {
                Files.move(next, file, StandardCopyOption.REPLACE_EXISTING);
            }
        } catch (IOException e) {
            note(Told.say("config.unsaved", e.getMessage()));
        }
    }

    private void note(String text) {
        problem = text;
        SkyChorus.LOG.warn("[SkyChorus] {}", text);
    }

    private <S extends Setting<?>> S add(S setting) {
        all.add(setting);
        return setting;
    }

    private Toggle toggle(String key, boolean fallback) { return add(new Toggle(key, fallback, this::save)); }

    private Range range(String key, int fallback, int min, int max) {
        return add(new Range(key, fallback, min, max, this::save));
    }

    private <E extends Enum<E>> Choice<E> choice(String key, E fallback) {
        return add(new Choice<>(key, fallback, this::save));
    }
}
