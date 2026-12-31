package dev.skychorus.common.station;

import com.mojang.serialization.Codec;
import com.mojang.serialization.codecs.RecordCodecBuilder;
import java.util.Collection;
import java.util.Collections;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;
import java.util.function.UnaryOperator;

/**
 * 世界音响总表。按维度和坐标记住每一只实体音响，区块没有加载时也在。
 * 不引用任何游戏类，存档和网络都用同一份 {@link Snapshot}。
 */
public final class SpeakerBook {
    /** 不属于任何分组，也用来指全世界的音响。 */
    public static final String NONE = "";
    public static final int MAX_SPEAKERS = 1024, MAX_GROUPS = 64, LONGEST_NAME = 32;

    public record Group(String name, Tuning tuning) {
        static final Codec<Group> CODEC = RecordCodecBuilder.create(i -> i.group(
                Codec.STRING.fieldOf("name").forGetter(Group::name),
                Tuning.CODEC.fieldOf("tuning").forGetter(Group::tuning)).apply(i, Group::new));
    }

    /**
     * 总表某一刻的全部内容。
     *
     * @param common 没有编组的音响怎么响，也是对全世界的音响开播时的调音
     */
    public record Snapshot(int nextId, Tuning common, List<Group> groups, List<Speaker> speakers) {
        public static final Snapshot EMPTY = new Snapshot(1, Tuning.DEFAULT, List.of(), List.of());
        public static final Codec<Snapshot> CODEC = RecordCodecBuilder.create(i -> i.group(
                Codec.INT.optionalFieldOf("next_id", 1).forGetter(Snapshot::nextId),
                Tuning.CODEC.optionalFieldOf("common", Tuning.DEFAULT).forGetter(Snapshot::common),
                Group.CODEC.listOf().optionalFieldOf("groups", List.of()).forGetter(Snapshot::groups),
                Speaker.CODEC.listOf().optionalFieldOf("speakers", List.of()).forGetter(Snapshot::speakers)).apply(i, Snapshot::new));

        /** 对这一组开播时用的调音。 */
        public Tuning tuning(String group) {
            return groups.stream().filter(g -> g.name.equals(group)).findFirst().map(Group::tuning).orElse(common);
        }
    }

    private final Map<Integer, Speaker> speakers = new TreeMap<>();
    private final Map<Spot, Integer> spots = new HashMap<>();
    private final Map<String, Tuning> groups = new LinkedHashMap<>();
    private Tuning common = Tuning.DEFAULT;
    private int nextId = 1, revision;

    /** 有变化就会不同。 */
    public int revision() { return revision; }
    public Collection<Speaker> speakers() { return Collections.unmodifiableCollection(speakers.values()); }
    public Speaker get(int id) { return speakers.get(id); }

    public Speaker at(Spot spot) {
        Integer id = spots.get(spot);
        return id == null ? null : speakers.get(id);
    }

    /** 放下一只音响时登记。同一格已经登记过就沿用原来的。总表满了返回 null。 */
    public Speaker register(Spot spot) {
        Speaker old = at(spot);
        if (old != null) return old;
        if (speakers.size() >= MAX_SPEAKERS) return null;
        var speaker = new Speaker(nextId++, spot, "", NONE, common.range(), true);
        put(speaker);
        return speaker;
    }

    /** 音响被拆掉。 */
    public Speaker unregister(Spot spot) {
        Integer id = spots.remove(spot);
        if (id == null) return null;
        revision++;
        return speakers.remove(id);
    }

    private void put(Speaker s) {
        speakers.put(s.id(), s);
        spots.put(s.spot(), s.id());
        revision++;
    }

    private boolean edit(Collection<Integer> ids, UnaryOperator<Speaker> change) {
        boolean any = false;
        for (int id : ids) {
            Speaker old = speakers.get(id);
            Speaker next = old == null ? null : change.apply(old);
            if (next == null || next.equals(old)) continue;
            put(next);
            any = true;
        }
        return any;
    }

