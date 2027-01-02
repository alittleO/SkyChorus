package dev.skychorus.client.debug;

import static dev.skychorus.client.debug.SkyCommands.say;

import com.mojang.brigadier.CommandDispatcher;
import com.mojang.brigadier.arguments.DoubleArgumentType;
import com.mojang.brigadier.arguments.IntegerArgumentType;
import com.mojang.brigadier.arguments.StringArgumentType;
import com.mojang.brigadier.builder.LiteralArgumentBuilder;
import com.mojang.brigadier.context.CommandContext;
import dev.skychorus.client.audio.SongPlayer;
import dev.skychorus.client.compat.NetMusicDiscs;
import dev.skychorus.client.compat.NetMusicDiscs.Disc;
import dev.skychorus.client.desktop.Desktop;
import dev.skychorus.client.online.Online;
import dev.skychorus.client.online.OnlineSong;
import dev.skychorus.client.online.OnlineSource.Page;
import dev.skychorus.client.play.Stage;
import dev.skychorus.common.Told;
import dev.skychorus.common.compat.NetMusic;
import dev.skychorus.common.online.OnlineLink.Site;
import java.io.IOException;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import net.minecraft.client.Minecraft;
import net.minecraft.commands.CommandSourceStack;
import net.minecraft.commands.Commands;
import net.minecraft.network.chat.ClickEvent;
import net.minecraft.network.chat.Component;

/** 在线取歌、跟随电脑播放器和 NetMusic 唱片。只在本机生效，界面里都有对应的一处。 */
public final class OnlineCommands {
    private static final int SHOWN = 20;
    private final Stage stage;
    private final Online online;
    private final Desktop desktop;
    private final Path game;
    /** 上次找到的，用编号点。 */
    private Page found = Page.EMPTY;
    private List<Disc> discs = List.of();

    public OnlineCommands(Stage stage, Online online, Desktop desktop, Path gameDirectory) {
        this.stage = stage;
        this.online = online;
        this.desktop = desktop;
        game = gameDirectory;
    }

    public void register(CommandDispatcher<CommandSourceStack> dispatcher) {
        dispatcher.register(Commands.literal("skychorus")
                .then(Commands.literal("online")
                        .then(find("find", Site.NETEASE))
                        .then(find("qq", Site.QQ))
                        .then(Commands.literal("play").then(Commands.argument("number", IntegerArgumentType.integer(1, 500)).executes(c -> play(c, IntegerArgumentType.getInteger(c, "number")))))
                        .then(Commands.literal("save").executes(c -> {
                            stage.keep(say(c), () -> {});
                            return 1;
                        })))
                .then(Commands.literal("desktop").executes(this::status)
                        .then(Commands.literal("on").executes(c -> follow(c, true)))
                        .then(Commands.literal("off").executes(c -> follow(c, false)))
                        .then(Commands.literal("offset").then(Commands.argument("ms", IntegerArgumentType.integer(-10_000, 10_000)).executes(this::offset)))
                        .then(Commands.literal("at").then(Commands.argument("seconds", DoubleArgumentType.doubleArg(0, 86_400)).executes(this::align))))
                .then(Commands.literal("disc").requires(s -> NetMusic.present()).executes(this::discs)
                        .then(Commands.literal("burn").executes(c -> {
                            stage.burn(say(c));
                            return 1;
                        }))
                        .then(Commands.argument("number", IntegerArgumentType.integer(1, 1000)).executes(c -> disc(c, false))
                                .then(Commands.literal("confirm").executes(c -> disc(c, true))))));
    }

    private LiteralArgumentBuilder<CommandSourceStack> find(String name, Site site) {
        return Commands.literal(name).then(Commands.argument("words", StringArgumentType.greedyString()).executes(c -> find(c, StringArgumentType.getString(c, "words"), site)));
    }

