package dev.skychorus.server.station;

import com.mojang.authlib.GameProfile;
import com.mojang.brigadier.CommandDispatcher;
import com.mojang.brigadier.arguments.BoolArgumentType;
import com.mojang.brigadier.arguments.StringArgumentType;
import com.mojang.brigadier.builder.ArgumentBuilder;
import com.mojang.brigadier.builder.LiteralArgumentBuilder;
import com.mojang.brigadier.builder.RequiredArgumentBuilder;
import com.mojang.brigadier.context.CommandContext;
import com.mojang.brigadier.exceptions.CommandSyntaxException;
import dev.skychorus.common.Told;
import dev.skychorus.common.library.Catalog.Paper;
import dev.skychorus.common.library.Catalog.Stage;
import dev.skychorus.common.online.Sources;
import dev.skychorus.common.station.Action;
import dev.skychorus.common.station.Aim;
import dev.skychorus.common.station.Target;
import dev.skychorus.server.library.LibraryServer;
import dev.skychorus.server.library.ServerConfig;
import dev.skychorus.server.library.Submissions.Held;
import dev.skychorus.server.library.Track;
import java.util.List;
import java.util.UUID;
import java.util.function.Consumer;
import java.util.function.Function;
import java.util.stream.Stream;
import net.minecraft.commands.CommandSourceStack;
import net.minecraft.commands.Commands;
import net.minecraft.commands.SharedSuggestionProvider;
import net.minecraft.commands.arguments.GameProfileArgument;
import net.minecraft.network.chat.Component;

/** 服主用的 /skystation，控制台里也能用。界面上能做的，这里都有一条。 */
final class StationCommands {
    private interface Work { void run(LibraryServer library, CommandContext<CommandSourceStack> context, Consumer<Component> say) throws CommandSyntaxException; }

    private StationCommands() {}

    static void register(CommandDispatcher<CommandSourceStack> dispatcher) {
        dispatcher.register(Commands.literal("skystation").requires(StationCommands::manages)
                .then(run(Commands.literal("scan"), (l, c, say) -> l.scan(() -> {
                    say.accept(tr("scan", l.waiting().size()));
                    l.waiting().stream().limit(50).forEach(f -> say.accept(Component.literal("  " + f)));
                })))
                .then(Commands.literal("publish")
                        .then(run(Commands.literal("all"), (l, c, say) -> l.scan(() -> {
                            if (l.waiting().isEmpty()) say.accept(tr("scan", 0));
                            l.waiting().forEach(f -> l.publish(f, say));
                        })))
                        .then(run(text("file", l -> l.waiting().stream(), true), (l, c, say) -> l.publish(get(c, "file"), say))))
                .then(run(Commands.literal("tracks"), (l, c, say) -> {
                    List<Track> all = l.library().tracks();
                    say.accept(tr("tracks", all.size()));
                    all.stream().limit(100).forEach(t -> say.accept(Component.literal("  " + t.id() + "  " + name(t) + "  v" + t.current().number())));
                }))
                .then(run(Commands.literal("pending"), (l, c, say) -> {
                    List<Paper> all = l.submissions().all().stream().map(Held::paper).filter(p -> p.stage() == Stage.PENDING).toList();
                    say.accept(tr("pending", all.size()));
                    all.forEach(p -> say.accept(Component.literal("  " + p.id() + "  " + p.song().title() + "  " + p.by())));
                }))
                .then(Commands.literal("approve").then(run(submission(), (l, c, say) -> l.approve(get(c, "id"), say))))
                .then(Commands.literal("reject").then(submission().then(run(Commands.argument("reason", StringArgumentType.greedyString()),
                        (l, c, say) -> l.reject(get(c, "id"), get(c, "reason"), say)))))
                .then(Commands.literal("retire").then(run(track(), (l, c, say) -> l.retire(get(c, "track"), say))))
                .then(Commands.literal("air").then(run(track(), (l, c, say) -> {
                    Track t = l.library().track(get(c, "track"));
                    if (t == null) say.accept(tr("missing", get(c, "track")));
                    else if (StationServer.apply(c.getSource().getServer(), new Action.Air(Target.world(), t.ref(), "", Aim.OWN, 0)) == null) say.accept(tr("aired", t.title()));
                })))
                .then(run(Commands.literal("cease"), (l, c, say) -> {
                    int before = StationServer.air(c.getSource().getServer()).size();
                    StationServer.pull(c.getSource().getServer(), b -> true);
                    say.accept(tr("ceased", before));
                }))
                .then(Commands.literal("playlist")
                        .then(run(Commands.literal("list"), (l, c, say) -> {
                            say.accept(tr("playlists", l.playlists().all().size()));
                            l.playlists().all().forEach((name, tracks) -> say.accept(Component.literal("  " + name + "  " + tracks.size())));
                        }))
                        .then(Commands.literal("add").then(playlist().then(run(track(), (l, c, say) -> {
                            String track = get(c, "track");
                            if (l.library().track(track) == null) say.accept(tr("missing", track));
                            else l.edit(lists -> lists.add(get(c, "name"), track), say, tr("playlist.added", l.library().track(track).title(), get(c, "name")));
                        }))))
                        .then(Commands.literal("remove").then(playlist().then(run(track(), (l, c, say) ->
                                l.edit(lists -> lists.remove(get(c, "name"), get(c, "track")), say, tr("playlist.removed", get(c, "name")))))))
                        .then(Commands.literal("play").then(run(playlist(), (l, c, say) -> {
                            boolean any = StationServer.perform(c.getSource().getServer(), l.playlists().tracks(get(c, "name")));
                            say.accept(any ? tr("aired", get(c, "name")) : tr("playlist.empty", get(c, "name")));
                        }))))
                .then(sources())
                .then(names("manager", ServerConfig::managers, ServerConfig::manager))
                .then(names("contributor", ServerConfig::contributors, ServerConfig::contributor)
                        .then(Commands.literal("open").then(run(Commands.argument("on", BoolArgumentType.bool()), (l, c, say) -> {
                            boolean on = BoolArgumentType.getBool(c, "on");
                            l.configure(s -> s.open(on), say, tr(on ? "open.on" : "open.off"));
                        })))));
    }

