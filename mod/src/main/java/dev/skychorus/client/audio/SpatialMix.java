package dev.skychorus.client.audio;

import dev.skychorus.client.audio.SoundField.Voice;
import java.util.Arrays;
import java.util.List;

/**
 * 一份解码好的声音同时变成两层。一层是四面八方的立体声，另一层按方位、距离和遮挡送到最多四个喇叭。
 * 所有参数都平滑过去，换喇叭时短暂交叉淡化，最后按响度均衡调整音量，再限幅。
 * 宽度和余响都为零又没有喇叭时就是直通，不超过满刻度的声音逐样本原样输出。
 */
final class SpatialMix implements MixStage {
    /** 每这么多帧更新一次参数，中间直线过渡。 */
    private static final int STEP = 32;
    /** 四个在响，另外四个正在淡出。 */
    private static final int SLOTS = 2 * SoundField.MAX_VOICES;
    private static final float FADE = 0.25f, TURN = 0.045f, OPENING = 0.18f, KNOB = 0.12f;
    private static final float WET = 0.75f;

    private static final class Slot {
        int id = -1;
        boolean leaving;
        float presence, left, right, cutoff;
        float wantLeft, wantRight, wantCutoff;
        float z1, z2;

        void clear() {
            id = -1;
            presence = z1 = z2 = 0;
        }
    }

    private final int rate;
    private final Slot[] slots = new Slot[SLOTS];
    private final Space space;
    private final Limiter limiter;
    private volatile SoundField field;
    private volatile float loudness = 1;

    private float bed, width, reverb, level;
    private boolean fresh = true;
    private volatile boolean direct;

    SpatialMix(int sampleRate, SoundField field) {
        rate = sampleRate;
        this.field = field;
        for (int i = 0; i < SLOTS; i++) slots[i] = new Slot();
        space = new Space(sampleRate);
        limiter = new Limiter(sampleRate);
    }

    /** 可以在任何线程调用，下一段声音开始生效。 */
    void field(SoundField next) { field = next; }

    /** 响度均衡要乘上多少。可以在任何线程调用，慢慢变过去。 */
    void loudness(float scale) { loudness = scale; }

    /** 此刻没有加宽、没有余响、没有喇叭，声音原样通过。 */
    boolean direct() { return direct; }

    @Override public boolean steering() { return !field.voices().isEmpty(); }

    @Override
    public void reset() {
        for (Slot s : slots) s.clear();
        space.clear();
        limiter.clear();
        fresh = true;
    }

    @Override
    public void mix(float[] in, int channels, float[] stereo, int frames, float next) {
        SoundField f = field;
        float wanted = loudness;
        assign(f.voices());
        if (fresh) {
            // 开头和跳播之后没有旧声音要衔接，直接就位。
            bed = f.bed();
            width = f.width();
            reverb = f.reverb();
            level = wanted;
            for (Slot s : slots) if (s.id >= 0) s.presence = 1;
            fresh = false;
        }
        boolean silent = Arrays.stream(slots).allMatch(s -> s.id < 0);
        direct = silent && bed == 1 && f.bed() == 1 && width == 0 && f.width() == 0 && reverb == 0 && f.reverb() == 0;
        if (direct) {
            MixStage.copy(in, channels, stereo, frames);
        } else {
            for (int at = 0; at < frames; at += STEP) blend(f, in, channels, stereo, at, Math.min(STEP, frames - at));
        }
        float before = level;
        level = approach(level, wanted, frames / (float)rate / KNOB);
        if (before != 1 || level != 1) {
            for (int i = 0; i < frames; i++) {
                float g = before + (level - before) * (i + 1) / frames;
                stereo[2 * i] *= g;
                stereo[2 * i + 1] *= g;
            }
        }
        if (direct) limiter.ease(stereo, frames, next * Math.max(level, wanted));
        else limiter.apply(stereo, frames);
    }

    private void blend(SoundField f, float[] in, int channels, float[] out, int at, int n) {
        float seconds = n / (float)rate;
        float bed0 = bed, width0 = width, reverb0 = reverb;
        bed = approach(bed, f.bed(), seconds / KNOB);
        width = approach(width, f.width(), seconds / KNOB);
        reverb = approach(reverb, f.reverb(), seconds / KNOB);
        for (int i = 0; i < n; i++) {
            float t = (i + 1) / (float)n;
            float l = in[(at + i) * channels], r = in[(at + i) * channels + channels - 1];
            float b = bed0 + (bed - bed0) * t, w = width0 + (width - width0) * t;
            float middle = (l + r) / 2, side = (l - r) / 2;
            // 两侧加宽，再把中间的声音打散一点放到两边。左右反相，合成单声道时正好抵消。
            float air = side * (1 + 0.7f * w) + 0.30f * w * space.scatter(middle);
            float center = middle * (1 - 0.06f * w);
            out[2 * (at + i)] = b * (center + air);
            out[2 * (at + i) + 1] = b * (center - air);
        }
        for (Slot s : slots) if (s.id >= 0) speak(s, in, channels, out, at, n, seconds);
        if (reverb0 > 0 || reverb > 0) {
            for (int i = 0; i < n; i++) {
                space.ring(out, 2 * (at + i), WET * (reverb0 + (reverb - reverb0) * (i + 1) / n));
            }
        }
    }

