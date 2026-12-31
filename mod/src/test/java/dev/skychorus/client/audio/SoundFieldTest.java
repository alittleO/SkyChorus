package dev.skychorus.client.audio;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertTrue;

import dev.skychorus.client.audio.SoundField.Ear;
import dev.skychorus.client.audio.SoundField.Source;
import dev.skychorus.client.audio.SoundField.Voice;
import java.util.ArrayList;
import java.util.List;
import org.junit.Test;

public class SoundFieldTest {
    private static SoundField field(Ear ear, List<Voice> active, Source... s) {
        return SoundField.around(ear, List.of(s), 1, 1, false, 0, 0, active);
    }

    private static Voice one(float yaw, double x, double z, float blocked) {
        return field(new Ear(0, 0, 0, yaw), List.of(), new Source(1, x, 0, z, blocked, 48)).voices().get(0);
    }

    @Test
    public void turningTheHeadSwapsTheEars() {
        // 面朝南，喇叭在西边，也就是右手边。
        Voice right = one(0, -8, 0, 0), left = one(180, -8, 0, 0), front = one(90, -8, 0, 0), back = one(-90, -8, 0, 0);
        assertTrue(right.right() > 4 * right.left());
        assertEquals("转身半圈，左右正好对调", right.right(), left.left(), 1e-5);
        assertEquals(right.left(), left.right(), 1e-5);
        assertEquals("正对着时居中", front.left(), front.right(), 1e-5);
        assertTrue("身后的声音高频少一些", back.cutoff() < 0.8f * front.cutoff());
        assertTrue("最偏时另一只耳朵也听得到", right.left() > 0);
    }

    @Test
    public void distanceAndWallsWeakenTheSound() {
        float last = Float.MAX_VALUE;
        for (int d = 1; d < 48; d++) {
            Voice v = one(0, 0, d, 0);
            float now = v.left() + v.right();
            assertTrue("越远越轻", now <= last + 1e-6);
            last = now;
        }
        assertTrue("超出范围就没有", field(new Ear(0, 0, 0, 0), List.of(), new Source(1, 0, 0, 48.1, 0, 48)).voices().isEmpty());
        Voice open = one(0, 0, 8, 0), half = one(0, 0, 8, 0.5f), wall = one(0, 0, 8, 1);
        assertTrue("隔墙主要削弱高频", wall.cutoff() < 600 && open.cutoff() > 15_000 && half.cutoff() > 2 * wall.cutoff());
        assertTrue(wall.left() < open.left() && wall.left() > 0.3f * open.left());
        Voice clear = SoundField.around(new Ear(0, 0, 0, 0), List.of(new Source(1, 0, 0, 8, 1, 48)), 1, 0, false, 0, 0, List.of()).voices().get(0);
        assertEquals("可以关掉遮挡", open, clear);
    }

    @Test
    public void onlyFourAreHeardAndTheSumStaysInRange() {
        var sources = new ArrayList<Source>();
        for (int i = 0; i < 9; i++) sources.add(new Source(i, 2 + i * 0.7, 0, 3, 0, 48));
        var f = SoundField.around(new Ear(0, 0, 0, 40), sources, 1, 1, false, 0, 0, List.of());
        assertEquals(List.of(0, 1, 2, 3), f.voices().stream().map(Voice::id).sorted().toList());
        assertTrue(f.voices().stream().mapToDouble(Voice::left).sum() <= 1.00001);
        assertTrue(f.voices().stream().mapToDouble(Voice::right).sum() <= 1.00001);
    }

    @Test
    public void bordersDoNotFlicker() {
        // 五个喇叭几乎一样远，来回小步走动时不换人。
        List<Voice> active = List.of();
        int changes = -1;
        List<Integer> before = null;
        for (int step = 0; step < 200; step++) {
            double x = 0.4 * Math.sin(step);
            var sources = new Source[5];
            for (int i = 0; i < 5; i++) sources[i] = new Source(i, 10 * Math.cos(i * 1.2566), 0, 10 * Math.sin(i * 1.2566), 0, 48);
            active = field(new Ear(x, 0, 0, 0), active, sources).voices();
            var ids = active.stream().map(Voice::id).sorted().toList();
            if (!ids.equals(before)) changes++;
            before = ids;
        }
        assertEquals(0, changes);
    }

    @Test
    public void blendTradesBedForSpeakers() {
        var s = List.of(new Source(1, 0, 0, 4, 0, 48));
        for (float b : new float[] {0, 0.3f, 1}) {
            var f = SoundField.around(new Ear(0, 0, 0, 0), s, b, 1, false, 0.5f, 0.2f, List.of());
            assertEquals(1 - b, f.bed(), 1e-6);
            assertEquals(b * Math.sqrt(0.5), f.voices().get(0).left(), 1e-5);
        }
    }

    @Test
    public void eachSpeakerKeepsItsOwnRange() {
        var ear = new Ear(0, 0, 0, 0);
        var near = new Source(1, 0, 0, 30, 0, 24);
        var far = new Source(2, 0, 0, 30, 0, 96);
        assertEquals("只听得见传得够远的那只", List.of(2), field(ear, List.of(), near, far).voices().stream().map(Voice::id).toList());
    }

    @Test
    public void worldBroadcastsFadeOutAroundTheSpeakers() {
        var ear = new Ear(0, 0, 0, 0);
        float last = 1;
        for (int d = 0; d <= 60; d += 2) {
            var s = List.of(new Source(1, 0, 0, d, 0, 48));
            float bed = SoundField.around(ear, s, 0.6f, 1, true, 0, 0, List.of()).bed();
            assertTrue("走远时四面八方那一层只会变小", bed <= last + 1e-6);
            last = bed;
            assertEquals("个人听歌时那一层不变", 0.4f, SoundField.around(ear, s, 0.6f, 1, false, 0, 0, List.of()).bed(), 1e-6);
        }
        assertEquals("出了范围就完全安静", 0, last, 0);
        assertEquals("没有音响时也安静", 0, SoundField.around(ear, List.of(), 0.6f, 1, true, 0, 0, List.of()).bed(), 0);
    }
}
