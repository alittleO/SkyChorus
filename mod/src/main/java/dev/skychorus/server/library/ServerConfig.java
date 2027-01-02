package dev.skychorus.server.library;

import com.mojang.serialization.Codec;
import com.mojang.serialization.MapCodec;
import com.mojang.serialization.codecs.RecordCodecBuilder;
import dev.skychorus.SkyChorus;
import dev.skychorus.common.Told;
import dev.skychorus.common.online.Sources;
import dev.skychorus.common.protocol.Payloads.Limits;
import java.io.IOException;
import java.net.URI;
import java.nio.file.Files;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.UUID;
import net.minecraft.core.UUIDUtil;

/**
 * 服主的设置，存在 server/config.json。名单用命令改，单曲上限在智子里改，其余手改后重启生效。
 *
 * @param id       这台服务器的编号，客户端据此把缓存分开放
 * @param mirror   另外放歌的静态网址。客户端先从那里取录音，核对摘要，取不到再走游戏连接。空着表示不用
 * @param open     人人都能投稿。关着时只有名单里的人可以
 * @param managers 台长，可以开播和审核。管理员和单人世界的主人不用写
 * @param sources  允许投稿的在线来源，写域名，子域名一起算。空着时从网上取来的歌都不收
 */
public record ServerConfig(String id, Quota quota, Speed speed, String mirror, boolean open, Map<UUID, String> managers, Map<UUID, String> contributors, List<String> sources) {
    /** 数字超出范围时收到边界上。 */
    private static final class Bounds {
        static MapCodec<Integer> range(String key, int fallback, int min, int max) {
            return Codec.INT.optionalFieldOf(key, fallback).xmap(v -> Math.clamp(v, min, max), v -> v);
        }
    }

    /** 投稿的上限。each 和 total 是还没审核完的稿子，前者按份数，后者按 MiB。 */
    public record Quota(int songMiB, int minutes, int textKiB, int coverMiB, int each, int totalMiB) {
        static final Quota DEFAULT = new Quota(512, 10, 256, 4, 5, 2048);
        static final Codec<Quota> CODEC = RecordCodecBuilder.create(i -> i.group(
                Bounds.range("song_mib", 512, Limits.MIN_SONG, Limits.MAX_SONG).forGetter(Quota::songMiB), Bounds.range("minutes", 10, 1, 360).forGetter(Quota::minutes),
                Bounds.range("text_kib", 256, 1, 4096).forGetter(Quota::textKiB), Bounds.range("cover_mib", 4, 0, 32).forGetter(Quota::coverMiB),
                Bounds.range("each", 5, 1, 100).forGetter(Quota::each), Bounds.range("total_mib", 2048, 1, 1 << 20).forGetter(Quota::totalMiB)).apply(i, Quota::new));

        Limits limits() { return new Limits(songMiB, minutes, textKiB); }
        Quota song(int mib) { return new Quota(Math.clamp(mib, Limits.MIN_SONG, Limits.MAX_SONG), minutes, textKiB, coverMiB, each, totalMiB); }
    }

    /** 向玩家传歌时每秒最多多少 KiB。 */
    public record Speed(int totalKiB, int eachKiB) {
        static final Speed DEFAULT = new Speed(4096, 1024);
        static final Codec<Speed> CODEC = RecordCodecBuilder.create(i -> i.group(
                Bounds.range("total_kib", 4096, 64, 1 << 20).forGetter(Speed::totalKiB), Bounds.range("each_kib", 1024, 32, 1 << 20).forGetter(Speed::eachKiB)).apply(i, Speed::new));
    }