    private int find(CommandContext<CommandSourceStack> context, String words, Site site) {
        say(context, Told.say("find.searching"));
        online.find(words, site, page -> {
            found = page;
            if (page.songs().isEmpty()) {
                say(context, Told.say("online.none"));
                return;
            }
            say(context, Told.say("find.found", (page.title().isEmpty() ? "" : Told.say("find.title", page.title())), page.songs().size(), (page.songs().size() > SHOWN ? Told.say("find.more", SHOWN) : "")));
            for (int i = 0; i < Math.min(SHOWN, page.songs().size()); i++) {
                OnlineSong s = page.songs().get(i);
                suggest(context, "  " + (i + 1) + "  " + s.name() + (s.bar() == null ? "" : Told.say("brackets", s.bar().tag())), "/skychorus online play " + (i + 1));
            }
        }, reason -> say(context, reason));
        return 1;
    }

    private static void suggest(CommandContext<CommandSourceStack> context, String text, String command) {
        context.getSource().sendSuccess(() -> Component.literal(text).withStyle(style -> style.withClickEvent(new ClickEvent(ClickEvent.Action.SUGGEST_COMMAND, command))), false);
    }

    private int play(CommandContext<CommandSourceStack> context, int number) {
        if (number > found.songs().size()) {
            say(context, Told.say("find.missing"));
            return 0;
        }
        stage.play(found.songs().get(number - 1), found.list(), say(context));
        return 1;
    }

    // ---- 电脑播放器

    private int status(CommandContext<CommandSourceStack> context) {
        if (Desktop.unsupported() != null) say(context, Desktop.unsupported());
        else desktop.describe().forEach(line -> say(context, line));
        return 1;
    }

    private int follow(CommandContext<CommandSourceStack> context, boolean on) {
        stage.follow(on, say(context));
        return 1;
    }

    private int offset(CommandContext<CommandSourceStack> context) {
        if (desktop.player() == null) {
            say(context, Told.say("follow.none"));
            return 0;
        }
        desktop.offset(IntegerArgumentType.getInteger(context, "ms"));
        say(context, Told.say("follow.offset", desktop.player(), "%+d".formatted(desktop.offset())));
        return 1;
    }

    private int align(CommandContext<CommandSourceStack> context) {
        if (!desktop.guessed()) {
            say(context, desktop.player() == null ? Told.say("follow.none") : Told.say("follow.exact"));
            return 0;
        }
        double ms = DoubleArgumentType.getDouble(context, "seconds") * 1000;
        desktop.at(ms);
        say(context, Told.say("follow.at", SongPlayer.time(ms)));
        return 1;
    }

    // ---- NetMusic

    private int discs(CommandContext<CommandSourceStack> context) {
        List<Disc> all = new ArrayList<>(NetMusicDiscs.carried(Minecraft.getInstance().player));
        try {
            all.addAll(NetMusicDiscs.listed(game));
        } catch (IOException e) {
            say(context, e.getMessage());
        }
        discs = all;
        say(context, all.isEmpty() ? Told.say("disc.none") : Told.say("disc.found", all.size()));
        for (int i = 0; i < Math.min(SHOWN, all.size()); i++) {
            Disc d = all.get(i);
            suggest(context, "  " + (i + 1) + "  " + d.song().name() + (d.listed() ? Told.say("disc.fromlist") : "") + (d.host() != null ? Told.say("brackets", d.host()) : ""), "/skychorus disc " + (i + 1));
        }
        return all.size();
    }

    private int disc(CommandContext<CommandSourceStack> context, boolean sure) {
        int number = IntegerArgumentType.getInteger(context, "number");
        if (number > discs.size()) {
            say(context, Told.say("disc.missing"));
            return 0;
        }
        Disc d = discs.get(number - 1);
        if (d.refuse() != null) say(context, d.refuse());
        else if (d.host() != null && !sure) suggest(context, Told.say("disc.confirm", d.host().toLowerCase(Locale.ROOT)), "/skychorus disc " + number + " confirm");
        else stage.play(d.song(), NetMusicDiscs.list(discs, d), say(context));
        return 1;
    }
}
