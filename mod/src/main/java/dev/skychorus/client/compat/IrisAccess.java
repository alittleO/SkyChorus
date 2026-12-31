package dev.skychorus.client.compat;

import dev.skychorus.common.Told;
import java.lang.reflect.Field;
import java.lang.reflect.Method;

/**
 * 只在装有 Iris 时创建。光影与阴影状态走公开 API，近景深度取自当前管线。
 * 后者属于内部实现，单独解析，失效时不影响前者。
 */
final class IrisAccess {
    private final Object api;
    private final Method packInUse, shadowPass;
    private Method manager, pipeline, noTranslucents, textureId, width, height;
    private Class<?> shaderPipeline;
    private Field renderTargets;
    /** 内部接口对不上时的原因。 */
    private String broken;

    IrisAccess() throws ReflectiveOperationException {
        Class<?> type = SoftLink.type("net.irisshaders.iris.api.v0.IrisApi");
        api = SoftLink.call(SoftLink.method(type, "getInstance"), null);
        packInUse = SoftLink.method(type, "isShaderPackInUse");
        shadowPass = SoftLink.method(type, "isRenderingShadowPass");
        try {
            manager = SoftLink.method(SoftLink.type("net.irisshaders.iris.Iris"), "getPipelineManager");
            pipeline = SoftLink.method(manager.getReturnType(), "getPipelineNullable");
            shaderPipeline = SoftLink.type("net.irisshaders.iris.pipeline.IrisRenderingPipeline");
            renderTargets = SoftLink.field(shaderPipeline, "renderTargets");
            Class<?> targets = renderTargets.getType();
            noTranslucents = SoftLink.method(targets, "getDepthTextureNoTranslucents");
            textureId = SoftLink.method(noTranslucents.getReturnType(), "getTextureId");
            width = SoftLink.method(targets, "getCurrentWidth");
            height = SoftLink.method(targets, "getCurrentHeight");
        } catch (ReflectiveOperationException | LinkageError | RuntimeException e) {
            broken = SoftLink.describe(e);
        }
    }

    boolean shaders() throws ReflectiveOperationException { return (boolean)SoftLink.call(packInUse, api); }

    boolean shadowPass() throws ReflectiveOperationException { return (boolean)SoftLink.call(shadowPass, api); }

    String broken() { return broken; }

    /** 当前光影管线。没有光影或内部接口失效时为 null。 */
    Object pipeline() throws ReflectiveOperationException {
        if (broken != null) return null;
        Object current = SoftLink.call(pipeline, SoftLink.call(manager, null));
        return shaderPipeline.isInstance(current) ? current : null;
    }

    /** 半透明方块写入前的深度，含手持物。墙会挡字，隔着玻璃仍能看见。 */
    DepthSource near(Object current) throws ReflectiveOperationException {
        Object targets = renderTargets.get(current);
        int id = (int)SoftLink.call(textureId, SoftLink.call(noTranslucents, targets));
        return new DepthSource(id, (int)SoftLink.call(width, targets), (int)SoftLink.call(height, targets),
                1, 1, 1, Told.say("depth.iris"));
    }
}
