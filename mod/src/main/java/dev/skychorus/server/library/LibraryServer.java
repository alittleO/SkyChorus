package dev.skychorus.server.library;

import dev.skychorus.SkyChorus;
import dev.skychorus.common.Told;
import dev.skychorus.common.library.Catalog;
import dev.skychorus.common.library.Catalog.Entry;
import dev.skychorus.common.library.Catalog.Paper;
import dev.skychorus.common.library.Catalog.Stage;
import dev.skychorus.common.library.LibraryAction;
import dev.skychorus.common.protocol.Courier;
import dev.skychorus.common.protocol.Fetcher;
import dev.skychorus.common.protocol.Line;
import dev.skychorus.common.protocol.Payloads;
import dev.skychorus.common.protocol.Payloads.Limits;
import dev.skychorus.common.protocol.StationNet;
import dev.skychorus.common.protocol.Transfer;
import dev.skychorus.common.song.Song;
import dev.skychorus.common.station.Broadcast;
import dev.skychorus.common.station.Part;
import dev.skychorus.common.station.Sheet;
import dev.skychorus.common.station.SongRef;
import dev.skychorus.common.station.SpeakerBook;
import dev.skychorus.server.library.Submissions.Held;
import dev.skychorus.server.station.StationServer;
import java.io.IOException;
import java.nio.file.Path;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.Callable;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.TimeUnit;
import java.util.function.Consumer;
import java.util.stream.Collectors;
import net.minecraft.network.chat.Component;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerPlayer;

/**
 * 公共曲库的服务端一侧，单人世界的集成服务端也用它。请求在主线程上检查权限，读写磁盘交给曲库线程，
 * 传歌交给传输线程，主线程和区块同步都不等它们。
 */
public final class LibraryServer {
    private static final int OPERATOR = 2;
    /** 一次最多列出多少份待审核的稿子。 */
    private static final int MOST_PENDING = 100;
    private static volatile LibraryServer running;

    /** 一个在线的玩家。fetcher 收他投的稿。 */
    private static final class Guest {
        final Fetcher fetcher;
        final Map<String, List<CompletableFuture<Path>>> uploads = new HashMap<>();
        /** 正在看曲库时是搜索的字，没有看时为 null。 */
        String search;
        /** 该重新发一份曲库给他了。 */
        boolean stale;

        Guest(Fetcher fetcher) { this.fetcher = fetcher; }
    }

    private final MinecraftServer server;
    private final ServerFolder folder;
    private final Library library;
    private final Submissions submissions;
    private final Playlists playlists;
    private final ServerInbox inbox;
    private final Courier courier;
    private final ExecutorService archive = Executors.newSingleThreadExecutor(thread("library"));
    private final ScheduledExecutorService transfers = Executors.newSingleThreadScheduledExecutor(thread("transfer"));
    private final Map<UUID, Guest> guests = new ConcurrentHashMap<>();
    /** 房主自己收件箱里、这次开播用到的文件。只在本机同一个程序里登记，离开世界就忘掉。 */
    private final Map<String, Path> lent = new ConcurrentHashMap<>();
    private volatile ServerConfig config;
    private volatile Set<String> airing = Set.of();
    private volatile Set<UUID> managers = Set.of();
    private volatile List<String> waiting = List.of();
    private boolean created;

    private LibraryServer(MinecraftServer server, ServerFolder folder) throws IOException {
        this.server = server;
        this.folder = folder;
        config = ServerConfig.load(folder);
        library = new Library(folder);
        submissions = new Submissions(folder, library);
        playlists = new Playlists(folder);
        inbox = new ServerInbox(folder);
        library.load();
        submissions.load();
        playlists.load();
        courier = new Courier(transfers, this::find, config.speed().totalKiB() * 1024.0, config.speed().eachKiB() * 1024.0);
    }

    private static java.util.concurrent.ThreadFactory thread(String name) {
        return Thread.ofPlatform().name("SkyChorus server " + name).daemon().priority(Thread.NORM_PRIORITY - 1).factory();
    }

