package dev.skychorus.client.sky;

import com.mojang.blaze3d.pipeline.RenderTarget;
import dev.skychorus.SkyChorus;
import dev.skychorus.client.audio.Playing;
import dev.skychorus.client.audio.Track;
import dev.skychorus.client.compat.DepthSource;
import dev.skychorus.client.compat.SkyCompat;
import dev.skychorus.client.compat.SkyRoute;
import dev.skychorus.client.compat.SkyRoute.Kind;
import dev.skychorus.client.config.Config;
import dev.skychorus.client.config.Setting;
import dev.skychorus.client.sky.DemoState.Mode;
import dev.skychorus.client.sky.SkyMesh.View;
import dev.skychorus.client.sky.TextRaster.Style;
import dev.skychorus.common.Told;
import dev.skychorus.common.station.Aim;
import dev.skychorus.common.timeline.DemoTimeline.Demo;
import dev.skychorus.common.timeline.Scene;
import dev.skychorus.common.timeline.SongTimeline;
import dev.skychorus.common.timeline.SongTimeline.Options;
import java.io.IOException;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.function.Consumer;
import net.minecraft.client.Camera;
import net.minecraft.client.CloudStatus;
import net.minecraft.client.Minecraft;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.client.renderer.DimensionSpecialEffects.SkyType;
import net.minecraft.client.renderer.texture.TextureAtlas;
import net.minecraft.core.BlockPos;
import net.minecraft.core.SectionPos;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.packs.resources.ResourceManager;
import net.minecraft.server.packs.resources.ResourceManagerReloadListener;
import net.minecraft.util.Mth;
import net.minecraft.world.effect.MobEffects;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.level.material.FogType;
import net.minecraft.world.phys.Vec3;
import net.neoforged.neoforge.client.event.RenderFrameEvent;
import net.neoforged.neoforge.client.event.RenderLevelStageEvent;
import net.neoforged.neoforge.client.event.RenderLevelStageEvent.Stage;
import org.joml.Matrix4f;
import org.lwjgl.opengl.GL30C;

/** 每帧选一条路径，把天空层画一次。所有方法都在渲染线程上调用。 */
public final class SkyRenderer implements ResourceManagerReloadListener {
    private static final long NOTICE_AFTER = 3_000_000_000L;
    /** 提前准备当前句和之后的几句。 */
    private static final int LOOK_AHEAD = 4;
    /** 字浮现和化开各用多久。 */
    private static final float FADE_MS = 500;

    public final DemoState state = new DemoState();
    /** 玩家导入的字体。 */
    public final FontFolder fonts;
    private final Playing songs;
    private final Config config;
    private final SkyMesh mesh = new SkyMesh();
    private final GlyphCache glyphs;
    private final Blend blend = new Blend(), ink = new Blend();
    private final Follow follow = new Follow();
    private final Matrix4f matrix = new Matrix4f();
    private SkyCompat compat;
    private SkyPainter painter;
    private final Panes panes = new Panes();
    private PanePainter panePainter;
    private boolean paneless;
    private String fault;

    private RenderTarget frameTarget;
    private boolean done;
    /** 还没画过时为 null。这时语言文件可能还没读进来，说明要等到有人问时再取。 */
    private SkyRoute route;
    private long heldSince;
    private boolean noticed;

    /** 无光影时云画在字的后面。被云盖住的地方要等云画完再补一遍。 */
    private boolean behindClouds;
    private DepthSource beforeClouds;
    private float daylight, dawn;

    /** 世界广播建议的星空模式。为 null 时用自己的设置。 */
    private Config.Stars starsGuide;

    /** 天上正显示着哪一首、放到哪里、现出几成。换歌和停下时，旧的字先化开，新的再浮现。 */
    private Track shown;
    private double shownAt;
    private float presence;
    private long shownLast;

    private Consumer<String> inspection;
    private int inspectionWait, offscreen;
    private String lastSkip;

