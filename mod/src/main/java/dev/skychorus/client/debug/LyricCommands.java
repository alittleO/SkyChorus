package dev.skychorus.client.debug;

import static dev.skychorus.client.debug.SkyCommands.say;

import com.mojang.brigadier.CommandDispatcher;
import com.mojang.brigadier.arguments.IntegerArgumentType;
import com.mojang.brigadier.context.CommandContext;
import dev.skychorus.client.audio.Playing;
import dev.skychorus.client.audio.Track;
import dev.skychorus.client.config.Config;
import dev.skychorus.client.play.Lyricist;
import dev.skychorus.common.Told;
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
            say(context, Told.say("lyrics.idle"));
            return 0;
        }
        var lyrics = track.lyrics();
        if (lyrics.lines().isEmpty()) {
            say(context, Told.say("lyrics.without", track.name(), config.online.show()));
            return 1;
        }
        say(context, Told.say("lyrics.from", track.name(), track.origin(), lyrics.lines().size(), lyrics.worded() ? Told.say("words.worded") : "", lyrics.translated() ? Told.say("words.translated") : "", config.online.show()));
        return 1;
    }

    private int list(CommandContext<CommandSourceStack> context) {
        if (words.candidates().isEmpty()) {
            say(context, songs.track() == null ? Told.say("lyrics.idle") : Told.say("lyrics.unsearched"));
            return 0;
        }
        say(context).choices(words.candidates());
        return words.candidates().size();
    }
}