    // ---- 开关

    public static void start(MinecraftServer server) {
        ServerFolder folder = ServerFolder.of(server.getServerDirectory(), System.getProperty("skychorus.server"));
        try {
            var next = new LibraryServer(server, folder);
            // 单人世界里不一定用得上，等有人来或真的要存东西时再建目录。
            if (server.isDedicatedServer()) next.create();
            running = next;
            SkyChorus.LOG.info("[SkyChorus] 公共曲库 {} 首，{}", next.library.tracks().size(), folder.root().toAbsolutePath());
        } catch (IOException e) {
            SkyChorus.LOG.error("[SkyChorus] 公共曲库打不开，这次不能开播和投稿", e);
        }
    }

    public static void stop() {
        LibraryServer s = running;
        running = null;
        if (s == null) return;
        s.guests.values().forEach(g -> g.fetcher.close());
        s.transfers.shutdown();
        s.archive.shutdown();
        try {
            // 正在写的那一份写完再走。
            s.archive.awaitTermination(10, TimeUnit.SECONDS);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        }
    }

    /** 没有在运行，或打不开时为 null。 */
    public static LibraryServer get() { return running; }

    private void create() throws IOException {
        if (created) return;
        folder.create();
        config.save(folder);
        created = true;
    }

    // ---- 权限

    /** 世界广播会让所有人听见，审核也要慎重。单人世界的主人、管理员和名单上的台长才行。 */
    public static boolean manages(ServerPlayer player) {
        LibraryServer s = running;
        return owns(player) || s != null && s.config.managers().containsKey(player.getUUID());
    }

    /** 能任命台长的人。 */
    public static boolean owns(ServerPlayer player) { return player.server.isSingleplayerOwner(player.getGameProfile()) || player.hasPermissions(OPERATOR); }

    /** 投稿的上限。曲库没有打开时为空。 */
    public static Optional<Limits> limits() {
        LibraryServer s = running;
        return s == null ? Optional.empty() : Optional.of(s.config.quota().limits());
    }

    public static boolean contributes(ServerPlayer player) {
        LibraryServer s = running;
        return s != null && (manages(player) || s.config.open() || s.config.contributors().containsKey(player.getUUID()));
    }

    // ---- 玩家来去

    public static void login(ServerPlayer player) {
        LibraryServer s = running;
        if (s == null || !StationNet.known(player)) return;
        s.guests.put(player.getUUID(), new Guest(new Fetcher(s.transfers, line(player))));
        s.know(player);
        s.archive(() -> {
            if (!player.server.isSingleplayerOwner(player.getGameProfile())) s.create();
            return s.submissions.results(player.getUUID());
        }, results -> results.forEach(p -> s.result(player, p)),
                reason -> SkyChorus.LOG.warn("[SkyChorus] {}", reason));
        StationNet.send(player, new Payloads.Welcome(s.config.id(), s.config.mirror(), s.config.quota().limits(), s.library.gone()));
    }

    public static void logout(ServerPlayer player) {
        LibraryServer s = running;
        if (s == null) return;
        s.courier.leave(player.getUUID());
        Guest guest = s.guests.remove(player.getUUID());
        if (guest != null) guest.fetcher.close();
    }

    /** 传输线程按这份名单放行待审核的内容。 */
    private void know(ServerPlayer player) {
        Set<UUID> next = new HashSet<>(managers);
        if (manages(player) ? next.add(player.getUUID()) : next.remove(player.getUUID())) managers = Set.copyOf(next);
    }

    /** 权限变了。 */
    public static void changed(ServerPlayer player) {
        LibraryServer s = running;
        Guest guest = s == null ? null : s.guests.get(player.getUUID());
        if (guest == null) return;
        s.know(player);
        guest.stale = guest.search != null;
    }

    // ---- 传歌

    private static Line line(ServerPlayer player) {
        return new Line() {
            @Override public boolean open() { return player.connection.getConnection().isConnected(); }
            @Override public boolean writable() { return player.connection.getConnection().channel().isWritable(); }
            @Override public void send(CustomPacketPayload payload) { player.connection.send(payload); }
        };
    }

