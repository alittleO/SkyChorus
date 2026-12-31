package dev.skychorus.common.station;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.function.Predicate;

/**
 * 世界上正在进行的广播，每个频道最多一个。只记“约定在什么时刻放到哪里”，不碰声音。
 * 时刻由调用方给出，单位为毫秒，单人暂停时不走。
 */
public final class Airwaves {
    /** 听的人比世界时钟稍晚结束，留一点余地再收场。 */
    private static final long TAIL = 1_500;

    /** 开播和其他改动各提前多少毫秒约定。人多时要等消息送到每个人，还要给声音设备留出启动的时间。 */
    public record Lead(int start, int change) {
        public static final Lead NONE = new Lead(0, 0), ALONE = new Lead(600, 250), CROWD = new Lead(1_500, 400);
    }

    private final Map<String, Broadcast> airing = new LinkedHashMap<>();
    private int session, revision;

    /** 有变化就会不同。 */
    public int revision() { return revision; }
    public boolean isEmpty() { return airing.isEmpty(); }

    /** 开播。对全世界的音响开播会收走各分组自己的广播。 */
    public Broadcast start(Target target, SongRef song, String stars, Aim aim, long position, long now, Lead lead) {
        if (target.equals(Target.speakers(""))) stop(target.channel());
        var next = new Broadcast(++session, 0, target, song, stars, aim, false, Math.clamp(position, 0, song.durationMs()), now + lead.start);
        // 先移走再放入，最近开播的总排在最后。
        airing.remove(target.channel());
        airing.put(target.channel(), next);
        revision++;
        return next;
    }

    /** @return 有没有广播因此改变 */
    public boolean pause(String channel, boolean paused, long now, Lead lead) {
        return change(channel, b -> b.paused() != paused, b -> b.move(Math.round(b.positionAt(now)), paused, paused ? now : now + lead.change));
    }

    public boolean seek(String channel, long position, long now, Lead lead) {
        return change(channel, b -> true, b -> b.move(Math.clamp(position, 0, b.song().durationMs()), b.paused(), b.paused() ? now : now + lead.change));
    }

    private interface Change { Broadcast apply(Broadcast now); }

    private boolean change(String channel, Predicate<Broadcast> wanted, Change change) {
        boolean any = false;
        for (var entry : airing.entrySet()) {
            if (!covers(channel, entry.getKey()) || !wanted.test(entry.getValue())) continue;
            entry.setValue(change.apply(entry.getValue()));
            any = true;
        }
        if (any) revision++;
        return any;
    }

    public boolean stop(String channel) { return stop(b -> covers(channel, b.channel())); }

    /** 收走符合条件的广播，例如曲目刚刚下架。 */
    public boolean stop(Predicate<Broadcast> which) {
        boolean any = airing.values().removeIf(which);
        if (any) revision++;
        return any;
    }

    /** 全世界音响的频道管着每个分组。 */
    private static boolean covers(String channel, String key) {
        return channel.equals(key) || channel.equals(Target.channelOf("")) && key.startsWith(channel);
    }

    /** 分组改名后，正在进行的广播跟过去。 */
    void rename(String from, String to) {
        Broadcast b = airing.remove(Target.channelOf(from));
        if (b == null) return;
        airing.put(Target.channelOf(to), b.to(Target.speakers(to)));
        revision++;
    }

    /** 收走已经放完的。 */
    public boolean sweep(long now) { return stop(b -> !b.paused() && b.headAt(now) >= b.song().durationMs() + TAIL); }

    /** 全部广播，最近开播的在最后。 */
    public List<Broadcast> all() { return List.copyOf(airing.values()); }

    /** 停在此刻的样子，用来写存档。 */
    List<Broadcast> frozen(long now) {
        List<Broadcast> out = new ArrayList<>();
        airing.values().forEach(b -> out.add(b.frozen(now)));
        return out;
    }

    /** 从存档恢复。重新进入世界时一律停在原处，不会突然响起来。 */
    public void restore(List<Broadcast> saved, long now) {
        airing.clear();
        for (Broadcast b : saved) {
            if (!b.song().sane()) continue;
            airing.put(b.channel(), new Broadcast(++session, 0, b.target(), b.song(), b.stars(), b.aim(), true,
                    Math.clamp(b.position(), 0, b.song().durationMs()), now));
        }
        revision++;
    }
}
