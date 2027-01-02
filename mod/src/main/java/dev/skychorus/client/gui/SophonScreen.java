package dev.skychorus.client.gui;

import static dev.skychorus.client.gui.Ui.FIELD_H;
import static dev.skychorus.client.gui.Ui.GAP;
import static dev.skychorus.client.gui.Ui.PAD;
import static dev.skychorus.client.gui.Ui.TIGHT;

import dev.skychorus.common.content.SkyContent;
import dev.skychorus.common.library.LibraryAction;
import dev.skychorus.common.protocol.Payloads.Limits;
import dev.skychorus.common.station.Action;
import dev.skychorus.common.station.Aim;
import dev.skychorus.common.station.Broadcast;
import dev.skychorus.common.station.Speaker;
import dev.skychorus.common.station.SpeakerBook;
import dev.skychorus.common.station.SpeakerBook.Snapshot;
import dev.skychorus.common.station.Target;
import dev.skychorus.common.station.Tuning;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.TreeSet;
import java.util.function.UnaryOperator;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.gui.components.EditBox;
import net.minecraft.network.chat.Component;

/**
 * 智子。列出世界上每一只登记过的音响，不管多远、区块有没有加载、在哪个维度。
 * 左边选分组，中间选音响，右边开播、调音、改名，以及定投稿的上限。
 */
final class SophonScreen extends DeviceScreen {
    private enum Tab { AIR, TUNE, SPEAKER, RULES }
    /** 只用来筛选没有编组的音响，不能对它开播。 */
    private static final String LOOSE = "\0";
    private static final int ENTER = 257, KEYPAD_ENTER = 335;

    private static Tab tab = Tab.AIR;
    private static String group = SpeakerBook.NONE;

    private final SongShelf shelf;
    private final Set<Integer> picked = new TreeSet<>();
    private SongShelf.Pick song;
    private boolean sending;
    private String search = "", groupName = "", speakerName = "";
    private ListPane<String> groups;
    private ListPane<Speaker> speakers;
    private EditBox groupBox, nameBox;
    private Snapshot shown;
    /** 「投稿」页是照着什么画的。权限或上限变了就重画。 */
    private Object ruled;

    SophonScreen(Studio studio) {
        super(tr("sophon"), studio, SkyContent.SOPHON.get().getDefaultInstance(), 528, 280);
        shelf = new SongShelf(studio, true);
        note(tr("sophon.hint"));
    }

    private Snapshot book() { return studio.station().book(); }
    private void send(Action action) { studio.station().send(action); }

    @Override
    protected String headline() {
        long dimensions = book().speakers().stream().map(s -> s.spot().dimension()).distinct().count();
        return tr("sophon.count", book().speakers().size(), dimensions, book().groups().size()).getString();
    }