    /** 在网络线程上调用。 */
    public static void transfer(ServerPlayer player, Transfer message) {
        LibraryServer s = running;
        if (s == null) return;
        boolean asked = message instanceof Transfer.Fetch || message instanceof Transfer.Ack || message instanceof Transfer.Stop stop && !stop.refused();
        if (asked) {
            s.courier.receive(player.getUUID(), line(player), message);
        } else {
            Guest guest = s.guests.get(player.getUUID());
            if (guest != null) guest.fetcher.receive(message);
        }
    }

    /** 正在广播的内容谁都能取，其余只给审核和开播的人。 */
    private Path find(UUID who, String hash) {
        boolean manager = managers.contains(who);
        if (!manager && !airing.contains(hash)) return null;
        Path file = lent.getOrDefault(hash, library.find(hash));
        return file == null && manager ? submissions.find(hash) : file;
    }

    /** 同一台电脑上的客户端直接用原文件，不必再传一遍。没有时为 null。 */
    public static Path local(String hash) {
        LibraryServer s = running;
        if (s == null) return null;
        Path file = s.lent.getOrDefault(hash, s.library.find(hash));
        return file == null ? s.submissions.find(hash) : file;
    }

    /** 房主要放自己收件箱里的歌。登记以后，同在这个世界里的人才取得到。 */
    public static void lend(Map<String, Path> files) {
        LibraryServer s = running;
        if (s != null) s.lent.putAll(files);
    }

    /** 开播前说清楚现在放的是哪些。放行名单要先于消息更新。 */
    public static void airing(List<Broadcast> air) {
        LibraryServer s = running;
        if (s != null) s.airing = air.stream().flatMap(b -> b.song().parts().stream()).map(Part::hash).collect(Collectors.toUnmodifiableSet());
    }

    /** 把点的歌换成可以开播的冻结版本。大家取不到这首歌时为 null。 */
    public static SongRef resolve(ServerPlayer player, SongRef song) {
        LibraryServer s = running;
        if (s == null) return null;
        if (!song.track().isEmpty()) {
            Track track = s.library.track(song.track());
            return track == null ? null : track.ref();
        }
        if (player.server.isSingleplayerOwner(player.getGameProfile()) && s.lent.containsKey(song.hash())) {
            Sheet all = song.sheet();
            return new SongRef(song.hash(), song.file(), song.title(), song.durationMs(), song.size(), "", 0,
                    new Sheet(s.shared(all.lyrics()), s.shared(all.translation()), s.shared(all.show()), s.shared(all.cover())));
        }
        Track track = s.library.recording(song.hash());
        return track == null ? null : track.ref();
    }

    private Part shared(Part part) { return lent.containsKey(part.hash()) ? part : Part.NONE; }

    // ---- 请求

    public static void ask(ServerPlayer player, LibraryAction action) {
        LibraryServer s = running;
        if (s != null) s.handle(player, action);
    }

    private void handle(ServerPlayer player, LibraryAction action) {
        Consumer<Component> say = text -> tell(player, text);
        Guest guest = guests.get(player.getUUID());
        if (guest == null) return;
        boolean allowed = switch (action) {
            case LibraryAction.Browse b -> true;
            case LibraryAction.Submit s -> contributes(player);
            case LibraryAction.Withdraw w -> {
                Held held = submissions.get(w.submission());
                yield manages(player) || held != null && held.owner().equals(player.getUUID());
            }
            case LibraryAction.Limit l -> owns(player);
            default -> manages(player);
        };
        if (!allowed) {
            if (action instanceof LibraryAction.Submit request) receipt(player, request, null);
            say.accept(note("forbidden"));
            return;
        }
        switch (action) {
            case LibraryAction.Browse b -> {
                guest.search = b.search().strip().toLowerCase(Locale.ROOT);
                if (manages(player)) scan(() -> guest.stale = true);
                else guest.stale = true;
            }
            case LibraryAction.Submit s -> submit(player, guest, s, say);
            case LibraryAction.Withdraw w -> withdraw(w.submission(), say);
            case LibraryAction.Approve a -> approve(a.submission(), say);
            case LibraryAction.Reject r -> reject(r.submission(), r.reason(), say);
            case LibraryAction.Publish p -> publish(p.file(), say);
            case LibraryAction.Retire r -> retire(r.track(), say);
            case LibraryAction.Limit l -> limit(l.songMiB(), say);
        }
    }

