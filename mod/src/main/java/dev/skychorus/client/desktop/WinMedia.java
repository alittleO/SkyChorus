package dev.skychorus.client.desktop;

import static org.lwjgl.system.MemoryStack.stackPush;
import static org.lwjgl.system.MemoryUtil.NULL;
import static org.lwjgl.system.MemoryUtil.memAddress;
import static org.lwjgl.system.MemoryUtil.memAlloc;
import static org.lwjgl.system.MemoryUtil.memFree;
import static org.lwjgl.system.MemoryUtil.memGetAddress;
import static org.lwjgl.system.MemoryUtil.memUTF16;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.nio.ByteBuffer;
import java.util.ArrayList;
import java.util.List;
import org.lwjgl.system.JNI;
import org.lwjgl.system.MemoryStack;
import org.lwjgl.system.windows.WindowsLibrary;

/**
 * Windows 的系统媒体会话（SMTC），也就是按音量键时弹出来的那一小块。用游戏自带的 LWJGL 直接调系统接口，不带别的库，也不另起进程。
 * 只读：读歌名、进度和封面，从不替播放器按键。编号和次序来自 Windows SDK 的 windows.media.control.h。
 * 每一个取来的对象用完都要还。
 */
final class WinMedia implements MediaSource {
    private static final String MANAGER = "Windows.Media.Control.GlobalSystemMediaTransportControlsSessionManager";
    private static final int[] STATICS = guid("2050c4ee-11a0-57de-aed7-c97c70338245"), ASYNC = guid("00000036-0000-0000-c000-000000000046"),
            STREAM = guid("0000000c-0000-0000-c000-000000000046");
    /** 播放状态里的“正在播放”。 */
    private static final int PLAYING = 4;
    private static final int MOST_PICTURE = 8 << 20;
    /** 系统时间从 1601 年数起，单位是万分之一毫秒。 */
    private static final long EPOCH_MS = 11_644_473_600_000L;
    private static final long PATIENCE = 2_000_000_000L;

    private final WindowsLibrary combase, shcore;
    private final long createString, deleteString, stringBuffer, uninitialize, overStream;
    private final boolean entered;
    private long manager;

    /** @throws IOException 这台电脑上用不了，消息可以直接给玩家看 */
    WinMedia() throws IOException {
        try {
            combase = new WindowsLibrary("combase.dll");
            shcore = new WindowsLibrary("shcore.dll");
        } catch (UnsatisfiedLinkError e) {
            throw new IOException(OLD);
        }
        createString = function(combase, "WindowsCreateString");
        deleteString = function(combase, "WindowsDeleteString");
        stringBuffer = function(combase, "WindowsGetStringRawBuffer");
        uninitialize = function(combase, "RoUninitialize");
        overStream = function(shcore, "CreateStreamOverRandomAccessStream");
        // 1 是多线程套间。已经以别的方式进过时照样能用，只是不归这里收场。
        entered = JNI.callI(1, function(combase, "RoInitialize")) >= 0;
        try {
            manager = open(function(combase, "RoGetActivationFactory"));
        } catch (IOException e) {
            leave();
            throw new IOException(OLD);
        }
    }

    static final String OLD = "这个版本的 Windows 没有系统媒体会话，要 Windows 10 1809 以上";

    private static long function(WindowsLibrary from, String name) throws IOException {
        long at = from.getFunctionAddress(name);
        if (at == NULL) throw new IOException(OLD);
        return at;
    }

    private static int[] guid(String text) {
        var id = java.util.UUID.fromString(text);
        long high = id.getMostSignificantBits(), low = Long.reverseBytes(id.getLeastSignificantBits());
        // 前三段按小端各自存放，后八个字节照原样。
        return new int[] {(int)(high >>> 32), (int)(high >>> 16 & 0xFFFF | (high & 0xFFFF) << 16), (int)low, (int)(low >>> 32)};
    }

    private static long pointer(MemoryStack stack, int[] guid) { return memAddress(stack.ints(guid)); }

    /** 对象的第 slot 个方法。 */
    private static long method(long object, int slot) { return memGetAddress(memGetAddress(object) + 8L * slot); }

    private static void check(int result) throws IOException { if (result < 0) throw new IOException("系统接口答复 0x%08X".formatted(result)); }

    private static void release(long object) { if (object != NULL) JNI.callPI(object, method(object, 2)); }

    /** 调一个只有一个输出参数的方法，取回指针。 */
    private static long get(long object, int slot) throws IOException {
        try (MemoryStack stack = stackPush()) {
            var out = stack.callocPointer(1);
            check(JNI.callPPI(object, memAddress(out), method(object, slot)));
            return out.get(0);
        }
    }

    private static long number(long object, int slot) throws IOException {
        try (MemoryStack stack = stackPush()) {
            var out = stack.callocLong(1);
            check(JNI.callPPI(object, memAddress(out), method(object, slot)));
            return out.get(0);
        }
    }

    private String text(long object, int slot) throws IOException {
        long string = get(object, slot);
        // 空串就是空指针。
        if (string == NULL) return "";
        try (MemoryStack stack = stackPush()) {
            var length = stack.callocInt(1);
            long from = JNI.callPPP(string, memAddress(length), stringBuffer);
            return from == NULL ? "" : memUTF16(from, length.get(0)).strip();
        } finally {
            JNI.callPI(string, deleteString);
        }
    }

