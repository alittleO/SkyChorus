package dev.skychorus.client.play;

/** 主线程管理播放请求。随身听和广播互不作废，试听在取件时独占一次下载。 */
final class PlayRequests {
    private long personal, broadcast;
    private boolean preview;

    long personal() {
        preview = false;
        return ++personal;
    }
    long broadcast() { return ++broadcast; }
    boolean personal(long id) { return personal == id; }
    boolean broadcast(long id) { return broadcast == id; }

    long preview() {
        preview = true;
        return ++personal;
    }

    boolean previewing() { return preview; }

    /** 只有当前试听可以释放下载位置，过期回调不能影响新的试听。 */
    boolean endPreview(long id) {
        if (!preview || !personal(id)) return false;
        preview = false;
        return true;
    }

    boolean stopPersonal() {
        personal++;
        boolean cancel = preview;
        preview = false;
        return cancel;
    }

    void leave() {
        stopPersonal();
        broadcast++;
    }
}
