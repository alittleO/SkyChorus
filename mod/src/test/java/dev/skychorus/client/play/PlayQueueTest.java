package dev.skychorus.client.play;

import static dev.skychorus.client.play.PlayMode.LOOP;
import static dev.skychorus.client.play.PlayMode.ONCE;
import static dev.skychorus.client.play.PlayMode.ORDER;
import static dev.skychorus.client.play.PlayMode.REPEAT;
import static dev.skychorus.client.play.PlayMode.SHUFFLE;
import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNotEquals;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Random;
import org.junit.Test;

public class PlayQueueTest {
    private static final List<String> LIST = List.of("一", "二", "三", "四", "五", "六");

    private static PlayQueue<String> from(String song) {
        var q = new PlayQueue<String>(new Random(5));
        q.play(LIST, song);
        return q;
    }

    @Test
    public void eachModeKnowsWhatComesNext() {
        assertEquals("五", from("四").next(LOOP, false));
        assertEquals("列表循环放到最后一首就从头来", "一", from("六").next(LOOP, false));
        assertEquals("单曲循环一直是它", "四", from("四").next(REPEAT, false));
        assertEquals("五", from("四").next(ORDER, false));
        assertNull("顺序播放到头就停", from("六").next(ORDER, false));
        assertNull("只放一首就停", from("四").next(ONCE, false));
        var q = from("六");
        assertNull(q.next(ORDER, false));
        assertEquals("停下以后仍是刚才那首，按播放键从它放起", "六", q.now());
    }

    /** 玩家自己按下一首时，什么模式都往后走。 */
    @Test
    public void askingAlwaysMovesOn() {
        for (PlayMode mode : new PlayMode[] {LOOP, REPEAT, ORDER, ONCE}) {
            var q = from("五");
            assertEquals("六", q.next(mode, true));
            assertEquals("一", q.next(mode, true));
            assertEquals("六", q.back(mode));
            assertEquals("五", q.back(mode));
        }
    }

    @Test
    public void shufflePlaysEverythingBeforeRepeating() {
        var orders = new HashSet<List<String>>();
        for (int seed = 0; seed < 50; seed++) {
            var q = new PlayQueue<String>(new Random(seed));
            q.play(LIST, "三");
            var round = new ArrayList<>(List.of(q.now()));
            for (int i = 1; i < LIST.size(); i++) round.add(q.next(SHUFFLE, i % 2 == 0));
            assertEquals("一轮里每首各一次，不漏也不重", new HashSet<>(LIST), new HashSet<>(round));
            orders.add(round);
            String last = q.now();
            for (int n = 0; n < 5; n++) {
                var again = new HashSet<String>();
                for (int i = 0; i < LIST.size(); i++) {
                    String song = q.next(SHUFFLE, false);
                    assertNotEquals("两轮相接处也不连放同一首", last, song);
                    again.add(last = song);
                }
                assertEquals(LIST.size(), again.size());
            }
        }
        assertTrue("每次的次序都不同 " + orders.size(), orders.size() > 25);
    }

    @Test
    public void shuffleCanGoBack() {
        var q = from("二");
        String a = q.next(SHUFFLE, false), b = q.next(SHUFFLE, false);
        assertEquals(a, q.back(SHUFFLE));
        assertEquals("二", q.back(SHUFFLE));
        assertEquals("再往后还是刚才那几首", a, q.next(SHUFFLE, true));
        assertEquals(b, q.next(SHUFFLE, true));
    }

    /** 搜到的一首插进来，放完接着放原来的。 */
    @Test
    public void aFoundSongCutsIn() {
        var q = from("二");
        q.insert("新");
        assertEquals("新", q.now());
        assertEquals("三", q.next(LOOP, false));
        q.insert("五");
        assertEquals("已经在单子里的不再加一份", LIST.size() + 1, q.size());
        assertEquals("六", q.next(LOOP, false));
        var empty = new PlayQueue<String>(new Random(1));
        empty.insert("新");
        assertEquals("新", empty.now());
        assertEquals(1, empty.size());
    }

    @Test
    public void oddListsAreFine() {
        var q = new PlayQueue<String>(new Random(1));
        for (PlayMode mode : PlayMode.values()) {
            assertNull(q.now());
            assertNull(q.next(mode, true));
            assertNull(q.back(mode));
        }
        q.play(List.of("唯一"), "唯一");
        for (int i = 0; i < 5; i++) for (PlayMode mode : new PlayMode[] {LOOP, SHUFFLE, REPEAT}) assertEquals("唯一", q.next(mode, false));
        q.play(LIST, "不在里面");
        assertEquals("不在单子里的排在最前", "不在里面", q.now());
        assertEquals("一", q.next(LOOP, false));
        q.clear();
        assertNull(q.now());
    }

    @Test
    public void theButtonGoesThroughEveryMode() {
        var seen = new HashSet<PlayMode>();
        PlayMode mode = LOOP;
        for (int i = 0; i < PlayMode.values().length; i++) seen.add(mode = mode.next());
        assertEquals(PlayMode.values().length, seen.size());
        assertEquals(LOOP, mode);
    }
}
