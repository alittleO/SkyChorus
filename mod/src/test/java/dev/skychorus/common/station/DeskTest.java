package dev.skychorus.common.station;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotEquals;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

import com.google.gson.JsonParser;
import com.mojang.serialization.JsonOps;
import dev.skychorus.common.station.Airwaves.Lead;
import dev.skychorus.common.station.Desk.Refusal;
import java.util.List;
import org.junit.Test;

public class DeskTest {
    private static final String HERE = "minecraft:overworld", ALL = Target.channelOf("");
    private static final SongRef SONG = new SongRef("ab".repeat(32), "天际测试.flac", "天际测试", 60_000);
    private static final SongRef NEXT = new SongRef("cd".repeat(32), "天际双语.mp3", "天际双语", 90_000);
    private final Desk desk = new Desk();

    private int place(int x) { return desk.book.register(new Spot(HERE, x, 64, 0)).id(); }
    private Refusal act(Action action, long now) { return desk.apply(action, now, Lead.NONE); }
    private Refusal air(Target target, SongRef song, long now) { return act(new Action.Air(target, song, "", Aim.OWN, 0), now); }
    private Broadcast on(String channel) { return desk.air.all().stream().filter(b -> b.channel().equals(channel)).findFirst().orElse(null); }
    private double position(String channel, long now) { return on(channel).positionAt(now); }

    @Test
    public void theClockOnlyRunsWhilePlaying() {
        assertNull(air(Target.world(), SONG, 1_000));
        Broadcast b = on(Target.SKY);
        assertEquals(5_000, b.positionAt(6_000), 0);
        assertEquals("自己往前走不算变化，听的人不必对时", 0, b.turn());

        act(new Action.Hold(Target.SKY, true), 11_000);
        assertEquals(10_000, position(Target.SKY, 99_000), 0);
        assertEquals(1, on(Target.SKY).turn());
        act(new Action.Hold(Target.SKY, true), 99_000);
        assertEquals("已经停了，再停一次没有变化", 1, on(Target.SKY).turn());

        act(new Action.Hold(Target.SKY, false), 100_000);
        act(new Action.Seek(Target.SKY, 999_999), 101_000);
        assertEquals("拖过头就停在结尾", SONG.durationMs(), position(Target.SKY, 101_000), 0);
        assertFalse(desk.air.sweep(101_500));
        assertTrue("放完自己收场", desk.air.sweep(103_000));
        assertTrue(desk.air.isEmpty());
    }

    @Test
    public void groupsAndTheWholeWorldShareOneSwitch() {
        desk.book.assign(List.of(place(0), place(1)), "操场");
        desk.book.assign(List.of(place(2)), "食堂");
        assertNull(air(Target.speakers("操场"), SONG, 0));
        assertNull(air(Target.speakers("食堂"), NEXT, 0));
        assertNull("宇宙闪烁仪走自己的频道", air(Target.world(), SONG, 0));

        act(new Action.Hold(ALL, true), 5_000);
        assertTrue(on(Target.channelOf("操场")).paused());
        assertTrue(on(Target.channelOf("食堂")).paused());
        assertFalse("总控不碰宇宙闪烁仪", on(Target.SKY).paused());

        act(new Action.Cease(Target.channelOf("食堂")), 9_000);
        assertNull(on(Target.channelOf("食堂")));
        assertNull(air(Target.speakers(""), NEXT, 9_000));
        assertNull("全世界同步开播时，分组自己的广播让位", on(Target.channelOf("操场")));
        act(new Action.Cease(ALL), 9_000);
        assertEquals(1, desk.air.all().size());
    }

    @Test
    public void aBroadcastFollowsItsGroup() {
        desk.book.assign(List.of(place(0)), "操场");
        air(Target.speakers("操场"), SONG, 0);
        int session = on(Target.channelOf("操场")).session();
        assertNull(act(new Action.RenameGroup("操场", "体育场"), 2_000));
        Broadcast moved = on(Target.channelOf("体育场"));
        assertEquals("改名不打断声音", session, moved.session());
        assertEquals(3_000, moved.positionAt(3_000), 0);
        assertTrue(moved.target().drives(desk.book.speakers().iterator().next()));
        act(new Action.DropGroup("体育场"), 3_000);
        assertTrue("解散时停播", desk.air.isEmpty());
    }

    @Test
    public void nonsenseIsRefused() {
        assertEquals("没有音响时不能开播", Refusal.NO_SPEAKERS, air(Target.speakers(""), SONG, 0));
        int id = place(0);
        act(new Action.Enable(List.of(id), false), 0);
        assertEquals("关着的不算", Refusal.NO_SPEAKERS, air(Target.speakers(""), SONG, 0));
        assertEquals(Refusal.BAD_SONG, air(Target.world(), new SongRef(SONG.hash(), "../../别处.flac", "x", 1000), 0));
        assertEquals(Refusal.BAD_SONG, air(Target.world(), new SongRef("短", "a.flac", "x", 1000), 0));
        assertEquals(Refusal.BAD_SONG, air(Target.world(), new SongRef(SONG.hash(), "a.flac", "x", 0), 0));
        assertEquals(Refusal.BAD_NAME, act(new Action.AddGroup(" "), 0));
        assertEquals(Refusal.GONE, act(new Action.Name(99, "x"), 0));
        assertEquals(Refusal.GONE, act(new Action.DropGroup("x"), 0));
        assertTrue(desk.air.isEmpty());
    }

