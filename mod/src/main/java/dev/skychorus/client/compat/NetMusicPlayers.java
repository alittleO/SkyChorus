package dev.skychorus.client.compat;

import dev.skychorus.SkyChorus;
import dev.skychorus.client.audio.Beat;
import dev.skychorus.client.audio.Overheard;
import dev.skychorus.client.audio.Playing;
import dev.skychorus.client.audio.Track;
import dev.skychorus.client.audio.VanillaChannels;
import dev.skychorus.client.compat.NetMusicDiscs.Disc;
import dev.skychorus.client.config.Config;
import dev.skychorus.client.online.OnlineSong;
import dev.skychorus.common.Told;
import dev.skychorus.common.compat.NetMusic;
import dev.skychorus.common.song.Song;
import dev.skychorus.common.song.Tags;
import dev.skychorus.common.timeline.Lyrics;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Queue;
import java.util.concurrent.ConcurrentLinkedQueue;
import java.util.function.BiConsumer;
import net.minecraft.client.Minecraft;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.client.resources.sounds.SoundInstance;
import net.minecraft.client.sounds.ChannelAccess.ChannelHandle;
import net.minecraft.core.BlockPos;
import net.minecraft.world.phys.Vec3;
import net.neoforged.neoforge.capabilities.Capabilities;
import net.neoforged.neoforge.client.event.sound.PlayStreamingSourceEvent;

/**
 * 跟着 NetMusic 的唱片机走。声音由它自己放，这里只看附近哪一台在响、放的是哪张唱片、放到哪里，让天空跟着亮。
 * 全凭这台电脑听到和看到的，不用服务端帮忙，也不引用它的任何类。几台都在响时跟最近的一台。
 * 除了 started，都在客户端主线程调用。
 */
public final class NetMusicPlayers implements Playing {
    /** 走进能听见的范围这么深才跟上，走到听不见才放下，站在边上时不会来回换。 */
    private static final double INSIDE = 0.92;
    /** 另一台要近这么多才换过去。 */
    private static final double CLOSER = 0.7;

    /** 正在响的一台。 */
    private static final class Spin {
        final SoundInstance sound;
        final BlockPos pos;
        final Overheard heard;
        Disc disc;
        Track track;
        /** 玩家说这一首不看了。 */
        boolean dismissed;
        /** 放完了，唱片还在里面。循环播放时隔一会儿会再响一次。 */
        boolean ended;
        /** 同一台上一次放的那首。循环播放时接着用，不必重新找歌词。 */
        Spin before;

        Spin(SoundInstance sound, Overheard heard) {
            this.sound = sound;
            this.heard = heard;
            pos = BlockPos.containing(sound.getX(), sound.getY(), sound.getZ());
        }

        double reach() { return Math.max(1, sound.getVolume()) * sound.getSound().getAttenuationDistance(); }
    }

    private final Config config;
    private final Queue<Spin> fresh = new ConcurrentLinkedQueue<>();
    private final List<Spin> all = new ArrayList<>();
    private BiConsumer<Track, OnlineSong> started = (track, song) -> {};
    private Spin now;
    private boolean broken;

    public NetMusicPlayers(Config config) { this.config = config; }

    /** 每跟上一首叫一次，由外面去找歌词和封面。 */
    public void onSong(BiConsumer<Track, OnlineSong> next) { started = next; }

    /** 原版声音引擎刚开始放一条流。在声音线程上调用。 */
    public void started(PlayStreamingSourceEvent event) {
        SoundInstance sound = event.getSound();
        if (!NetMusic.SOUND.equals(sound.getLocation())) return;
        var heard = new Overheard(event.getChannel());
        // 取不到歌时，它改放一声提示音，那不是歌。
        if (!heard.chime()) fresh.add(new Spin(sound, heard));
    }

