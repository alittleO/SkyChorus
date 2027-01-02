package dev.skychorus.client.debug;

import static dev.skychorus.client.debug.SkyCommands.say;

import com.mojang.brigadier.CommandDispatcher;
import com.mojang.brigadier.arguments.DoubleArgumentType;
import com.mojang.brigadier.arguments.IntegerArgumentType;
import com.mojang.brigadier.arguments.StringArgumentType;
import com.mojang.brigadier.context.CommandContext;
import com.mojang.brigadier.suggestion.Suggestions;
import com.mojang.brigadier.suggestion.SuggestionsBuilder;
import dev.skychorus.client.audio.SongPlayer;
import dev.skychorus.client.config.Config;
import dev.skychorus.client.play.Stage;
import dev.skychorus.client.play.Stage.Listen;
import dev.skychorus.common.Told;
import dev.skychorus.common.song.AudioProbe;
import dev.skychorus.common.song.Song;
import dev.skychorus.common.timeline.Show.Kind;
import java.io.IOException;
import java.nio.file.Path;
import java.util.Collection;
import java.util.List;
import java.util.Locale;
import java.util.concurrent.CompletableFuture;
import net.minecraft.commands.CommandSourceStack;
import net.minecraft.commands.Commands;
import net.minecraft.network.chat.ClickEvent;
import net.minecraft.network.chat.Component;

/** 用收件箱里的歌试玩。只在本机生效，文件不会发往服务器。 */
public final class SongCommands {
    private final Stage stage;
    private final SongPlayer songs;
    private final Config config;
    private final ShowDraft draft;
    private final Path gameDirectory;

    public SongCommands(Stage stage, SongPlayer songs, Config config, Path gameDirectory) {
        this.stage = stage;
        this.songs = songs;
        this.config = config;
        this.gameDirectory = gameDirectory;
        draft = new ShowDraft(gameDirectory);
    }

    public void register(CommandDispatcher<CommandSourceStack> dispatcher) {
        var listen = Commands.literal("listen");
        for (Listen l : Listen.values()) listen.then(Commands.literal(l.name().toLowerCase(Locale.ROOT)).executes(c -> listen(c, l)));
        dispatcher.register(Commands.literal("skychorus")
                .then(Commands.literal("play").executes(this::list)
                        .then(Commands.argument("name", StringArgumentType.greedyString()).suggests(this::suggest)
                                .executes(c -> play(c, StringArgumentType.getString(c, "name")))))
                .then(Commands.literal("pause").executes(c -> hold(c, true)))
                .then(Commands.literal("resume").executes(c -> hold(c, false)))
                .then(Commands.literal("seek").then(Commands.argument("seconds", DoubleArgumentType.doubleArg(0, 86_400))
                        .executes(c -> seek(c, DoubleArgumentType.getDouble(c, "seconds")))))
                .then(Commands.literal("stop").executes(this::stop))
                .then(Commands.literal("next").executes(c -> step(c, false)))
                .then(Commands.literal("previous").executes(c -> step(c, true)))
                .then(Commands.literal("volume").executes(c -> volume(c, config.volume.get()))
                        .then(Commands.argument("percent", IntegerArgumentType.integer(0, 100))
                                .executes(c -> volume(c, IntegerArgumentType.getInteger(c, "percent")))))
                .then(listen)
                .then(Commands.literal("mark").then(Commands.literal("bloom").executes(this::markBloom))));
    }

    private CompletableFuture<Suggestions> suggest(CommandContext<CommandSourceStack> context, SuggestionsBuilder builder) {
        try {
            String typed = builder.getRemainingLowerCase();
            for (Song song : stage.inbox().songs()) {
                if (song.file().toLowerCase(Locale.ROOT).startsWith(typed)) builder.suggest(song.file());
            }
        } catch (IOException ignored) {
            // 补全失败不影响输入。
        }
        return builder.buildFuture();
    }

