package dev.skychorus.server.station;

import dev.skychorus.SkyChorus;
import dev.skychorus.common.content.SkyContent;
import dev.skychorus.common.protocol.Payloads;
import dev.skychorus.common.protocol.Payloads.Limits;
import dev.skychorus.common.protocol.StationClock;
import dev.skychorus.common.protocol.StationNet;
import dev.skychorus.common.station.Action;
import dev.skychorus.common.station.Aim;
import dev.skychorus.common.station.Airwaves.Lead;
import dev.skychorus.common.station.Broadcast;
import dev.skychorus.common.station.Desk.Refusal;
import dev.skychorus.common.station.SongRef;
import dev.skychorus.common.station.Speaker;
import dev.skychorus.common.station.Spot;
import dev.skychorus.common.station.Target;
import dev.skychorus.server.library.LibraryServer;
import dev.skychorus.server.library.Track;
import java.util.ArrayDeque;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import java.util.function.Predicate;
import net.minecraft.core.BlockPos;
import net.minecraft.network.chat.Component;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.level.ChunkPos;
import net.neoforged.bus.api.IEventBus;
import net.neoforged.neoforge.event.RegisterCommandsEvent;
import net.neoforged.neoforge.event.entity.player.PlayerEvent;
import net.neoforged.neoforge.event.level.ChunkEvent;
import net.neoforged.neoforge.event.level.LevelEvent;
import net.neoforged.neoforge.event.server.ServerAboutToStartEvent;
import net.neoforged.neoforge.event.server.ServerStoppedEvent;
import net.neoforged.neoforge.event.tick.ServerTickEvent;

/** 世界电台的服务端一侧，单人世界的集成服务端也用它。除了时钟，全部在服务端主线程上运行。 */
public final class StationServer {
    /** 每隔多少刻看一次大家的权限有没有变。 */
    private static final int RIGHTS_EVERY = 20;

    /** 一个玩家能做什么，投稿的上限是多少。 */
    private record Rights(boolean control, boolean submit, boolean admin, Optional<Limits> limits) {
        static Rights of(ServerPlayer player) { return new Rights(LibraryServer.manages(player), LibraryServer.contributes(player), LibraryServer.owns(player), LibraryServer.limits()); }
    }

    /** 按歌单连着放的广播。有人换歌或停下，就不再继续。 */
    private record Programme(int session, ArrayDeque<String> rest) {}

    private static volatile StationClock clock = new StationClock(System.nanoTime());
    private static final Map<UUID, Rights> rights = new HashMap<>();
    /** 上次发给大家的是哪一版。换了世界就重新算。 */
    private static WorldStation announced;
    private static int revision, backed;
    private static Programme programme;

    private StationServer() {}

    public static void listen(IEventBus bus) {
        bus.addListener(ServerAboutToStartEvent.class, e -> {
            clock = new StationClock(System.nanoTime());
            announced = null;
            programme = null;
            backed = 0;
            rights.clear();
            LibraryServer.start(e.getServer());
        });
        bus.addListener(ServerStoppedEvent.class, e -> LibraryServer.stop());
        bus.addListener(ServerTickEvent.Post.class, e -> tick(e.getServer()));
        bus.addListener(PlayerEvent.PlayerLoggedInEvent.class, e -> {
            if (!(e.getEntity() instanceof ServerPlayer player)) return;
            LibraryServer.login(player);
            rights.put(player.getUUID(), Rights.of(player));
            StationNet.send(player, state(player));
        });
        bus.addListener(PlayerEvent.PlayerLoggedOutEvent.class, e -> {
            rights.remove(e.getEntity().getUUID());
            if (e.getEntity() instanceof ServerPlayer player) LibraryServer.logout(player);
        });
        bus.addListener(ChunkEvent.Load.class, StationServer::checkChunk);
        bus.addListener(LevelEvent.Save.class, e -> { if (e.getLevel() instanceof ServerLevel level && level == level.getServer().overworld()) backup(level.getServer()); });
        bus.addListener(RegisterCommandsEvent.class, e -> StationCommands.register(e.getDispatcher()));
    }

    // ---- 时钟

    /** 世界时钟。任何线程都能读。 */
    public static StationClock clock() { return clock; }
    static long now() { return Math.round(clock.at(System.nanoTime())); }

    /** 单人世界暂停时，由同一个程序里的客户端告诉它。开放给局域网以后游戏不会暂停。 */
    public static void hostPaused(boolean paused) { clock.pause(paused, System.nanoTime()); }

    /** 只有自己一个人时，按下就响。人多时多留些时间，好让大家一起出声。 */
    private static Lead lead(MinecraftServer server) { return server.getPlayerList().getPlayerCount() > 1 ? Lead.CROWD : Lead.ALONE; }

    // ---- 状态

    private static void tick(MinecraftServer server) {
        WorldStation station = WorldStation.of(server);
        advance(server, station);
        station.desk.air.sweep(now());
        if (server.getTickCount() % RIGHTS_EVERY == 0) checkRights(server);
        int next = station.desk.revision();
        if (announced != station || revision != next) {
            // 一刻里改了很多次也只发一份。
            announced = station;
            revision = next;
            LibraryServer.airing(station.desk.air.all());
            for (ServerPlayer player : server.getPlayerList().getPlayers()) StationNet.send(player, state(player));
        }
        LibraryServer.tick();
    }

