package dev.skychorus.client.audio;

import static org.junit.Assert.assertArrayEquals;
import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertTrue;

import dev.skychorus.client.audio.SoundField.Voice;
import java.util.List;
import java.util.Random;
import org.junit.Test;

public class SpatialMixTest {
    private static final int RATE = 48_000, CHUNK = 1114;
    private static final Voice OPEN = new Voice(1, 0.7f, 0.7f, 18_000);

    private static float[] sine(double hz, double left, double right, int frames) {
        float[] out = new float[frames * 2];
        for (int i = 0; i < frames; i++) {
            double v = Math.sin(2 * Math.PI * hz * i / RATE);
            out[2 * i] = (float)(left * v);
            out[2 * i + 1] = (float)(right * v);
        }
        return out;
    }

    private static float[] run(SpatialMix mix, float[] in) {
        float[] out = new float[in.length], a = new float[CHUNK * 2], b = new float[CHUNK * 2];
        for (int at = 0; at < in.length; at += CHUNK * 2) {
            int n = Math.min(CHUNK, (in.length - at) / 2);
            System.arraycopy(in, at, a, 0, n * 2);
            float next = 0;
            for (int i = at + n * 2; i < Math.min(in.length, at + (n + CHUNK) * 2); i++) next = Math.max(next, Math.abs(in[i]));
            mix.mix(a, 2, b, n, next);
            System.arraycopy(b, 0, out, at, n * 2);
        }
        return out;
    }

    /** 一侧在 [from, to) 帧之间的有效值。 */
    private static double level(float[] s, int side, int from, int to) {
        double sum = 0;
        for (int i = from; i < to; i++) sum += s[2 * i + side] * s[2 * i + side];
        return Math.sqrt(sum / (to - from));
    }

    /** 相邻样本最大的跳变，用来找咔哒声。 */
    private static double jump(float[] s) {
        double most = 0;
        for (int i = 2; i < s.length; i++) most = Math.max(most, Math.abs(s[i] - s[i - 2]));
        return most;
    }

    private static SoundField speakers(Voice... v) { return new SoundField(0, 0, 0, List.of(v)); }

    @Test
    public void plainFieldIsBitExact() {
        var random = new Random(3);
        float[] in = new float[20_000];
        for (int i = 0; i < in.length; i++) in[i] = random.nextFloat() * 2 - 1;
        assertArrayEquals(in, run(new SpatialMix(RATE, SoundField.PLAIN), in), 0);
    }

    /** 大部分安静，偶尔冲过满刻度，像做得太响的录音解码出来的样子。 */
    private static float[] hot(int frames, double most) {
        float[] in = new float[frames * 2];
        for (int i = 0; i < frames; i++) {
            double swell = 0.6 + (most - 0.6) * Math.pow(Math.sin(Math.PI * i / RATE * 1.3), 8);
            in[2 * i] = (float)(swell * Math.sin(2 * Math.PI * 440 * i / RATE));
            in[2 * i + 1] = (float)(0.7 * swell * Math.sin(2 * Math.PI * 1_310 * i / RATE + 1));
        }
        return in;
    }

    /** 每一帧的音量，左右取大的那个来算。 */
    private static double[] gains(float[] in, float[] out) {
        double[] g = new double[in.length / 2];
        for (int i = 0; i < g.length; i++) {
            int k = Math.abs(in[2 * i]) > Math.abs(in[2 * i + 1]) ? 2 * i : 2 * i + 1;
            g[i] = in[k] == 0 ? Double.NaN : out[k] / (double)in[k];
            // 左右一起变，声像不动。
            if (Math.abs(in[2 * i]) > 0.05 && Math.abs(in[2 * i + 1]) > 0.05) assertEquals(out[2 * i] / in[2 * i], out[2 * i + 1] / in[2 * i + 1], 1e-5);
        }
        return g;
    }

    @Test
    public void passthroughOnlyTurnsTheVolumeDown() {
        float[] in = hot(6 * RATE, 1.6), out = run(new SpatialMix(RATE, SoundField.PLAIN), in);
        double[] g = gains(in, out);
        int untouched = 0;
        for (int i = 0; i < g.length; i++) {
            assertTrue("不超过满刻度", Math.abs(out[2 * i]) <= 1 && Math.abs(out[2 * i + 1]) <= 1);
            if (out[2 * i] == in[2 * i] && out[2 * i + 1] == in[2 * i + 1]) untouched++;
            // 波形没有被削圆，只是整体乘上一个慢慢变的数。
            if (i > 0) assertTrue("音量没有跳", Double.isNaN(g[i]) || Double.isNaN(g[i - 1]) || Math.abs(in[2 * i]) < 0.1 || Math.abs(in[2 * i - 2]) < 0.1 || Math.abs(g[i] - g[i - 1]) < 2.0 / CHUNK);
        }
        assertTrue("冲顶之前一个样本都没有动", untouched > RATE / 5);
        double most = 0;
        for (float v : out) most = Math.max(most, Math.abs(v));
        assertTrue("也没有压得过头，" + most, most > 0.93);
    }