    public SkyRenderer(Playing songs, Config config) {
        this.songs = songs;
        this.config = config;
        fonts = new FontFolder(config.file().resolveSibling("fonts"));
        glyphs = new GlyphCache(style());
        refreshFonts();
    }

    /** 设置里自选字体的名字，和它对应的文件。每帧都要用，查过的不再翻文件夹。 */
    private final Map<String, String> found = new HashMap<>();

    private String locate(Setting.Text setting) { return found.computeIfAbsent(setting.get(), fonts::locate); }

    private Style style() {
        Config.Font font = config.font.get();
        Config.Latin latin = config.latin.get();
        return new Style(font, font == Config.Font.CUSTOM ? locate(config.fontCustom) : "", latin, latin == Config.Latin.CUSTOM ? locate(config.latinCustom) : "");
    }

    /** 重新看一遍有哪些字体可以给回响词随机挑：自带的四款，加上玩家导入的。 */
    public void refreshFonts() {
        found.clear();
        List<Style> faces = new ArrayList<>();
        for (Config.Font f : Config.Font.values()) if (f.bundled()) faces.add(new Style(f, ""));
        for (String name : fonts.names()) faces.add(new Style(Config.Font.CUSTOM, fonts.locate(name)));
        glyphs.faces(List.copyOf(faces));
    }

    /** 换字体并在选好后报告结果。 */
    public void restyle(Consumer<String> report) {
        glyphs.restyle(style());
        glyphs.whenReady(report);
    }

    /** 启动和 F3+T 时调用。只重建着色器，歌曲进度和已经画好的字都不动。 */
    @Override
    public void onResourceManagerReload(ResourceManager manager) {
        release();
        retry();
    }

    private void release() {
        if (painter != null) painter.close();
        painter = null;
        if (panePainter != null) panePainter.close();
        panePainter = null;
        panes.clear();
        paneless = false;
    }

    /** 跟随世界广播的方位和星空。都为空时回到自己的设置。 */
    public void guide(Aim aim, Config.Stars stars) {
        state.guide(aim);
        starsGuide = stars;
    }

    /** 玩家自己锁定方位。高度记进设置里，以后都挂在那么高，也可以再单独调。 */
    public void anchor(float yaw, float elevation) {
        config.height.set(Math.round(elevation));
        state.anchor(yaw, config.height.get());
    }

    /** 自己关掉星空时，广播也不能替玩家打开。 */
    private Config.Stars stars() {
        return starsGuide == null || config.stars.get() == Config.Stars.OFF ? config.stars.get() : starsGuide;
    }

    /** 清掉故障和提示标记，下一帧重试。 */
    public void retry() {
        fault = null;
        heldSince = 0;
        noticed = false;
    }

    /** 离开世界时收场。锚点属于那个世界，不带到下一个。 */
    public void leave() {
        state.demo = Demo.OFF;
        state.anchored = false;
        guide(null, null);
        shown = null;
        panes.clear();
        inspection = null;
        route = null;
    }

    /** 每帧走一次，跟上正在放的歌。 */
    private void follow(long nanos) {
        Track now = songs.track();
        double passed = shownLast == 0 ? 0 : Math.min(250, (nanos - shownLast) / 1e6);
        shownLast = nanos;
        if (shown != now && presence <= 0) shown = now;
        if (shown == null) return;
        if (shown == now) {
            shownAt = songs.positionMs();
            presence = Math.min(1, presence + (float)(passed / FADE_MS));
        } else {
            shownAt += passed;
            presence = Math.max(0, presence - (float)(passed / FADE_MS));
        }
    }

