package dev.skychorus.client.gui;

import dev.skychorus.common.content.Devices;
import dev.skychorus.common.station.Speaker;
import dev.skychorus.common.station.Spot;
import net.minecraft.client.Minecraft;
import net.minecraft.core.BlockPos;
import net.minecraft.network.chat.Component;

/** 把道具和方块的动作接到界面上。 */
public final class DeviceScreens implements Devices {
    private final Studio studio;

    public DeviceScreens(Studio studio) { this.studio = studio; }

    @Override
    public void open(Kind kind) {
        Minecraft.getInstance().setScreen(switch (kind) {
            case WALKMAN -> new WalkmanScreen(studio);
            case FLICKER -> new FlickerScreen(studio);
            case SOPHON -> new SophonScreen(studio);
        });
    }

    /** 服务端的一句答复。正开着界面就写在状态行，否则写进聊天栏。 */
    public void tell(Component text, boolean keep) {
        var mc = Minecraft.getInstance();
        if (mc.screen instanceof DeviceScreen screen) screen.note(text.getString(), Ui.TEXT);
        if (keep || !(mc.screen instanceof DeviceScreen)) mc.gui.getChat().addMessage(Component.literal("[SkyChorus] ").append(text));
    }

    @Override
    public void inspect(BlockPos pos) {
        var mc = Minecraft.getInstance();
        Speaker s = studio.station().at(new Spot(mc.level.dimension().location().toString(), pos.getX(), pos.getY(), pos.getZ()));
        mc.gui.setOverlayMessage(s == null ? DeviceScreen.tr("speaker.unknown") : DeviceScreen.tr(s.enabled() ? "speaker.on" : "speaker.off",
                SophonScreen.name(s), s.group().isEmpty() ? DeviceScreen.tr("sophon.loose") : Component.literal(s.group()), s.range()), false);
    }
}
