package dev.skychorus.client.audio;

import dev.skychorus.SkyChorus;
import java.lang.reflect.Field;
import java.util.Map;
import net.minecraft.client.Minecraft;
import net.minecraft.client.resources.sounds.SoundInstance;
import net.minecraft.client.sounds.ChannelAccess.ChannelHandle;
import net.minecraft.client.sounds.SoundEngine;
import net.minecraft.client.sounds.SoundManager;
import net.minecraft.sounds.SoundSource;

/**
 * 放歌时临时压低原版背景音乐。直接调正在响的那几个声源，不改声音设置，也不写入选项文件，
 * 所以就算游戏意外退出，下次打开时音乐仍是原来的音量。
 */
public final class MusicDuck {
    private static final float DOWN = 0.05f, UP = 0.035f;
    private Field engine, channels;
    private boolean broken;
    private float level = 1;

    /** 每个客户端刻调用。target 是背景音乐该剩下的比例，1 为原样。 */
    public void tick(float target) {
        if (level == target && target == 1) return;
        level = target < level ? Math.max(target, level - DOWN) : Math.min(target, level + UP);
        apply();
    }

    /** 立刻恢复原来的音量。 */
    public void restore() {
        if (level == 1) return;
        level = 1;
        apply();
    }

    public float level() { return level; }
    public boolean broken() { return broken; }

    private void apply() {
        if (broken) return;
        try {
            if (engine == null) {
                engine = SoundManager.class.getDeclaredField("soundEngine");
                channels = SoundEngine.class.getDeclaredField("instanceToChannel");
                engine.setAccessible(true);
                channels.setAccessible(true);
            }
            Minecraft mc = Minecraft.getInstance();
            float music = mc.options.getSoundSourceVolume(SoundSource.MUSIC), now = level;
            for (Object o : ((Map<?, ?>)channels.get(engine.get(mc.getSoundManager()))).entrySet()) {
                var entry = (Map.Entry<?, ?>)o;
                if (!(entry.getKey() instanceof SoundInstance sound) || sound.getSource() != SoundSource.MUSIC) continue;
                float volume = Math.clamp(sound.getVolume() * music, 0f, 1f) * now;
                ((ChannelHandle)entry.getValue()).execute(channel -> channel.setVolume(volume));
            }
        } catch (ReflectiveOperationException | RuntimeException e) {
            broken = true;
            SkyChorus.LOG.warn("[SkyChorus] 压低背景音乐不可用，原版音乐保持原样", e);
        }
    }
}
