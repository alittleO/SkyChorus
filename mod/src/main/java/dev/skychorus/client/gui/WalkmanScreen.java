package dev.skychorus.client.gui;

import static dev.skychorus.client.gui.Ui.FIELD_H;
import static dev.skychorus.client.gui.Ui.GAP;
import static dev.skychorus.client.gui.Ui.PAD;
import static dev.skychorus.client.gui.Ui.TIGHT;

import dev.skychorus.client.config.Presets;
import dev.skychorus.client.gui.Shapes.Icon;
import dev.skychorus.client.play.Stage.Listen;
import dev.skychorus.client.sky.FontFolder;
import dev.skychorus.client.sky.SkyLayout;
import dev.skychorus.common.compat.NetMusic;
import dev.skychorus.common.content.SkyContent;
import dev.skychorus.common.song.Song;
import dev.skychorus.common.station.Broadcast;
import dev.skychorus.common.timeline.SongTimeline.Below;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Objects;
import net.minecraft.Util;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.components.EditBox;
import net.minecraft.network.chat.Component;
import net.minecraft.util.Mth;
import org.lwjgl.glfw.GLFW;

/** 天际随身听。选歌、播放和全部个人设置都在这里，只影响自己。 */
final class WalkmanScreen extends DeviceScreen {
    private enum Tab { SKY, SOUND, LYRICS, SUBMIT }
    private static Tab tab = Tab.SKY;
    /** 左边一栏：自己的歌、在线找来的、跟随电脑播放器、NetMusic 的唱片。 */
    private enum Source { MINE, ONLINE, DESKTOP, DISCS }
    private static Source source = Source.MINE;
    /** 高级设置展开着没有。关掉界面再打开还是老样子。 */
    private static boolean advanced;
    /** 预设那一行正在问什么：不问、起个名字、要不要删掉。 */
    private enum Asking { NOTHING, NAME, DELETE }
    private Asking asking = Asking.NOTHING;
    private String naming = "";
    private EditBox nameBox;
    /** 世界广播那一块的高度，音量滑块最宽多少，封面的边长，封面连同右边的空隙。封面和播放键一样高。 */
    private static final int BANNER = 42, VOLUME = 130, SLEEVE = 24, BESIDE = SLEEVE + 8;
    /** 播放键两旁的小按钮有多宽，隔多远，五个按钮一共占多宽。 */
    private static final int SMALL = 18, APART = 2, LEAD = SLEEVE + 4 * (SMALL + APART) + 8;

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
        discs = new DiscShelf(studio, this, rows);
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
        List<Source> sources = NetMusic.present() ? List.of(Source.values()) : List.of(Source.MINE, Source.ONLINE, Source.DESKTOP);
        if (!sources.contains(source)) source = Source.MINE;
        tabs(x, y, half, sources, s -> tr("source." + s.name().toLowerCase(Locale.ROOT)), s -> source == s, s -> {
            source = s;
            rebuildWidgets();
        });
        int under = y + FIELD_H + TIGHT;
        follow = null;
        switch (source) {
            case MINE -> {
                shelf.build(this, x, under, half, foot - under - FIELD_H - TIGHT, song -> song.own().equals(studio.stage().mine()) || playing(song.own()), song -> studio.stage().play(song.own(), shelf.mine(), say()));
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
            if (asking != Asking.NOTHING) {
                ask(Asking.NOTHING);
                return;
            }
            pane.rows(rows());
            pane.scroll(0);
        });
        y += FIELD_H + TIGHT;
        nameBox = null;
        if (asking != Asking.NOTHING) {
            asking(right, y, rightWidth);
            y += FIELD_H + TIGHT;
        }
        pane = place(new RowPane(right, y, rightWidth, foot - y, rows()));

