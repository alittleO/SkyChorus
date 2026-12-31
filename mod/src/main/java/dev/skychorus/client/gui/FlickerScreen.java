package dev.skychorus.client.gui;

import static dev.skychorus.client.gui.Ui.GAP;
import static dev.skychorus.client.gui.Ui.PAD;

import dev.skychorus.client.config.Config.Stars;
import dev.skychorus.client.play.Stage.Listen;
import dev.skychorus.common.content.SkyContent;
import dev.skychorus.common.station.Action;
import dev.skychorus.common.station.Aim;
import dev.skychorus.common.station.Broadcast;
import dev.skychorus.common.station.Spot;
import dev.skychorus.common.station.Target;
import dev.skychorus.common.station.Target.Kind;
import java.util.ArrayList;
import java.util.List;
import net.minecraft.client.Minecraft;
import net.minecraft.network.chat.Component;
import net.minecraft.util.Mth;

/** 宇宙闪烁仪。不需要音响，直接让范围里的每个人抬头听见同一首歌。 */
final class FlickerScreen extends DeviceScreen {
    private enum Aiming { OWN, HERE, SOUTH, WEST, NORTH, EAST }

    /** 关掉界面再打开，选好的范围还在。 */
    private static Kind scope = Kind.WORLD;
    private static int radius = 64;
    private static String stars = "";
    private static Aiming aiming = Aiming.OWN;

    private final SongShelf shelf;
    private SongShelf.Pick picked;
    private boolean sending;

    FlickerScreen(Studio studio) {
        super(tr("flicker"), studio, SkyContent.FLICKER.get().getDefaultInstance(), 448, 240);
        shelf = new SongShelf(studio, true);
        note(tr("flicker.hint"));
    }

    @Override
    protected void build() {
        int y = body(), tall = foot(true) - y, half = (int)(w * 0.44f), x = left + PAD, right = x + half + GAP, rightWidth = left + w - PAD - right;
        shelf.build(this, x, y, half, tall, song -> song.same(picked), song -> picked = song);

        List<String> presets = new ArrayList<>(List.of(""));
        for (Stars s : Stars.values()) presets.add(s.name().toLowerCase(java.util.Locale.ROOT));
        List<Row> rows = List.of(
                Row.cycle(tr("flicker.scope"), List.of(Kind.WORLD, Kind.DIMENSION, Kind.RADIUS), () -> scope, k -> scope = k, SettingRows::value),
                Row.slider(tr("flicker.radius"), Target.MIN_RADIUS, 512, () -> radius, v -> radius = v, null, v -> v + "").when(() -> scope == Kind.RADIUS),
                Row.cycle(tr("flicker.stars"), presets, () -> stars, s -> stars = s, s -> s.isEmpty() ? tr("value.own") : tr("value.stars." + s)),
                Row.cycle(tr("flicker.aim"), List.of(Aiming.values()), () -> aiming, a -> aiming = a, SettingRows::value).hint(tr("flicker.aim.hint")),
                Row.main(() -> picked == null ? tr("flicker.pick") : sending ? tr("flicker.sending") : tr(airing() ? "flicker.again" : "flicker.air", picked.title()), this::air)
                        .when(() -> ready() != null),
                Row.note(this::mySide, Ui.SOFT),
                Row.choice(List.of(Listen.values()), studio.stage()::listen, studio.stage()::listen, SettingRows::value).hint(tr("listen.hint")));
        place(new RowPane(right, y, rightWidth, tall, rows));
        AirBar.build(this, () -> Target.SKY, () -> studio.station().on(Target.SKY), () -> tr("flicker.idle"), this::ready, this::air);
        LibraryScreen.entrance(this);
        if (!studio.station().ready()) note(tr("station.absent").getString(), Ui.WARN);
        else if (!studio.station().control()) note(tr("refused.forbidden").getString(), Ui.WARN);
    }

    @Override
    public void tick() { shelf.tick(); }

    private Component mySide() {
        Broadcast b = studio.stage().heard();
        if (b != null) return tr("air.hearing", b.song().title());
        return studio.stage().trouble() == null ? tr("listen.side") : Component.literal(studio.stage().trouble());
    }

    /** 选着的正是闪烁仪在放的那一首。 */
    private boolean airing() {
        Broadcast b = studio.station().on(Target.SKY);
        return b != null && b.song().title().equals(picked.title());
    }

    /** 选好了歌、随时可以开播时给歌名，否则为 null。 */
    private String ready() { return picked == null || sending || !studio.station().control() ? null : picked.title(); }

    private void air() {
        sending = true;
        SongShelf.Pick song = picked;
        // 摘要算完时玩家可能已经走开，范围以按下的这一刻为准。
        Target target = target();
        Aim aim = aim();
        String look = stars;
        shelf.describe(song, ref -> {
            sending = false;
            note(tr("flicker.aired", ref.title()));
            studio.station().send(new Action.Air(target, ref, look, aim, 0));
        }, reason -> {
            sending = false;
            note(reason, Ui.WARN);
        });
    }

    private static Target target() {
        var player = Minecraft.getInstance().player;
        var at = player.blockPosition();
        var spot = new Spot(player.level().dimension().location().toString(), at.getX(), at.getY(), at.getZ());
        return switch (scope) {
            case DIMENSION -> Target.dimension(spot);
            case RADIUS -> Target.radius(spot, radius);
            default -> Target.world();
        };
    }

    /** 指定方向时，高度用自己设置里的。 */
    private Aim aim() {
        int height = studio.config().height.get();
        return switch (aiming) {
            case OWN -> Aim.OWN;
            case HERE -> here();
            case SOUTH -> Aim.at(0, height);
            case WEST -> Aim.at(90, height);
            case NORTH -> Aim.at(180, height);
            case EAST -> Aim.at(-90, height);
        };
    }

    /** 现在正看着的方向。看着地面时抬到能看见天空的高度。 */
    static Aim here() {
        var camera = Minecraft.getInstance().gameRenderer.getMainCamera();
        return Aim.at(Mth.wrapDegrees(camera.getYRot()), Mth.clamp(-camera.getXRot(), 5, 80));
    }
}
