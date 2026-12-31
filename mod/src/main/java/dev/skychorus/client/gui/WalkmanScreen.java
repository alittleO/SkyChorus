package dev.skychorus.client.gui;

import static dev.skychorus.client.gui.Ui.FIELD_H;
import static dev.skychorus.client.gui.Ui.GAP;
import static dev.skychorus.client.gui.Ui.PAD;
import static dev.skychorus.client.gui.Ui.TIGHT;

import dev.skychorus.client.compat.NetMusicDiscs;
import dev.skychorus.client.play.Stage.Listen;
import dev.skychorus.client.sky.FontFolder;
import dev.skychorus.client.sky.SkyLayout;
import dev.skychorus.common.content.SkyContent;
import dev.skychorus.common.song.Song;
import dev.skychorus.common.station.Broadcast;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Objects;
import net.minecraft.Util;
import net.minecraft.client.Minecraft;
import net.minecraft.network.chat.Component;
import net.minecraft.util.Mth;

/** 天际随身听。选歌、播放和全部个人设置都在这里，只影响自己。 */
final class WalkmanScreen extends DeviceScreen {
    private enum Tab { SKY, SOUND, LYRICS, SUBMIT }
    private static Tab tab = Tab.SKY;
    /** 左边一栏：自己的歌、在线找来的、跟随电脑播放器、NetMusic 的唱片。 */
    private enum Source { MINE, ONLINE, DESKTOP, DISCS }
    private static Source source = Source.MINE;
    /** 高级设置展开着没有。关掉界面再打开还是老样子。 */
    private static boolean advanced;
    /** 世界广播那一块的高度，音量滑块的宽度，封面的边长，封面连同右边的空隙。封面和播放键一样高。 */
    private static final int BANNER = 42, VOLUME = 136, SLEEVE = 24, BESIDE = SLEEVE + 8;

    private final SongShelf shelf;
    private final OnlineShelf online;
    private final DesktopRows desktop;
    private final DiscShelf discs;
    /** “电脑”那一栏的面板，和它排好时的样子。 */
    private RowPane follow;
    private Object followed;
    private final SettingRows rows;
    private final FontMenu fonts, letters;
    private RowPane pane;
    private boolean banner;
    private final SubmitRows submit;
    private final Sleeve sleeve = new Sleeve();
    private int candidates, version;
    private Song mine;

    WalkmanScreen(Studio studio) {
        super(tr("walkman"), studio, SkyContent.WALKMAN.get().getDefaultInstance(), 448, 260);
        shelf = new SongShelf(studio, false);
        rows = new SettingRows(studio.config());
        online = new OnlineShelf(studio, this, shelf::reload);
        desktop = new DesktopRows(studio, this, rows);
        discs = new DiscShelf(studio, this);
        fonts = new FontMenu(studio, this, false);
        letters = new FontMenu(studio, this, true);
        submit = new SubmitRows(studio, this, () -> pane.rows(rows()));
        note(tr("walkman.hint"));
    }

    /** 有世界广播，或者玩家正否决着它时，才占用这一块。 */
    private boolean wantsBanner() { return !studio.station().air().isEmpty() || studio.stage().listen() != Listen.FOLLOW; }

