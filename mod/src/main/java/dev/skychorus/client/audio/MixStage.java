package dev.skychorus.client.audio;

/** 解码与输出之间的混音阶段。输入是曲目自己的声道，输出固定为立体声。解码器与 OpenAL 声源不关心声场怎样摆。 */
interface MixStage {
    /**
     * 混一段。只在播放线程调用，两个数组都会被重复使用。
     *
     * @param next 紧接着的下一段里最大的样本。限幅靠它提前降下来，不必削波
     */
    void mix(float[] in, int channels, float[] stereo, int frames, float next);

    /** 跳播或停止后，丢掉滤波器和延迟线里的旧声音。 */
    default void reset() {}

    /** 声音正跟着玩家转头变化。这时缓冲排得短一些，方位才跟得上。 */
    default boolean steering() { return false; }

    /** 直通。单声道放到两侧。 */
    MixStage DIRECT = (in, channels, stereo, frames, next) -> copy(in, channels, stereo, frames);

    static void copy(float[] in, int channels, float[] stereo, int frames) {
        if (channels == 2) {
            System.arraycopy(in, 0, stereo, 0, frames * 2);
        } else {
            for (int i = 0; i < frames; i++) stereo[2 * i] = stereo[2 * i + 1] = in[i];
        }
    }

    /** 前 count 个样本里最大的一个，不分正负。 */
    static float peak(float[] samples, int count) {
        float peak = 0;
        for (int i = 0; i < count; i++) peak = Math.max(peak, Math.abs(samples[i]));
        return peak;
    }
}
