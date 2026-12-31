package dev.skychorus.client.compat;

import com.google.gson.Gson;
import com.google.gson.JsonElement;
import com.google.gson.JsonParseException;
import com.google.gson.JsonParser;
import com.mojang.serialization.JsonOps;
import dev.skychorus.client.online.OnlineSong;
import dev.skychorus.client.online.OnlineSong.Bar;
import dev.skychorus.common.Told;
import dev.skychorus.common.online.OnlineLink;
import dev.skychorus.common.online.OnlineLink.Kind;
import dev.skychorus.common.online.OnlineLink.Site;
import dev.skychorus.common.online.Sources;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import net.minecraft.core.component.DataComponentType;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.item.ItemStack;
import net.neoforged.fml.ModList;

/**
 * 读 NetMusic（网络音乐机）的唱片和歌单。不引用它的任何类：唱片上的信息按名字从注册表里找到那个组件，
 * 再用组件自带的编码写成 JSON 来看。没装时什么也不做，它换了格式时当作没有唱片。
 */
public final class NetMusicDiscs {
    private static final String MOD = "netmusic";
    private static final ResourceLocation INFO = ResourceLocation.fromNamespaceAndPath(MOD, "song_info");
    private static final int MOST = 500;
    private static final long MOST_LIST = 8 << 20;

    /**
     * 一张唱片，或歌单里的一首。
     *
     * @param song   交给在线取歌的样子
     * @param host   第三方网址的主机名。唱片可能是别人给的，连过去之前要让玩家点头。平台的歌为 null
     * @param refuse 放不了的原因。放得了时为 null
     * @param listed 来自歌单，不在身上
     */
    public record Disc(OnlineSong song, String host, String refuse, boolean listed) {}

    private NetMusicDiscs() {}

    public static boolean present() { return ModList.get() != null && ModList.get().isLoaded(MOD); }

    /** 身上带着的唱片，同一首只列一次。拿在手上的在前。 */
    public static List<Disc> carried(Player player) {
        if (!present() || player == null) return List.of();
        Map<String, Disc> out = new LinkedHashMap<>();
        List<ItemStack> all = new ArrayList<>(List.of(player.getMainHandItem(), player.getOffhandItem()));
        for (int i = 0; i < player.getInventory().getContainerSize(); i++) all.add(player.getInventory().getItem(i));
        for (ItemStack stack : all) {
            Disc disc = stack.isEmpty() ? null : read(stack);
            if (disc != null) out.putIfAbsent(disc.song.link(), disc);
        }
        return List.copyOf(out.values());
    }

    private static Disc read(ItemStack stack) {
        DataComponentType<?> type = BuiltInRegistries.DATA_COMPONENT_TYPE.get(INFO);
        return type == null ? null : read(stack, type);
    }

    static <T> Disc read(ItemStack stack, DataComponentType<T> type) {
        T value = stack.get(type);
        if (value == null || type.codec() == null) return null;
        return type.codec().encodeStart(JsonOps.INSTANCE, value).result().map(json -> read(json, false)).orElse(null);
    }

    /** 从 picked 起能一张张接着放的唱片。要连到陌生网站的，玩家没有点头就不排进去。 */
    public static List<OnlineSong> list(List<Disc> all, Disc picked) {
        return all.stream().filter(d -> d.equals(picked) || d.refuse == null && d.host == null).map(Disc::song).toList();
    }

    /** config/net_music/music.json，NetMusic 自己的歌单。没有时为空。 */
    public static List<Disc> listed(Path gameDirectory) throws IOException { return list(gameDirectory.resolve("config").resolve("net_music").resolve("music.json")); }

    static List<Disc> list(Path file) throws IOException {
        if (!Files.isRegularFile(file)) return List.of();
        if (Files.size(file) > MOST_LIST) throw Told.io("disc.big");
        List<Disc> out = new ArrayList<>();
        try {
            JsonElement root = JsonParser.parseString(Files.readString(file));
            if (root.isJsonNull()) return out;
            if (!root.isJsonArray()) throw Told.io("disc.unread");
            for (JsonElement e : root.getAsJsonArray()) {
                Disc disc = out.size() < MOST ? read(e, true) : null;
                if (disc != null) out.add(disc);
            }
        } catch (JsonParseException e) {
            throw Told.io("disc.unread");
        }
        return out;
    }

    /** 唱片组件和歌单写法相同，只有几个字段的名字不一样。写得不对时为 null。 */
    private record Written(String url, String name, Integer time_second, String trans_name, Boolean vip, List<String> artists) {}

    static Disc read(JsonElement json, boolean listed) {
        Written w;
        try {
            w = json.isJsonObject() ? new Gson().fromJson(json, Written.class) : null;
        } catch (JsonParseException e) {
            return null;
        }
        if (w == null || w.url == null || w.url.isBlank() || w.name == null) return null;
        String name = w.name.isBlank() ? Told.say("disc.unnamed") : w.name.strip(), artist = w.artists == null ? "" : String.join(Told.say("comma"), w.artists.stream().filter(a -> a != null && !a.isBlank()).toList());
        long ms = w.time_second == null || w.time_second < 0 ? 0 : w.time_second * 1000L;
        String url = w.url.strip(), host = Sources.host(url);
        if (host == null) {
            return new Disc(new OnlineSong(Site.DIRECT, "", name, artist, "", ms, "", url, null), null, Told.say("disc.local", name), listed);
        }
        try {
            OnlineLink link = OnlineLink.of(url);
            if (link != null && link.kind() == Kind.SONG && link.site() != Site.DIRECT) {
                return new Disc(new OnlineSong(link.site(), link.id(), name, artist, "", ms, "", link.link(), Boolean.TRUE.equals(w.vip) ? Bar.VIP : null), null, null, listed);
            }
        } catch (IllegalArgumentException ignored) {
            // 看不出扩展名的网址，照样可以是录音，取来再看内容。
        }
        return new Disc(new OnlineSong(Site.DIRECT, "", name, artist, "", ms, "", url, null), host, null, listed);
    }
}
