package dev.skychorus.client;

import dev.skychorus.SkyChorus;
import dev.skychorus.client.audio.Inbox;
import dev.skychorus.client.audio.MusicDuck;
import dev.skychorus.client.audio.SongPlayer;
import dev.skychorus.client.audio.Speakers;
import dev.skychorus.client.compat.NetMusicPlayers;
import dev.skychorus.client.config.Config;
import dev.skychorus.client.debug.ConfigCommands;
import dev.skychorus.client.debug.LyricCommands;
import dev.skychorus.client.debug.OnlineCommands;
import dev.skychorus.client.debug.SkyCommands;
import dev.skychorus.client.debug.SongCommands;
import dev.skychorus.client.debug.SpeakerCommands;
import dev.skychorus.client.depot.Depot;
import dev.skychorus.client.desktop.Desktop;
import dev.skychorus.client.gui.DeviceScreens;
import dev.skychorus.client.gui.FetchLayer;
import dev.skychorus.client.gui.Studio;
import dev.skychorus.client.lyrics.LrcLib;
import dev.skychorus.client.lyrics.LyricStore;
import dev.skychorus.client.lyrics.NetEaseLyrics;
import dev.skychorus.client.online.NetEase;
import dev.skychorus.client.online.Online;
import dev.skychorus.client.online.OnlineCache;
import dev.skychorus.client.online.Web;
import dev.skychorus.client.play.Lyricist;
import dev.skychorus.client.play.Program;
import dev.skychorus.client.play.Stage;
import dev.skychorus.client.sky.SkyRenderer;
import dev.skychorus.client.sky.SubtitleLayer;
import dev.skychorus.client.station.StationClient;
import dev.skychorus.common.Told;
import dev.skychorus.common.compat.NetMusic;
import dev.skychorus.common.content.Devices;
import dev.skychorus.common.protocol.Clock;
import dev.skychorus.common.protocol.Line;
import dev.skychorus.common.protocol.Payloads;
import dev.skychorus.common.protocol.StationNet;
import dev.skychorus.common.protocol.Transfer;
import dev.skychorus.server.station.StationServer;
import java.nio.file.Path;
import java.util.List;
import net.minecraft.Util;
import net.minecraft.client.Camera;
import net.minecraft.client.Minecraft;
import net.minecraft.client.multiplayer.ClientPacketListener;
import net.minecraft.client.multiplayer.resolver.ServerAddress;
import net.minecraft.network.chat.Component;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.sounds.SoundSource;
import net.neoforged.api.distmarker.Dist;
import net.neoforged.bus.api.IEventBus;
import net.neoforged.fml.common.Mod;
import net.neoforged.fml.loading.FMLPaths;
import net.neoforged.neoforge.client.event.ClientPlayerNetworkEvent;
import net.neoforged.neoforge.client.event.ClientTickEvent;
import net.neoforged.neoforge.client.event.RegisterClientCommandsEvent;
import net.neoforged.neoforge.client.event.RegisterClientReloadListenersEvent;
import net.neoforged.neoforge.client.event.RegisterGuiLayersEvent;
import net.neoforged.neoforge.client.event.RenderFrameEvent;
import net.neoforged.neoforge.client.event.RenderLevelStageEvent;
import net.neoforged.neoforge.client.event.sound.PlayStreamingSourceEvent;
import net.neoforged.neoforge.client.gui.VanillaGuiLayers;
import net.neoforged.neoforge.common.NeoForge;
import net.neoforged.neoforge.event.GameShuttingDownEvent;

/** 仅由物理客户端加载。专用服务器不会解析这个类。 */
@Mod(value = SkyChorus.ID, dist = Dist.CLIENT)
public final class SkyChorusClient {
    private final Path game = FMLPaths.GAMEDIR.get();
    private final Config config = new Config(game);
    private final SongPlayer songs = new SongPlayer(config);
    private final Speakers speakers = new Speakers(config);
    private final StationClient station = new StationClient();
    private final MusicDuck duck = new MusicDuck();
    private final Inbox inbox = new Inbox(game, System.getProperty("skychorus.inbox"));
    private final Depot depot = new Depot(game, inbox, config, Util.ioPool());
    private final Desktop desktop = new Desktop(config);
    private final NetMusicPlayers discs = new NetMusicPlayers(config);
    private final Program program = new Program(songs, desktop, discs);
    private final Web web = new Web();
    private final Online online = new Online(new OnlineCache(game), config, web, Minecraft.getInstance());
    private final Stage stage;

