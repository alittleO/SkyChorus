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
     * 前十二款随模组自带：朱雀仿宋、电影宋体、霞鹜文楷、悠哉、得意黑、秋鸿楷、春风楷、佛系体、龙藏体、志莽行书、马善政楷书、流江毛草。
     * 后面是系统里的黑体和宋体，以及 font.custom 指定的字体。
     */
    public enum Font { ZHUQUE, CINEMA, WENKAI, YOZAI, SMILEY, QIUHONG, CHUNFENG, FOXI, LONGCANG, ZHIMANG, MASHAN, LIUJIAN, SANS, SYSTEM, CUSTOM;
        public boolean bundled() { return ordinal() < SANS.ordinal(); }
    }
    /**
     * 字母和数字单独用哪款字体。AUTO 照中文字体原本的搭配。接着四款是西文衬线，再后面七款取自中文字体里的字母，最后是系统里的无衬线和衬线，以及 font.latin.custom 指定的字体。
     */
    public enum Latin { AUTO, INSTRUMENT, CORMORANT, BODONI, DMSERIF, WENKAI, YOZAI, SMILEY, LONGCANG, ZHIMANG, MASHAN, LIUJIAN, SANS, SYSTEM, CUSTOM;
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
    private static final int VERSION = 7;

    private final List<Setting<?>> all = new ArrayList<>();
    private final Path file;
    private boolean loading, held, waiting;
    private JsonObject unknown = new JsonObject();
    private String problem;

    public final Choice<Font> font = choice("font", "中文字体。自带 zhuque 朱雀仿宋、cinema 电影宋体、wenkai 霞鹜文楷、yozai 悠哉、smiley 得意黑、qiuhong 秋鸿楷、chunfeng 春风楷、foxi 佛系体、longcang 龙藏体、zhimang 志莽行书、mashan 马善政楷书、liujian 流江毛草，sans 和 system 用系统里的黑体和宋体，custom 用 font.custom 指定的", Font.ZHUQUE);
    public final Text fontCustom = add(new Text("font.custom", "自选的中文字体。可以是 skychorus/client/fonts 里的文件名、.ttf 或 .otf 文件的完整路径，或者系统里字体的名字", this::save));
    public final Choice<Latin> latin = choice("font.latin", "英文字体，管字母和数字。auto 照中文字体原本的搭配，自带 instrument、cormorant、bodoni、dmserif 四款衬线，wenkai、yozai、smiley、longcang、zhimang、mashan、liujian 用那款中文字体里的字母，sans 和 system 用系统里的无衬线和衬线，custom 用 font.latin.custom 指定的", Latin.AUTO);
    public final Text latinCustom = add(new Text("font.latin.custom", "自选的英文字体，写法和 font.custom 一样", this::save));
    public final Range size = range("font.size", "主句大小，百分比。同样的大小，离得越近看上去越大", 100, 50, 250);
    public final Range widest = range("line.width", "一行最多排多少个字宽。放得下就只排一行，更长的才折成两行。字调得很大时会自动收窄，不排到画面外面去", 24, 8, 40);
    public final Range curve = range("curve", "天空曲率，百分比。0 是一块平面，100 贴着扣在地上的天盖，150 弯得更多", 100, 0, 150);
    public final Range distance = range("distance", "歌词离玩家多远，也就是天盖的半径，单位为格。越近字越大、弯得越明显，越远越小、越平", 32, 8, 96);
    public final Range height = range("height", "歌词挂得多高，仰角的度数。0 贴着地平线，80 快到头顶。锁定方位时换成那时看着的高度", 12, 0, 80);
    public final Range follow = range("follow", "歌词缓慢跟随视角，百分比，越大跟得越快。0 为不跟随，歌词一直挂在锁定的方位", 0, 0, 100);
    public final Range sides = range("sides", "绕着人一共在几个方向挂歌词。1 只在锁定的方位，2 前后各一份，4 四面都有。主句每一面相同，两翼的词各不相同", 1, 1, 4);
    public final Range dust = range("dust", "字顶光效的强度，百分比。0 为没有", 100, 0, 200);
    public final Choice<Sparkle> sparkle = choice("dust.style", "字顶光效的样子。bars 是立在字顶的一根根竖条，dust 是一粒粒散开的星尘", Sparkle.BARS);
    public final Toggle wings = toggle("wings", "散向整片天空的回响词", true);
    public final Range wingCount = range("wings.count", "主句两边各最多同时有几个清晰的词。背后的虚影和身侧的回声跟着增减", 12, 1, 14);
    public final Toggle wingUneven = toggle("wings.uneven", "两翼的词时多时少，wings.count 是最多的时候。关掉后一直保持那么多", true);
    public final Toggle wingFonts = toggle("wings.fonts", "两翼的每个词各用一款字体，从自带的十二款和自己导入的里随机挑。关着时都和主句相同", false);
    public final Choice<Spread> spread = choice("wings.spread", "两翼排布。apart 避让分散，layered 自然叠影，tight 紧密重叠", Spread.LAYERED);
    public final Choice<Theme> theme = choice("theme", "色盘。cover 取自封面，没有封面时随昼夜", Theme.COVER);
    public final Choice<Stars> stars = choice("stars", "星空怎样响应音乐", Stars.MARKED);
    public final Range starBrightness = range("stars.brightness", "星空亮度，百分比", 100, 0, 200);
    public final Range starDensity = range("stars.density", "星星数量，百分比", 100, 0, 200);
    public final Toggle starTint = toggle("stars.tint", "星星染上主题色", true);
    public final Toggle calm = toggle("calm", "减少动态效果", false);
    public final Choice<Below> below = choice("below", "主句下方的小字。next 下一句歌词，translation 译文，smart 有译文时显示译文、没有时显示下一句，off 只留主句", Below.NEXT);
    public final Toggle credits = toggle("credits", "显示开头的词曲、编曲等说明行", true);

    public final Range volume = range("volume", "音量，与游戏主音量相乘", 80, 0, 100);
    public final Toggle hifi = toggle("hifi", "原声直通。没有喇叭出声时，录音里的每个样本原样送到声卡，不加宽、不加余响", false);
    public final Choice<Loudness.Mode> replayGain = choice("replaygain", "响度均衡，按录音里的 ReplayGain 标签把响度拉齐。off 不管，album 保留一张专辑里各首的强弱，track 每首都一样响", Loudness.Mode.OFF);
    public final Choice<Field> field = choice("field", "声场。没有摆喇叭时总是四面八方", Field.OMNI);
    public final Range blend = range("field.blend", "hybrid 里喇叭占的比例", 65, 0, 100);
    public final Range width = range("field.width", "omni 的宽阔程度", 50, 0, 100);
    public final Range reverb = range("field.reverb", "开阔余响", 20, 0, 100);
    public final Range muffle = range("field.muffle", "隔墙发闷的程度", 80, 0, 100);
    public final Range range = range("field.range", "喇叭能传多远，单位为格", 48, 8, 128);
    public final Range bluetooth = range("bluetooth", "蓝牙延迟补偿，毫秒。歌词比声音早就调大", 0, -200, 1000);
    public final Toggle duck = toggle("bgm.duck", "放歌时压低原版背景音乐", true);
    public final Range duckTo = range("bgm.level", "压低后剩下的音量，百分比", 15, 0, 100);

    public final Toggle online = toggle("online", "本地没有歌词时到网上查找。会向 lyrics.source 选的歌词源发出歌名、歌手、专辑和时长", false);
    public final Choice<Words> words = choice("lyrics.source", "到哪里找歌词。auto 时中文歌先问网易云音乐，别的先问 LRCLIB，没有再问另一家，netease 和 lrclib 只问那一家", Words.AUTO);
    public final Toggle desktop = toggle("desktop", "跟随电脑播放器，仅限 Windows。读取系统媒体会话里的歌名、歌手、专辑、封面和进度，让天空跟着走。声音仍由那边自己出，本地没有歌词时会到网上查找", false);
    public final Text desktopPlayer = add(new Text("desktop.player", "只跟随这一个播放器，写它在系统里的名字，例如 cloudmusic.exe。空着时自动选正在放歌的那个", this::save));
    public final Toggle desktopWeb = toggle("desktop.web", "跟随浏览器时也自动找歌词。打开后，网页里视频和音乐的标题会发给歌词源", false);
    public final Text desktopOffset = add(new Text("desktop.offset", "每个电脑播放器各自的微调，毫秒，正数让歌词提前。写成 cloudmusic.exe=200;spotify.exe=-100", this::save));
    public final Range onlineCache = range("cache.online", "在线取来的歌最多缓存多少 GiB，超过后先删最久没听的", 2, 1, 64);
    public final Toggle mirror = toggle("mirror", "服主另设了放歌的网址时，先从那里取录音。那个网站会看到你的网络地址", true);
    public final Range cache = range("cache", "别人广播的歌最多缓存多少 GiB，超过后先删最久没听的", 2, 1, 64);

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
                    note("设置 " + setting.key + " " + e.getMessage() + "，已用默认值");
                }
            }
        } catch (IOException e) {
            note("设置读不了，" + e.getMessage());
        } catch (JsonParseException | IllegalStateException e) {
            // 手改坏的文件留一份，下次保存才不会把内容弄丢。
            Path kept = file.resolveSibling("config.damaged.json");
            try {
                Files.copy(file, kept, StandardCopyOption.REPLACE_EXISTING);
            } catch (IOException ignored) {
                // 备份不了也不影响使用默认设置。
            }
            note("设置文件不是有效的 JSON，这次用默认值，原文件已另存为 " + kept.getFileName());
        } finally {
            loading = false;
        }
    }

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
    }

    private static boolean is(JsonObject root, String key, String old) {
        return root.get(key) instanceof JsonPrimitive value && value.getAsString().equals(old);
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
            note("设置没有存下来，" + e.getMessage());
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

    private Toggle toggle(String key, String note, boolean fallback) { return add(new Toggle(key, note, fallback, this::save)); }

    private Range range(String key, String note, int fallback, int min, int max) {
        return add(new Range(key, note, fallback, min, max, this::save));
    }

    private <E extends Enum<E>> Choice<E> choice(String key, String note, E fallback) {
        return add(new Choice<>(key, note, fallback, this::save));
    }
}
