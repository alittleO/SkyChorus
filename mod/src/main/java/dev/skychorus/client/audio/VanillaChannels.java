package dev.skychorus.client.audio;

import java.lang.reflect.Field;
import java.util.Map;
import net.minecraft.client.Minecraft;
import net.minecraft.client.resources.sounds.SoundInstance;
import net.minecraft.client.sounds.ChannelAccess.ChannelHandle;
import net.minecraft.client.sounds.SoundEngine;
import net.minecraft.client.sounds.SoundManager;

/** 原版声音引擎里正在响的每个声音，和它各自的声源。原版没有给出入口，按名字去取。在客户端主线程调用。 */
public final class VanillaChannels {
    private static Field engine, channels;

    private VanillaChannels() {}

    @SuppressWarnings("unchecked")
    public static Map<SoundInstance, ChannelHandle> all() throws ReflectiveOperationException {
        if (channels == null) {
            engine = SoundManager.class.getDeclaredField("soundEngine");
            engine.setAccessible(true);
            Field found = SoundEngine.class.getDeclaredField("instanceToChannel");
            found.setAccessible(true);
            channels = found;
        }
        return (Map<SoundInstance, ChannelHandle>)channels.get(engine.get(Minecraft.getInstance().getSoundManager()));
    }
}
