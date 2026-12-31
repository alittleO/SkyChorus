package dev.skychorus.client.compat;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertSame;
import static org.junit.Assert.assertTrue;

import dev.skychorus.Fixtures;
import dev.skychorus.client.compat.FarDepth.Kind;
import dev.skychorus.client.sky.DemoState.Mode;
import org.junit.Test;

public class SkyRouteTest {
    static { Fixtures.speak("zh_cn"); }

    private static final int W = 2560, H = 1440;
    private static final DepthSource NEAR = new DepthSource(11, W, H, 1, 1, 1, "near");
    private static final FarDepth NONE = FarDepth.of(Kind.NONE, "none");

    private static FarDepth separate(int width, int height, float scale, boolean sceneScaled) {
        var source = new DepthSource(22, width, height, 0, 1, 1, "far");
        float scene = sceneScaled ? scale : 1;
        return new FarDepth(Kind.SEPARATE, source, scale, scale, scene, scene, "separate");
    }

    @Test
    public void glassDepthIsDiagnosticOnly() {
        var far = VoxyAccess.separate(21, 22, 22, W, H, 0, 1, 1, 1, 1);
        var route = SkyRoute.choose(Mode.AUTO, true, W, H, NEAR, far);
        assertEquals(SkyRoute.Kind.POST_DUAL, route.kind());
        assertEquals(21, route.far().texture());
        assertEquals(0f, route.far().clear(), 0f);
        assertTrue(route.far().origin().contains("fbTranslucent=22"));
        assertEquals(21, VoxyAccess.separate(21, 0, 0, W, H, 1, 1, 1, 1, 1).source().texture());
    }

    @Test
    public void switchingPipelinesNeverUsesTranslucentOrStaleDepth() {
        assertEquals(Kind.UNAVAILABLE, VoxyAccess.separate(0, 22, 22, W, H, 1, 1, 1, 1, 1).kind());
        assertEquals(Kind.UNAVAILABLE, VoxyAccess.separate(21, 22, 23, W, H, 1, 1, 1, 1, 1).kind());
        assertEquals(Kind.UNAVAILABLE, VoxyAccess.separate(21, 21, 21, W, H, 1, 1, 1, 1, 1).kind());
    }

    private static SkyRoute.Kind kind(Mode mode, boolean shaders, FarDepth far) {
        return SkyRoute.choose(mode, shaders, W, H, NEAR, far).kind();
    }

    @Test
    public void withoutShadersTheSkyStageIsEnough() {
        assertEquals(SkyRoute.Kind.AFTER_SKY, kind(Mode.AUTO, false, NONE));
        assertEquals("单开 Voxy 时远景后画，自然盖住", SkyRoute.Kind.AFTER_SKY,
                kind(Mode.AUTO, false, FarDepth.of(Kind.MERGED, "")));
    }

    @Test
    public void shadersCompositeAfterTheWorld() {
        assertEquals(SkyRoute.Kind.POST_NEAR, kind(Mode.AUTO, true, NONE));
        assertEquals(SkyRoute.Kind.POST_NEAR, kind(Mode.AUTO, true, FarDepth.of(Kind.MERGED, "")));
        var route = SkyRoute.choose(Mode.AUTO, true, W, H, NEAR, separate(W, H, 1, true));
        assertEquals(SkyRoute.Kind.POST_DUAL, route.kind());
        assertEquals("两张深度各用各的清屏值", 1, route.near().clear(), 0);
        assertEquals(0, route.far().clear(), 0);
    }

    @Test
    public void missingFarDepthNeverFallsBackToNearOnly() {
        assertEquals(SkyRoute.Kind.HOLD, kind(Mode.AUTO, true, FarDepth.of(Kind.UNAVAILABLE, "")));
        assertEquals(SkyRoute.Kind.HOLD, kind(Mode.POST_DUAL_DEPTH, false, FarDepth.of(Kind.UNAVAILABLE, "")));
    }

    @Test
    public void depthFromAnotherViewIsRejected() {
        assertEquals(SkyRoute.Kind.HOLD, kind(Mode.AUTO, true, separate(512, 512, 1, true)));
        assertEquals(SkyRoute.Kind.HOLD, SkyRoute.choose(Mode.AUTO, true, W, H, null, NONE).kind());
        var old = new DepthSource(11, 1920, 1080, 1, 1, 1, "旧窗口");
        assertEquals(SkyRoute.Kind.HOLD, SkyRoute.choose(Mode.AUTO, true, W, H, old, NONE).kind());
    }

    @Test
    public void reducedRenderScaleOnlyMovesTheSceneLookup() {
        var route = SkyRoute.choose(Mode.AUTO, true, W, H, NEAR, separate(1920, 1080, 0.75f, true));
        assertEquals(SkyRoute.Kind.POST_DUAL, route.kind());
        assertEquals("近景只占纹理左下四分之三", 0.75f, route.near().scaleX(), 0);
        assertEquals("远景纹理本身就是缩小后的尺寸", 1, route.far().scaleX(), 0);
        route = SkyRoute.choose(Mode.AUTO, true, W, H, NEAR, separate(1920, 1080, 0.75f, false));
        assertEquals("只有远景降分辨率时近景不换算", 1, route.near().scaleX(), 0);
    }

    @Test
    public void manualModesWin() {
        for (boolean shaders : new boolean[] {false, true}) {
            assertEquals(SkyRoute.Kind.SUBTITLE, kind(Mode.SUBTITLE, shaders, NONE));
            assertEquals(SkyRoute.Kind.AFTER_SKY, kind(Mode.AFTER_SKY, shaders, NONE));
            assertEquals(SkyRoute.Kind.POST_NEAR, kind(Mode.POST_DUAL_DEPTH, shaders, NONE));
        }
        assertTrue(SkyRoute.composited(Mode.AUTO, true));
        assertTrue(!SkyRoute.composited(Mode.AUTO, false));
        assertNull(SkyRoute.choose(Mode.AFTER_SKY, true, W, H, NEAR, NONE).near());
        assertSame("near", SkyRoute.choose(Mode.POST_DUAL_DEPTH, false, W, H, NEAR, NONE).near().origin());
    }
}
