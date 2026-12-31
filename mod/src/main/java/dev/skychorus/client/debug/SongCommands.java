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
import dev.skychorus.common.song.AudioProbe;
import dev.skychorus.common.song.Song;
import dev.skychorus.common.timeline.Show.Kind;
import java.io.IOException;
import java.nio.file.Path;
import java.util.Collection;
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
            say(context, "收件箱读不了，" + e.getMessage());
            return 0;
        }
        if (found.isEmpty()) {
            say(context, "收件箱是空的。把录音放进 " + stage.inbox().home() + "，同名的 .ttml、.lrc、.zh.lrc、.jpg 和 .show.json 会自动配对。支持 " + AudioProbe.KNOWN);
            return 0;
        }
        say(context, "收件箱里有 " + found.size() + " 首，点一下填入命令");
        for (Song song : found) {
            String extras = (song.lyrics() == null ? "" : " 歌词") + (song.translation() == null ? "" : " 译文") + (song.show() == null ? "" : " 演出标记");
            context.getSource().sendSuccess(() -> Component.literal("  " + song.file() + extras).withStyle(style ->
                    style.withClickEvent(new ClickEvent(ClickEvent.Action.SUGGEST_COMMAND, "/skychorus play " + song.file()))), false);
        }
        return found.size();
    }

    private int play(CommandContext<CommandSourceStack> context, String name) {
        try {
            stage.play(stage.inbox().find(name), say(context));
        } catch (IOException | IllegalArgumentException e) {
            say(context, e.getMessage());
            return 0;
        }
        return 1;
    }

    private int hold(CommandContext<CommandSourceStack> context, boolean pause) {
        if (absent(context)) return 0;
        if (stage.heard() != null) {
            say(context, "正在听世界广播，它由宇宙闪烁仪或智子控制。想听自己的用 /skychorus listen personal");
            return 0;
        }
        songs.pause(pause);
        say(context, (pause ? "暂停在 " : "从这里继续 ") + SongPlayer.time(songs.positionMs()));
        return 1;
    }

    private int seek(CommandContext<CommandSourceStack> context, double seconds) {
        if (absent(context) || stage.heard() != null) return 0;
        double ms = Math.min(seconds * 1000, songs.track().durationMs());
        songs.seek(ms);
        say(context, "跳到 " + SongPlayer.time(ms));
        return 1;
    }

    private int stop(CommandContext<CommandSourceStack> context) {
        boolean playing = stage.mineTitle() != null;
        stage.stop();
        say(context, playing ? "已停止" : stage.heard() == null ? "没有在放歌" : "随身听没有在放歌。不想听世界广播可以用 /skychorus listen muted");
        return 1;
    }

    private int listen(CommandContext<CommandSourceStack> context, Listen listen) {
        stage.listen(listen);
        say(context, switch (listen) {
            case FOLLOW -> "跟随世界广播";
            case MUTED -> "世界广播在本机静音，别人照常听得到";
            case PERSONAL -> "不听世界广播，只用随身听";
        });
        return 1;
    }

    private int volume(CommandContext<CommandSourceStack> context, int percent) {
        config.volume.set(percent);
        say(context, "音量 " + percent + "，与游戏主音量相乘");
        return percent;
    }

    private int markBloom(CommandContext<CommandSourceStack> context) {
        // 先取位置再做别的，打点时刻才准。
        long ms = Math.round(songs.positionMs());
        if (absent(context)) return 0;
        String at = "齐亮记在 %s（atMs %d），".formatted(SongPlayer.time(ms), ms);
        try {
            var saved = draft.mark(songs.track().song(), Kind.BLOOM, ms);
            say(context, at + "草案共 " + saved.count() + " 个标记，" + gameDirectory.relativize(saved.file()));
        } catch (IOException e) {
            say(context, at + "但没有写进草案，" + e.getMessage());
        }
        return 1;
    }

    private boolean absent(CommandContext<CommandSourceStack> context) {
        if (songs.track() != null) return false;
        say(context, stage.outside() ? "正跟随电脑播放器，暂停和跳转要在那边操作。微调用 /skychorus desktop offset" : "没有在放歌，用 /skychorus play 看看收件箱");
        return true;
    }
}
