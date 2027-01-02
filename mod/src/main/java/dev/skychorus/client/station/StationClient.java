package dev.skychorus.client.station;

import dev.skychorus.common.library.Catalog;
import dev.skychorus.common.library.LibraryAction;
import dev.skychorus.common.protocol.Clock;
import dev.skychorus.common.protocol.Payloads;
import dev.skychorus.common.protocol.TimeSync;
import dev.skychorus.common.station.Action;
import dev.skychorus.common.station.Broadcast;
import dev.skychorus.common.station.Speaker;
import dev.skychorus.common.station.SpeakerBook.Snapshot;
import dev.skychorus.common.station.Spot;
import dev.skychorus.server.station.StationServer;
import java.util.List;
import net.neoforged.neoforge.network.PacketDistributor;

/**
 * 世界电台在客户端的镜像。内容全部来自服务端，自己不改，要改就发一个动作过去。
 * 界面、声场和收听都只看它。
 */
public final class StationClient {
    /** 刚进服时连着问几次，很快就准。之后隔一会儿问一次，跟上两台机器之间的漂移。 */
    private static final int BURST = 8;
    private static final long QUICK = 100_000_000L, SLOW = 5_000_000_000L;

    private Payloads.State state;
    private Payloads.Limits limits;
    private Catalog catalog = Catalog.EMPTY;
    private volatile TimeSync sync = new TimeSync();
    private boolean local, uploadReceipts, burns;
    private long asked;
    private int count, version;

    /**
     * @param local 集成服务端就在同一个程序里，时钟直接共用
     * @param burns 服务端会刻 NetMusic 唱片
     */
    public void join(boolean local, Payloads.Limits limits, boolean uploadReceipts, boolean burns) {
        this.uploadReceipts = uploadReceipts;
        this.burns = burns;
        this.local = local;
        this.limits = limits;
        sync = new TimeSync();
        catalog = Catalog.EMPTY;
        count = 0;
        asked = 0;
    }

    /** 每帧走一次，按时向服务端对表。 */
    public void advance(long nanos) {
        if (local || limits == null || nanos - asked < (count < BURST ? QUICK : SLOW)) return;
        asked = nanos;
        count++;
        PacketDistributor.sendToServer(new Clock.Ping(System.nanoTime()));
    }

    /** 在网络线程上调用。 */
    public void pong(Clock.Pong pong, long received) { sync.add(pong.sent(), received, pong.station()); }

    public void accept(Payloads.State next) {
        state = next;
        next.limits().ifPresent(l -> limits = l);
    }

    public void leave() {
        uploadReceipts = burns = false;
        state = null;
        limits = null;
        catalog = Catalog.EMPTY;
    }

    /** 服务端有没有装这个模组，并且已经发来状态。 */
    public boolean ready() { return state != null; }
    public boolean control() { return state != null && state.control(); }
    public boolean submits() { return state != null && state.submit(); }
    /** 是不是管理员，能改投稿的上限。 */
    public boolean admin() { return state != null && state.admin(); }
    /** 服务端会不会改投稿的上限。0.7.2 和更早的不会。 */
    public boolean adjustable() { return state != null && state.limits().isPresent(); }
    public boolean uploadReceipts() { return uploadReceipts; }
    /** 服务端会不会刻 NetMusic 唱片。0.7.3 和更早的不会。 */
    public boolean burns() { return burns; }
    public Snapshot book() { return state == null ? Snapshot.EMPTY : state.book(); }
    /** 投稿的上限，还没连上时为 null。 */
    public Payloads.Limits limits() { return limits; }
    public TimeSync sync() { return sync; }

    // ---- 时钟和广播

    /** 世界时钟此刻是多少毫秒。还没对好表时为 NaN。 */
    public double now() { return local ? StationServer.clock().at(System.nanoTime()) : sync.ready() ? sync.at(System.nanoTime()) : Double.NaN; }

    /** 广播此刻放到哪里，给界面看。 */
    public double positionOf(Broadcast b) {
        double now = now();
        return Double.isNaN(now) ? b.position() : b.positionAt(now);
    }

    /** 此刻的广播，最近开播的在最后。 */
    public List<Broadcast> air() { return state == null ? List.of() : state.air(); }

    /** 这个频道正在放什么。没有时为 null。 */
    public Broadcast on(String channel) { return air().stream().filter(b -> b.channel().equals(channel)).findFirst().orElse(null); }

    public Speaker at(Spot spot) { return book().speakers().stream().filter(s -> s.spot().equals(spot)).findFirst().orElse(null); }

    /** 请服务端执行。结果等它发回新状态。 */
    public void send(Action action) { if (ready()) PacketDistributor.sendToServer(new Payloads.Act(action)); }

    // ---- 公共曲库

    public Catalog catalog() { return catalog; }
    /** 每收到一份新的曲库就加一。 */
    public int version() { return version; }

    public void shelf(Catalog next) {
        catalog = next;
        version++;
    }

    public void ask(LibraryAction action) { if (ready()) PacketDistributor.sendToServer(new Payloads.Ask(action)); }

    public void burn(Payloads.Burn song) { if (burns) PacketDistributor.sendToServer(song); }
}
