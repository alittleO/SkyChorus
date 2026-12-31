package dev.skychorus.client.audio;

import dev.skychorus.common.Told;
import java.util.List;

/**
 * 多声道混成立体声。系数按 ITU-R BS.775：左右不变，中间和环绕各降 3 分贝，正后再分到两边，低音声道不用。
 * 最后整体降到加起来也不会超过满刻度的程度。
 */
final class Downmix implements PcmSource {
    private static final float HALF = (float)Math.sqrt(0.5);
    /** Vorbis 和 Opus 规定的声道顺序，按声道数查。 */
    private static final String[] XIPH = {"", "C", "LR", "LCR", "LRlr", "LCRlr", "LCRlre", "LCRlrbe", "LCRlrlre"};
    /** FLAC 规定的，也是 WAV 没有写明时的惯例。 */
    private static final String[] USUAL = {"", "C", "LR", "LRC", "LRlr", "LRClr", "LRCelr", "LRCeblr", "LRCelrlr"};

    private final PcmSource from;
    private final float[] left, right;
    private float[] many = {};

    private Downmix(PcmSource from) {
        this.from = from;
        String layout = from.layout();
        left = weights(layout, "Ll");
        right = weights(layout, "Rr");
    }

    /** 单声道和立体声原样返回。 */
    static PcmSource of(PcmSource source) { return source.channels() <= 2 ? source : new Downmix(source); }

    static String xiph(int channels) { return XIPH[channels]; }
    static String usual(int channels) { return USUAL[channels]; }

    /** 一侧的系数。side 是这一侧的前方和环绕两个字母。 */
    static float[] weights(String layout, String side) {
        float[] w = new float[layout.length()];
        float sum = 0;
        for (int i = 0; i < w.length; i++) {
            char c = layout.charAt(i);
            sum += w[i] = c == side.charAt(0) ? 1 : c == side.charAt(1) || c == 'C' ? HALF : c == 'b' ? 0.5f : 0;
        }
        for (int i = 0; i < w.length; i++) w[i] /= Math.max(1, sum);
        return w;
    }

    @Override
    public int read(float[] out, int frames) {
        int channels = left.length;
        if (many.length < frames * channels) many = new float[frames * channels];
        int n = from.read(many, frames);
        for (int i = 0, p = 0; i < n; i++) {
            float l = 0, r = 0;
            for (int c = 0; c < channels; c++, p++) {
                l += many[p] * left[c];
                r += many[p] * right[c];
            }
            out[2 * i] = l;
            out[2 * i + 1] = r;
        }
        return n;
    }

    @Override public String codec() { return Told.say("audio.mixed", from.codec(), left.length); }
    @Override public int channels() { return 2; }
    @Override public List<String> notes() { return from.notes(); }
    @Override public int sampleRate() { return from.sampleRate(); }
    @Override public long frames() { return from.frames(); }
    @Override public void seek(long frame) { from.seek(frame); }
    @Override public void close() { from.close(); }
}