    /** 此刻该画什么。歌曲优先，画面完全由真正听到的位置决定。没有内容时为 null。 */
    private Scene scene() {
        Track track = shown;
        Scene scene = track == null ? state.scene() : timeline(track).at(Math.round(shownAt)).fade(presence);
        if (scene == null) return null;
        boolean calm = config.calm.get();
        return switch (stars()) {
            // 减少动态效果时保留变化，去掉闪的那一下。
            case MARKED -> calm ? scene.light(scene.dim() * 0.5f, scene.bloom() * 0.3f) : scene;
            case REACTIVE -> {
                if (calm || track == null || track != songs.track()) yield scene.light(0, 0);
                var beat = songs.beat();
                // 声音在别处，听不到低音，就安静地亮着。
                if (beat == null) yield scene.light(0, 0);
                yield scene.light(0.35f * (1 - beat.loudness()), 0.5f * beat.bass() * (0.4f + 0.6f * beat.loudness()));
            }
            case AMBIENT, OFF -> scene.light(0, 0);
        };
    }

    private SongTimeline timeline(Track track) {
        return track.timeline(new Options(config.credits.get(), config.backing.get(), config.below.get(), config.calm.get(),
                config.wings.get() ? config.wingCount.get() : 0, size(), config.dust.part(), config.sparkle.get(), config.spread.get(), widest(),
                config.sides.get(), config.wingUneven.get(), config.wingFonts.get()));
    }

    private float size() { return SkyLayout.seen(config.size.part(), config.distance.get()); }

    /** 按设置里的视野算。奔跑和望远镜会临时改变视野，句子不能跟着重排。 */
    private int widest() {
        Minecraft mc = Minecraft.getInstance();
        return SkyLayout.widest(config.widest.get(), size(), mc.options.fov().get(), mc.getWindow().getWidth() / (double)Math.max(1, mc.getWindow().getHeight()), config.sides.get());
    }

    private boolean idle() { return shown == null && state.demo == Demo.OFF; }

    public void frameStart(RenderFrameEvent.Pre event) {
        frameTarget = Minecraft.getInstance().getMainRenderTarget();
        follow(System.nanoTime());
        state.raise(config.height.get());
        done = behindClouds = false;
        beforeClouds = null;
        if (inspection != null && ++inspectionWait > 3) {
            inspection.accept(Told.say("sky.skipped", lastSkip == null ? Told.say("device.none") : lastSkip));
            inspection = null;
        }
    }

    public void stage(RenderLevelStageEvent event) {
        if (behindClouds) overClouds(event);
        boolean sky = event.getStage() == Stage.AFTER_SKY;
        if (!sky && event.getStage() != Stage.AFTER_LEVEL) return;
        if (done || idle() && inspection == null) return;
        Minecraft mc = Minecraft.getInstance();
        String skip = notMainView(mc, event);
        if (skip != null) {
            lastSkip = skip;
            offscreen++;
            return;
        }
        if (compat == null) compat = new SkyCompat();
        if (compat.shadowPass() || SkyRoute.composited(state.mode, compat.shaders()) == sky) return;
        done = true;

        RenderTarget target = frameTarget;
        route = compat.route(state.mode, new DepthSource(target.getDepthTextureId(),
                target.width, target.height, 1, 1, 1, Told.say("depth.main")));
        String unseen = skyUnseen(mc.level, event.getCamera());
        if (inspection != null) report(unseen);
        if (idle() || route.kind() == Kind.SUBTITLE) return;
        if (unseen != null) {
            route = SkyRoute.hidden(unseen);
            return;
        }
        if (route.kind() != Kind.HOLD) {
            try {
                if (fault == null) {
                    if (painter == null) painter = new SkyPainter(source(mc, "sky.vert"), source(mc, "sky.frag"));
                    paint(mc.level, event, target);
                    behindClouds = sky && state.mode == Mode.AUTO && cloudy(mc);
                    heldSince = 0;
                    noticed = false;
                    return;
                }
                route = SkyRoute.hold(fault);
            } catch (RuntimeException e) {
                SkyChorus.LOG.error("[SkyChorus] 天空层绘制失败，已停用。F3+T 或重新开始演示可重试", e);
                release();
                fault = Told.say("sky.failed", e.getMessage());
                route = SkyRoute.hold(fault);
            }
        }
        held(mc);
    }

    private static boolean cloudy(Minecraft mc) {
        return mc.options.getCloudsType() != CloudStatus.OFF && !Float.isNaN(mc.level.effects().getCloudHeight());
    }

