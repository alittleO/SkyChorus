package dev.skychorus.client.play;

/** 随身听放完一首以后怎样接着放。LOOP 列表循环，SHUFFLE 随机，REPEAT 单曲循环，ORDER 放到最后一首为止，ONCE 只放这一首。 */
public enum PlayMode {
    LOOP, SHUFFLE, REPEAT, ORDER, ONCE;

    public PlayMode next() { return values()[(ordinal() + 1) % values().length]; }
}
