package dev.skychorus.client.compat;

import dev.skychorus.client.sky.DemoState.Mode;
import dev.skychorus.common.Told;

/** 天空层这一帧画在哪里、用哪些深度裁切。只含数据和判断，不碰显卡，可以单测。 */
public record SkyRoute(Kind kind, DepthSource near, DepthSource far, String note) {
    public enum Kind {
        /** 天空刚画完就画，随后的地形和 Voxy 远景自然盖住它。 */
        AFTER_SKY,
        /** 光影全部完成后合成，只查近景深度。 */
        POST_NEAR,
        /** 光影全部完成后合成，近景与远景都为空才显示。 */
        POST_DUAL,
        /** 用户改看小字幕。 */
        SUBTITLE,
        /** 天空本来就看不见，例如在水下。 */
        HIDDEN,
        /** 遮挡信息不可靠，这一帧不画。 */
        HOLD
    }

    public static SkyRoute hold(String note) { return new SkyRoute(Kind.HOLD, null, null, note); }

    public static SkyRoute hidden(String note) { return new SkyRoute(Kind.HIDDEN, null, null, note); }

    /** 是否要等到 AFTER_LEVEL。光影会重画天空，早画的内容留不住。 */
    public static boolean composited(Mode mode, boolean shaders) {
        return mode == Mode.POST_DUAL_DEPTH || mode == Mode.AUTO && shaders;
    }

    static SkyRoute choose(Mode mode, boolean shaders, int width, int height, DepthSource near, FarDepth far) {
        if (mode == Mode.SUBTITLE) return new SkyRoute(Kind.SUBTITLE, null, null, Told.say("route.subtitle"));
        if (!composited(mode, shaders)) {
            return new SkyRoute(Kind.AFTER_SKY, null, null,
                    shaders ? Told.say("route.sky") : Told.say("route.plain"));
        }
        if (near == null) return hold(Told.say("route.none"));
        if (near.width() != width || near.height() != height) {
            return hold(Told.say("route.near", near.width(), near.height(), width, height));
        }
        near = near.scaled(far.sceneX(), far.sceneY());
        return switch (far.kind()) {
            case NONE, MERGED -> new SkyRoute(Kind.POST_NEAR, near, null, far.note());
            case UNAVAILABLE -> hold(far.note());
            case SEPARATE -> {
                DepthSource source = far.source();
                // 副视角或刚改过窗口大小时，纹理里可能还是另一幅画面。
                boolean fits = Math.abs(source.width() - width * far.renderX()) <= 2
                        && Math.abs(source.height() - height * far.renderY()) <= 2;
                yield fits ? new SkyRoute(Kind.POST_DUAL, near, source, far.note())
                        : hold(Told.say("route.far", source.width(), source.height(), width, height));
            }
        };
    }
}