    @Test
    public void passthroughStartsOnAPeakWithoutClipping() {
        var mix = new SpatialMix(RATE, SoundField.PLAIN);
        for (int round = 0; round < 2; round++) {
            for (float v : run(mix, sine(300, 1.5, 1.5, RATE / 2))) assertTrue(Math.abs(v) <= 1);
            mix.reset();
        }
        // 离开声场回到直通，限幅接着用同一个音量。
        mix.field(SoundField.omni(1, 1));
        run(mix, sine(300, 1.2, 1.2, RATE));
        mix.field(SoundField.PLAIN);
        for (float v : run(mix, sine(300, 1.2, 1.2, 3 * RATE))) assertTrue(Math.abs(v) <= 1);
        assertTrue(mix.direct());
    }

    @Test
    public void loudnessIsOnePlainFactor() {
        float[] in = hot(RATE, 0.9);
        var mix = new SpatialMix(RATE, SoundField.PLAIN);
        mix.loudness(0.4f);
        float[] out = run(mix, in);
        for (int i = 0; i < in.length; i++) assertEquals(in[i] * 0.4f, out[i], 0);
        // 中途换一档时慢慢过去，不会咔哒一下。
        float[] tone = sine(100, 0.5, 0.5, RATE);
        run(mix, tone);
        mix.loudness(1);
        float[] change = run(mix, tone);
        assertTrue(jump(change) < 0.5 * 2 * Math.PI * 100 / RATE * 1.2);
        assertArrayEquals("到位以后又是原样", java.util.Arrays.copyOfRange(tone, tone.length - 2_000, tone.length),
                java.util.Arrays.copyOfRange(run(mix, tone), tone.length - 2_000, tone.length), 0);
        // 标签没写峰值又要求提高很多时，由限幅守住。
        mix.loudness(3);
        for (float v : run(mix, tone)) assertTrue(Math.abs(v) <= 1);
    }

    @Test
    public void lowPassFollowsTheCutoff() {
        int n = RATE;
        for (double[] c : new double[][] {{100, 1, 0.03}, {1_000, 0.7071, 0.02}, {4_000, 0.0607, 0.01}}) {
            var mix = new SpatialMix(RATE, speakers(new Voice(1, 0.5f, 0.5f, 1_000)));
            double heard = level(run(mix, sine(c[0], 0.5, 0.5, n)), 0, n / 2, n);
            assertEquals(c[0] + " Hz 应剩下 " + c[1], c[1], heard / (0.25 / Math.sqrt(2)), c[2]);
        }
    }

    @Test
    public void openingADoorIsSmooth() {
        var mix = new SpatialMix(RATE, speakers(new Voice(1, 0.4f, 0.4f, 480)));
        float[] in = sine(3_000, 0.5, 0.5, RATE), a = run(mix, in);
        mix.field(speakers(new Voice(1, 0.7f, 0.7f, 18_000)));
        float[] b = run(mix, in);
        double before = level(a, 0, RATE / 2, RATE), soon = level(b, 0, 0, 480), after = level(b, 0, RATE * 3 / 4, RATE);
        assertTrue("高频慢慢放开", soon < after / 4 && after > 15 * before);
        assertTrue("没有咔哒声", jump(b) < 0.7 * 0.5 * 2 * Math.PI * 3_000 / RATE * 1.1);
    }

    @Test
    public void changingSpeakersCrossfades() {
        var mix = new SpatialMix(RATE, speakers(OPEN));
        float[] in = sine(220, 0.5, 0.5, RATE / 2);
        run(mix, in);
        mix.field(speakers(new Voice(2, 0.7f, 0.7f, 18_000)));
        float[] out = run(mix, in);
        double steady = 0.35 / Math.sqrt(2);
        for (int at = 0; at + 2_182 < RATE / 2; at += 2_182) {
            assertEquals("交接时响度不塌也不翻倍", steady, level(out, 0, at, at + 2_182), 0.03 * steady);
        }
        assertTrue(jump(out) < 0.35 * 2 * Math.PI * 220 / RATE * 1.3);
        mix.field(speakers());
        run(mix, in);
        assertEquals("都收走后完全安静", 0, level(run(mix, in), 0, 0, RATE / 2), 0);
    }