    private void speak(Slot s, float[] in, int channels, float[] out, int at, int n, float seconds) {
        float left0 = s.left * s.presence, right0 = s.right * s.presence;
        s.presence = Math.clamp(s.presence + (s.leaving ? -seconds : seconds) / FADE, 0f, 1f);
        s.left = approach(s.left, s.wantLeft, seconds / TURN);
        s.right = approach(s.right, s.wantRight, seconds / TURN);
        // 截止频率按音高而不是赫兹过渡，开门那一下才均匀。
        s.cutoff = (float)Math.exp(approach((float)Math.log(s.cutoff), (float)Math.log(s.wantCutoff), seconds / OPENING));
        float left1 = s.left * s.presence, right1 = s.right * s.presence;

        double w = 2 * Math.PI * Math.min(s.cutoff, 0.45f * rate) / rate, cos = Math.cos(w), alpha = Math.sin(w) / Math.sqrt(2);
        double a0 = 1 + alpha;
        float b1 = (float)((1 - cos) / a0), b0 = b1 / 2, a1 = (float)(-2 * cos / a0), a2 = (float)((1 - alpha) / a0);
        float z1 = s.z1, z2 = s.z2;
        for (int i = 0; i < n; i++) {
            float x = (in[(at + i) * channels] + in[(at + i) * channels + channels - 1]) / 2;
            float y = b0 * x + z1;
            z1 = b1 * x - a1 * y + z2;
            z2 = b0 * x - a2 * y;
            float t = (i + 1) / (float)n;
            out[2 * (at + i)] += y * (left0 + (left1 - left0) * t);
            out[2 * (at + i) + 1] += y * (right0 + (right1 - right0) * t);
        }
        // 静音时滤波器里的极小数会拖慢处理器。
        s.z1 = Math.abs(z1) < 1e-20f ? 0 : z1;
        s.z2 = Math.abs(z2) < 1e-20f ? 0 : z2;
        if (s.leaving && s.presence == 0) s.clear();
    }

    /** 把喇叭对到槽位上。不再需要的淡出，新来的占空位，没有空位就顶掉最轻的一个正在淡出的。 */
    private void assign(List<Voice> voices) {
        for (Slot s : slots) s.leaving = true;
        for (Voice v : voices) {
            Slot slot = null;
            for (Slot s : slots) if (s.id == v.id()) slot = s;
            if (slot == null) {
                for (Slot s : slots) {
                    if (s.id < 0) {
                        slot = s;
                        break;
                    }
                    if (s.leaving && (slot == null || s.presence < slot.presence)) slot = s;
                }
                if (slot == null) continue;
                slot.clear();
                slot.id = v.id();
                slot.left = v.left();
                slot.right = v.right();
                slot.cutoff = v.cutoff();
            }
            slot.leaving = false;
            slot.wantLeft = v.left();
            slot.wantRight = v.right();
            slot.wantCutoff = v.cutoff();
        }
    }

    private static float approach(float from, float to, float steps) {
        float next = to + (from - to) * (float)Math.exp(-steps);
        return Math.abs(next - to) < 1e-4f * Math.max(1, Math.abs(to)) ? to : next;
    }

    /** 开阔感。一组全通滤波把声音打散，另有四条互相反馈的延迟线做出轻微的余响。 */
    private static final class Space {
        private static final float[] SCATTER = {11.3f, 7.1f, 3.7f}, LINES = {41.3f, 53.9f, 67.1f, 79.7f};
        private static final float DECAY = 1.5f, PREDELAY = 22;

        private final float[][] scatter = new float[SCATTER.length][], lines = new float[LINES.length][];
        private final float[] gains = new float[LINES.length], damped = new float[LINES.length];
        private final int[] scatterAt = new int[SCATTER.length], lineAt = new int[LINES.length];
        private final float[] before;
        private final float damping, rumble;
        private int beforeAt;
        private float low;

        Space(int rate) {
            for (int i = 0; i < SCATTER.length; i++) scatter[i] = new float[Math.max(1, Math.round(SCATTER[i] * rate / 1000))];
            for (int i = 0; i < LINES.length; i++) {
                lines[i] = new float[Math.max(1, Math.round(LINES[i] * rate / 1000))];
                gains[i] = (float)Math.pow(10, -3 * LINES[i] / 1000 / DECAY);
            }
            before = new float[Math.max(1, Math.round(PREDELAY * rate / 1000))];
            // 余响里高频先消失，低频不进余响，人声才不糊。
            damping = 1 - (float)Math.exp(-2 * Math.PI * 4_200 / rate);
            rumble = 1 - (float)Math.exp(-2 * Math.PI * 220 / rate);
        }

