package dev.skychorus.client.audio;

import java.util.List;

/** 解码后的声音。帧指同一时刻各声道的一组样本。只在播放线程上使用。 */
interface PcmSource extends AutoCloseable {
    String codec();
    /** 最多 8。多于两个声道的由 Downmix 混成立体声。 */
    int channels();
    /** 各声道的位置，一个字母一个。L R 左右，C 中间，l r 环绕，b 正后，e 低音。 */
    default String layout() { return channels() == 1 ? "C" : "LR"; }
    /** 要告诉玩家的事。 */
    default List<String> notes() { return List.of(); }
    int sampleRate();
    /** 可播放的总帧数。 */
    long frames();
    /** 写入交错样本，返回实际帧数。0 表示已经结束。 */
    int read(float[] out, int frames);
    /** 精确到样本。之后的 read 与从头播到这里得到的内容一致。 */
    void seek(long frame);
    @Override void close();
}
