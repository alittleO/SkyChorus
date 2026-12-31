package dev.skychorus.client.play;

import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

import org.junit.Test;

/** 模拟下载与主线程操作交错，迟到的回调不能串台。 */
public class PlayRequestsTest {
    @Test
    public void stoppingPersonalPlaybackPreservesBroadcastDownload() {
        var requests = new PlayRequests();
        long radio = requests.broadcast();
        long personal = requests.personal();
        assertFalse(requests.stopPersonal());
        assertTrue(requests.broadcast(radio));
        assertFalse(requests.personal(personal));
    }

    @Test
    public void changingStationsAndLeavingDropOnlyStaleRequests() {
        var requests = new PlayRequests();
        long personal = requests.personal();
        long first = requests.broadcast(), second = requests.broadcast();
        assertFalse(requests.broadcast(first));
        assertTrue(requests.personal(personal));
        assertTrue(requests.broadcast(second));
        requests.leave();
        assertFalse(requests.broadcast(second));
        assertFalse(requests.personal(personal));
    }

    @Test
    public void stalePreviewCannotReleaseANewerDownload() {
        var requests = new PlayRequests();
        long old = requests.preview(), current = requests.preview();
        assertFalse(requests.endPreview(old));
        assertTrue(requests.previewing());
        assertTrue(requests.endPreview(current));
        assertFalse(requests.previewing());
        long stopped = requests.preview();
        assertTrue(requests.stopPersonal());
        assertFalse(requests.endPreview(stopped));
        assertFalse(requests.previewing());
    }

    @Test
    public void pickingALocalSongReplacesPreview() {
        var requests = new PlayRequests();
        long preview = requests.preview();
        long song = requests.personal();
        assertFalse(requests.endPreview(preview));
        assertFalse(requests.previewing());
        assertTrue(requests.personal(song));
    }
}
