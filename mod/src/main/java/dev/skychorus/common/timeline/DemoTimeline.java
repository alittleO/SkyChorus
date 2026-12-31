package dev.skychorus.common.timeline;

import dev.skychorus.common.timeline.Scene.Cue;
import java.util.List;

/** 没有音频时的快捷演示。只依赖毫秒位置，与歌曲走同一套画面。中文客户端用中文句子，别的用英文句子。 */
public final class DemoTimeline {
    public enum Demo { OFF, STATIC, CYCLE, BLOOM, SONG }
    public record Frame(int line, float shift, float phase, float pulse) {}
    public static final int PERIOD = 4400;
    public static final int TRANSITION = 200;
    private static final String[] CHINESE = {
        "晚风把操场吹成了海", "树影沿着台阶游上来", "有人在楼下喊我的名字", "回头时星星都亮了"
    };
    private static final String[] ENGLISH = {
        "The evening wind turns the field to sea", "Shadows of trees come swimming up the stairs", "Someone below is calling out my name", "And when I turn the stars have all come on"
    };

    static String line(int i, boolean chinese) { return (chinese ? CHINESE : ENGLISH)[Math.floorMod(i, count())]; }
    public static int count() { return CHINESE.length; }

    public static Frame at(Demo mode, long millis) {
        long t = Math.max(0, millis);
        long position = mode == Demo.CYCLE ? t : 0;
        int part = (int)(position % PERIOD);
        int line = (int)((position / PERIOD) % count());
        float shift = Curves.smooth((part - PERIOD + TRANSITION) / (float) TRANSITION);
        float pulse = mode == Demo.BLOOM ? Curves.accent(t, 2000) : 0;
        return new Frame(line, shift, part / (float)PERIOD, pulse);
    }

    /** 四句带逐字时间的原创短歌，首尾相接，用来看回响词、星尘和译文。 */
    private static final SongTimeline SONG = song("""
            [00:00.00]<00:00.00>晚<00:00.35>风<00:00.80>把<00:01.05>操<00:01.40>场<00:01.90>吹<00:02.20>成<00:02.45>了<00:02.70>海<00:04.10>
            [00:00.00]The evening wind turns the field into a sea
            [00:04.40]<00:04.40>树<00:04.75>影<00:05.20>沿<00:05.50>着<00:05.75>台<00:06.10>阶<00:06.55>游<00:06.90>上<00:07.20>来<00:08.40>
            [00:08.80]<00:08.80>有<00:09.10>人<00:09.40>在<00:09.65>楼<00:10.00>下<00:10.35>喊<00:10.75>我<00:11.00>的<00:11.20>名<00:11.60>字<00:12.80>
            [00:08.80]Someone downstairs is calling my name
            [00:13.20]<00:13.20>回<00:13.55>头<00:14.00>时<00:14.40>星<00:14.80>星<00:15.20>都<00:15.50>亮<00:15.90>了<00:17.30>
            """);
    /** 同一首的英文句子，时间也对着唱。译文是法文，免得小字又成了中文。 */
    private static final SongTimeline SONG_ENGLISH = song("""
            [00:00.00]<00:00.00>The <00:00.30>evening <00:01.00>wind <00:01.60>turns <00:02.00>the <00:02.20>field <00:02.80>to <00:03.05>sea<00:04.10>
            [00:00.00]Le vent du soir change la cour en mer
            [00:04.40]<00:04.40>Shadows <00:05.10>of <00:05.30>trees <00:05.90>come <00:06.20>swimming <00:06.90>up <00:07.15>the <00:07.35>stairs<00:08.40>
            [00:08.80]<00:08.80>Someone <00:09.45>below <00:10.10>is <00:10.30>calling <00:10.95>out <00:11.25>my <00:11.55>name<00:12.80>
            [00:08.80]En bas quelqu'un m'appelle par mon nom
            [00:13.20]<00:13.20>And <00:13.45>when <00:13.75>I <00:13.95>turn <00:14.70>the <00:14.90>stars <00:15.50>have <00:15.70>all <00:15.90>come <00:16.30>on<00:17.30>
            """);
    static final int SONG_PERIOD = 4 * PERIOD + 7_500;

    private static SongTimeline song(String words) {
        return new SongTimeline(Lyrics.parse(words), Show.of(List.of(new Show.Event(Show.Kind.DIM, 14_900, 1_000, 0.4f), new Show.Event(Show.Kind.BLOOM, 15_900, 2_000, 0.7f))));
    }

    /** 演示也要提前准备字形。 */
    public static List<Scene.Need> upcoming(Demo mode, long millis, boolean chinese) {
        return mode == Demo.SONG ? (chinese ? SONG : SONG_ENGLISH).upcoming(Math.max(0, millis) % SONG_PERIOD, 4) : List.of();
    }

    public static Scene scene(Demo mode, long millis, boolean chinese) {
        if (mode == Demo.SONG) return (chinese ? SONG : SONG_ENGLISH).at(Math.max(0, millis) % SONG_PERIOD);
        Frame f = at(mode, millis);
        String now = line(f.line(), chinese), next = line(f.line() + 1, chinese), after = line(f.line() + 2, chinese);
        if (mode != Demo.CYCLE) return new Scene(List.of(new Cue(now, 1, 0, 1, 0, -1)), 0, f.pulse());
        return new Scene(List.of(
                new Cue(now, 1, f.shift(), 1, f.phase(), -1),
                new Cue(next, f.shift(), 0, 1, 0, -1),
                new Cue(after, 0, 0, f.shift(), 0, -1)), 0, 0);
    }
}
