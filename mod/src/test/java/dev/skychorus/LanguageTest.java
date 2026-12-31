package dev.skychorus;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

import dev.skychorus.common.Told;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.TreeSet;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import net.minecraft.network.chat.Component;
import org.junit.AfterClass;
import org.junit.Test;

/** 两份语言文件要对得上，代码里不能再有写死的中文。 */
public class LanguageTest {
    static final Pattern HAN = Pattern.compile("[\\p{IsHan}\\u3000-\\u303f\\uff00-\\uffef]");
    private static final Pattern HOLE = Pattern.compile("%(?:(\\d)\\$)?s|%%|%");
    private static final Path CODE = Path.of("src/main/java/dev/skychorus");
    private static final Map<String, String> ZH = Fixtures.words("zh_cn"), EN = Fixtures.words("en_us");

    /** 这些中文是拿来认歌词、断句、搜字体和对上别人的回复用的，不会给玩家看。写着“全部”的整个文件都是。 */
    private static final Map<String, List<String>> KEPT = Map.ofEntries(
            Map.entry("common/timeline/Phrases.java", List.of("全部")), Map.entry("common/timeline/Lyrics.java", List.of("全部")),
            Map.entry("common/timeline/Backing.java", List.of("全部")),
            Map.entry("client/lyrics/LyricQuery.java", List.of("全部")), Map.entry("client/sky/LineBreaker.java", List.of("全部")),
            Map.entry("client/gui/FontMenu.java", List.of("全部")), Map.entry("common/timeline/DemoTimeline.java", List.of("全部")),
            Map.entry("client/gui/Ui.java", List.of("，。、；：！？”’）》」』】…,.;:!?)%", "“‘（《「『【(<")),
            Map.entry("client/sky/TextRaster.java", List.of("思源黑体", "晚风把操场吹成了海 evening 树影沿着台阶游上来", "十")),
            Map.entry("client/config/Setting.java", List.of("开", "关")), Map.entry("client/desktop/Players.java", List.of("汽水音乐")),
            Map.entry("client/online/OnlineCache.java", List.of("、、：＊？＂＜＞｜")), Map.entry("client/online/NetEase.java", List.of("纯音乐，请欣赏")),
            // 存在歌词文件里认来源用的，显示时另有名字。
            Map.entry("client/lyrics/NetEaseLyrics.java", List.of("网易云音乐")));

    @AfterClass
    public static void backToChinese() { Fixtures.speak("zh_cn"); }

    @Test
    public void bothFilesHaveTheSameKeys() {
        assertEquals(new TreeSet<>(ZH.keySet()), new TreeSet<>(EN.keySet()));
        assertEquals("顺序也一样，方便对着看", List.copyOf(ZH.keySet()), List.copyOf(EN.keySet()));
        assertTrue(EN.values().stream().noneMatch(String::isEmpty));
    }

    @Test
    public void englishHasNoChinese() {
        EN.forEach((key, text) -> assertFalse(key + " " + text, HAN.matcher(text).find()));
        ZH.forEach((key, text) -> assertFalse(key + " 中文里不用英文的省略号 " + text, text.contains("...")));
    }

    /** 每个要填的空两边一样多。句子里有空要填时，单独的百分号要写成两个，不然游戏会把整句原样吐出来。 */
    @Test
    public void bothFilesFillTheSameHoles() {
        ZH.forEach((key, text) -> {
            assertEquals(key, holes(key, text), holes(key, EN.get(key)));
            if (key.startsWith("skychorus.")) for (String code : List.of("zh_cn", "en_us")) {
                Fixtures.speak(code);
                Object[] args = holes(key, text).toArray();
                String said = Told.say(key.substring("skychorus.".length()), args);
                assertFalse(code + " " + key + " " + said, said.contains("%s") || said.contains("%%") || said.equals(key));
                for (Object arg : args) assertTrue(code + " " + key + " " + said, said.contains(arg.toString()));
            }
        });
    }

    private static List<String> holes(String key, String text) {
        var found = new TreeSet<String>();
        int next = 0, alone = 0, pairs = 0;
        for (Matcher m = HOLE.matcher(text); m.find();) {
            if (m.group().equals("%")) alone++;
            else if (m.group().equals("%%")) pairs++;
            else found.add("#" + (m.group(1) == null ? ++next : Integer.parseInt(m.group(1))));
        }
        assertTrue(key + " 有单独的百分号：" + text, alone == 0 || pairs == 0 && found.isEmpty());
        return List.copyOf(found);
    }

    // ---- 代码

    private record Text(String file, int line, String value, String before) {}

