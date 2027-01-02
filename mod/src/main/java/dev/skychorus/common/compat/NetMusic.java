package dev.skychorus.common.compat;

import com.google.gson.JsonElement;
import com.mojang.serialization.JsonOps;
import net.minecraft.core.component.DataComponentType;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.item.ItemStack;
import net.neoforged.fml.ModList;

/**
 * NetMusic（网络音乐机）的唱片。不引用它的任何类：物品和组件按名字从注册表里找，上面的内容用组件自带的编码读写。
 * 没装时什么也没有，它换了格式时当作没有唱片。
 */
public final class NetMusic {
    private static final String MOD = "netmusic";
    private static final ResourceLocation DISC = id("music_cd"), INFO = id("song_info");
    /** 唱片机放歌时用的声音。 */
    public static final ResourceLocation SOUND = id("net_music");

    private NetMusic() {}

    private static ResourceLocation id(String name) { return ResourceLocation.fromNamespaceAndPath(MOD, name); }

    public static boolean present() { return ModList.get() != null && ModList.get().isLoaded(MOD); }

    private static DataComponentType<?> info() { return BuiltInRegistries.DATA_COMPONENT_TYPE.get(INFO); }

    /** 唱片上写着什么。空白的和不是唱片的为 null。 */
    public static JsonElement read(ItemStack stack) {
        DataComponentType<?> type = stack.isEmpty() ? null : info();
        return type == null ? null : read(stack, type);
    }

    static <T> JsonElement read(ItemStack stack, DataComponentType<T> type) {
        T value = stack.get(type);
        return value == null || type.codec() == null ? null : type.codec().encodeStart(JsonOps.INSTANCE, value).result().orElse(null);
    }

    /** 是一张还没有刻过的唱片。 */
    public static boolean blank(ItemStack stack) {
        return !stack.isEmpty() && info() != null && BuiltInRegistries.ITEM.getKey(stack.getItem()).equals(DISC) && !stack.has(info());
    }

    /** 照着空白唱片刻一张新的，原来的不动。写不上去时为 null。 */
    public static ItemStack burned(ItemStack blank, JsonElement song) {
        ItemStack out = blank.copyWithCount(1);
        DataComponentType<?> type = info();
        return type != null && write(out, type, song) ? out : null;
    }

    static <T> boolean write(ItemStack stack, DataComponentType<T> type, JsonElement song) {
        T value = type.codec() == null ? null : type.codec().parse(JsonOps.INSTANCE, song).result().orElse(null);
        if (value == null) return false;
        stack.set(type, value);
        return true;
    }
}