    @Override
    protected void build() {
        int y = body(), foot = foot(true), half = (int)(w * 0.42f), x = left + PAD, right = x + half + GAP, rightWidth = left + w - PAD - right;
        List<Source> sources = NetMusicDiscs.present() ? List.of(Source.values()) : List.of(Source.MINE, Source.ONLINE, Source.DESKTOP);
        if (!sources.contains(source)) source = Source.MINE;
        tabs(x, y, half, sources, s -> tr("source." + s.name().toLowerCase(Locale.ROOT)), s -> source == s, s -> {
            source = s;
            rebuildWidgets();
        });
        int under = y + FIELD_H + TIGHT;
        follow = null;
        switch (source) {
            case MINE -> {
                shelf.build(this, x, under, half, foot - under - FIELD_H - TIGHT, song -> song.own().equals(studio.stage().mine()) || playing(song.own()), song -> studio.stage().play(song.own(), say()));
                int each = (half - TIGHT) / 2;
                button(x, foot - FIELD_H, each, tr("walkman.folder"), () -> Util.getPlatform().openPath(studio.stage().inbox().home()));
                button(x + half - each, foot - FIELD_H, each, tr("walkman.reload"), shelf::reload);
            }
            case ONLINE -> online.build(x, under, half, foot - under);
            case DESKTOP -> {
                followed = desktop.state();
                follow = place(new RowPane(x, under, half, foot - under, desktop.rows(half)));
            }
            case DISCS -> discs.build(x, under, half, foot - under);
        }

        if (tab == Tab.SUBMIT) submit.open();
        banner = wantsBanner();
        if (banner) {
            place(new RowPane(right, y, rightWidth, BANNER, List.of(Row.note(this::airing, Ui.SOFT), Row.choice(List.of(Listen.values()),
                    studio.stage()::listen, studio.stage()::listen, SettingRows::value))));
            y += BANNER + GAP;
        }
        tabs(right, y, rightWidth, List.of(Tab.values()), t -> tr("tab." + t.name().toLowerCase(Locale.ROOT)), t -> tab == t, t -> {
            tab = t;
            if (t == Tab.SUBMIT) submit.open();
            pane.rows(rows());
            pane.scroll(0);
        });
        y += FIELD_H + TIGHT;
        pane = place(new RowPane(right, y, rightWidth, foot - y, rows()));

        // 电脑播放器只读不控，跟着它时播放键按不动，停止就是不再跟随。
        AirBar.transport(this, studio.stage()::toggle, studio.stage()::minePlaying, () -> studio.stage().mine() != null, studio.stage()::stop, () -> studio.stage().mineTitle() != null);
        int bar = bar(), art = x + AirBar.LEAD, from = art + BESIDE, room = w - 2 * PAD - AirBar.LEAD - BESIDE - VOLUME - GAP;
        place(new Scrubber(from, bar + 14, room, studio.stage()::mineAt, studio.stage()::mineLength, studio.stage()::seekable, studio.stage()::seek));
        // 音量没有底色，右端和上面的面板对齐。
        place(new RowPane(left + w - PAD - VOLUME, bar, VOLUME + Row.EDGE, 26, List.of(rows.of(studio.config().volume, "")), true));
        addRenderableOnly((g, mx, my, p) -> {
            String song = studio.stage().mineTitle();
            sleeve.draw(g, studio.stage().mineCover(), art, bar + 1, SLEEVE, song != null, studio.config().calm.get());
            String player = studio.stage().outside() ? studio.desktop().player() : null, side = player == null ? "" : tr("desktop.from", player).getString();
            int rest = room - (side.isEmpty() ? 0 : font.width(side) + GAP);
            Ui.clipped(g, font, song == null ? tr("walkman.idle").getString() : song, from, bar + 3, rest, song == null ? Ui.SOFT : Ui.TEXT);
            if (!side.isEmpty()) g.drawString(font, side, from + room - font.width(side), bar + 3, Ui.FAINT, false);
        });
    }

    private boolean playing(Song song) { return studio.stage().heard() == null && studio.songs().track() != null && studio.songs().track().song().equals(song); }

    private Component airing() {
        Broadcast b = studio.stage().heard();
        if (b != null) return tr("air.hearing", b.song().title());
        List<Broadcast> air = studio.station().air();
        return air.isEmpty() ? tr("air.none") : studio.stage().trouble() != null ? Component.literal(studio.stage().trouble())
                : tr("air.elsewhere", air.getLast().song().title());
    }

