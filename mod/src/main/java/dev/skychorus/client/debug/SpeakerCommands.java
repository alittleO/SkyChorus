package dev.skychorus.client.debug;

import static dev.skychorus.client.debug.SkyCommands.say;

import com.mojang.brigadier.CommandDispatcher;
import com.mojang.brigadier.arguments.IntegerArgumentType;
import com.mojang.brigadier.context.CommandContext;
import dev.skychorus.client.audio.SongPlayer;
import dev.skychorus.client.audio.SoundField.Voice;
import dev.skychorus.client.audio.Speakers;
import dev.skychorus.client.audio.Speakers.Speaker;
import dev.skychorus.client.config.Config;
import dev.skychorus.common.Told;
import java.util.Locale;
import net.minecraft.client.Minecraft;
import net.minecraft.commands.CommandSourceStack;
import net.minecraft.commands.Commands;
import net.minecraft.commands.arguments.coordinates.Vec3Argument;
import net.minecraft.core.particles.ParticleTypes;
import net.minecraft.world.phys.BlockHitResult;
import net.minecraft.world.phys.HitResult;
import net.minecraft.world.phys.Vec3;

/** 临时摆喇叭，用来试声场。只在本机有声音，离开世界就清空。实体音响用方块和智子管理，这里只列出来。 */
public final class SpeakerCommands {
    private static final double REACH = 48;
    private final Speakers speakers;
    private final SongPlayer songs;
    private final Config config;

    public SpeakerCommands(Speakers speakers, SongPlayer songs, Config config) {
        this.speakers = speakers;
        this.songs = songs;
        this.config = config;
    }

    public void register(CommandDispatcher<CommandSourceStack> dispatcher) {
        dispatcher.register(Commands.literal("skychorus").then(Commands.literal("speaker").executes(this::list)
                .then(Commands.literal("add").executes(c -> add(c, aim()))
                        .then(Commands.argument("pos", Vec3Argument.vec3()).executes(c -> add(c, Vec3Argument.getVec3(c, "pos")))))
                .then(Commands.literal("remove").then(Commands.argument("id", IntegerArgumentType.integer(1))
                        .executes(c -> remove(c, IntegerArgumentType.getInteger(c, "id")))))
                .then(Commands.literal("clear").executes(c -> {
                    int n = speakers.clear();
                    say(c, n == 0 ? Told.say("horn.none") : Told.say("horn.cleared", n));
                    return 1;
                }))
                .then(Commands.literal("list").executes(this::list))));
    }

    /** 准星指着的那块表面。指着天空时就放在自己眼睛的位置。 */
    private static Vec3 aim() {
        var player = Minecraft.getInstance().player;
        if (player.pick(REACH, 1, false) instanceof BlockHitResult hit && hit.getType() == HitResult.Type.BLOCK) {
            return hit.getLocation().add(Vec3.atLowerCornerOf(hit.getDirection().getNormal()).scale(0.3));
        }
        return player.getEyePosition();
    }

    private int add(CommandContext<CommandSourceStack> context, Vec3 at) {
        Speaker speaker;
        try {
            speaker = speakers.add(Minecraft.getInstance().level, at);
        } catch (IllegalArgumentException e) {
            say(context, e.getMessage());
            return 0;
        }
        String switched = "";
        // 摆了喇叭却听不出变化会让人困惑，第一次就替玩家切过去。
        if (config.field.get() == Config.Field.OMNI) {
            config.field.set(Config.Field.HYBRID);
            switched = Told.say("horn.switched");
        }
        sparkle(speaker);
        say(context, Told.say("horn.placed", speaker.id(), place(at), switched));
        return 1;
    }

    private int remove(CommandContext<CommandSourceStack> context, int id) {
        boolean gone = speakers.remove(id);
        say(context, gone ? Told.say("horn.removed", id) : Told.say("horn.unknown", id));
        return gone ? 1 : 0;
    }

    private int list(CommandContext<CommandSourceStack> context) {
        var mc = Minecraft.getInstance();
        Vec3 ear = mc.gameRenderer.getMainCamera().getPosition();
        var here = speakers.active(mc.level, ear);
        if (here.isEmpty()) {
            say(context, Told.say("horn.empty"));
            return 0;
        }
        say(context, Told.say("horn.heard", here.size(), config.field.show()));
        for (Speaker s : here) {
            sparkle(s);
            Voice voice = songs.field().voices().stream().filter(v -> v.id() == s.id()).findFirst().orElse(null);
            say(context, Told.say("horn.line", label(s), place(s.at()), "%.1f".formatted(s.at().distanceTo(ear)), speakers.range(s), "%.0f".formatted(100 * speakers.blocked(s)), voice == null ? Told.say("horn.silent")
                            : Told.say("horn.voice", "%.2f".formatted(voice.left()), "%.2f".formatted(voice.right()), "%.0f".formatted(voice.cutoff()))));
        }
        return here.size();
    }

    private static String label(Speaker s) { return Speakers.placed(s) == 0 ? Told.say("horn.temporary", s.id()) : Told.say("horn.block", Speakers.placed(s)); }

    /** 冒几个音符，看清楚它在哪里。 */
    private static void sparkle(Speaker s) {
        var level = Minecraft.getInstance().level;
        for (int i = 0; i < 6; i++) level.addAlwaysVisibleParticle(ParticleTypes.NOTE, true, s.at().x, s.at().y + 0.12 * i, s.at().z, i / 6.0, 0, 0);
    }

    private static String place(Vec3 v) { return String.format(Locale.ROOT, "%.1f %.1f %.1f", v.x, v.y, v.z); }
}