    /** 只有支持回执的客户端才收这条消息，旧版仍使用原来的传输协议。 */
    private static void receipt(ServerPlayer player, LibraryAction.Submit request, Held held) {
        if (request.ticket() == 0 || !player.connection.hasChannel(Payloads.Upload.TYPE)) return;
        StationNet.send(player, new Payloads.Upload(request.ticket(),
                held == null ? "" : held.paper().id(), held == null || held.paper().wordsOnly()));
    }

    private void submit(ServerPlayer player, Guest guest, LibraryAction.Submit request, Consumer<Component> say) {
        archive(() -> {
            create();
            // 只看登记的网址在不在名单上，服务端自己从不去取。
            config.admit(request.source());
            return submissions.open(player.getUUID(), player.getGameProfile().getName(), request, config.quota());
        }, held -> {
            String id = held.paper().id();
            if (guests.get(player.getUUID()) != guest || !contributes(player)) {
                if (guests.get(player.getUUID()) == guest) {
                    receipt(player, request, null);
                    say.accept(note("forbidden"));
                }
                drop(id, () -> {});
                return;
            }
            // 先确认受理和所需范围，随后传输线程才可以发取件请求。
            receipt(player, request, held);
            var parts = held.wanted().stream().map(p -> guest.fetcher.fetch(p, submissions.home(id), got -> {})).toList();
            guest.uploads.put(id, parts);
            refresh();
            CompletableFuture.allOf(parts.toArray(CompletableFuture[]::new)).whenComplete((all, error) -> server.execute(() -> {
                // 撤回时已经移走这份记录并安排清理，迟到的回调不能再审核或重复删除。
                boolean withdrawn = guest.uploads.remove(id) == null;
                if (guests.get(player.getUUID()) == guest) receipt(player, request, null);
                if (withdrawn) return;
                if (error != null) {
                    // 自己撤回的不必再说。
                    if (submissions.get(id) == null) return;
                    say.accept(note("broken", held.paper().song().title()));
                    drop(id, () -> {});
                    return;
                }
                archive(() -> submissions.received(id, config.quota()), done -> {
                    String title = done.paper().song().title();
                    if (done.paper().stage() == Stage.PENDING) {
                        say.accept(note("received", title));
                        for (ServerPlayer p : server.getPlayerList().getPlayers()) if (p != player && manages(p)) tell(p, note("arrived", done.paper().by(), title));
                    } else {
                        announce(done);
                    }
                    refresh();
                }, reason -> say.accept(failed(reason)));
            }));
        }, reason -> {
            if (guests.get(player.getUUID()) != guest) return;
            receipt(player, request, null);
            say.accept(failed(reason));
        });
    }

    public void withdraw(String id, Consumer<Component> say) {
        for (Guest guest : guests.values()) {
            var uploads = guest.uploads.remove(id);
            if (uploads != null) uploads.forEach(f -> f.cancel(false));
        }
        drop(id, () -> say.accept(note("withdrawn")));
    }

    /** 先等传输线程把手上的文件关掉，再删目录。 */
    private void drop(String id, Runnable then) {
        transfers.execute(() -> archive(() -> {
            submissions.withdraw(id);
            return id;
        }, done -> {
            then.run();
            refresh();
        }, reason -> SkyChorus.LOG.warn("[SkyChorus] 稿子没有清掉，{}", reason)));
    }