    private static final Codec<Map<UUID, String>> NAMES = Codec.unboundedMap(UUIDUtil.STRING_CODEC, Codec.STRING);
    static final Codec<ServerConfig> CODEC = RecordCodecBuilder.create(i -> i.group(
            Codec.STRING.optionalFieldOf("id", "").forGetter(ServerConfig::id),
            Quota.CODEC.optionalFieldOf("quota", Quota.DEFAULT).forGetter(ServerConfig::quota),
            Speed.CODEC.optionalFieldOf("speed", Speed.DEFAULT).forGetter(ServerConfig::speed),
            Codec.STRING.optionalFieldOf("mirror", "").forGetter(ServerConfig::mirror),
            Codec.BOOL.optionalFieldOf("open_submissions", false).forGetter(ServerConfig::open),
            NAMES.optionalFieldOf("managers", Map.of()).forGetter(ServerConfig::managers),
            NAMES.optionalFieldOf("contributors", Map.of()).forGetter(ServerConfig::contributors),
            Codec.STRING.listOf().optionalFieldOf("online_sources", List.of()).forGetter(ServerConfig::sources)).apply(i, ServerConfig::new));

    static final ServerConfig DEFAULT = fresh();

    private static ServerConfig fresh() { return new ServerConfig("", Quota.DEFAULT, Speed.DEFAULT, "", false, Map.of(), Map.of(), List.of()); }

    public ServerConfig {
        if (id.isEmpty()) id = UUID.randomUUID().toString();
        mirror = address(mirror);
        // 手写的名单里认不出的那几项不算数。
        sources = sources.stream().map(Sources::domain).filter(Objects::nonNull).distinct().sorted().toList();
    }

    /** 读不了时用默认设置，不去覆盖原文件。 */
    static ServerConfig load(ServerFolder folder) {
        if (!Files.exists(folder.config())) return fresh();
        try {
            return ServerFolder.read(folder.config(), CODEC);
        } catch (IOException e) {
            SkyChorus.LOG.error("[SkyChorus] 服务端设置读不了，这次用默认值：{}", e.getMessage());
            return DEFAULT;
        }
    }

    void save(ServerFolder folder) throws IOException { ServerFolder.write(folder.config(), CODEC, this); }

    /** 只接受普通的 http 或 https 目录，末尾补上斜杠。带账号、参数的都不要。 */
    static String address(String text) {
        if (text.isBlank()) return "";
        try {
            URI uri = URI.create(text.strip());
            String scheme = uri.getScheme() == null ? "" : uri.getScheme().toLowerCase(Locale.ROOT);
            if (!scheme.equals("https") && !scheme.equals("http") || uri.getHost() == null || uri.getUserInfo() != null || uri.getQuery() != null || uri.getFragment() != null) {
                throw Told.bad("config.mirror");
            }
            return uri.toString().endsWith("/") ? uri.toString() : uri + "/";
        } catch (IllegalArgumentException e) {
            SkyChorus.LOG.warn("[SkyChorus] 设置里的 mirror 用不了，{}", e.getMessage());
            return "";
        }
    }

    public ServerConfig manager(UUID who, String name) { return new ServerConfig(id, quota, speed, mirror, open, changed(managers, who, name), contributors, sources); }
    public ServerConfig contributor(UUID who, String name) { return new ServerConfig(id, quota, speed, mirror, open, managers, changed(contributors, who, name), sources); }
    /** 一首录音最多多少 MiB。 */
    public ServerConfig limit(int songMiB) { return new ServerConfig(id, quota.song(songMiB), speed, mirror, open, managers, contributors, sources); }
    public ServerConfig open(boolean on) { return new ServerConfig(id, quota, speed, mirror, on, managers, contributors, sources); }

    /** 允许或不再允许一个在线来源。 */
    public ServerConfig source(String domain, boolean on) {
        var next = new ArrayList<>(sources);
        next.remove(domain);
        if (on) next.add(domain);
        return new ServerConfig(id, quota, speed, mirror, open, managers, contributors, next);
    }

    /** 这份稿子的来源收不收。自己的录音没有来源，总是收。不收时说明原因。 */
    void admit(String source) throws IOException {
        if (source.isEmpty() || Sources.allowed(sources, source)) return;
        String host = Sources.host(source);
        throw Told.io(host == null ? Told.tr("source.wrong") : Told.tr("source.closed", host, host));
    }

    /** @param name 为 null 时从名单里去掉 */
    private static Map<UUID, String> changed(Map<UUID, String> names, UUID who, String name) {
        var next = new HashMap<>(names);
        if (name == null) next.remove(who);
        else next.put(who, name);
        return Map.copyOf(next);
    }
}