    /** 原版的云排在最后画，会盖住天上的字。云画之前留一份深度，画完以后只在云盖住天空的地方补上字。 */
    private void overClouds(RenderLevelStageEvent event) {
        boolean before = event.getStage() == Stage.AFTER_PARTICLES;
        if (!before && event.getStage() != Stage.AFTER_LEVEL) return;
        Minecraft mc = Minecraft.getInstance();
        if (notMainView(mc, event) != null && !before || mc.getMainRenderTarget() != frameTarget) return;
        RenderTarget target = frameTarget;
        try {
            if (before) {
                beforeClouds = painter.keepDepth(target.frameBufferId, target.width, target.height);
                return;
            }
            behindClouds = false;
            if (beforeClouds == null) return;
            // 极佳画质把云单独画在另一张图里，最后才合进来。
            RenderTarget clouds = mc.levelRenderer.getCloudsTarget();
            if (clouds == null) clouds = target;
            painter.draw(mesh, matrix, beforeClouds, null, new DepthSource(clouds.getDepthTextureId(), clouds.width, clouds.height,
                    1, 1, 1, Told.say("depth.after")), 0, daylight, dawn, target.getColorTextureId(), target.width, target.height);
        } catch (RuntimeException e) {
            behindClouds = false;
            SkyChorus.LOG.error("[SkyChorus] 云上的字补画失败", e);
            fault = Told.say("sky.failed", e.getMessage());
        }
    }

    /**
     * 镜子、取景器一类模组会在同一帧里换掉主画面和主相机，再触发一遍同名事件，
     * 因此要和帧开始时记下的画面比对。
     */
    private String notMainView(Minecraft mc, RenderLevelStageEvent event) {
        RenderTarget target = mc.getMainRenderTarget();
        if (target != frameTarget) return Told.say("sky.swapped");
        if (event.getCamera() != mc.gameRenderer.getMainCamera()) return Told.say("sky.camera");
        if (mc.gameRenderer.isPanoramicMode()) return Told.say("sky.panorama");
        if (GL30C.glGetInteger(GL30C.GL_DRAW_FRAMEBUFFER_BINDING) != target.frameBufferId) return Told.say("sky.target");
        return null;
    }

    /** 与原版不画天空的条件一致，另外排除水下。 */
    private static String skyUnseen(ClientLevel level, Camera camera) {
        if (level.effects().skyType() == SkyType.NONE) return Told.say("sky.dimension");
        if (camera.getFluidInCamera() != FogType.NONE) return Told.say("sky.fluid");
        if (camera.getEntity() instanceof LivingEntity viewer
                && (viewer.hasEffect(MobEffects.BLINDNESS) || viewer.hasEffect(MobEffects.DARKNESS))) {
            return Told.say("sky.blind");
        }
        return null;
    }

    private static String source(Minecraft mc, String name) {
        var id = ResourceLocation.fromNamespaceAndPath(SkyChorus.ID, "shaders/" + name);
        try (var reader = mc.getResourceManager().openAsReader(id)) {
            var text = new StringBuilder();
            for (String line; (line = reader.readLine()) != null; ) text.append(line).append('\n');
            return text.toString();
        } catch (IOException e) {
            throw new IllegalStateException(Told.say("sky.shader", id), e);
        }
    }

