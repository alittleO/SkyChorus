package dev.skychorus.common.timeline;

import dev.skychorus.common.Told;
import dev.skychorus.common.timeline.Lyrics.Raw;
import dev.skychorus.common.timeline.Lyrics.Text;
import dev.skychorus.common.timeline.Lyrics.Word;
import java.io.IOException;
import java.io.StringReader;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import javax.xml.parsers.DocumentBuilderFactory;
import javax.xml.parsers.ParserConfigurationException;
import org.w3c.dom.Element;
import org.w3c.dom.Node;
import org.xml.sax.InputSource;
import org.xml.sax.SAXException;
import org.xml.sax.helpers.DefaultHandler;

/**
 * TTML 逐字歌词，Apple Music 和 AMLL 都用这种格式。取正文、逐字起止时间和译文，
 * 背景人声与注音不进主句。译文可以写在句子里，也可以写在文件头里按句子编号对应。
 */
final class Ttml {
    private Ttml() {}

    static boolean matches(String text) {
        String head = text.length() > 2_000 ? text.substring(0, 2_000) : text;
        return head.stripLeading().startsWith("<") && (head.contains("<tt ") || head.contains("<tt>") || head.contains(":tt "));
    }

    static Lyrics parse(String text) {
        Element root;
        try {
            var factory = DocumentBuilderFactory.newDefaultNSInstance();
            // 歌词文件来自外面，不让它引用别的文件或网址。
            factory.setFeature("http://apache.org/xml/features/disallow-doctype-decl", true);
            factory.setExpandEntityReferences(false);
            var builder = factory.newDocumentBuilder();
            builder.setErrorHandler(new DefaultHandler());
            root = builder.parse(new InputSource(new StringReader(text.stripLeading()))).getDocumentElement();
        } catch (SAXException | IOException | ParserConfigurationException e) {
            throw Told.bad("words.ttml", Told.why(e));
        }
        Map<String, String> translations = headTranslations(root);
        List<Raw> raw = new ArrayList<>();
        var lines = root.getElementsByTagNameNS("*", "p");
        for (int i = 0; i < lines.getLength(); i++) {
            Raw line = line((Element)lines.item(i), translations);
            if (line != null) raw.add(line);
        }
        return Lyrics.of(raw, 0);
    }

    private static Raw line(Element p, Map<String, String> translations) {
        var voice = new Voice();
        voice.collect(p);
        int length = voice.text.trim();
        if (length == 0) return null;
        List<Word> words = new ArrayList<>();
        for (Word w : voice.words) {
            int to = Math.min(w.to(), length);
            if (to > w.from()) words.add(new Word(w.startMs(), w.endMs(), w.from(), to));
        }
        long start = time(p.getAttribute("begin")), end = time(p.getAttribute("end"));
        if (start < 0 && !words.isEmpty()) start = words.getFirst().startMs();
        if (start < 0) return null;
        if (words.size() < 2) words.clear();
        String translation = voice.translation != null ? voice.translation : translations.get(attribute(p, "key"));
        return new Raw(start, end, end > start, voice.text.toString(), words, translation);
    }

    /** 一句里的主唱声部。 */
    private static final class Voice {
        final Text text = new Text();
        final List<Word> words = new ArrayList<>();
        String translation;
        private boolean chinese;

        void collect(Node parent) {
            for (Node n = parent.getFirstChild(); n != null; n = n.getNextSibling()) {
                if (n.getNodeType() == Node.TEXT_NODE || n.getNodeType() == Node.CDATA_SECTION_NODE) {
                    text.add(literal(n));
                } else if (n instanceof Element e) {
                    element(e);
                }
            }
        }

        private void element(Element e) {
            String role = attribute(e, "role");
            if (role.equals("x-translation")) {
                String t = e.getTextContent().strip();
                boolean zh = language(e).startsWith("zh");
                // 有好几种译文时优先中文。
                if (!t.isEmpty() && (translation == null || zh && !chinese)) {
                    translation = t;
                    chinese = zh;
                }
                return;
            }
            if (role.startsWith("x-") || e.getLocalName().equals("metadata")) return;
            if (e.getLocalName().equals("br")) {
                text.add(' ');
                return;
            }
            long begin = time(e.getAttribute("begin"));
            int from = text.length();
            if (begin < 0 || e.getElementsByTagNameNS("*", "span").getLength() > 0) {
                collect(e);
                return;
            }
            text.add(e.getTextContent());
            if (text.length() > from) words.add(new Word(begin, time(e.getAttribute("end")), from, text.length()));
        }

        /** 排版用的换行和缩进不是歌词。只有夹在两个西文词之间时才当作空格。 */
        private String literal(Node n) {
            String s = n.getNodeValue();
            if (!s.isBlank() || s.indexOf('\n') < 0) return s;
            Node next = n.getNextSibling();
            String after = next == null ? "" : next.getTextContent().stripLeading();
            String before = text.toString();
            return !before.isEmpty() && !after.isEmpty() && latin(before.charAt(before.length() - 1)) && latin(after.charAt(0))
                    ? " " : "";
        }

        private static boolean latin(char c) { return c <= 0x24F && !Character.isWhitespace(c); }
    }

    /** 文件头里按句子编号存放的译文。有好几种语言时优先中文。 */
    private static Map<String, String> headTranslations(Element root) {
        Map<String, String> best = Map.of();
        boolean chinese = false;
        var all = root.getElementsByTagNameNS("*", "translation");
        for (int i = 0; i < all.getLength(); i++) {
            Element translation = (Element)all.item(i);
            // replacement 是繁简替换这类整句改写，不是译文。
            if (translation.getAttribute("type").equals("replacement")) continue;
            boolean zh = language(translation).startsWith("zh");
            if (!best.isEmpty() && (chinese || !zh)) continue;
            Map<String, String> found = new HashMap<>();
            var texts = translation.getElementsByTagNameNS("*", "text");
            for (int k = 0; k < texts.getLength(); k++) {
                Element t = (Element)texts.item(k);
                String value = t.getTextContent().strip();
                if (!value.isEmpty()) found.put(t.getAttribute("for"), value);
            }
            best = found;
            chinese = zh;
        }
        return best;
    }

    private static String language(Element e) { return attribute(e, "lang").toLowerCase(Locale.ROOT); }

    /** 按本名取属性，不管前缀写成什么。没有时为空串。 */
    private static String attribute(Element e, String name) {
        var all = e.getAttributes();
        for (int i = 0; i < all.getLength(); i++) if (name.equals(all.item(i).getLocalName())) return all.item(i).getNodeValue();
        return "";
    }

    /** 时间写法有 h:mm:ss.fff、mm:ss.fff、ss.fff，以及带 h、m、s、ms 单位的数字。读不懂时为 -1。 */
    static long time(String s) {
        s = s.strip();
        try {
            double unit = 1000;
            if (s.endsWith("ms")) {
                unit = 1;
                s = s.substring(0, s.length() - 2);
            } else if (!s.isEmpty() && "hms".indexOf(s.charAt(s.length() - 1)) >= 0) {
                unit = switch (s.charAt(s.length() - 1)) {
                    case 'h' -> 3_600_000;
                    case 'm' -> 60_000;
                    default -> 1000;
                };
                s = s.substring(0, s.length() - 1);
            }
            double value = 0;
            for (String part : s.split(":", -1)) value = value * 60 + Double.parseDouble(part);
            return value >= 0 && value < 1e6 ? Math.round(value * unit) : -1;
        } catch (NumberFormatException e) {
            return -1;
        }
    }
}
