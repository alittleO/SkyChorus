package dev.skychorus.server.disc;

import com.google.gson.JsonArray;
import com.google.gson.JsonObject;
import dev.skychorus.common.Told;
import dev.skychorus.common.compat.NetMusic;
import dev.skychorus.common.online.Sources;
import dev.skychorus.common.protocol.Payloads;
import dev.skychorus.common.protocol.StationNet;
import java.net.InetAddress;
import java.net.UnknownHostException;
import java.util.ArrayList;
import java.util.List;
import net.minecraft.network.chat.Component;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.item.ItemStack;

/**
 * 把一首在线歌刻进玩家身上的空白 NetMusic 唱片。物品只在这里改，客户端说的每一样都再查一遍。
 * 唱片上只有网址和歌名，服务端不去打开它，也不存录音。
 */
public final class DiscBurner {
    private static final int LONGEST_S = 24 * 3600;

    private DiscBurner() {}

    public static void burn(ServerPlayer player, Payloads.Burn song) { StationNet.send(player, new Payloads.Note(attempt(player, song), false)); }

    private static Component attempt(ServerPlayer player, Payloads.Burn song) {
        if (!NetMusic.present()) return Told.tr("disc.burn.absent");
        JsonObject written = write(song);
        if (written == null || !player.isAlive() || player.isSpectator()) return Told.tr("disc.burn.refused");
        ItemStack blank = blank(player);
        if (blank == null) return Told.tr("disc.burn.blank");
        ItemStack made = NetMusic.burned(blank, written);
        if (made == null) return Told.tr("disc.burn.changed");
        blank.consume(1, player);
        player.getInventory().placeItemBackInInventory(made);
        return Told.tr("disc.burn.done", written.get("name").getAsString());
    }

    /** 手里的在前，再看背包。没有时为 null。 */
    private static ItemStack blank(ServerPlayer player) {
        List<ItemStack> all = new ArrayList<>(List.of(player.getMainHandItem(), player.getOffhandItem()));
        all.addAll(player.getInventory().items);
        return all.stream().filter(NetMusic::blank).findFirst().orElse(null);
    }

    /** 写成 NetMusic 认得的样子。网址、歌名或时长说不通时为 null。 */
    static JsonObject write(Payloads.Burn song) {
        String url = song.url().strip(), name = plain(song.name());
        if (!reachable(url) || name.isEmpty() || song.seconds() < 1 || song.seconds() > LONGEST_S) return null;
        var artists = new JsonArray();
        song.artists().stream().map(DiscBurner::plain).filter(a -> !a.isEmpty()).forEach(artists::add);
        var out = new JsonObject();
        out.addProperty("url", url);
        out.addProperty("name", name);
        out.addProperty("time_second", song.seconds());
        out.add("artists", artists);
        return out;
    }

    /** 别人放这张唱片时，他的电脑会去连这个网址。只收公网的，直接写着内网地址的不收。 */
    private static boolean reachable(String url) {
        String host = Sources.host(url);
        if (host == null || url.chars().anyMatch(c -> c <= 32 || c > 126)) return false;
        if (!host.startsWith("[") && !host.matches("[0-9.]+")) return true;
        try {
            // 写着数字的地址，这里只是读懂它，不会去查域名。
            return Sources.open(InetAddress.getByName(host.replaceAll("[\\[\\]]", "")));
        } catch (UnknownHostException e) {
            return false;
        }
    }

    /** 颜色代码和控制字符不写进物品名。 */
    private static String plain(String text) { return text.replaceAll("§.?|\\p{Cntrl}", "").strip(); }
}