    public boolean rename(int id, String name) { return edit(List.of(id), s -> s.named(clean(name))); }
    public boolean enable(Collection<Integer> ids, boolean on) { return edit(ids, s -> s.switched(on)); }
    public boolean reach(Collection<Integer> ids, int range) { return edit(ids, s -> s.reaching(range)); }

    /** 编进一组，组不存在时顺手建好。NONE 表示移出分组。范围跟着新的组走。 */
    public boolean assign(Collection<Integer> ids, String group) {
        String name = clean(group);
        if (!name.isEmpty() && !groups.containsKey(name) && !addGroup(name)) return false;
        int range = tuning(name).range();
        return edit(ids, s -> s.group().equals(name) ? s : s.in(name).reaching(range));
    }

    /** @return 名字为空、重名或分组太多时为 false */
    public boolean addGroup(String group) {
        String name = clean(group);
        if (name.isEmpty() || groups.containsKey(name) || groups.size() >= MAX_GROUPS) return false;
        groups.put(name, common);
        revision++;
        return true;
    }

    public boolean renameGroup(String from, String to) {
        String name = clean(to);
        if (name.isEmpty() || groups.containsKey(name) || !groups.containsKey(from)) return false;
        // 原来排第几，改名后还排第几。
        Map<String, Tuning> next = new LinkedHashMap<>();
        groups.forEach((g, t) -> next.put(g.equals(from) ? name : g, t));
        groups.clear();
        groups.putAll(next);
        members(from).forEach(s -> put(s.in(name)));
        revision++;
        return true;
    }

    /** 解散一组。里面的音响留在原地，变成没有编组。 */
    public boolean dropGroup(String group) {
        if (groups.remove(group) == null) return false;
        members(group).forEach(s -> put(s.in(NONE)));
        revision++;
        return true;
    }

    private List<Speaker> members(String group) { return speakers.values().stream().filter(s -> s.group().equals(group)).toList(); }

    public Collection<String> groups() { return Collections.unmodifiableCollection(groups.keySet()); }
    public Tuning tuning(String group) { return groups.getOrDefault(group, common); }

    /** 调整一组。NONE 表示全世界，每一组和每一只都跟着改成一样。 */
    public boolean tune(String group, Tuning tuning) {
        boolean all = group.equals(NONE);
        if (!all && !groups.containsKey(group)) return false;
        boolean moved = !tuning(group).equals(tuning) || all && groups.values().stream().anyMatch(t -> !t.equals(tuning));
        if (all) {
            common = tuning;
            groups.replaceAll((name, old) -> tuning);
        } else {
            groups.put(group, tuning);
        }
        boolean reached = edit((all ? speakers.values().stream().toList() : members(group)).stream().map(Speaker::id).toList(),
                s -> s.reaching(tuning.range()));
        if (moved) revision++;
        return moved || reached;
    }

    public Snapshot snapshot() {
        return new Snapshot(nextId, common, groups.entrySet().stream().map(e -> new Group(e.getKey(), e.getValue())).toList(),
                List.copyOf(speakers.values()));
    }

    /** 从存档恢复。重复的坐标和编号只留第一个，指向不存在分组的改为没有编组。 */
    public void restore(Snapshot saved) {
        speakers.clear();
        spots.clear();
        groups.clear();
        common = saved.common;
        for (Group g : saved.groups) if (!clean(g.name).isEmpty() && groups.size() < MAX_GROUPS) groups.putIfAbsent(clean(g.name), g.tuning);
        nextId = Math.max(1, saved.nextId);
        for (Speaker s : saved.speakers) {
            if (speakers.containsKey(s.id()) || spots.containsKey(s.spot()) || speakers.size() >= MAX_SPEAKERS) continue;
            put((groups.containsKey(s.group()) ? s : s.in(NONE)).named(clean(s.name())).reaching(s.range()));
            nextId = Math.max(nextId, s.id() + 1);
        }
        revision++;
    }

    /** 名字里去掉控制字符和颜色代码，太长就截断。 */
    public static String clean(String name) {
        var out = new StringBuilder();
        name.strip().codePoints().filter(c -> !Character.isISOControl(c) && c != '\u00a7').limit(LONGEST_NAME).forEach(out::appendCodePoint);
        return out.toString().strip();
    }
}
