package dev.skychorus.client.sky;

import dev.skychorus.common.station.Aim;
import dev.skychorus.common.timeline.DemoTimeline;
import dev.skychorus.common.timeline.DemoTimeline.Demo;
import dev.skychorus.common.timeline.Scene;
import java.util.List;
import java.util.Objects;
import net.minecraft.client.Minecraft;

/** 歌词方位、绘制模式，以及没有音频时的演示。渲染路径怎么切换都不影响这里的进度。 */
public final class DemoState {
    public enum Mode { AUTO, AFTER_SKY, POST_DUAL_DEPTH, SUBTITLE }
    public Mode mode = Mode.AUTO;
    public Demo demo = Demo.OFF;
    /** 玩家自己锁定的方位，以及设置里的高度。 */
    private float yaw, elevation = SkyLayout.DEFAULT_ELEVATION;
    public boolean anchored;
    /** 世界广播给出的方位。为 null 时用自己的。 */
    private Aim guide;
    /** 听着广播时自己调过高度。方位仍跟着广播。 */
    private boolean raised;
    public long start;
    /** 演示用中文句子。每次开始演示时照客户端的语言定。 */
    private boolean chinese = true;

    public float yaw() { return guide == null ? yaw : guide.yaw(); }
    public float elevation() { return guide == null || raised ? elevation : guide.elevation(); }

    /** 跟随广播的方位。给 null 或不指定方位时回到自己的。 */
    public void guide(Aim aim) {
        Aim next = aim == null || !aim.fixed() ? null : aim;
        if (!Objects.equals(next, guide)) raised = false;
        guide = next;
    }

    /** 玩家自己锁定。广播给出的方位随之让开。 */
    public void anchor(float yaw, float elevation) {
        guide = null;
        this.yaw = yaw;
        this.elevation = Math.clamp(elevation, 0, SkyLayout.MAX_ELEVATION);
        anchored = true;
    }

    /** 跟上设置里的高度。每帧都来，只有真的变了才算玩家动过。 */
    void raise(float elevation) {
        if (elevation == this.elevation) return;
        this.elevation = elevation;
        raised = guide != null;
    }

    /** 还没选过方位时，放在当前朝向的正前方。 */
    public void anchorIfNeeded(float yaw) {
        if (anchored) return;
        this.yaw = yaw;
        anchored = true;
    }

    public void play(Demo next, float yaw) {
        if (next != Demo.OFF) anchorIfNeeded(yaw);
        demo = next;
        Minecraft mc = Minecraft.getInstance();
        chinese = mc == null || mc.getLanguageManager().getSelected().matches("zh_.*|lzh");
        start = System.nanoTime();
    }

    public long millis() { return Math.max(0L, (System.nanoTime() - start) / 1_000_000); }

    Scene scene() { return demo == Demo.OFF ? null : DemoTimeline.scene(demo, millis(), chinese); }
    List<Scene.Need> upcoming() { return DemoTimeline.upcoming(demo, millis(), chinese); }
}