    @Override
    protected void build() {
        int y = body(), foot = foot(true), x = left + PAD, inner = w - 2 * PAD, tall = foot - y;
        int first = Math.clamp((int)(inner * 0.23f), 92, 116), third = Math.clamp((int)(inner * 0.36f), 142, 184), second = inner - first - third - 2 * GAP;
        int step = FIELD_H + TIGHT;

        groups = place(new ListPane<>(x, y, first, tall - 2 * step, 16, name -> name.equals(group), this::paintGroup, this::pickGroup));
        groupBox = input(x, foot - step - FIELD_H, first, tr("sophon.group.name"), SpeakerBook.LONGEST_NAME, groupName, text -> groupName = text);
        // 三个按钮按字的长短分宽窄，英文的才写得下。
        int add = font.width(tr("sophon.group.add")), edit = font.width(tr("sophon.group.rename")), drop = font.width(tr("sophon.group.drop")), spare = (first - 2 * TIGHT - add - edit - drop) / 3;
        button(x, foot - FIELD_H, add + spare, tr("sophon.group.add"), this::addGroup).when(() -> !groupName.isBlank());
        button(x + add + spare + TIGHT, foot - FIELD_H, edit + spare, tr("sophon.group.rename"), () -> {
            send(new Action.RenameGroup(group, groupName));
            group = SpeakerBook.clean(groupName);
            groupBox.setValue("");
        }).when(() -> !groupName.isBlank() && named());
        button(x + first - drop - spare, foot - FIELD_H, drop + spare, tr("sophon.group.drop"), () -> {
            send(new Action.DropGroup(group));
            pickGroup(SpeakerBook.NONE);
        }).when(this::named);

        int middle = x + first + GAP, wide = (second - TIGHT) / 2;
        search(middle, y, second, tr("sophon.search"), search, text -> {
            search = text;
            refresh();
        });
        speakers = place(new ListPane<>(middle, y + step, second, tall - 2 * step, 28, s -> picked.contains(s.id()), this::paintSpeaker, this::pickSpeaker));
        button(middle, foot - FIELD_H, wide, tr("sophon.pick.all"), () -> {
            for (Speaker s : visible()) picked.add(s.id());
            rename();
        }).when(() -> !visible().isEmpty());
        button(middle + second - wide, foot - FIELD_H, wide, tr("sophon.pick.none"), () -> {
            picked.clear();
            rename();
        }).when(() -> !picked.isEmpty());

        int last = middle + second + GAP;
        tabs(last, y, third, List.of(Tab.values()), t -> tr("tab." + t.name().toLowerCase(Locale.ROOT)), t -> tab == t, t -> {
            tab = t;
            rebuildWidgets();
        });
        nameBox = null;
        switch (tab) {
            case AIR -> {
                shelf.build(this, last, y + step, third, tall - step - Ui.MAIN_H - TIGHT, s -> s.same(song), s -> song = s);
                button(last, foot - Ui.MAIN_H, third, tr("sophon.air"), this::air).tall(Ui.MAIN_H)
                        .label(() -> song == null ? tr("flicker.pick") : sending ? tr("flicker.sending") : tr("sophon.air", title(group)))
                        .main().when(() -> ready() != null);
            }
            case TUNE -> place(new RowPane(last, y + step, third, tall - step, tuning()));
            case SPEAKER -> {
                nameBox = input(last, y + step, third - 52, tr("sophon.name"), SpeakerBook.LONGEST_NAME, speakerName, text -> speakerName = text);
                button(last + third - 48, y + step, 48, tr("sophon.rename"), this::nameIt).when(() -> picked.size() == 1);
                place(new RowPane(last, y + 2 * step, third, tall - 2 * step, chosen()));
            }
            case RULES -> place(new RowPane(last, y + step, third, tall - step, rules(third)));
        }
        AirBar.build(this, () -> Target.channelOf(group), this::airing, () -> group.equals(LOOSE) ? tr("sophon.loose.air") : tr("sophon.idle", title(group)), this::ready, this::air);
        if (!studio.station().ready()) note(tr("station.absent").getString(), Ui.WARN);
        else if (!studio.station().control()) note(tr("refused.forbidden").getString(), Ui.WARN);
        LibraryScreen.entrance(this);
        shown = null;
        refresh();
    }

    /** 选好了歌、随时可以在这个分组开播时给歌名，否则为 null。 */
    private String ready() {
        return tab != Tab.AIR || song == null || sending || group.equals(LOOSE) || !studio.station().control() ? null : song.title();
    }

    // ---- 分组

    private boolean named() { return !group.isEmpty() && !group.equals(LOOSE); }

    private static Component title(String group) {
        return group.isEmpty() ? tr("sophon.all") : group.equals(LOOSE) ? tr("sophon.loose") : Component.literal(group);
    }

    private long count(String group) { return book().speakers().stream().filter(s -> belongs(s, group)).count(); }

    private static boolean belongs(Speaker s, String group) {
        return group.isEmpty() || (group.equals(LOOSE) ? s.group().isEmpty() : s.group().equals(group));
    }

    private void paintGroup(GuiGraphics g, String name, int x, int y, int w, boolean on) {
        String count = Long.toString(count(name));
        g.drawString(font, count, x + w - font.width(count), y + 4, Ui.FAINT, false);
        Broadcast b = studio.station().on(Target.channelOf(name));
        if (b != null) Ui.dot(g, x + 2, y + 8, 5, b.paused() ? Ui.WARN : Ui.GOOD);
        int lead = b == null ? 0 : 9;
        Ui.clipped(g, font, title(name).getString(), x + lead, y + 4, w - lead - 6 - font.width(count), on ? Ui.TEXT : Ui.SOFT);
    }

    private void pickGroup(String name) {
        group = name;
        picked.clear();
        speakers.scroll(0);
        shown = null;
        rebuildWidgets();
    }

    /** 选好几只音响再新建，它们就直接编进去。 */
    private void addGroup() {
        String name = SpeakerBook.clean(groupName);
        send(picked.isEmpty() ? new Action.AddGroup(name) : new Action.Assign(List.copyOf(picked), name));
        note(tr(picked.isEmpty() ? "sophon.group.added" : "sophon.group.filled", name, picked.size()));
        groupName = "";
        pickGroup(name);
    }

    // ---- 音响

    static Component name(Speaker s) { return s.name().isEmpty() ? tr("speaker.unnamed", s.id()) : Component.literal(s.name()); }

