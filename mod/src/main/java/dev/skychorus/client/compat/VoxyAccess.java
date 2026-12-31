package dev.skychorus.client.compat;

import dev.skychorus.client.compat.FarDepth.Kind;
import dev.skychorus.common.Told;
import java.lang.reflect.Field;
import java.lang.reflect.Method;

/** 只在装有 Voxy 时创建。判断远景深度是并入了场景，还是单独存放，后者给出当前纹理。 */
final class VoxyAccess {
    private final Method renderSystem, occlusionDepth, irisActive, skipped;
    /** 光影分支引用了 Iris 的类型，确定光影在用之后才解析。 */
    private ShaderPart shaderPart;

    VoxyAccess() throws ReflectiveOperationException {
        renderSystem = SoftLink.method(
                SoftLink.type("me.cortex.voxy.client.core.IGetVoxyRenderSystem"), "getNullable");
        occlusionDepth = SoftLink.method(renderSystem.getReturnType(), "getSableOcclusionDepthTexture");
        irisActive = SoftLink.method(renderSystem.getReturnType(), "isIrisPipeline");
        skipped = SoftLink.method(renderSystem.getReturnType(), "wasLastRenderSkipped");
    }

    boolean rendering() throws ReflectiveOperationException { return SoftLink.call(renderSystem, null) != null; }

    /** @param irisPipeline 当前光影管线，为 null 表示没有光影 */
    FarDepth far(Object irisPipeline) throws ReflectiveOperationException {
        Object system = SoftLink.call(renderSystem, null);
        boolean iris = system != null && (boolean)SoftLink.call(irisActive, system);
        if (irisPipeline == null) {
            if (iris) return FarDepth.of(Kind.UNAVAILABLE, Told.say("voxy.switching"));
            return system == null ? FarDepth.of(Kind.NONE, Told.say("voxy.idle"))
                    : FarDepth.of(Kind.MERGED, Told.say("voxy.merged"));
        }
        if (shaderPart == null) shaderPart = new ShaderPart();
        if (iris && (boolean)SoftLink.call(skipped, null)) {
            return FarDepth.of(Kind.UNAVAILABLE, Told.say("voxy.skipped"));
        }
        return shaderPart.far(irisPipeline, system != null, iris,
                iris ? (int)SoftLink.call(occlusionDepth, system) : 0);
    }

    /** 只有不透明深度参与裁切。半透明和 Sable 的编号用于诊断，不能代替不透明纹理。 */
    static FarDepth separate(int opaque, int translucent, int sable, int width, int height, float clear,
            float x, float y, float sceneX, float sceneY) {
        String ids = Told.say("voxy.ids", opaque, translucent, sable);
        if (opaque <= 0 || width <= 0 || height <= 0 || opaque == translucent) {
            return FarDepth.of(Kind.UNAVAILABLE, Told.say("voxy.unready", ids));
        }
        if (sable != 0 && sable != translucent) {
            return FarDepth.of(Kind.UNAVAILABLE, Told.say("voxy.differ", ids));
        }
        var source = new DepthSource(opaque, width, height, clear, 1, 1, Told.say("voxy.opaque", ids));
        return new FarDepth(Kind.SEPARATE, source, x, y, sceneX, sceneY, Told.say("voxy.apart"));
    }

    private static final class ShaderPart {
        private final Class<?> holder = SoftLink.type("me.cortex.voxy.client.iris.IGetIrisVoxyPipelineData");
        private final Method data = SoftLink.method(holder, "voxy$getPipelineData");
        private final Field merged = SoftLink.field(data.getReturnType(), "renderToVanillaDepth");
        private final Field scale = SoftLink.field(data.getReturnType(), "resolutionScale");
        private final Field sceneScaled = SoftLink.field(data.getReturnType(), "useViewportDims");
        private final Field pipeline = SoftLink.field(data.getReturnType(), "thePipeline");
        private final Field properties = SoftLink.field(pipeline.getType(), "properties");
        private final Method clear = SoftLink.method(properties.getType(), "clearDepth");
        private final Field buffer = SoftLink.field(pipeline.getType(), "fb");
        private final Field translucent = SoftLink.field(pipeline.getType(), "fbTranslucent");
        private final Method depth = SoftLink.method(buffer.getType(), "getDepthTex");
        private final Field id = SoftLink.field(depth.getReturnType(), "id");
        private final Method width = SoftLink.method(depth.getReturnType(), "getWidth");
        private final Method height = SoftLink.method(depth.getReturnType(), "getHeight");

        ShaderPart() throws ReflectiveOperationException {}

        FarDepth far(Object irisPipeline, boolean rendering, boolean iris, int occlusion) throws ReflectiveOperationException {
            Object settings = holder.isInstance(irisPipeline) ? SoftLink.call(data, irisPipeline) : null;
            if (rendering && iris != (settings != null)) {
                return FarDepth.of(Kind.UNAVAILABLE, Told.say("voxy.iris"));
            }
            // 光影包没有 Voxy 入口时，Voxy 退回普通管线，颜色和深度都写进场景。
            if (settings == null) {
                return rendering ? FarDepth.of(Kind.MERGED, Told.say("voxy.pack"))
                        : FarDepth.of(Kind.NONE, Told.say("voxy.idle"));
            }
            float[] ratio = (float[])scale.get(settings);
            float x = ratio == null ? 1 : ratio[0], y = ratio == null ? 1 : ratio[1];
            boolean scaled = sceneScaled.getBoolean(settings);
            float sceneX = scaled ? x : 1, sceneY = scaled ? y : 1;
            // 光影自己的降分辨率比例写在 Voxy 入口里，远景关闭时近景仍要用它换算。
            if (!rendering) return new FarDepth(Kind.NONE, null, x, y, sceneX, sceneY, Told.say("voxy.idle"));
            if (merged.getBoolean(settings)) {
                return new FarDepth(Kind.MERGED, null, x, y, sceneX, sceneY, Told.say("voxy.joined"));
            }
            Object current = pipeline.get(settings);
            Object opaque = current == null ? null : SoftLink.call(depth, buffer.get(current));
            if (opaque == null) return FarDepth.of(Kind.UNAVAILABLE, Told.say("voxy.pipeline"));
            Object glass = SoftLink.call(depth, translucent.get(current));
            return separate(id.getInt(opaque), glass == null ? 0 : id.getInt(glass), occlusion,
                    (int)SoftLink.call(width, opaque), (int)SoftLink.call(height, opaque),
                    (float)SoftLink.call(clear, properties.get(current)), x, y, sceneX, sceneY);
        }
    }
}