        void clear() {
            for (float[] d : scatter) Arrays.fill(d, 0);
            for (float[] d : lines) Arrays.fill(d, 0);
            Arrays.fill(before, 0);
            Arrays.fill(damped, 0);
            low = 0;
        }

        float scatter(float x) {
            for (int i = 0; i < scatter.length; i++) {
                float[] d = scatter[i];
                int at = scatterAt[i];
                float old = d[at], v = x + 0.6f * old;
                x = old - 0.6f * v;
                d[at] = v + 1e-20f;
                scatterAt[i] = at + 1 == d.length ? 0 : at + 1;
            }
            return x;
        }

        void ring(float[] stereo, int at, float wet) {
            float x = before[beforeAt];
            before[beforeAt] = (stereo[at] + stereo[at + 1]) / 2;
            beforeAt = beforeAt + 1 == before.length ? 0 : beforeAt + 1;
            low += rumble * (x - low) + 1e-20f;
            x = (x - low) * 0.5f;
            float a = tap(0), b = tap(1), c = tap(2), d = tap(3);
            // 哈达玛矩阵。能量在四条线之间均匀打散，不增不减。
            push(0, x + (a + b + c + d) / 2);
            push(1, x + (a - b + c - d) / 2);
            push(2, x + (a + b - c - d) / 2);
            push(3, x + (a - b - c + d) / 2);
            stereo[at] += wet * (a + c);
            stereo[at + 1] += wet * (b + d);
        }

        private float tap(int i) { return damped[i] += damping * (lines[i][lineAt[i]] * gains[i] - damped[i]); }

        private void push(int i, float v) {
            lines[i][lineAt[i]] = v + 1e-20f;
            lineAt[i] = lineAt[i] + 1 == lines[i].length ? 0 : lineAt[i] + 1;
        }
    }

    /** 限幅。没有超过满刻度的段落一个样本都不改。 */
    static final class Limiter {
        private static final float KNEE = 0.9f, RELEASE = 0.35f;
        /** 直通时每秒最多回升多少。慢一点，听不出音量在动。 */
        private static final float RECOVERY = 0.2f;
        private final int rate;
        private float gain = 1;

        Limiter(int rate) { this.rate = rate; }

        void clear() { gain = 1; }

        /**
         * 直通时用。只有音量沿直线缓缓升降，波形不变样。这一段的两端都降到压得住这一段的程度，中间就不会超。
         * 结尾还要压得住下一段，所以真正超标之前已经降好了。
         */
        void ease(float[] stereo, int frames, float next) {
            float peak = MixStage.peak(stereo, frames * 2);
            float room = peak > 1 ? 1 / peak : 1, ahead = next > 1 ? 1 / next : 1;
            float from = Math.min(gain, room), to = Math.min(Math.min(room, ahead), from + RECOVERY * frames / rate);
            gain = to;
            if (from == 1 && to == 1) return;
            for (int i = 0; i < frames; i++) {
                float g = from + (to - from) * (i + 1) / frames;
                // 除法的舍入可能多出最后一位。
                stereo[2 * i] = Math.clamp(stereo[2 * i] * g, -1f, 1f);
                stereo[2 * i + 1] = Math.clamp(stereo[2 * i + 1] * g, -1f, 1f);
            }
        }

        /** 混了声场以后用。下一段有多响还不知道，来不及的由软拐点接住。 */
        void apply(float[] stereo, int frames) {
            float peak = 0;
            int first = -1;
            for (int i = 0; i < frames * 2; i++) {
                float v = Math.abs(stereo[i]);
                peak = Math.max(peak, v);
                if (first < 0 && v * gain > 1) first = i / 2;
            }
            float target = peak > 1 ? 1 / peak : 1;
            if (gain == 1 && target == 1) return;
            float from = gain, to;
            int ramp;
            if (target < gain) {
                // 在第一个超标的样本之前降到位。来不及的那一小段由软拐点接住。
                to = target;
                ramp = Math.max(32, Math.min(first < 0 ? frames : first, frames));
            } else {
                to = target + (gain - target) * (float)Math.exp(-frames / (RELEASE * rate));
                if (target - to < 1e-3f) to = target;
                ramp = frames;
            }
            for (int i = 0; i < frames; i++) {
                float g = i < ramp ? from + (to - from) * (i + 1) / ramp : to;
                stereo[2 * i] = soften(stereo[2 * i] * g);
                stereo[2 * i + 1] = soften(stereo[2 * i + 1] * g);
            }
            gain = to;
        }

        private static float soften(float x) {
            float over = Math.abs(x) - KNEE;
            return over <= 0 ? x : Math.copySign(KNEE + (1 - KNEE) * (float)Math.tanh(over / (1 - KNEE)), x);
        }
    }
}
