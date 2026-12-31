package dev.skychorus;

import dev.skychorus.common.content.SkyContent;
import dev.skychorus.common.protocol.StationNet;
import dev.skychorus.server.station.StationServer;
import net.neoforged.bus.api.IEventBus;
import net.neoforged.fml.common.Mod;
import net.neoforged.neoforge.common.NeoForge;
import net.neoforged.neoforge.network.event.RegisterPayloadHandlersEvent;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/** 公共入口。不引用任何客户端类，专用服务器只加载这个入口。 */
@Mod(SkyChorus.ID)
public final class SkyChorus {
    public static final String ID = "skychorus";
    public static final Logger LOG = LoggerFactory.getLogger(ID);

    public SkyChorus(IEventBus modBus) {
        SkyContent.register(modBus);
        modBus.addListener(RegisterPayloadHandlersEvent.class, StationNet::register);
        StationServer.listen(NeoForge.EVENT_BUS);
        LOG.info("[SkyChorus] M03 common entry initialized");
    }
}