    public SkyChorusClient(IEventBus modBus) {
        var sky = new SkyRenderer(program, config);
        var words = new Lyricist(program, config, new LyricStore(game), List.of(new NetEaseLyrics(new NetEase(web)), new LrcLib()));
        stage = new Stage(songs, desktop, discs, program, sky, speakers, station, inbox, depot, online, words, config.playMode::get);
        var screens = new DeviceScreens(new Studio(config, songs, program, sky, stage, words, station, depot, desktop, online));
        Devices.connect(screens);
        StationNet.client(receiver(screens));

        var skyCommands = new SkyCommands(sky, songs, program, stage);
        var songCommands = new SongCommands(stage, songs, config, game);
        var lyricCommands = new LyricCommands(program, config, words);
        var configCommands = new ConfigCommands(config, sky);
        var onlineCommands = new OnlineCommands(stage, online, desktop, game);
        var speakerCommands = new SpeakerCommands(speakers, songs, config);
        modBus.addListener(RegisterClientReloadListenersEvent.class, e -> e.registerReloadListener(sky));
        modBus.addListener(RegisterGuiLayersEvent.class, e -> e.registerBelow(VanillaGuiLayers.CHAT,
                ResourceLocation.fromNamespaceAndPath(SkyChorus.ID, "subtitle"), new SubtitleLayer(sky)));
        modBus.addListener(RegisterGuiLayersEvent.class, e -> e.registerAbove(VanillaGuiLayers.CHAT,
                ResourceLocation.fromNamespaceAndPath(SkyChorus.ID, "fetch"), new FetchLayer(() -> depot.progress() != null ? depot.progress() : online.progress())));
        NeoForge.EVENT_BUS.addListener(RenderFrameEvent.Pre.class, e -> {
            followGame();
            sky.frameStart(e);
        });
        NeoForge.EVENT_BUS.addListener(RenderLevelStageEvent.class, sky::stage);
        NeoForge.EVENT_BUS.addListener(ClientTickEvent.Post.class, e -> tick());
        if (NetMusic.present()) NeoForge.EVENT_BUS.addListener(PlayStreamingSourceEvent.class, discs::started);
        NeoForge.EVENT_BUS.addListener(ClientPlayerNetworkEvent.LoggingOut.class, e -> {
            station.leave();
            stage.leave();
            sky.leave();
            speakers.leave();
            duck.restore();
        });
        NeoForge.EVENT_BUS.addListener(GameShuttingDownEvent.class, e -> {
            stage.leave();
            duck.restore();
        });
        NeoForge.EVENT_BUS.addListener(RegisterClientCommandsEvent.class, e -> {
            skyCommands.register(e.getDispatcher());
            songCommands.register(e.getDispatcher());
            lyricCommands.register(e.getDispatcher());
            configCommands.register(e.getDispatcher());
            speakerCommands.register(e.getDispatcher());
            onlineCommands.register(e.getDispatcher());
        });
    }

    /** 服务端发来的消息各交给谁。 */
    private StationNet.Client receiver(DeviceScreens screens) {
        return new StationNet.Client() {
            @Override
            public void welcome(Payloads.Welcome w) {
                Minecraft mc = Minecraft.getInstance();
                ClientPacketListener connection = mc.getConnection();
                if (connection == null) return;
                boolean local = mc.hasSingleplayerServer();
                String host = local || mc.getCurrentServer() == null ? "local" : ServerAddress.parseString(mc.getCurrentServer().ip).getHost();
                depot.join(host, w.server(), local, w.mirror(), w.purge(), line(connection));
                station.join(local, w.limits(), connection.hasChannel(Payloads.Upload.TYPE), connection.hasChannel(Payloads.Burn.TYPE));
            }

            @Override
            public void state(Payloads.State state) {
                station.accept(state);
                speakers.book(state.book());
            }

            @Override public void shelf(Payloads.Shelf shelf) { station.shelf(shelf.catalog()); }
            @Override public void purge(Payloads.Purge purge) { depot.purge(purge.hashes()); }
            @Override public void note(Payloads.Note note) { screens.tell(note.text(), note.keep()); }
            @Override public void pong(Clock.Pong pong, long received) { station.pong(pong, received); }
            @Override public void transfer(Transfer message) { depot.receive(message); }
            @Override public void upload(Payloads.Upload receipt) { depot.receipt(receipt); }
        };
    }

    private static Line line(ClientPacketListener connection) {
        return new Line() {
            @Override public boolean open() { return connection.getConnection().isConnected(); }
            @Override public boolean writable() { return connection.getConnection().channel().isWritable(); }
            @Override public void send(CustomPacketPayload payload) { connection.send(payload); }
        };
    }

    /** 播放器有自己的音频设备，单人暂停、主音量和所选设备要在这里告诉它。 */
    private void followGame() {
        Minecraft mc = Minecraft.getInstance();
        // F3+T 的进度条也会让单人游戏暂停，那时歌要接着放。停在暂停菜单一类界面时才跟着停。
        boolean paused = mc.isPaused() && mc.screen != null && mc.screen.isPauseScreen();
        // 集成服务端和这里共用一个世界时钟，一起停一起走。
        if (mc.hasSingleplayerServer()) StationServer.hostPaused(paused);
        station.advance(System.nanoTime());
        String failure = songs.tick(paused, mc.options.getSoundSourceVolume(SoundSource.MASTER),
                mc.options.soundDevice().get());
        stage.frame();
        Camera ear = mc.gameRenderer.getMainCamera();
        if (mc.level != null && ear.isInitialized()) {
            songs.field(speakers.field(mc.level, ear.getPosition(), ear.getYRot(), songs.field().voices()));
        }
        if (failure != null) mc.gui.getChat().addMessage(Component.literal(Told.say("play.broken", failure)));
    }

    private void tick() {
        Minecraft mc = Minecraft.getInstance();
        Camera ear = mc.gameRenderer.getMainCamera();
        if (mc.level != null && ear.isInitialized()) speakers.tick(mc.level, ear.getPosition());
        desktop.tick(mc.level != null);
        discs.tick(program.vacant());
        if (mc.level != null) stage.tick();
        // 停止、暂停、放完或关掉这一项，都会回到原来的音量。电脑播放器和唱片机在放歌时也让一让。
        duck.tick(config.duck.get() && (songs.sounding() || stage.outside() && stage.minePlaying()) ? config.duckTo.part() : 1);
    }
}