    private int list(CommandContext<CommandSourceStack> context) {
        Collection<Song> found;
        try {
            found = stage.inbox().songs();
        } catch (IOException e) {
            say(context, Told.say("stage.inbox", e.getMessage()));
            return 0;
        }
        if (found.isEmpty()) {
            say(context, Told.say("songs.how", stage.inbox().home(), AudioProbe.known()));
            return 0;
        }
        say(context, Told.say("songs.found", found.size()));
        for (Song song : found) {
            String extras = (song.lyrics() == null ? "" : Told.say("songs.lyrics")) + (song.translation() == null ? "" : Told.say("songs.translation")) + (song.show() == null ? "" : Told.say("songs.show"));
            context.getSource().sendSuccess(() -> Component.literal("  " + song.file() + extras).withStyle(style ->
                    style.withClickEvent(new ClickEvent(ClickEvent.Action.SUGGEST_COMMAND, "/skychorus play " + song.file()))), false);
        }
        return found.size();
    }

    private int play(CommandContext<CommandSourceStack> context, String name) {
        try {
            stage.play(stage.inbox().find(name), List.copyOf(stage.inbox().songs()), say(context));
        } catch (IOException | IllegalArgumentException e) {
            say(context, e.getMessage());
            return 0;
        }
        return 1;
    }

    private int hold(CommandContext<CommandSourceStack> context, boolean pause) {
        if (absent(context)) return 0;
        if (stage.heard() != null) {
            say(context, Told.say("songs.air"));
            return 0;
        }
        songs.pause(pause);
        say(context, (pause ? Told.say("songs.paused") : Told.say("songs.resumed")) + SongPlayer.time(songs.positionMs()));
        return 1;
    }

    private int seek(CommandContext<CommandSourceStack> context, double seconds) {
        if (absent(context) || stage.heard() != null) return 0;
        double ms = Math.min(seconds * 1000, songs.track().durationMs());
        songs.seek(ms);
        say(context, Told.say("songs.jumped", SongPlayer.time(ms)));
        return 1;
    }

    private int stop(CommandContext<CommandSourceStack> context) {
        boolean playing = stage.mineTitle() != null;
        stage.stop();
        say(context, playing ? Told.say("songs.stopped") : stage.heard() == null ? Told.say("lyrics.idle") : Told.say("songs.quiet"));
        return 1;
    }

    private int step(CommandContext<CommandSourceStack> context, boolean back) {
        if (!stage.steps()) {
            say(context, stage.heard() != null ? Told.say("songs.air") : outside(Told.say("songs.alone")));
            return 0;
        }
        stage.step(back, say(context));
        return 1;
    }

    private int listen(CommandContext<CommandSourceStack> context, Listen listen) {
        stage.listen(listen);
        say(context, switch (listen) {
            case FOLLOW -> Told.say("listen.follow");
            case MUTED -> Told.say("listen.muted");
            case PERSONAL -> Told.say("listen.personal");
        });
        return 1;
    }

    private int volume(CommandContext<CommandSourceStack> context, int percent) {
        config.volume.set(percent);
        say(context, Told.say("songs.volume", percent));
        return percent;
    }

    private int markBloom(CommandContext<CommandSourceStack> context) {
        // 先取位置再做别的，打点时刻才准。
        long ms = Math.round(songs.positionMs());
        if (absent(context)) return 0;
        String at = Told.say("songs.mark", SongPlayer.time(ms), ms);
        try {
            var saved = draft.mark(songs.track().song(), Kind.BLOOM, ms);
            say(context, Told.say("songs.draft", at, saved.count(), gameDirectory.relativize(saved.file())));
        } catch (IOException e) {
            say(context, Told.say("songs.undrafted", at, e.getMessage()));
        }
        return 1;
    }

    /** 天空跟着别处时，说清楚该去哪里操作。 */
    private String outside(String otherwise) { return stage.onDesktop() ? Told.say("songs.desktop") : stage.onDisc() ? Told.say("songs.disc") : otherwise; }

    private boolean absent(CommandContext<CommandSourceStack> context) {
        if (songs.track() != null) return false;
        say(context, outside(Told.say("songs.idle")));
        return true;
    }
}