    static Component dimension(String id) {
        return Component.translatableWithFallback("skychorus.dimension." + id.replace(':', '.'), id.substring(id.indexOf(':') + 1));
    }

    private List<Speaker> visible() {
        String wanted = search.strip().toLowerCase(Locale.ROOT);
        return book().speakers().stream().filter(s -> belongs(s, group)
                && (name(s).getString() + " " + s.group() + " " + dimension(s.spot().dimension()).getString()).toLowerCase(Locale.ROOT).contains(wanted)).toList();
    }

    private void paintSpeaker(GuiGraphics g, Speaker s, int x, int y, int w, boolean on) {
        Ui.dot(g, x + 2, y + 9, 5, s.enabled() ? Ui.GOOD : Ui.FAINT);
        String tag = group.isEmpty() ? s.group() : "";
        int room = Math.min(font.width(tag), w / 3);
        Ui.clipped(g, font, tag, x + w - room, y + 5, room, Ui.SOFT);
        Ui.clipped(g, font, name(s).getString(), x + 10, y + 5, w - 16 - room, s.enabled() ? Ui.TEXT : Ui.SOFT);
        var player = Minecraft.getInstance().player;
        double away = s.spot().distance(player.level().dimension().location().toString(), player.getX(), player.getY(), player.getZ());
        String far = Double.isInfinite(away) ? "—" : tr("sophon.away", Math.round(away)).getString();
        g.drawString(font, far, x + w - font.width(far), y + 16, Ui.FAINT, false);
        Ui.clipped(g, font, "%s %d %d %d".formatted(dimension(s.spot().dimension()).getString(), s.spot().x(), s.spot().y(), s.spot().z()),
                x + 10, y + 16, w - 16 - font.width(far), Ui.FAINT);
    }

    private void pickSpeaker(Speaker s) {
        if (!picked.remove(s.id())) picked.add(s.id());
        rename();
    }

    /** 选中的变了，右边的名字框跟着换。 */
    private void rename() {
        Speaker only = only();
        speakerName = only == null ? "" : only.name();
        if (nameBox != null) nameBox.setValue(speakerName);
    }

    private Speaker only() { return picked.size() != 1 ? null : find(picked.iterator().next()); }
    private Speaker find(int id) { return book().speakers().stream().filter(s -> s.id() == id).findFirst().orElse(null); }

    private void nameIt() {
        if (only() != null) send(new Action.Name(only().id(), speakerName));
    }

    /** 选中的第一只，用来显示这一批现在的样子。 */
    private Speaker sample() { return picked.isEmpty() ? null : find(picked.iterator().next()); }

    private List<Row> chosen() {
        List<String> places = new ArrayList<>(List.of(SpeakerBook.NONE));
        book().groups().forEach(g -> places.add(g.name()));
        return List.of(
                Row.note(() -> picked.isEmpty() ? tr("sophon.picked.none") : tr("sophon.picked", picked.size()), Ui.SOFT),
                Row.toggle(tr("sophon.enabled"), () -> sample() != null && sample().enabled(), on -> send(new Action.Enable(List.copyOf(picked), on))).when(() -> sample() != null),
                Row.<String>cycle(tr("sophon.move"), places, () -> sample() == null ? SpeakerBook.NONE : sample().group(),
                        name -> send(new Action.Assign(List.copyOf(picked), name)), name -> name.isEmpty() ? tr("sophon.loose") : Component.literal(name)).when(() -> sample() != null),
                Row.slider(tr("sophon.range"), Tuning.MIN_RANGE, Tuning.MAX_RANGE, () -> sample() == null ? Tuning.MIN_RANGE : sample().range(), null,
                        v -> send(new Action.Reach(List.copyOf(picked), v)), v -> v + "").when(() -> sample() != null));
    }

    // ---- 调音和开播

    private void tune(UnaryOperator<Tuning> change) {
        send(new Action.Tune(group, change.apply(book().tuning(group))));
        note(tr("sophon.tuned", title(group)));
    }

