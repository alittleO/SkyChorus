package dev.skychorus.client.play;

import dev.skychorus.client.lyrics.LyricMatch;
import java.util.List;

/** 后台做完一件事以后怎么告诉玩家。命令写进聊天栏，界面写在底部的状态行。 */
public interface Say {
    void line(String text);

    /** 需要先打开联网补词。 */
    default void offline(String text) { line(text); }

    /** 几份候选歌词供挑选。 */
    default void choices(List<LyricMatch> found) {}
}