    public void approve(String id, Consumer<Component> say) {
        archive(() -> {
            create();
            return submissions.approve(id);
        }, outcome -> {
            announce(submissions.get(id));
            say.accept(note(outcome.kind() == Library.Kind.NEW ? "published.new" : outcome.kind() == Library.Kind.WORDS ? "published.words" : "published.same",
                    outcome.track().title(), outcome.track().id()));
            refresh();
        }, reason -> say.accept(failed(reason)));
    }

    public void reject(String id, String reason, Consumer<Component> say) {
        archive(() -> submissions.reject(id, reason), held -> {
            say.accept(note("returned", held.paper().song().title()));
            announce(held);
            refresh();
        }, problem -> say.accept(failed(problem)));
    }

    /** 投稿人在线就直接告诉他，不在就等他下次来。 */
    private void announce(Held held) {
        ServerPlayer player = held == null ? null : server.getPlayerList().getPlayer(held.owner());
        if (player == null) return;
        archive(() -> submissions.results(held.owner()), results -> {
            results.forEach(p -> result(player, p));
            refresh();
        }, reason -> SkyChorus.LOG.warn("[SkyChorus] {}", reason));
    }

    /** 发布 server/inbox 里的一首。 */
    public void publish(String file, Consumer<Component> say) {
        archive(() -> {
            create();
            Song song = inbox.get(file);
            var outcome = library.publish(song, "", "", "", "inbox");
            inbox.published(song);
            waiting = inbox.waiting().stream().map(Song::file).toList();
            return outcome;
        }, outcome -> {
            say.accept(note(outcome.kind() == Library.Kind.NEW ? "published.new" : outcome.kind() == Library.Kind.WORDS ? "published.words" : "published.same",
                    outcome.track().title(), outcome.track().id()));
            refresh();
        }, reason -> say.accept(failed(Told.tr("store.file", file, reason))));
    }

    /** 重新看一遍 server/inbox。 */
    public void scan(Runnable then) {
        archive(() -> inbox.waiting().stream().map(Song::file).toList(), files -> {
            waiting = files;
            then.run();
        }, reason -> SkyChorus.LOG.warn("[SkyChorus] server/inbox 读不了，{}", reason));
    }

    /** 下架：停掉正在放它的广播，不再分发，并请每个客户端清理缓存。 */
    public void retire(String id, Consumer<Component> say) {
        Track track = library.track(id);
        archive(() -> {
            List<String> gone = library.retire(id);
            playlists.forget(id);
            return gone;
        }, gone -> {
            StationServer.pull(server, b -> b.song().track().equals(id) || gone.contains(b.song().hash()));
            courier.revoke(gone);
            for (ServerPlayer player : server.getPlayerList().getPlayers()) StationNet.send(player, new Payloads.Purge(gone));
            say.accept(note("retired", track.title()));
            refresh();
        }, reason -> say.accept(failed(reason)));
    }

    /** 改设置，同时写盘。 */
    public void configure(java.util.function.UnaryOperator<ServerConfig> change, Consumer<Component> say, Component done) {
        archive(() -> {
            create();
            ServerConfig next = change.apply(config);
            next.save(folder);
            config = next;
            return next;
        }, next -> {
            // 放行的网站写在名单里一起发，正开着界面的人也要跟着变。
            refresh();
            say.accept(done);
        }, reason -> say.accept(failed(reason)));
    }

    /** 改单曲上限，马上让每个人知道新的数字。已经收下的稿子不受影响。 */
    private void limit(int songMiB, Consumer<Component> say) {
        int mib = Math.clamp(songMiB, Limits.MIN_SONG, Limits.MAX_SONG);
        configure(s -> s.limit(mib), text -> {
            StationServer.checkRights(server);
            say.accept(text);
        }, note("limit", mib));
    }

    /** 改歌单。 */
    public void edit(Edit change, Consumer<Component> say, Component done) {
        archive(() -> {
            create();
            change.run(playlists);
            return playlists;
        }, lists -> say.accept(done), reason -> say.accept(failed(reason)));
    }

