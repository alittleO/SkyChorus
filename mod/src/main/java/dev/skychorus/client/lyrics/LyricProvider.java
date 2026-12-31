package dev.skychorus.client.lyrics;

import java.io.IOException;
import java.util.List;

/** 一个可以查歌词的来源。会等待网络，只在后台线程调用。 */
public interface LyricProvider {
    /** 给玩家看的名字，也写在它给出的每份候选里。 */
    String name();

    /** 可能对得上的候选，次序不限。没有找到时为空，连不上时抛出 IOException。 */
    List<LyricMatch> find(LyricQuery query) throws IOException, InterruptedException;

    /** 补全候选里缺的原文。 */
    LyricMatch complete(LyricMatch match) throws IOException, InterruptedException;
}
