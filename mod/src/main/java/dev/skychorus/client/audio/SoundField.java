package dev.skychorus.client.audio;

import java.util.ArrayList;
import java.util.Collection;
import java.util.Comparator;
import java.util.List;

/**
 * 某一刻的声场。主线程按玩家的位置和朝向算出来，播放线程自己平滑过渡。
 *
 * @param bed    四面八方那一层的音量
 * @param width  那一层的宽阔程度，0 为原样立体声
 * @param reverb 余响的多少
 * @param voices 喇叭，最多四个
 */
public record SoundField(float bed, float width, float reverb, List<Voice> voices) {
    public static final int MAX_VOICES = 4;
    /** 原样播放。 */
    static final SoundField PLAIN = new SoundField(1, 0, 0, List.of());
    static final float OPEN = 18_000;
    private static final float MUFFLED = 480, NEAR = 6;
    /** 已经在响的喇叭多占一点便宜，站在交界处不会来回换。 */
    private static final float STICKY = 1.3f;

    /** 一个喇叭送到两耳的音量，以及低通的截止频率。 */
    public record Voice(int id, float left, float right, float cutoff) {}

    /**
     * @param blocked 视线被挡住的比例，0 到 1
     * @param range   多远以外听不见
     */
    public record Source(int id, double x, double y, double z, float blocked, float range) {}

    /** 玩家的耳朵。yaw 与游戏一致，0 朝南，顺时针为正。 */
    public record Ear(double x, double y, double z, float yaw) {}

    private record Heard(Source source, float loudness, Voice voice) {}

    /** 没有喇叭，或选了四面八方。 */
    public static SoundField omni(float width, float reverb) { return new SoundField(1, width, reverb, List.of()); }

    /**
     * @param blend  喇叭占的比例，其余是四面八方那一层
     * @param muffle 隔墙发闷的程度
     * @param fading 四面八方那一层也随着走远而淡去。世界广播只在音响附近听得见，个人听歌时不变
     * @param active 上一刻正在响的喇叭
     */
    public static SoundField around(Ear ear, Collection<Source> sources, float blend, float muffle, boolean fading,
            float width, float reverb, List<Voice> active) {
        List<Heard> heard = new ArrayList<>();
        double nearest = 1;
        for (Source s : sources) {
            Heard h = hear(ear, s, muffle);
            nearest = Math.min(nearest, distance(ear, s) / s.range);
            if (h.loudness <= 0) continue;
            boolean held = active.stream().anyMatch(v -> v.id == s.id);
            heard.add(held ? new Heard(s, h.loudness * STICKY, h.voice) : h);
        }
        heard.sort(Comparator.comparingDouble(h -> -h.loudness));
        List<Voice> chosen = heard.stream().limit(MAX_VOICES).map(Heard::voice).toList();
        // 几个喇叭放的是同一份声音，会直接相加。合起来不超过原来的响度。
        float left = 0, right = 0;
        for (Voice v : chosen) {
            left += v.left;
            right += v.right;
        }
        float scale = blend / Math.max(1, Math.max(left, right));
        float bed = fading ? (float)(1 - smooth((nearest - 0.55) / 0.45)) : 1;
        return new SoundField((1 - blend) * bed, width, reverb,
                chosen.stream().map(v -> new Voice(v.id, v.left * scale, v.right * scale, v.cutoff)).toList());
    }

    private static double distance(Ear ear, Source s) {
        double dx = s.x - ear.x, dy = s.y - ear.y, dz = s.z - ear.z;
        return Math.sqrt(dx * dx + dy * dy + dz * dz);
    }

    private static Heard hear(Ear ear, Source s, float muffle) {
        double dx = s.x - ear.x, dz = s.z - ear.z, distance = distance(ear, s), range = s.range;
        double yaw = Math.toRadians(ear.yaw), flat = Math.max(1e-6, Math.hypot(dx, dz));
        // 面朝南时右手边是西。
        double side = (-dx * Math.cos(yaw) - dz * Math.sin(yaw)) / Math.max(1e-6, distance);
        double front = (-dx * Math.sin(yaw) + dz * Math.cos(yaw)) / flat;
        // 贴着喇叭站时方位没有意义，慢慢收到中间。最偏时另一只耳朵也留一点。
        double pan = Math.clamp(side, -1, 1) * 0.92 * smooth(distance / 2.5);
        double angle = (pan + 1) * Math.PI / 4;

        float blocked = Math.clamp(s.blocked * muffle, 0f, 1f);
        double gain = NEAR / Math.max(NEAR, distance) * (1 - smooth((distance / range - 0.7) / 0.3)) * (1 - 0.5 * blocked);
        double cutoff = OPEN * Math.pow(MUFFLED / OPEN, blocked) * (1 - 0.45 * Math.min(1, distance / range));
        // 身后的声音高频少一些，帮耳朵分辨前后。
        if (front < 0) cutoff *= 1 + 0.35 * front * smooth(distance / 2.5);
        var voice = new Voice(s.id, (float)(gain * Math.cos(angle)), (float)(gain * Math.sin(angle)), (float)cutoff);
        return new Heard(s, (float)gain, voice);
    }

    private static double smooth(double x) {
        x = Math.clamp(x, 0, 1);
        return x * x * (3 - 2 * x);
    }
}