    /** 谁的权限或上限变了，就把新的告诉谁。 */
    public static void checkRights(MinecraftServer server) {
        for (ServerPlayer player : server.getPlayerList().getPlayers()) {
            Rights next = Rights.of(player);
            if (next.equals(rights.put(player.getUUID(), next))) continue;
            LibraryServer.changed(player);
            server.getCommands().sendCommands(player);
            StationNet.send(player, state(player));
        }
    }

    private static Payloads.State state(ServerPlayer player) {
        WorldStation station = WorldStation.of(player.server);
        Rights r = Rights.of(player);
        return new Payloads.State(station.desk.book.snapshot(), station.desk.air.all(), r.control, r.submit, r.admin, r.limits);
    }

    // ---- 动作

    /** 收到一个动作。不合规矩的只回一句话。 */
    public static void act(ServerPlayer player, Action action) {
        String problem = !LibraryServer.manages(player) ? "forbidden" : apply(player, action);
        if (problem != null) StationNet.send(player, new Payloads.Note(Component.translatable("skychorus.refused." + problem), false));
    }

    private static String apply(ServerPlayer player, Action action) {
        if (action instanceof Action.Air a) {
            // 开播的是曲库里冻结的那一版，不信客户端自己写的内容。
            SongRef song = LibraryServer.resolve(player, a.song());
            if (song == null) return name(Refusal.NOT_SHARED);
            action = new Action.Air(a.target(), song, a.stars(), a.aim(), a.position());
        }
        return apply(player.server, action);
    }

    /** @return 没有生效的原因，正常时为 null */
    static String apply(MinecraftServer server, Action action) {
        Refusal refusal = WorldStation.of(server).desk.apply(action, now(), lead(server));
        return refusal == null ? null : name(refusal);
    }

    private static String name(Refusal refusal) { return refusal.name().toLowerCase(Locale.ROOT); }

    /** 收走符合条件的广播。 */
    public static void pull(MinecraftServer server, Predicate<Broadcast> which) { WorldStation.of(server).desk.air.stop(which); }

    static List<Broadcast> air(MinecraftServer server) { return WorldStation.of(server).desk.air.all(); }

    // ---- 歌单

    /** 对全服连着放一份歌单。 @return 有没有歌可放 */
    static boolean perform(MinecraftServer server, List<String> tracks) {
        programme = new Programme(0, new ArrayDeque<>(tracks));
        return next(server);
    }

    /** 这一首放完了就接下一首。 */
    private static void advance(MinecraftServer server, WorldStation station) {
        if (programme == null) return;
        Broadcast b = station.desk.air.all().stream().filter(x -> x.session() == programme.session).findFirst().orElse(null);
        if (b == null) programme = null;
        else if (!b.paused() && b.headAt(now()) >= b.song().durationMs()) next(server);
    }

    private static boolean next(MinecraftServer server) {
        LibraryServer library = LibraryServer.get();
        ArrayDeque<String> rest = programme.rest;
        while (library != null && !rest.isEmpty()) {
            Track track = library.library().track(rest.poll());
            if (track == null) continue;
            apply(server, new Action.Air(Target.world(), track.ref(), "", Aim.OWN, 0));
            programme = new Programme(air(server).getLast().session(), rest);
            return true;
        }
        programme = null;
        return false;
    }

    // ---- 音响

    /** 音响方块放下时调用。 */
    public static void placed(ServerLevel level, BlockPos pos) {
        Speaker speaker = WorldStation.of(level.getServer()).desk.book.register(spot(level, pos));
        if (speaker == null) SkyChorus.LOG.warn("[SkyChorus] 世界音响总表满了，{} 的音响没有登记", pos.toShortString());
    }

    /** 音响方块消失时调用，不管是被谁拆的。 */
    public static void removed(ServerLevel level, BlockPos pos) { WorldStation.of(level.getServer()).desk.book.unregister(spot(level, pos)); }

    private static Spot spot(ServerLevel level, BlockPos pos) {
        return new Spot(level.dimension().location().toString(), pos.getX(), pos.getY(), pos.getZ());
    }

    /** 用别的工具改过存档时，总表里可能留着已经不在的音响。区块载入后核对一次。 */
    private static void checkChunk(ChunkEvent.Load event) {
        if (!(event.getLevel() instanceof ServerLevel level) || event.isNewChunk()) return;
        ChunkPos chunk = event.getChunk().getPos();
        String dimension = level.dimension().location().toString();
        List<Spot> here = WorldStation.of(level.getServer()).desk.book.speakers().stream().map(Speaker::spot)
                .filter(s -> s.dimension().equals(dimension) && s.x() >> 4 == chunk.x && s.z() >> 4 == chunk.z).toList();
        for (Spot s : here) {
            if (event.getChunk().getBlockState(new BlockPos(s.x(), s.y(), s.z())).is(SkyContent.SPEAKER)) continue;
            WorldStation.of(level.getServer()).desk.book.unregister(s);
            SkyChorus.LOG.info("[SkyChorus] {} {} {} 的音响已经不在，从总表里去掉", s.x(), s.y(), s.z());
        }
    }

    private static void backup(MinecraftServer server) {
        WorldStation station = WorldStation.of(server);
        if (backed == station.desk.book.revision()) return;
        backed = station.desk.book.revision();
        String name = server.getWorldData().getLevelName().replaceAll("[^\\p{L}\\p{N}_-]", "_");
        LibraryServer.backup((name.length() > 40 ? name.substring(0, 40) : name) + "-" + station.world(), station.desk.book.snapshot());
    }
}