    /** 一个源文件里的全部字符串。注释不算，写进日志的也不算。 */
    private static List<Text> texts(Path path) throws IOException {
        String s = Files.readString(path), file = CODE.relativize(path).toString().replace('\\', '/');
        List<Text> out = new ArrayList<>();
        // 从上一句结束到这里的代码，字符串只留下一对引号。
        var before = new StringBuilder();
        for (int i = 0, line = 1; i < s.length();) {
            int end = i + 1;
            if (s.startsWith("//", i)) end = s.indexOf('\n', i);
            else if (s.startsWith("/*", i)) end = s.indexOf("*/", i) + 2;
            else if (s.charAt(i) == '"' || s.charAt(i) == '\'') {
                String quote = s.startsWith("\"\"\"", i) ? "\"\"\"" : s.substring(i, i + 1);
                end = i + quote.length();
                while (!s.startsWith(quote, end)) end += s.charAt(end) == '\\' ? 2 : 1;
                if (before.indexOf("LOG.") < 0) out.add(new Text(file, line, s.substring(i + quote.length(), end), before.toString()));
                end += quote.length();
                before.append(quote).append(quote);
            } else {
                char c = s.charAt(i);
                before.append(c);
                if (c == ';' || c == '{' || c == '}') before.setLength(0);
            }
            for (; i < end; i++) if (s.charAt(i) == '\n') line++;
        }
        return out;
    }

    private static List<Text> texts() throws IOException {
        List<Text> out = new ArrayList<>();
        try (var files = Files.walk(CODE)) {
            for (Path p : files.filter(f -> f.toString().endsWith(".java")).toList()) out.addAll(texts(p));
        }
        assertTrue("源码读到了", out.size() > 1000);
        return out;
    }

    @Test
    public void nothingChineseIsWrittenIntoTheCode() throws IOException {
        List<String> left = new ArrayList<>();
        for (Text t : texts()) {
            if (!HAN.matcher(t.value).find()) continue;
            List<String> kept = KEPT.getOrDefault(t.file, List.of());
            if (!kept.contains("全部") && !kept.contains(t.value)) left.add(t.file + ":" + t.line + " " + t.value);
        }
        assertEquals("写死的中文要放进语言文件", List.of(), left);
    }

    /** 字段的初值算得比语言文件读进来还早，那时取到的只有键名。 */
    @Test
    public void nothingIsSaidBeforeTheLanguagesLoad() throws IOException {
        var early = Pattern.compile("(?s)\\s*(?:(?:private|public|protected|static|final|volatile)\\s+)+[^(]*=.*Told\\.say\\(");
        for (Text t : texts()) assertFalse(t.file + ":" + t.line + " " + t.value, early.matcher(t.before).matches());
    }

    /** 服务端说话时不能先变成文字，不然每个人看到的都是服务端那种语言。 */
    @Test
    public void theServerNeverChoosesTheLanguage() throws IOException {
        for (Text t : texts()) assertFalse(t.file + ":" + t.line, t.file.startsWith("server/") && t.before.endsWith("Told.say("));
    }

    @Test
    public void everyKeyInTheCodeIsThere() throws IOException {
        List<String> missing = new ArrayList<>();
        var used = new TreeSet<String>();
        for (Text t : texts()) {
            if (!t.value.matches("[a-zA-Z][a-zA-Z0-9_]*(\\.[a-zA-Z0-9_]+)*\\.?")) continue;
            String prefix = t.before.endsWith("translatable(") ? "" : t.file.endsWith("StationCommands.java") && t.before.endsWith("tr(") ? "skychorus.station."
                    : t.file.endsWith("LibraryServer.java") && t.before.endsWith("note(") ? "skychorus.library." : "skychorus.";
            used.add(prefix + t.value);
            used.add(t.value);
            boolean call = Pattern.compile("(?:Told\\.(?:tr|say|io|bad)|(?<![\\w.])tr|DeviceScreen\\.tr|(?<![\\w.])note|translatable)\\($").matcher(t.before).find();
            // 点号结尾的是前一半，后一半在运行时才知道。
            if (call && !t.value.endsWith(".") && !ZH.containsKey(prefix + t.value) && !(t.file.contains("/gui/") && t.before.endsWith("note("))) missing.add(t.file + ":" + t.line + " " + prefix + t.value);
        }
        assertEquals(List.of(), missing);
        List<String> idle = ZH.keySet().stream().filter(k -> k.startsWith("skychorus.") && !used(k, used)).toList();
        assertEquals("没有人用的键", List.of(), idle);
    }

    private static boolean used(String key, TreeSet<String> used) {
        if (used.contains(key) || used.contains(key.replaceFirst("^skychorus\\.(station|library)\\.", ""))) return true;
        for (int dot = key.lastIndexOf('.'); dot > "skychorus".length(); dot = key.lastIndexOf('.', dot - 1)) if (used.contains(key.substring(0, dot + 1))) return true;
        return false;
    }

    // ---- 存进文件的原因

    @Test
    public void reasonsSpeakTheReadersLanguage() {
        String kept = Told.pack(Told.tr("library.failed", Told.tr("store.recording", 7, Component.literal("a"))));
        Fixtures.speak("zh_cn");
        String chinese = Told.unpack(kept).getString();
        Fixtures.speak("en_us");
        String english = Told.unpack(kept).getString();
        assertTrue(chinese, HAN.matcher(chinese).find());
        assertFalse(english, HAN.matcher(english).find());
        assertEquals("手写的原因照原样", "再调一下 {\"translate\":1}", Told.unpack("再调一下 {\"translate\":1}").getString());
        assertEquals("坏掉的也不出错", "{", Told.unpack("\u0001{").getString());
    }
}