    private static boolean manages(CommandSourceStack source) {
        return source.hasPermission(2) || source.getPlayer() != null && LibraryServer.manages(source.getPlayer());
    }

    /** 允许投稿的在线来源，只有管理员能改。 */
    private static LiteralArgumentBuilder<CommandSourceStack> sources() {
        return Commands.literal("source").requires(StationCommands::owns)
                .then(run(Commands.literal("list"), (l, c, say) -> say.accept(l.config().sources().isEmpty() ? tr("source.none") : tr("source.list", Told.list(l.config().sources())))))
                .then(Commands.literal("add").then(run(Commands.argument("domain", StringArgumentType.greedyString()), (l, c, say) -> {
                    String domain = Sources.domain(get(c, "domain"));
                    if (domain == null) say.accept(tr("source.bad"));
                    else l.configure(s -> s.source(domain, true), say, tr("source.added", domain));
                })))
                .then(Commands.literal("remove").then(run(text("domain", l -> l.config().sources().stream(), true), (l, c, say) -> {
                    String domain = Sources.domain(get(c, "domain"));
                    if (domain == null || !l.config().sources().contains(domain)) say.accept(tr("source.bad"));
                    else l.configure(s -> s.source(domain, false), say, tr("source.removed", domain));
                })));
    }

    private static boolean owns(CommandSourceStack source) { return source.hasPermission(2) || source.getPlayer() != null && LibraryServer.owns(source.getPlayer()); }

    private interface Change { ServerConfig apply(ServerConfig config, UUID who, String name); }

    /** 台长和投稿人的名单，只有管理员能改。 */
    private static LiteralArgumentBuilder<CommandSourceStack> names(String key, Function<ServerConfig, java.util.Map<UUID, String>> list, Change change) {
        return Commands.literal(key).requires(StationCommands::owns)
                .then(run(Commands.literal("list"), (l, c, say) -> say.accept(tr(key + ".list", Told.list(list.apply(l.config()).values())))))
                .then(Commands.literal("add").then(run(Commands.argument("player", GameProfileArgument.gameProfile()), (l, c, say) -> {
                    for (GameProfile p : GameProfileArgument.getGameProfiles(c, "player")) {
                        l.configure(s -> change.apply(s, p.getId(), p.getName()), say, tr(key + ".added", p.getName()));
                    }
                })))
                .then(Commands.literal("remove").then(run(Commands.argument("player", GameProfileArgument.gameProfile()), (l, c, say) -> {
                    for (GameProfile p : GameProfileArgument.getGameProfiles(c, "player")) {
                        l.configure(s -> change.apply(s, p.getId(), null), say, tr(key + ".removed", p.getName()));
                    }
                })));
    }

    private static <T extends ArgumentBuilder<CommandSourceStack, T>> T run(T node, Work work) {
        return node.executes(c -> {
            Consumer<Component> say = text -> c.getSource().sendSuccess(() -> text, false);
            LibraryServer library = LibraryServer.get();
            if (library == null) {
                c.getSource().sendFailure(tr("closed"));
                return 0;
            }
            work.run(library, c, say);
            return 1;
        });
    }

    private static RequiredArgumentBuilder<CommandSourceStack, String> text(String name, Function<LibraryServer, Stream<String>> choices, boolean rest) {
        return Commands.argument(name, rest ? StringArgumentType.greedyString() : StringArgumentType.string()).suggests((c, builder) -> {
            LibraryServer library = LibraryServer.get();
            return library == null ? builder.buildFuture() : SharedSuggestionProvider.suggest(choices.apply(library), builder);
        });
    }

    private static RequiredArgumentBuilder<CommandSourceStack, String> submission() {
        return text("id", l -> l.submissions().all().stream().map(Held::paper).filter(p -> p.stage() == Stage.PENDING).map(Paper::id), false);
    }

    /** 编号记不住，提示里带上歌名。 */
    private static RequiredArgumentBuilder<CommandSourceStack, String> track() {
        return Commands.argument("track", StringArgumentType.word()).suggests((c, builder) -> {
            LibraryServer library = LibraryServer.get();
            String typed = builder.getRemaining().toLowerCase(java.util.Locale.ROOT);
            if (library != null) library.library().tracks().stream().filter(t -> t.id().startsWith(typed) || t.title().toLowerCase(java.util.Locale.ROOT).contains(typed))
                    .limit(100).forEach(t -> builder.suggest(t.id(), Component.literal(name(t))));
            return builder.buildFuture();
        });
    }

    private static RequiredArgumentBuilder<CommandSourceStack, String> playlist() {
        return text("name", l -> l.playlists().all().keySet().stream().map(StringArgumentType::escapeIfRequired), false);
    }

    private static String name(Track t) { return t.artist().isEmpty() ? t.title() : t.title() + " · " + t.artist(); }
    private static String get(CommandContext<CommandSourceStack> c, String name) { return StringArgumentType.getString(c, name); }
    private static Component tr(String key, Object... args) { return Component.translatable("skychorus.station." + key, args); }
}