    private long open(long factoryOf) throws IOException {
        long name, statics;
        try (MemoryStack stack = stackPush()) {
            var out = stack.callocPointer(1);
            check(JNI.callPPI(memAddress(stack.UTF16(MANAGER)), MANAGER.length(), memAddress(out), createString));
            name = out.get(0);
        }
        try (MemoryStack stack = stackPush()) {
            var out = stack.callocPointer(1);
            check(JNI.callPPPI(name, pointer(stack, STATICS), memAddress(out), factoryOf));
            statics = out.get(0);
        } finally {
            JNI.callPI(name, deleteString);
        }
        try {
            return await(get(statics, 6));
        } finally {
            release(statics);
        }
    }

    /** 等一个异步操作做完，取回结果。操作本身在这里还掉。 */
    private static long await(long operation) throws IOException {
        if (operation == NULL) throw new IOException("系统没有答复");
        long info = NULL;
        try {
            try (MemoryStack stack = stackPush()) {
                var out = stack.callocPointer(1);
                check(JNI.callPPPI(operation, pointer(stack, ASYNC), memAddress(out), method(operation, 0)));
                info = out.get(0);
            }
            long until = System.nanoTime() + PATIENCE;
            for (int status; (status = (int)number(info, 7)) != 1; ) {
                if (status != 0) throw new IOException("系统没有给出结果");
                if (System.nanoTime() > until) throw new IOException("播放器半天没有答复");
                Thread.sleep(2);
            }
            return get(operation, 8);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new IOException("被打断");
        } finally {
            release(info);
            release(operation);
        }
    }

    private interface Visit { void see(long session) throws IOException; }

    private void each(Visit visit) throws IOException {
        long list = get(manager, 7);
        try {
            int n = (int)number(list, 7);
            for (int i = 0; i < n; i++) {
                long session;
                try (MemoryStack stack = stackPush()) {
                    var out = stack.callocPointer(1);
                    // 数完以后又关掉了一个，读不到就算了。
                    if (JNI.callPPI(list, i, memAddress(out), method(list, 6)) < 0 || out.get(0) == NULL) continue;
                    session = out.get(0);
                }
                try {
                    visit.see(session);
                } finally {
                    release(session);
                }
            }
        } finally {
            release(list);
        }
    }

    @Override
    public List<MediaState> read() throws IOException {
        long now = get(manager, 6);
        String current;
        try {
            current = now == NULL ? "" : text(now, 6);
        } finally {
            release(now);
        }
        List<MediaState> out = new ArrayList<>();
        each(session -> {
            String app = text(session, 6);
            try {
                out.add(state(session, app, app.equals(current)));
            } catch (IOException e) {
                // 刚好在退出，或者还没准备好。别的照常读。
            }
        });
        return out;
    }

    private MediaState state(long session, String app, boolean current) throws IOException {
        long playback = NULL, line = NULL, about = NULL;
        try {
            playback = get(session, 9);
            boolean playing = (int)number(playback, 7) == PLAYING;
            double rate = rate(playback);
            double position = 0, duration = 0;
            long updated = 0;
            line = get(session, 8);
            if (line != NULL) {
                long from = number(line, 6), to = number(line, 7);
                position = (number(line, 10) - from) / 1e4;
                duration = (to - from) / 1e4;
                updated = number(line, 11) / 10_000 - EPOCH_MS;
            }
            about = await(get(session, 7));
            if (about == NULL) return new MediaState(app, current, playing, "", "", "", 0, 0, 0, rate);
            String artist = text(about, 9);
            return new MediaState(app, current, playing, text(about, 6), artist.isEmpty() ? text(about, 8) : artist, text(about, 10),
                    Math.max(0, position), Math.max(0, duration), Math.max(0, updated), rate);
        } finally {
            release(about);
            release(line);
            release(playback);
        }
    }

    /** 几倍速。大多数播放器不说，按一倍算。 */
    private static double rate(long playback) throws IOException {
        long value = get(playback, 10);
        if (value == NULL) return 1;
        try (MemoryStack stack = stackPush()) {
            var out = stack.callocDouble(1);
            return JNI.callPPI(value, memAddress(out), method(value, 6)) < 0 ? 1 : out.get(0);
        } finally {
            release(value);
        }
    }

    @Override
    public byte[] picture(String app) throws IOException {
        byte[][] found = {null};
        each(session -> {
            if (found[0] != null || !text(session, 6).equals(app)) return;
            long about = await(get(session, 7)), picture = NULL;
            try {
                picture = about == NULL ? NULL : get(about, 15);
                if (picture != NULL) found[0] = bytes(await(get(picture, 6)));
            } finally {
                release(picture);
                release(about);
            }
        });
        return found[0];
    }

    /** 把系统的流包成普通的 IStream 再读。 */
    private byte[] bytes(long source) throws IOException {
        if (source == NULL) return null;
        long stream = NULL;
        ByteBuffer buffer = memAlloc(1 << 16);
        try (MemoryStack stack = stackPush()) {
            var made = stack.callocPointer(1);
            check(JNI.callPPPI(source, pointer(stack, STREAM), memAddress(made), overStream));
            stream = made.get(0);
            var out = new ByteArrayOutputStream();
            var got = stack.callocInt(1);
            byte[] part = new byte[buffer.capacity()];
            while (out.size() <= MOST_PICTURE) {
                check(JNI.callPPPI(stream, memAddress(buffer), buffer.capacity(), memAddress(got), method(stream, 3)));
                int n = got.get(0);
                if (n <= 0) return out.size() == 0 ? null : out.toByteArray();
                buffer.get(0, part, 0, n);
                out.write(part, 0, n);
            }
            return null;
        } finally {
            memFree(buffer);
            release(stream);
            release(source);
        }
    }

    private void leave() {
        if (entered) JNI.callV(uninitialize);
    }

    @Override
    public void close() {
        release(manager);
        manager = NULL;
        leave();
        // 两个 DLL 本来就常驻在进程里，不必卸。
    }
}
