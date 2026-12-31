package dev.skychorus.client.sky;

import static org.junit.Assert.assertEquals;

import dev.skychorus.common.station.Aim;
import org.junit.Test;

/** 歌词挂在哪里：自己锁定的方位，设置里的高度，和世界广播给出的方位怎样让位。 */
public class DemoStateTest {
    private static void is(float yaw, float elevation, DemoState s) {
        assertEquals(yaw, s.yaw(), 0);
        assertEquals(elevation, s.elevation(), 0);
    }

    @Test
    public void heightFollowsTheSettingAndSurvivesAnotherWorld() {
        var s = new DemoState();
        s.raise(35);
        s.anchorIfNeeded(50);
        is(50, 35, s);
        s.anchor(-20, 60);
        is(-20, 60, s);
        s.anchored = false;
        s.anchorIfNeeded(10);
        is(10, 60, s);
    }

    @Test
    public void ownHeightWinsOverTheBroadcastOnlyAfterTouchingIt() {
        var s = new DemoState();
        s.raise(35);
        s.anchor(50, 35);
        s.guide(Aim.at(90, 12));
        s.raise(35);
        is(90, 12, s);
        s.raise(40);
        is(90, 40, s);
        s.guide(Aim.at(90, 12));
        is(90, 40, s);
        s.guide(Aim.at(-90, 20));
        is(-90, 20, s);
        s.guide(Aim.OWN);
        is(50, 40, s);
    }
}