    public interface Edit { void run(Playlists lists) throws IOException; }

    /** 音响的位置、名字和分组另存一份给人看和备份，按存档和维度分开。 */
    public static void backup(String world, SpeakerBook.Snapshot book) {
        LibraryServer s = running;
        if (s == null || !s.created) return;
        s.archive(() -> {
            for (String dimension : book.speakers().stream().map(x -> x.spot().dimension()).distinct().toList()) {
                var part = new SpeakerBook.Snapshot(book.nextId(), book.common(), book.groups(), book.speakers().stream().filter(x -> x.spot().dimension().equals(dimension)).toList());
                ServerFolder.write(s.folder.stations().resolve(world).resolve(dimension.replaceAll("[^a-z0-9._-]", "_") + ".json"), SpeakerBook.Snapshot.CODEC, part);
            }
            return book;
        }, done -> {}, reason -> SkyChorus.LOG.warn("[SkyChorus] 音响设置没有备份成，{}", reason));
    }

    // ---- 给命令和界面看的

    public Library library() { return library; }
    public Submissions submissions() { return submissions; }
    public Playlists playlists() { return playlists; }
    public ServerConfig config() { return config; }
    public List<String> waiting() { return waiting; }

    /** 正在看曲库的人都该换新的了。 */
    private void refresh() { guests.values().forEach(g -> g.stale = g.search != null); }

    /** 每个服务端刻走一次。一刻里变了很多次也只发一份。 */
    public static void tick() {
        LibraryServer s = running;
        if (s == null) return;
        s.guests.forEach((id, guest) -> {
            ServerPlayer player = guest.stale ? s.server.getPlayerList().getPlayer(id) : null;
            if (player == null) return;
            guest.stale = false;
            StationNet.send(player, new Payloads.Shelf(s.catalog(player, guest.search)));
        });
    }

    private Catalog catalog(ServerPlayer player, String search) {
        boolean manager = manages(player);
        List<Paper> mine = submissions.all().stream().filter(h -> h.owner().equals(player.getUUID())).map(Held::paper).toList();
        if (!manager && !contributes(player)) return new Catalog(List.of(), 0, List.of(), List.of(), mine, List.of());
        List<Track> found = library.tracks().stream().filter(t -> (t.title() + " " + t.artist() + " " + t.album()).toLowerCase(Locale.ROOT).contains(search)).toList();
        return new Catalog(found.stream().limit(Catalog.MOST).map(t -> new Entry(t.ref(), t.artist(), t.editions().size())).toList(), found.size(),
                manager ? submissions.all().stream().map(Held::paper).filter(p -> p.stage() == Stage.PENDING).limit(MOST_PENDING).toList() : List.of(),
                manager ? waiting.stream().limit(Catalog.MOST).toList() : List.of(), mine, config.sources());
    }

    // ---- 线程

    /** 在曲库线程上做一件事，结果回到主线程。 */
    private <T> void archive(Callable<T> work, Consumer<T> done, Consumer<Component> failed) {
        if (archive.isShutdown()) return;
        archive.execute(() -> {
            try {
                T result = work.call();
                server.execute(() -> done.accept(result));
            } catch (Exception e) {
                if (!(e instanceof IOException)) SkyChorus.LOG.error("[SkyChorus] 曲库出错", e);
                Component reason = Told.why(e);
                server.execute(() -> failed.accept(reason));
            }
        });
    }

    private void tell(ServerPlayer player, Component text) { StationNet.send(player, new Payloads.Note(text, false)); }

    /** 审核结果写进聊天栏，退回的原因以后还能翻到。 */
    private void result(ServerPlayer player, Paper p) {
        StationNet.send(player, new Payloads.Note(p.stage() == Stage.APPROVED ? note("approved", p.song().title()) : note("rejected", p.song().title(), Told.unpack(p.reason())), true));
    }

    static Component note(String key, Object... args) { return Component.translatable("skychorus.library." + key, args); }
    private static Component failed(Component reason) { return note("failed", reason); }
}