        transport(x, bar());
        int bar = bar(), art = x + LEAD, from = art + BESIDE, loud = Math.min(VOLUME, Math.round(w * 0.27f)), room = w - 2 * PAD - LEAD - BESIDE - loud - GAP;
        place(new Scrubber(from, bar + 14, room, studio.stage()::mineAt, studio.stage()::mineLength, studio.stage()::seekable, studio.stage()::seek));
        // 音量没有底色，右端和上面的面板对齐。
        place(new RowPane(left + w - PAD - loud, bar, loud + Row.EDGE, 26, List.of(rows.of(studio.config().volume, "")), true));
        addRenderableOnly((g, mx, my, p) -> {
            String song = studio.stage().mineTitle();
            sleeve.draw(g, studio.stage().mineCover(), art, bar + 1, SLEEVE, song != null, studio.config().calm.get());
            String player = studio.stage().onDesktop() ? studio.desktop().player() : null, side = studio.stage().onDisc() ? tr("disc.held").getString() : player == null ? "" : tr("desktop.from", player).getString();
            int rest = room - (side.isEmpty() ? 0 : font.width(side) + GAP);
            String coming = studio.stage().coming();
            Ui.clipped(g, font, song != null ? song : coming != null ? tr("stage.fetching", coming).getString() : tr("walkman.idle").getString(), from, bar + 3, rest, song == null ? Ui.SOFT : Ui.TEXT);
            if (!side.isEmpty()) g.drawString(font, side, from + room - font.width(side), bar + 3, Ui.FAINT, false);
        });
    }

    /** 上一首、播放、下一首、停止、播放模式。电脑播放器和唱片机只读不控，跟着它们时前三个按不动，停止就是不再跟随。 */
    private void transport(int x, int bar) {
        var stage = studio.stage();
        int step = SMALL + APART, next = x + step + SLEEVE + APART;
        button(x, bar + 1, SMALL, tr("previous"), () -> stage.step(true, say())).tall(SLEEVE).icon(() -> Icon.PREVIOUS).told().when(stage::steps);
        button(x + step, bar + 1, SLEEVE, tr("play"), () -> stage.toggle(say())).tall(SLEEVE).icon(() -> stage.minePlaying() ? Icon.PAUSE : Icon.PLAY).when(stage::playable);
        button(next, bar + 1, SMALL, tr("next"), () -> stage.step(false, say())).tall(SLEEVE).icon(() -> Icon.NEXT).told().when(stage::steps);
        button(next + step, bar + 1, SMALL, tr("stop"), stage::stop).tall(SLEEVE).icon(() -> Icon.STOP).when(() -> stage.mineTitle() != null || stage.coming() != null);
        var mode = studio.config().playMode;
        button(next + 2 * step, bar + 1, SMALL, Component.empty(), () -> mode.set(mode.get().next())).tall(SLEEVE).label(() -> SettingRows.value(mode.get())).told()
                .icon(() -> switch (mode.get()) {
                    case LOOP -> Icon.LOOP;
                    case SHUFFLE -> Icon.SHUFFLE;
                    case REPEAT -> Icon.REPEAT;
                    case ORDER -> Icon.ORDER;
                    case ONCE -> Icon.ONCE;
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
                out.add(preset());
                out.add(fonts.row());
                out.add(letters.row());
                out.add(rows.menu(this, c.theme));
                out.add(rows.of(c.size, "%"));
                out.add(rows.of(c.distance, "").hint(tr("walkman.distance.hint")));
                out.add(rows.of(c.height, "°").hint(tr("walkman.height.hint")));
                out.add(rows.of(c.sides, "").hint(tr("walkman.sides.hint")));
                out.add(rows.menu(this, c.below).hint(tr("walkman.below.hint")));
                out.add(rows.of(c.gloss, "%").when(() -> c.below.get() == Below.TRANSLATION || c.below.get() == Below.SMART).hint(tr("walkman.gloss.hint")));
                out.add(rows.of(c.backing).hint(tr("walkman.backing.hint")));
                out.add(rows.menu(this, c.sparkle).when(() -> c.dust.get() > 0));
                out.add(rows.menu(this, c.stars));
                out.add(Row.heading(tr("group.wings")));
                out.add(rows.of(c.wings));
                out.add(rows.menu(this, c.spread).when(c.wings::get).hint(tr("walkman.spread.hint")));
                out.add(rows.of(c.wingCount, "").when(c.wings::get));
                out.add(rows.of(c.wingUneven).when(c.wings::get).hint(tr("walkman.uneven.hint")));
                out.add(rows.of(c.wingFonts).when(c.wings::get).hint(tr("walkman.fonts.hint")));
                if (fold(out)) {
                    out.add(rows.of(c.widest, "").hint(tr("walkman.line.hint")));
                    out.add(rows.of(c.curve, "%").hint(tr("walkman.curve.hint")));
                    out.add(rows.of(c.follow, "%").hint(tr("walkman.follow.hint")));
                    out.add(rows.of(c.dust, "%"));
                    out.add(rows.of(c.starBrightness, "%"));
                    out.add(rows.of(c.starDensity, "%"));
                    out.add(rows.of(c.starTint));
                    out.add(rows.of(c.credits));
                    out.add(rows.of(c.calm));
                }
            }
            case SOUND -> {
                out.add(rows.menu(this, c.playMode).hint(tr("walkman.mode.hint")));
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

    // ---- 预设

    private Component presetName() {
        var p = studio.config().presets;
        return p.now().isEmpty() ? tr(p.names().isEmpty() ? "preset.empty" : "preset.pick") : p.changed() ? tr("preset.edited", p.now()) : Component.literal(p.now());
    }

    /** 单子里先是存下的几套，然后是存下现在的样子，最后一项删掉正用着的那套。 */
    private Row preset() {
        var p = studio.config().presets;
        return Row.menu(tr("preset"), () -> new Dropdown.Entry(presetName()), at -> {
            List<String> names = p.names();
            List<Dropdown.Entry> entries = new ArrayList<>();
            for (String name : names) entries.add(new Dropdown.Entry(Component.literal(name)));
            entries.add(new Dropdown.Entry(tr("preset.add"), null, true));
            if (!p.now().isEmpty()) entries.add(new Dropdown.Entry(tr("preset.remove", p.now())));
            drop(at, entries, names.indexOf(p.now()), i -> {
                if (i < names.size()) wear(names.get(i));
                else ask(i == names.size() ? Asking.NAME : Asking.DELETE);
            });
        }).hint(tr("preset.hint"));
    }

    private void wear(String name) {
        var p = studio.config().presets;
        boolean fonts = p.use(name);
        String used = tr("preset.used", name).getString();
        note(used, Ui.SOFT);
        trouble();
        if (fonts) studio.sky().restyle(text -> Minecraft.getInstance().execute(() -> note(tr("preset.used.font", used, text))));
    }

    private void trouble() {
        String problem = studio.config().presets.problem();
        if (problem != null) note(problem, Ui.WARN);
    }

    private void ask(Asking next) {
        asking = next;
        // 改过一套以后再存，多半是想更新它。
        if (next == Asking.NAME) naming = studio.config().presets.now();
        rebuildWidgets();
        if (nameBox != null) setFocused(nameBox);
    }

    /** 面板上面多出来的一行。起名字时是一格输入，删掉之前再问一次。 */
    private void asking(int x, int y, int w) {
        var p = studio.config().presets;
        int no = Math.max(36, font.width(tr("preset.cancel")) + 12);
        Component yes = tr("preset.delete");
        int wide = Math.max(44, Math.max(font.width(tr("preset.save")), Math.max(font.width(tr("preset.replace")), font.width(yes))) + 12), room = w - no - wide - 2 * TIGHT;
        if (asking == Asking.NAME) {
            nameBox = input(x, y, room, tr("preset.name"), Presets.LONGEST, naming, text -> naming = text);
            button(x + room + TIGHT, y, wide, Component.empty(), this::keep).label(() -> tr(p.names().contains(Presets.clean(naming)) ? "preset.replace" : "preset.save")).when(() -> !Presets.clean(naming).isEmpty());
        } else {
            String question = tr("preset.sure", p.now()).getString();
            only((g, mx, my, t) -> Ui.clipped(g, font, question, x + 2, y + 4, room - 4, Ui.TEXT));
            button(x + room + TIGHT, y, wide, yes, () -> {
                String name = p.now();
                p.remove(name);
                note(tr("preset.deleted", name));
                trouble();
                ask(Asking.NOTHING);
            });
        }
        button(x + w - no, y, no, tr("preset.cancel"), () -> ask(Asking.NOTHING));
    }

    private void keep() {
        try {
            note(tr("preset.saved", studio.config().presets.save(naming)));
            trouble();
        } catch (IllegalArgumentException e) {
            note(e.getMessage(), Ui.WARN);
            return;
        }
        ask(Asking.NOTHING);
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
        if (asking != Asking.NOTHING && !dropped()) {
            if (key == GLFW.GLFW_KEY_ESCAPE) {
                ask(Asking.NOTHING);
                return true;
            }
            if (nameBox != null && nameBox.isFocused() && (key == GLFW.GLFW_KEY_ENTER || key == GLFW.GLFW_KEY_KP_ENTER)) {
                keep();
                return true;
            }
        }
        return source == Source.ONLINE && online.key(key) || super.keyPressed(key, scan, modifiers);
    }

    @Override
    public void tick() {
        if (follow != null && !desktop.state().equals(followed)) {
            followed = desktop.state();
            follow.rows(desktop.rows(follow.getWidth()));
        }
        if (source == Source.DISCS) discs.tick();
        if (banner != wantsBanner()) rebuildWidgets();
        else if (tab == Tab.LYRICS && candidates != studio.words().candidates().size()) pane.rows(rows());
        else if (tab == Tab.SUBMIT && (version != studio.station().version() || !Objects.equals(mine, studio.stage().mine()))) {
            version = studio.station().version();
            mine = studio.stage().mine();
            pane.rows(rows());
        }
    }
}