    private List<Row> rows() {
        var c = studio.config();
        List<Row> out = new ArrayList<>();
        switch (tab) {
            case SKY -> {
                out.add(Row.button(() -> tr("walkman.anchor", compass(studio.sky().state.yaw()), Math.round(studio.sky().state.elevation())), () -> {
                    var camera = Minecraft.getInstance().gameRenderer.getMainCamera();
                    studio.stage().anchor(camera.getYRot(), Mth.clamp(-camera.getXRot(), 0, SkyLayout.MAX_ELEVATION));
                    note(tr("walkman.anchored"));
                }).hint(tr("walkman.anchor.hint")));
                out.add(fonts.row());
                out.add(letters.row());
                out.add(rows.menu(this, c.theme));
                out.add(rows.of(c.size, "%"));
                out.add(rows.of(c.distance, "").hint(tr("walkman.distance.hint")));
                out.add(rows.of(c.height, "°").hint(tr("walkman.height.hint")));
                out.add(rows.of(c.sides, "").hint(tr("walkman.sides.hint")));
                out.add(rows.menu(this, c.below).hint(tr("walkman.below.hint")));
                out.add(rows.menu(this, c.sparkle).when(() -> c.dust.get() > 0));
                out.add(rows.menu(this, c.stars));
                out.add(Row.heading(tr("group.wings")));
                out.add(rows.of(c.wings));
                out.add(rows.of(c.wingCount, "").when(c.wings::get));
                out.add(rows.of(c.wingUneven).when(c.wings::get).hint(tr("walkman.uneven.hint")));
                out.add(rows.of(c.wingFonts).when(c.wings::get).hint(tr("walkman.fonts.hint")));
                if (fold(out)) {
                    out.add(rows.of(c.widest, "").hint(tr("walkman.line.hint")));
                    out.add(rows.of(c.curve, "%").hint(tr("walkman.curve.hint")));
                    out.add(rows.of(c.follow, "%").hint(tr("walkman.follow.hint")));
                    out.add(rows.menu(this, c.spread).when(c.wings::get).hint(tr("walkman.spread.hint")));
                    out.add(rows.of(c.dust, "%"));
                    out.add(rows.of(c.starBrightness, "%"));
                    out.add(rows.of(c.starDensity, "%"));
                    out.add(rows.of(c.starTint));
                    out.add(rows.of(c.credits));
                    out.add(rows.of(c.calm));
                }
            }
            case SOUND -> {
                out.add(rows.of(c.hifi).hint(tr("walkman.hifi.hint")));
                out.add(rows.menu(this, c.replayGain).hint(tr("walkman.replaygain.hint")));
                out.add(rows.menu(this, c.field).hint(tr("walkman.field.hint")));
                out.add(rows.of(c.width, "%").when(() -> !c.hifi.get()));
                out.add(rows.of(c.reverb, "%").when(() -> !c.hifi.get()));
                out.add(rows.of(c.bluetooth, " ms").hint(tr("walkman.bluetooth.hint")));
                if (fold(out)) {
                    out.add(rows.of(c.blend, "%"));
                    out.add(rows.of(c.muffle, "%"));
                    out.add(rows.of(c.duck));
                    out.add(rows.of(c.duckTo, "%").when(c.duck::get));
                    out.add(rows.of(c.cache, " G").hint(tr("walkman.cache.hint")));
                    out.add(rows.of(c.onlineCache, " G").hint(tr("walkman.cache.online.hint")));
                    out.add(rows.of(c.mirror).hint(tr("walkman.mirror.hint")));
                }
            }
            case SUBMIT -> out.addAll(submit.rows());
            case LYRICS -> {
                out.add(Row.note(this::origin, Ui.SOFT));
                out.add(rows.of(c.online).hint(tr("walkman.online.hint")));
                out.add(rows.menu(this, c.words).hint(tr("walkman.words.hint")));
                out.add(rows.of(c.titleLyric).hint(tr("walkman.title.hint")));
                out.add(Row.button(() -> tr("walkman.fetch"), () -> studio.words().fetch(say())).when(() -> studio.words().allowed(studio.program().track()) && !studio.words().searching()));
                out.add(Row.button(() -> tr("walkman.reset"), () -> studio.words().reset(say())).when(() -> studio.program().track() != null));
                var found = studio.words().candidates();
                candidates = found.size();
                if (!found.isEmpty()) out.add(Row.note(() -> tr("walkman.candidates"), Ui.FAINT));
                for (int i = 0; i < found.size(); i++) {
                    int index = i;
                    String text = found.get(i).describe();
                    out.add(Row.button(() -> Component.literal(text), () -> studio.words().use(index, say())).hint(Component.literal(text)));
                }
            }
        }
        return out;
    }

    /** 不常用的几行收在“高级设置”下面。返回现在是不是展开着。 */
    private boolean fold(List<Row> out) {
        int at = out.size();
        out.add(Row.fold(tr("walkman.advanced"), () -> advanced, () -> {
            advanced = !advanced;
            pane.rows(rows());
            if (advanced) pane.scroll(at);
        }));
        return advanced;
    }

    /** 把字体文件拖到这个窗口上就能导入。 */
    @Override
    public void onFilesDrop(List<Path> files) {
        List<Path> found = files.stream().filter(f -> FontFolder.font(f.getFileName().toString())).toList();
        if (found.isEmpty()) note(tr("font.drop").getString(), Ui.WARN);
        else fonts.add(found);
    }

    private Component origin() {
        var track = studio.program().track();
        if (track == null) return tr("walkman.lyrics.idle");
        if (studio.words().searching()) return tr("desktop.searching");
        return track.lyrics().lines().isEmpty() ? tr("walkman.lyrics.none") : tr("walkman.lyrics.from", track.origin(), track.lyrics().lines().size());
    }

    /** 方位说成八个方向。偏航零度朝南。 */
    static Component compass(float yaw) { return tr("compass." + Math.floorMod(Math.round(yaw / 45), 8)); }

    @Override
    public boolean keyPressed(int key, int scan, int modifiers) {
        return source == Source.ONLINE && online.key(key) || super.keyPressed(key, scan, modifiers);
    }

    @Override
    public void tick() {
        if (follow != null && !desktop.state().equals(followed)) {
            followed = desktop.state();
            follow.rows(desktop.rows(follow.getWidth()));
        }
        if (banner != wantsBanner()) rebuildWidgets();
        else if (tab == Tab.LYRICS && candidates != studio.words().candidates().size()) pane.rows(rows());
        else if (tab == Tab.SUBMIT && (version != studio.station().version() || !Objects.equals(mine, studio.stage().mine()))) {
            version = studio.station().version();
            mine = studio.stage().mine();
            pane.rows(rows());
        }
    }
}
