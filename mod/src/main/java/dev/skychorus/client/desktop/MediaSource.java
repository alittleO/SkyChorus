package dev.skychorus.client.desktop;

import java.io.IOException;
import java.util.List;

/** 从系统里读播放器的情况。打开、读和关都在同一个线程上。 */
interface MediaSource extends AutoCloseable {
    /** 此刻有哪些播放器。一个也没有时为空。 */
    List<MediaState> read() throws IOException;

    /** 这个播放器给的封面。没有时为 null。 */
    byte[] picture(String app) throws IOException;

    @Override void close();
}