    @Test
    public void rapidSwitchingNeverRunsOutOfSlots() {
        var mix = new SpatialMix(RATE, speakers(OPEN));
        float[] in = sine(220, 0.5, 0.5, CHUNK);
        for (int i = 0; i < 200; i++) {
            Voice[] four = new Voice[4];
            for (int k = 0; k < 4; k++) four[k] = new Voice(i * 4 + k, 0.25f, 0.25f, 18_000);
            mix.field(speakers(four));
            for (float v : run(mix, in)) assertTrue(Math.abs(v) <= 1.0001f);
        }
    }

    @Test
    public void limiterKeepsTheSumBelowFullScale() {
        var mix = new SpatialMix(RATE, speakers(new Voice(1, 1, 1, 18_000), new Voice(2, 1, 1, 18_000), new Voice(3, 1, 1, 18_000)));
        float[] in = sine(200, 0.9, 0.9, RATE);
        for (int i = 0; i < in.length; i++) in[i] *= i < RATE / 2 ? 0.05f : 1;
        float[] out = run(mix, in);
        for (float v : out) assertTrue(Math.abs(v) <= 1);
        assertTrue("压住之后仍然响亮", level(out, 0, RATE * 3 / 4, RATE) > 0.5);
        // 限幅过去后恢复原来的音量。
        float[] quiet = run(mix, sine(200, 0.05, 0.05, 3 * RATE));
        assertEquals(0.15 / Math.sqrt(2), level(quiet, 0, 2 * RATE, 3 * RATE), 0.002);
    }

    @Test
    public void openFieldIsWiderButKeepsTheCenter() {
        var random = new Random(5);
        float[] mono = new float[2 * RATE];
        for (int i = 0; i < RATE; i++) mono[2 * i] = mono[2 * i + 1] = (float)random.nextGaussian() * 0.1f;
        float[] out = run(new SpatialMix(RATE, SoundField.omni(1, 0)), mono);
        double same = 0, side = 0, kept = 0;
        for (int i = 0; i < RATE; i++) {
            double m = (out[2 * i] + out[2 * i + 1]) / 2, s = (out[2 * i] - out[2 * i + 1]) / 2;
            same += m * m;
            side += s * s;
            kept += Math.abs(m - 0.94 * mono[2 * i]);
        }
        assertTrue("单声道也有了宽度", side > 0.05 * same && side < 0.3 * same);
        assertEquals("合回单声道时没有染色", 0, kept / RATE, 1e-6);
    }

    @Test
    public void reverbRingsAndDiesAway() {
        float[] click = new float[2 * 4 * RATE];
        click[0] = click[1] = 0.8f;
        float[] out = run(new SpatialMix(RATE, SoundField.omni(0, 1)), click);
        double early = level(out, 0, RATE / 20, RATE / 4), late = level(out, 0, RATE, RATE * 5 / 4), end = level(out, 0, RATE * 7 / 2, RATE * 4);
        assertTrue("有余响", early > 1e-4);
        assertTrue("逐渐消失", late < early / 8 && end < early / 1000);
        var mix = new SpatialMix(RATE, SoundField.omni(0, 1));
        run(mix, click);
        mix.reset();
        assertEquals("跳播后不带上一段的余响", 0, level(run(mix, new float[RATE]), 0, 0, RATE / 2), 1e-9);
    }

    @Test
    public void beatRisesOnTheDrum() {
        var beat = new Beat(RATE);
        float[] in = new float[RATE * 8];
        for (int i = 0; i < RATE * 4; i++) {
            double t = (i % (RATE / 2)) / (double)RATE;
            in[2 * i] = in[2 * i + 1] = (float)(0.6 * Math.exp(-t * 18) * Math.sin(2 * Math.PI * 60 * t) + 0.05 * Math.sin(2 * Math.PI * 900 * t));
        }
        beat.feed(in, 2, RATE * 4, 0);
        double on = beat.at(3_060).bass(), off = beat.at(3_480).bass();
        assertTrue("鼓点上 " + on + "，鼓点之间 " + off, on > 0.5 && off < 0.6 * on);
        assertEquals("还没听到的地方没有数据", Beat.Level.QUIET, beat.at(60_000));
        assertEquals(beat.at(3_060), beat.at(3_060));
    }
}