    @Test
    public void reachIsMeasuredWhereYouStand() {
        var center = new Spot(HERE, 0, 64, 0);
        var speakers = List.of(new Speaker(1, center, "", "操场", 40, true), new Speaker(2, new Spot(HERE, 500, 64, 0), "", "", 40, true));
        assertTrue(Target.world().reaches("任何地方", 1e6, 0, 0, List.of(), false));
        assertTrue(Target.dimension(center).reaches(HERE, 1e6, 0, 0, List.of(), false));
        assertFalse(Target.dimension(center).reaches("minecraft:the_end", 0, 64, 0, List.of(), false));
        assertTrue(Target.speakers("操场").reaches(HERE, 30, 64, 0, speakers, false));
        assertFalse("别组的音响不算", Target.speakers("操场").reaches(HERE, 500, 64, 0, speakers, false));
        assertTrue(Target.speakers("").reaches(HERE, 500, 64, 0, speakers, false));
    }

    /** 走进 80% 才接上，走出 100% 才断开，中间一带保持原样。 */
    @Test
    public void theEdgeDoesNotFlicker() {
        var center = new Spot(HERE, 0, 64, 0);
        var speakers = List.of(new Speaker(1, center, "", "操场", 40, true));
        record Edge(Target target, double range) {}
        for (Edge e : List.of(new Edge(Target.radius(center, 100), 100), new Edge(Target.speakers("操场"), 40))) {
            java.util.function.BiPredicate<Double, Boolean> hears = (part, inside) -> e.target.reaches(HERE, 0.5 + part * e.range, 64.5, 0.5, speakers, inside);
            assertFalse(hears.test(0.81, false));
            assertTrue(hears.test(0.799, false));
            assertTrue("进来以后，走到边上也不断", hears.test(0.999, true));
            assertFalse(hears.test(1.001, true));
            // 在 85% 到 99% 之间来回走，状态不变。
            boolean out = false, in = true;
            for (int i = 0; i < 100; i++) {
                double part = 0.92 + 0.07 * Math.sin(i);
                out = hears.test(part, out);
                in = hears.test(part, in);
            }
            assertFalse(out);
            assertTrue(in);
        }
        assertFalse("换了维度立刻断开", Target.radius(center, 100).reaches("minecraft:the_nether", 0, 64, 0, List.of(), true));
    }

    /** 开播约在稍后的时刻，大家准备好了一起出声。 */
    @Test
    public void everyoneIsGivenTimeToGetReady() {
        var crowd = Lead.CROWD;
        desk.apply(new Action.Air(Target.world(), SONG, "", Aim.OWN, 0), 10_000, crowd);
        Broadcast b = on(Target.SKY);
        assertEquals("约定的时刻之前停在开头", 0, b.positionAt(10_500), 0);
        assertEquals("倒数到开头", -crowd.start(), b.headAt(10_000), 0);
        assertEquals(100, b.positionAt(10_100 + crowd.start()), 0);
        desk.apply(new Action.Seek(Target.SKY, 30_000), 20_000, crowd);
        assertEquals(30_000, on(Target.SKY).positionAt(20_000), 0);
        assertEquals(30_000, on(Target.SKY).positionAt(20_000 + crowd.change()), 0);
        assertEquals("旧的进度从此作废", b.turn() + 1, on(Target.SKY).turn());
        desk.apply(new Action.Hold(Target.SKY, true), 25_000, crowd);
        double stopped = on(Target.SKY).positionAt(25_000);
        assertEquals("暂停不用等", stopped, on(Target.SKY).positionAt(60_000), 0);
        int session = b.session();
        desk.apply(new Action.Air(Target.world(), NEXT, "", Aim.OWN, 0), 70_000, crowd);
        assertNotEquals("换歌是新的一场", session, on(Target.SKY).session());
    }

    @Test
    public void reloadingAWorldNeverStartsPlayingByItself() {
        place(0);
        air(Target.world(), SONG, 0);
        air(Target.speakers(""), NEXT, 0);
        var saved = desk.save(20_000);
        var other = new Desk();
        other.restore(saved, 0);
        var air = other.air.all();
        assertEquals(2, air.size());
        for (Broadcast b : air) {
            assertTrue(b.paused());
            assertEquals("停在存档时的位置", 20_000, b.position());
        }
        assertNotEquals(air.get(0).session(), air.get(1).session());
        assertEquals(desk.book.snapshot(), other.book.snapshot());
    }

    @Test
    public void everyActionSurvivesTheWire() {
        for (Action a : List.of(new Action.Name(3, "大门"), new Action.Assign(List.of(1, 2), "操场"), new Action.Enable(List.of(1), false),
                new Action.Reach(List.of(1), 90), new Action.AddGroup("操场"), new Action.RenameGroup("操场", "食堂"), new Action.DropGroup("食堂"),
                new Action.Tune("操场", new Tuning(100, 90, 20, 30, Aim.at(-45, 20))),
                new Action.Air(Target.radius(new Spot(HERE, 1, 2, 3), 99), SONG, "reactive", Aim.at(10, 20), 5),
                new Action.Hold(ALL, true), new Action.Seek(Target.SKY, 12), new Action.Cease(ALL))) {
            var json = Action.CODEC.encodeStart(JsonOps.INSTANCE, a).getOrThrow();
            assertEquals(a, Action.CODEC.parse(JsonOps.INSTANCE, json).getOrThrow());
        }
        assertTrue(Action.CODEC.parse(JsonOps.INSTANCE, JsonParser.parseString("{\"do\":\"explode\"}")).isError());
        var wild = Tuning.CODEC.parse(JsonOps.INSTANCE, JsonParser.parseString("{\"range\":-5,\"blend\":900}")).getOrThrow();
        assertEquals(Tuning.MIN_RANGE, wild.range());
        assertEquals(100, wild.blend());
    }
}
