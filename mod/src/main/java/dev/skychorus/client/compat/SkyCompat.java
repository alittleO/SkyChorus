package dev.skychorus.client.compat;

import dev.skychorus.SkyChorus;
import dev.skychorus.client.compat.FarDepth.Kind;
import dev.skychorus.client.sky.DemoState.Mode;
import net.neoforged.fml.ModList;

/** 渲染侧唯一的兼容入口。没装 Iris 或 Voxy 时，对应的适配类不会加载。 */
public final class SkyCompat {
    private IrisAccess iris;
    private VoxyAccess voxy;
    private String irisFault, voxyFault;

    public SkyCompat() {
        if (ModList.get().isLoaded("iris")) {
            try {
                iris = new IrisAccess();
                if (iris.broken() != null) irisFault = "取不到 depthtex1，" + iris.broken();
            } catch (ReflectiveOperationException | LinkageError | RuntimeException e) {
                irisFault = "公开接口不可用，" + SoftLink.describe(e);
            }
        }
        if (ModList.get().isLoaded("voxy")) {
            try {
                voxy = new VoxyAccess();
            } catch (ReflectiveOperationException | LinkageError | RuntimeException e) {
                voxyFault = SoftLink.describe(e);
            }
        }
        if (irisFault != null) SkyChorus.LOG.warn("[SkyChorus] Iris: {}", irisFault);
        if (voxyFault != null) SkyChorus.LOG.warn("[SkyChorus] Voxy: {}", voxyFault);
    }

    /** 光影是否真的在用。只装 Iris 而关闭光影时为 false。 */
    public boolean shaders() {
        try {
            return iris != null && iris.shaders();
        } catch (ReflectiveOperationException | LinkageError | RuntimeException e) {
            irisFault = SoftLink.describe(e);
            return false;
        }
    }

    public boolean shadowPass() {
        try {
            return iris != null && iris.shadowPass();
        } catch (ReflectiveOperationException | LinkageError | RuntimeException e) {
            irisFault = SoftLink.describe(e);
            return false;
        }
    }

    /**
     * 选出这一帧的画法。每次都重新读取当前管线，切换光影或改变窗口后不会留着旧纹理。
     *
     * @param scene 主画面自己的深度，含半透明，只在取不到 depthtex1 时使用
     */
    public SkyRoute route(Mode mode, DepthSource scene) {
        boolean shaders = shaders();
        if (mode == Mode.SUBTITLE || !SkyRoute.composited(mode, shaders)) {
            return SkyRoute.choose(mode, shaders, scene.width(), scene.height(), null, null);
        }
        DepthSource near = scene;
        Object pipeline = null;
        if (shaders) {
            try {
                pipeline = iris.pipeline();
                if (pipeline != null) near = iris.near(pipeline);
            } catch (ReflectiveOperationException | LinkageError | RuntimeException e) {
                irisFault = SoftLink.describe(e);
                return SkyRoute.hold("Iris 近景深度读取失败，" + irisFault);
            }
        }
        return SkyRoute.choose(mode, shaders, scene.width(), scene.height(), near, far(shaders, pipeline));
    }

    private FarDepth far(boolean shaders, Object pipeline) {
        if (!ModList.get().isLoaded("voxy")) return FarDepth.of(Kind.NONE, "没有安装 Voxy");
        // 远景是否单独存放无从判断时，宁可不画，也不让字穿山。
        if (voxy == null) return FarDepth.of(Kind.UNAVAILABLE, "Voxy 接口不匹配，" + voxyFault);
        if (shaders && pipeline == null) return FarDepth.of(Kind.UNAVAILABLE, "Iris 接口不匹配，无法确认远景");
        try {
            return voxy.far(pipeline);
        } catch (ReflectiveOperationException | LinkageError | RuntimeException e) {
            voxyFault = SoftLink.describe(e);
            return FarDepth.of(Kind.UNAVAILABLE, "Voxy 远景深度读取失败，" + voxyFault);
        }
    }

    /** 供调试命令显示。 */
    public String describe() {
        String text = "Iris " + version("iris") + (iris == null ? "" : shaders() ? "，光影已启用" : "，光影未启用")
                + (irisFault == null ? "" : "，" + irisFault) + "；Voxy " + version("voxy");
        if (voxy != null) {
            try {
                text += voxy.rendering() ? "，正在绘制远景" : "，没有绘制远景";
            } catch (ReflectiveOperationException | LinkageError | RuntimeException e) {
                voxyFault = SoftLink.describe(e);
            }
        }
        return text + (voxyFault == null ? "" : "，" + voxyFault) + "；Sodium " + version("sodium");
    }

    private static String version(String id) {
        return ModList.get().getModContainerById(id)
                .map(mod -> mod.getModInfo().getVersion().toString()).orElse("未安装");
    }
}