    private void paint(ClientLevel level, RenderLevelStageEvent event, RenderTarget target) {
        float partial = event.getPartialTick().getGameTimeDeltaPartialTick(false);
        // 夜里星点清楚，白天只留很淡的亮点，雨天再收一些。
        float night = Mth.clamp(level.getStarBrightness(partial) * 2, 0, 1);
        float stars = Mth.lerp(night, 0.12f, 0.6f) * (1 - 0.6f * level.getRainLevel(partial)) * config.starBrightness.part();
        int count = stars() == Config.Stars.OFF ? 0 : Math.round(SkyLayout.STARS * config.starDensity.part());
        Track track = shown;
        daylight = SkyLayout.daylight(level.getTimeOfDay(partial));
        dawn = SkyLayout.dawn(level.getTimeOfDay(partial));
        glyphs.restyle(style());
        glyphs.measure(widest());
        (track == null ? state.upcoming()
                : timeline(track).upcoming(Math.round(shownAt), LOOK_AHEAD)).forEach(glyphs::prepare);
        Palette palette = blend.toward(palette(track, level.getTimeOfDay(partial)), System.nanoTime());
        Palette sung = ink.toward(sung(track, level.getTimeOfDay(partial)).against(dawn, daylight), System.nanoTime());
        Camera camera = event.getCamera();
        follow.step(state.yaw(), state.elevation(), camera.getYRot(), -camera.getXRot(), config.follow.part(), config.sides.get(), System.nanoTime());
        mesh.build(scene(), glyphs::get, new View(track == null || timeline(track).hasLyrics(),
                SkyLayout.plane(follow.yaw(), follow.elevation()), SkyLayout.plane(camera.getYRot(), -camera.getXRot()),
                config.curve.part(), config.distance.get(), daylight, state.yaw(), size(), stars, count,
                config.starTint.get() ? 0.45f : 0, palette, sung, System.nanoTime() / 1e9 % 3600, target.height, widest(),
                Math.abs(event.getProjectionMatrix().m11()) * target.height / 2, config.sides.get(), track == null ? SkyMesh.PREVIEW_SCALE : config.gloss.part()));
        matrix.set(event.getProjectionMatrix()).mul(event.getModelViewMatrix());
        int through = route.near() == null ? 0 : throughPanes(level, camera.getPosition(), target);
        painter.draw(mesh, matrix, route.near(), route.far(), null, through, daylight, dawn, target.getColorTextureId(), target.width, target.height);
        glyphs.trim();
    }

    /** 字在最后才叠上去时，玻璃早就画好了，要另外算出它挡掉多少。这一步出错时只是不挡，字照样画。 */
    private int throughPanes(ClientLevel level, Vec3 eye, RenderTarget target) {
        if (paneless || mesh.size() == 0) return 0;
        Minecraft mc = Minecraft.getInstance();
        try {
            panes.look(level, eye, System.nanoTime());
            panes.mesh.join(SectionPos.of(BlockPos.containing(eye)).asLong());
            if (panes.mesh.size() == 0) return 0;
            if (panePainter == null) panePainter = new PanePainter(source(mc, "pane.vert"), source(mc, "pane.frag"));
            long from = panes.mesh.origin();
            return panePainter.draw(panes.mesh, matrix, (float)(SectionPos.sectionToBlockCoord(SectionPos.x(from)) - eye.x),
                    (float)(SectionPos.sectionToBlockCoord(SectionPos.y(from)) - eye.y), (float)(SectionPos.sectionToBlockCoord(SectionPos.z(from)) - eye.z),
                    mc.getModelManager().getAtlas(TextureAtlas.LOCATION_BLOCKS).getId(), target.width, target.height);
        } catch (RuntimeException e) {
            paneless = true;
            SkyChorus.LOG.warn("[SkyChorus] 算不出玻璃挡住多少，字会整个透过来。F3+T 可重试", e);
            return 0;
        }
    }

    private Palette palette(Track track, float timeOfDay) {
        return switch (config.theme.get()) {
            case ROSE -> Palette.ROSE;
            case SUNSET -> Palette.SUNSET;
            case NIGHT -> Palette.NIGHT;
            case PLAIN -> Palette.PLAIN;
            case DAYLIGHT -> Palette.daylight(timeOfDay);
            case COVER -> track != null && track.palette() != null ? track.palette() : Palette.daylight(timeOfDay);
        };
    }