    private List<Row> tuning() {
        java.util.function.BooleanSupplier on = () -> !group.equals(LOOSE) && studio.station().control();
        return List.of(
                Row.note(() -> group.equals(LOOSE) ? tr("sophon.loose.tune") : tr("sophon.tuning", title(group)), Ui.SOFT),
                Row.slider(tr("sophon.range"), Tuning.MIN_RANGE, Tuning.MAX_RANGE, () -> book().tuning(group).range(), null, v -> tune(t -> t.range(v)), v -> v + "").when(on),
                Row.slider(tr("sophon.blend"), 0, 100, () -> book().tuning(group).blend(), null, v -> tune(t -> t.blend(v)), v -> v + "%").when(on).hint(tr("sophon.blend.hint")),
                Row.slider(tr("sophon.muffle"), 0, 100, () -> book().tuning(group).muffle(), null, v -> tune(t -> t.muffle(v)), v -> v + "%").when(on),
                Row.slider(tr("sophon.reverb"), 0, 100, () -> book().tuning(group).reverb(), null, v -> tune(t -> t.reverb(v)), v -> v + "%").when(on),
                Row.note(this::aiming, Ui.SOFT),
                Row.button(() -> tr("sophon.aim.here"), () -> tune(t -> t.aim(FlickerScreen.here()))).when(on),
                Row.button(() -> tr("sophon.aim.own"), () -> tune(t -> t.aim(Aim.OWN))).when(() -> on.getAsBoolean() && book().tuning(group).aim().fixed()));
    }

    // ---- 投稿的上限

    /** 台长看得到，只有管理员改得动。 */
    private List<Row> rules(int wide) {
        var station = studio.station();
        ruled = rulers();
        Limits now = station.limits();
        List<Row> out = new ArrayList<>();
        Row.words(out, tr("sophon.limit.about"), Ui.SOFT, wide);
        out.add(Row.slider(tr("sophon.limit"), Limits.MIN_SONG, Limits.MAX_SONG, () -> station.limits() == null ? Limits.MIN_SONG : station.limits().songMiB(), null,
                v -> station.ask(new LibraryAction.Limit(v)), v -> v + "").when(() -> station.admin() && station.adjustable()).hint(tr("sophon.limit.hint")));
        if (now != null) Row.words(out, tr("sophon.limit.rest", now.minutes(), now.textKiB()), Ui.FAINT, wide);
        if (station.ready() && !station.adjustable()) Row.words(out, tr("sophon.limit.old"), Ui.WARN, wide);
        else if (station.ready() && !station.admin()) Row.words(out, tr("sophon.limit.admin"), Ui.WARN, wide);
        return out;
    }

    private Object rulers() { return Arrays.asList(studio.station().limits(), studio.station().admin(), studio.station().adjustable()); }

    private Component aiming() {
        Aim aim = book().tuning(group).aim();
        return aim.fixed() ? tr("sophon.aim", WalkmanScreen.compass(aim.yaw()), Math.round(aim.elevation())) : tr("sophon.aim.each");
    }

    /** 选着全世界时，哪一组在响都算。 */
    private Broadcast airing() {
        Broadcast own = studio.station().on(Target.channelOf(group));
        if (own != null || !group.isEmpty()) return own;
        return studio.station().air().stream().filter(b -> b.target().kind() == Target.Kind.SPEAKERS).findFirst().orElse(null);
    }

    private void air() {
        sending = true;
        String to = group;
        shelf.describe(song, ref -> {
            sending = false;
            send(new Action.Air(Target.speakers(to), ref, "", Aim.OWN, 0));
            note(tr("flicker.aired", ref.title()));
        }, reason -> {
            sending = false;
            note(reason, Ui.WARN);
        });
    }

    // ---- 其他

    private void refresh() {
        if (shown != book()) {
            shown = book();
            picked.removeIf(id -> find(id) == null);
            List<String> names = new ArrayList<>(List.of(SpeakerBook.NONE));
            shown.groups().forEach(g -> names.add(g.name()));
            names.add(LOOSE);
            groups.rows(names);
        }
        speakers.empty(tr(book().speakers().isEmpty() ? "sophon.empty" : "sophon.none"));
        speakers.rows(visible());
    }

    @Override
    public void tick() {
        shelf.tick();
        // 只改了权限或上限时，音响的总表还是原来那一份。
        if (tab == Tab.RULES && !rulers().equals(ruled)) rebuildWidgets();
        if (shown == book()) return;
        // 分组可能刚被别处解散。右边的分组选项也要跟着新的来。
        boolean regroup = shown == null || !shown.groups().stream().map(SpeakerBook.Group::name).toList().equals(book().groups().stream().map(SpeakerBook.Group::name).toList());
        if (regroup && tab == Tab.SPEAKER) rebuildWidgets();
        else refresh();
    }

    @Override
    public boolean keyPressed(int key, int scan, int modifiers) {
        if (key == ENTER || key == KEYPAD_ENTER) {
            if (getFocused() == groupBox && !groupName.isBlank()) {
                addGroup();
                return true;
            }
            if (nameBox != null && getFocused() == nameBox) {
                nameIt();
                return true;
            }
        }
        return super.keyPressed(key, scan, modifiers);
    }
}