    /**
     * 每个客户端刻调用。
     *
     * @param open 天空正空着，跟上了就会显示。不空着时先不去找歌词
     */
    public void tick(boolean open) {
        var mc = Minecraft.getInstance();
        if (mc.level == null) {
            leave();
            return;
        }
        for (Spin s; (s = fresh.poll()) != null; all.add(s)) {
            for (Spin old : all) if (old.pos.equals(s.pos)) s.before = old;
            all.remove(s.before);
        }
        if (all.isEmpty()) return;
        for (Spin s : all) s.ended = !mc.getSoundManager().isActive(s.sound);
        all.removeIf(s -> s.ended && (s.disc == null || !s.disc.equals(disc(s.pos, mc.level))));
        Map<SoundInstance, ChannelHandle> channels = channels();
        for (Spin s : all) {
            ChannelHandle handle = channels.get(s.sound);
            if (handle != null) handle.execute(s.heard::measure);
            if (s.disc == null) recognise(s, mc.level);
        }
        now = nearest(mc.gameRenderer.getMainCamera().getPosition());
        if (now == null || now.track != null || !open || !config.netMusic.get()) return;
        OnlineSong song = now.disc.song();
        now.track = Track.outside(new Song(song.name(), null, null, null, null, null), new Tags(song.title(), song.artist(), song.album(), null, null), Lyrics.NONE, Told.say("inbox.words"), song.durationMs());
        started.accept(now.track, song);
    }

    private Map<SoundInstance, ChannelHandle> channels() {
        if (!broken) {
            try {
                return VanillaChannels.all();
            } catch (ReflectiveOperationException | RuntimeException e) {
                broken = true;
                SkyChorus.LOG.warn("[SkyChorus] 看不到原版的声源，唱片机的歌词只按开播时间走", e);
            }
        }
        return Map.of();
    }

    /** 那一格里放着的唱片。没有时为 null。 */
    private static Disc disc(BlockPos pos, ClientLevel level) {
        var slots = level.getCapability(Capabilities.ItemHandler.BLOCK, pos, null);
        for (int i = 0; slots != null && i < slots.getSlots(); i++) {
            Disc disc = NetMusicDiscs.read(slots.getStackInSlot(i));
            if (disc != null) return disc;
        }
        return null;
    }

    /** 唱片和声音不一定同时到，没看到就下一刻再看。大喇叭一类没有唱片的一直看不到。 */
    private static void recognise(Spin s, ClientLevel level) {
        s.disc = disc(s.pos, level);
        if (s.disc == null) return;
        if (s.before != null && s.disc.equals(s.before.disc)) {
            s.track = s.before.track;
            s.dismissed = s.before.dismissed;
        }
        s.before = null;
    }

    private Spin nearest(Vec3 ear) {
        Spin best = null;
        double least = Double.MAX_VALUE;
        for (Spin s : all) {
            double away = ear.distanceTo(new Vec3(s.sound.getX(), s.sound.getY(), s.sound.getZ())), reach = s.reach();
            if (s.disc == null || s.ended || away > (s == now ? reach : reach * INSIDE)) continue;
            double weighed = s == now ? away * CLOSER : away;
            if (weighed >= least) continue;
            best = s;
            least = weighed;
        }
        return best;
    }

    /** 附近有一台在响，认出了放的是什么。 */
    public boolean near() { return now != null; }
    /** 玩家说正在响的这一首不看了。 */
    public boolean dismissed() { return now != null && now.dismissed; }

    /** 这一首不上天了。换一张，或者拿出来再放进去，就恢复。 */
    public void dismiss() { if (now != null) now.dismissed = true; }

    public void leave() {
        fresh.clear();
        all.clear();
        now = null;
    }

    // ---- 给天空

    @Override public Track track() { return now == null || now.dismissed || !config.netMusic.get() ? null : now.track; }
    @Override public boolean paused() { return now != null && !now.heard.playing(); }
    @Override public Beat.Level beat() { return now == null ? null : now.heard.beat(); }

    @Override
    public double positionMs() {
        if (track() == null) return 0;
        double ms = Math.max(0, now.heard.positionMs() - config.bluetooth.get());
        return now.track.durationMs() > 0 ? Math.min(ms, now.track.durationMs()) : ms;
    }
}
