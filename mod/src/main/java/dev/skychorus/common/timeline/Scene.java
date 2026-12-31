package dev.skychorus.common.timeline;

import java.util.List;

/**
 * 某一刻天空里该有什么。演示和真实歌曲都化成它，渲染端不关心来源。
 *
 * @param cues   从先到后最多三句主句和预告，另有一条译文
 * @param echoes 还没散尽的回响词
 * @param motes  字顶的星尘或微芒
 * @param glow   贴着字顶、跟着唱到的位置走的微光。没有时为 null
 * @param dim    星光收暗的程度
 * @param bloom  星光齐亮的程度
 */
public record Scene(List<Cue> cues, List<Echo> echoes, List<Mote> motes, Glow glow, float dim, float bloom) {
    public static final Scene EMPTY = new Scene(List.of(), 0, 0);

    /** 同样的字，换一种星光。 */
    public Scene light(float dim, float bloom) { return new Scene(cues, echoes, motes, glow, dim, bloom); }

    /** 整体淡下去。 */
    public Scene fade(float part) {
        if (part >= 1) return this;
        return new Scene(cues.stream().map(c -> new Cue(c.text, c.rise, c.leave, c.alpha * part, c.phase, c.sung, c.tone, c.loose, c.voice * part)).toList(),
                echoes.stream().map(e -> new Echo(e.text, e.bearing, e.distance, e.scale, e.blur, e.alpha * part, e.hue, e.side, e.face)).toList(),
                motes.stream().map(m -> new Mote(m.text, m.at, m.phase, m.age, m.hold, m.seed, m.alpha * part, m.bar, m.tone)).toList(),
                glow == null ? null : new Glow(glow.text, glow.at, glow.phase, glow.alpha * part, glow.tone), dim * part, bloom * part);
    }

    /** 只有字和星光。 */
    public Scene(List<Cue> cues, float dim, float bloom) { this(cues, List.of(), List.of(), null, dim, bloom); }

    /** 没有微光。 */
    public Scene(List<Cue> cues, List<Echo> echoes, List<Mote> motes, float dim, float bloom) { this(cues, echoes, motes, null, dim, bloom); }

    /**
     * @param rise  0 在预告位，1 在主位。译文一直停在 0
     * @param leave 离场进度，和新句升起的进度一样。旧句往上走，从下往上化掉
     * @param alpha 出现的程度，不含位置带来的明暗
     * @param phase 这一句唱到几成，用来缓慢舒展
     * @param sung  已唱到的字符位置，按 UTF-16 下标。不分先后、整句一起变色时为负
     * @param tone  这一句的颜色从色盘的哪里起，每句不同
     * @param loose 唱到哪里只是估计的，颜色的前沿要放得柔一些
     * @param voice 此刻嗓音有多足，0 到 1。正在唱的字按它提亮，停顿里落下去
     */
    public record Cue(String text, float rise, float leave, float alpha, float phase, float sung, float tone, boolean loose, float voice) {
        public Cue(String text, float rise, float leave, float alpha, float phase, float sung, float tone, boolean loose) { this(text, rise, leave, alpha, phase, sung, tone, loose, 0); }
        public Cue(String text, float rise, float leave, float alpha, float phase, float sung) { this(text, rise, leave, alpha, phase, sung, 0, false); }

        /** 旧句化掉了多少。 */
        public float gone() { return Scene.gone(leave); }
    }

    /** 新句升到一半以前，旧句就要化完，让出地方。 */
    static float gone(float leave) { return Math.min(1, leave / 0.48f); }

    /**
     * 飘在天上的一个词。
     *
     * @param bearing  从歌词中心看去的方向，0 正上方，正数向右，负数向左
     * @param distance 离歌词中心多少度，90 以上已经越过头顶或身侧
     * @param scale 字号，与主句之比
     * @param blur  虚化的程度，0 清晰，1 平常最虚。只当底纹时会更虚
     * @param hue   取主题里的哪一种颜色，0 到 1
     * @param side  属于哪一面天空。绕着人挂几份歌词时，每一面的词各不相同
     * @param face  从备选的字体里取第几款，按总数取余。为负时和主句用同一款
     */
    public record Echo(String text, float bearing, float distance, float scale, float blur, float alpha, float hue, int side, int face) {
        public Echo(String text, float bearing, float distance, float scale, float blur, float alpha, float hue) { this(text, bearing, distance, scale, blur, alpha, hue, 0, -1); }
    }

    /** 接下来要用到的一段字，和它用第几款字体。 */
    public record Need(String text, int face) {}

    /**
     * 字顶冒出的一粒星尘，或者一根微芒。它从 text 的第 at 个字上方升起。
     *
     * @param phase 升起那一刻这一句唱到几成。句子会舒展，位置要跟着算
     * @param age   0 刚升起，1 已散尽
     * @param hold  升起时这个字已经拖了多长的音，越长升得越高、散得越开，0 到 1
     * @param seed  每一个都不同，0 到 1
     * @param alpha 所在句子出现的程度
     * @param bar   是微芒。不是时为星尘
     */
    public record Mote(String text, float at, float phase, float age, float hold, float seed, float alpha, boolean bar, float tone) {
        public Mote(String text, float at, float phase, float age, float hold, float seed, float alpha, boolean bar) { this(text, at, phase, age, hold, seed, alpha, bar, 0); }

        /** 微芒和星尘最久各留多少毫秒。 */
        static final int BAR = 1_500, DUST = 1_250;

        /** 从升起到散尽有多少毫秒，每一个都不同。 */
        static float life(float seed, boolean bar) { return bar ? BAR * (0.4f + 0.6f * seed) : DUST * (0.45f + 0.55f * seed); }

        /** 升起以后过了多少秒。 */
        public float seconds() { return age * life(seed, bar) / 1_000; }
    }

    /** 一小团柔光，停在 text 的第 at 个字上方。唱到哪里，它就走到哪里。 */
    public record Glow(String text, float at, float phase, float alpha, float tone) {
        public Glow(String text, float at, float phase, float alpha) { this(text, at, phase, alpha, 0); }
    }

    /** 小字幕要显示的那一句。没有时为 null。 */
    public String caption() {
        for (int i = cues.size() - 1; i >= 0; i--) {
            Cue cue = cues.get(i);
            if (cue.rise() >= 0.5f && cue.leave() < 0.5f && cue.alpha() > 0) return cue.text();
        }
        return null;
    }
}
