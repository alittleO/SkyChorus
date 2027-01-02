package dev.skychorus.client.audio;

import dev.skychorus.SkyChorus;
import net.minecraft.client.Minecraft;
import net.minecraft.sounds.SoundSource;

/**
 * 放歌时临时压低原版背景音乐。直接调正在响的那几个声源，不改声音设置，也不写入选项文件，
 * 所以就算游戏意外退出，下次打开时音乐仍是原来的音量。
 */
public final class MusicDuck {
    private static final float DOWN = 0.05f, UP = 0.035f;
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
            float music = Minecraft.getInstance().options.getSoundSourceVolume(SoundSource.MUSIC), now = level;
            VanillaChannels.all().forEach((sound, handle) -> {
                if (sound.getSource() != SoundSource.MUSIC) return;
                float volume = Math.clamp(sound.getVolume() * music, 0f, 1f) * now;
                handle.execute(channel -> channel.setVolume(volume));
            });
        } catch (ReflectiveOperationException | RuntimeException e) {
            broken = true;
            SkyChorus.LOG.warn("[SkyChorus] 压低背景音乐不可用，原版音乐保持原样", e);
        }
    }
}
