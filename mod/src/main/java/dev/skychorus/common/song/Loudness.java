package dev.skychorus.common.song;

import java.util.Locale;

/**
 * 录音里写的 ReplayGain。增益以分贝计，峰值以满刻度为 1。没有写的是 NaN。
 */
public record Loudness(float track, float trackPeak, float album, float albumPeak) {
    public static final Loudness NONE = new Loudness(Float.NaN, Float.NaN, Float.NaN, Float.NaN);
    /** Opus 的标签以 -23 LUFS 为准，ReplayGain 以 -18 LUFS 为准。 */
    private static final float OPUS = 5;

    /** 不均衡、整张专辑用同一个增益、每首歌用自己的增益。 */
    public enum Mode { OFF, ALBUM, TRACK }

    public boolean present() { return !Float.isNaN(track) || !Float.isNaN(album); }

    /** 该乘上多少。缺了想要的那一种就用另一种。写了峰值时，乘完不会超过满刻度。 */
    public float scale(Mode mode) {
        if (mode == Mode.OFF || !present()) return 1;
        boolean whole = mode == Mode.ALBUM ? !Float.isNaN(album) : Float.isNaN(track);
        float gain = whole ? album : track, peak = whole ? albumPeak : trackPeak;
        float scale = (float)Math.pow(10, Math.clamp(gain, -40, 20) / 20);
        return peak > 0 ? Math.min(scale, 1 / peak) : scale;
    }

    /** 读一条标签。不相干的键返回自己。 */
    Loudness with(String key, String value) {
        return switch (key.toUpperCase(Locale.ROOT)) {
            case "REPLAYGAIN_TRACK_GAIN" -> new Loudness(or(track, number(value)), trackPeak, album, albumPeak);
            case "REPLAYGAIN_TRACK_PEAK" -> new Loudness(track, or(trackPeak, number(value)), album, albumPeak);
            case "REPLAYGAIN_ALBUM_GAIN" -> new Loudness(track, trackPeak, or(album, number(value)), albumPeak);
            case "REPLAYGAIN_ALBUM_PEAK" -> new Loudness(track, trackPeak, album, or(albumPeak, number(value)));
            // Opus 规定只用这两条，写的是 256 分之一分贝。
            case "R128_TRACK_GAIN" -> new Loudness(or(number(value) / 256 + OPUS, track), trackPeak, album, albumPeak);
            case "R128_ALBUM_GAIN" -> new Loudness(track, trackPeak, or(number(value) / 256 + OPUS, album), albumPeak);
            default -> this;
        };
    }

    private static float or(float first, float then) { return Float.isNaN(first) ? then : first; }

    /** “-7.30 dB”这样的写法。有的软件用逗号当小数点。 */
    private static float number(String s) {
        var m = java.util.regex.Pattern.compile("[+-]?\\d+(?:[.,]\\d+)?").matcher(s);
        if (!m.find()) return Float.NaN;
        float v = Float.parseFloat(m.group().replace(',', '.'));
        return Math.abs(v) > 100_000 ? Float.NaN : v;
    }
}
