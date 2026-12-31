package dev.skychorus.common.content;

import net.minecraft.core.BlockPos;

/**
 * 道具和方块在客户端要打开的界面。公共代码只认得这个接口，真正的界面由客户端入口接上，
 * 专用服务端因此不会加载任何客户端类。
 */
public interface Devices {
    enum Kind { WALKMAN, FLICKER, SOPHON }

    void open(Kind kind);

    /** 看一眼这只音响的登记信息。 */
    void inspect(BlockPos speaker);

    static void connect(Devices next) { Holder.now = next; }
    static void use(Kind kind) { if (Holder.now != null) Holder.now.open(kind); }
    static void look(BlockPos pos) { if (Holder.now != null) Holder.now.inspect(pos); }

    final class Holder {
        private static Devices now;
        private Holder() {}
    }
}
