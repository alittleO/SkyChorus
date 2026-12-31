package dev.skychorus.client.debug;

import static dev.skychorus.client.debug.SkyCommands.say;

import com.mojang.brigadier.CommandDispatcher;
import com.mojang.brigadier.arguments.IntegerArgumentType;
import com.mojang.brigadier.context.CommandContext;
import dev.skychorus.client.audio.Playing;
import dev.skychorus.client.audio.Track;
import dev.skychorus.client.config.Config;
import dev.skychorus.client.play.Lyricist;
import net.minecraft.commands.CommandSourceStack;
import net.minecraft.commands.Commands;

/** 给正在放的歌找歌词、换歌词。做事的是 {@link Lyricist}，随身听的界面也用它。 */
public final class LyricCommands {
    private final Playing songs;
    private final Config config;
    private final Lyricist words;

    public LyricCommands(Playing songs, Config config, Lyricist words) {
        this.songs = songs;
        this.config = config;
        this.words = words;
    }

    public void register(CommandDispatcher<CommandSourceStack> dispatcher) {
        dispatcher.register(Commands.literal("skychorus").then(Commands.literal("lyrics").executes(this::status)
                .then(Commands.literal("fetch").executes(c -> {
                    words.fetch(say(c));
                    return 1;
                }))
                .then(Commands.literal("list").executes(this::list))
                .then(Commands.literal("use").then(Commands.argument("number", IntegerArgumentType.integer(1, Lyricist.SHOWN))
                        .executes(c -> {
                            words.use(IntegerArgumentType.getInteger(c, "number") - 1, say(c));
                            return 1;
                        })))
                .then(Commands.literal("reset").executes(c -> {
                    words.reset(say(c));
                    return 1;
                }))));
    }

    private int status(CommandContext<CommandSourceStack> context) {
        Track track = songs.track();
        if (track == null) {
            say(context, "没有在放歌");
            return 0;
        }
        var lyrics = track.lyrics();
        if (lyrics.lines().isEmpty()) {
            say(context, "%s 没有歌词。联网补词 %s".formatted(track.name(), config.online.show()));
            return 1;
        }
        say(context, "%s 的歌词来自 %s，%d 句%s%s。联网补词 %s".formatted(track.name(), track.origin(), lyrics.lines().size(),
                lyrics.worded() ? "，逐字" : "", lyrics.translated() ? "，有译文" : "", config.online.show()));
        return 1;
    }

    private int list(CommandContext<CommandSourceStack> context) {
        if (words.candidates().isEmpty()) {
            say(context, songs.track() == null ? "没有在放歌" : "还没有查过这首歌，先用 /skychorus lyrics fetch");
            return 0;
        }
        say(context).choices(words.candidates());
        return words.candidates().size();
    }
}
