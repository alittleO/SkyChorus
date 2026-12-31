package dev.skychorus.client.online;

import dev.skychorus.common.online.OnlineLink;
import java.io.IOException;
import java.util.List;
import java.util.Map;

/** 一个能找歌的平台。只用不登录就能访问的接口。会等待网络，只在后台线程调用。 */
public interface OnlineSource {
    /** 一条链接打开以后的样子。单曲只有一首，title 为空。 */
    record Page(String title, List<OnlineSong> songs) {
        public static final Page EMPTY = new Page("", List.of());

        static Page of(OnlineSong song) { return new Page("", List.of(song)); }

        /** 能一首接一首放下去的歌单或专辑。搜到的几首和单曲不算，为空。 */
        public List<OnlineSong> list() { return title.isEmpty() ? List.of() : songs; }
    }

    /**
     * 取一首歌要用的东西。
     *
     * @param audio   依次试的网址
     * @param headers 取录音时要带上的
     * @param lyrics  带时间的歌词，译文已经并在里面。没有时为 null
     */
    record Take(List<String> audio, Map<String, String> headers, String lyrics) {}

    /** 放不了，已经知道是哪一种原因。 */
    final class Barred extends IOException {
        final OnlineSong.Bar bar;
        Barred(OnlineSong.Bar bar) {
            super(bar.name());
            this.bar = bar;
        }
    }

    List<OnlineSong> search(String words) throws IOException, InterruptedException;
    Page open(OnlineLink link) throws IOException, InterruptedException;
    Take take(OnlineSong song) throws IOException, InterruptedException;
}