    /** 唱过的字用的色盘。没有封面、封面是黑白的，或者随昼夜时，白天也要看得出颜色在变。自己选了素白就一直素白。 */
    private Palette sung(Track track, float timeOfDay) {
        Palette palette = palette(track, timeOfDay);
        return switch (config.theme.get()) {
            case DAYLIGHT -> Palette.sung(timeOfDay);
            case COVER -> track == null || track.palette() == null || palette.equals(Palette.PLAIN) ? Palette.sung(timeOfDay) : palette;
            default -> palette;
        };
    }

    /** 换歌、换色盘和昼夜变化时，颜色在一秒左右里化过去。 */
    static final class Blend {
        private static final float SECONDS = 0.45f;
        private final float[] now = new float[12];
        private long last;

        Palette toward(Palette target, long nanos) {
            int[] colors = {target.wing(), target.other(), target.dust(), target.star()};
            float step = last == 0 ? 1 : 1 - (float)Math.exp(-(nanos - last) / 1e9 / SECONDS);
            last = nanos;
            for (int i = 0; i < now.length; i++) now[i] += ((colors[i / 3] >> 16 - i % 3 * 8 & 255) - now[i]) * step;
            for (int i = 0; i < colors.length; i++) {
                colors[i] = Math.round(now[3 * i]) << 16 | Math.round(now[3 * i + 1]) << 8 | Math.round(now[3 * i + 2]);
            }
            return new Palette(colors[0], colors[1], colors[2], colors[3]);
        }
    }

    /** 偶尔一帧取不到就安静跳过，持续取不到才说明原因。 */
    private void held(Minecraft mc) {
        long now = System.nanoTime();
        if (heldSince == 0) heldSince = now;
        if (noticed || now - heldSince < NOTICE_AFTER) return;
        noticed = true;
        SkyChorus.LOG.warn("[SkyChorus] 天空层暂停：{}", route.note());
        mc.gui.getChat().addMessage(Component.literal(Told.say("sky.halted", route.note())));
    }

    /** 正在唱的那一句，给界面用。没有时为 null。 */
    public String singing() { return shown == null || shown != songs.track() ? null : timeline(shown).singing(Math.round(shownAt)); }

    /** 当前句。没有内容，或没有选择小字幕时为 null。 */
    String subtitle() {
        if (state.mode != Mode.SUBTITLE) return null;
        Scene scene = scene();
        return scene == null ? null : scene.caption();
    }

    /** 先给出静态信息，深度读数在下一次绘制时补上，那时纹理内容才属于当前画面。 */
    public void inspect(Consumer<String> out) {
        if (compat == null) compat = new SkyCompat();
        out.accept(compat.describe());
        String demo = state.demo == Demo.OFF ? "" : Told.say("sky.demo", state.demo, "%.1f".formatted(state.millis() / 1000.0));
        out.accept(Told.say("sky.mode", state.mode, demo, "%.1f".formatted(state.yaw()), "%.1f".formatted(state.elevation()), state.anchored ? "" : Told.say("sky.loose"), glyphs.describe()));
        out.accept(Told.say("sky.look", config.font.show(), config.latin.show(), config.theme.show(), config.theme.get() == Config.Theme.COVER && (songs.track() == null || songs.track().palette() == null) ? Told.say("sky.coverless") : "", config.stars.show(), config.calm.get() ? Told.say("sky.calm") : ""));
        out.accept(route == null ? Told.say("sky.never") : Told.say("sky.last", route.kind(), route.note(), offscreen, lastSkip == null ? "" : Told.say("sky.why", lastSkip)));
        inspection = out;
        inspectionWait = 0;
    }

    private void report(String unseen) {
        Consumer<String> out = inspection;
        inspection = null;
        out.accept(Told.say("sky.route", route.kind(), route.note(), (unseen == null ? "" : Told.say("sky.unseen", unseen))));
        if (route.near() == null) {
            out.accept(Told.say("sky.depthless"));
            return;
        }
        out.accept(Told.say("sky.near", DepthProbe.read(route.near())));
        out.accept(route.far() == null ? Told.say("sky.joined") : Told.say("sky.far", DepthProbe.read(route.far())));
    }
}
