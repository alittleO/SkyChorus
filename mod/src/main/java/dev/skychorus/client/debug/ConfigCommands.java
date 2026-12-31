package dev.skychorus.client.debug;

import static dev.skychorus.client.debug.SkyCommands.say;

import com.mojang.brigadier.CommandDispatcher;
import com.mojang.brigadier.arguments.StringArgumentType;
import com.mojang.brigadier.context.CommandContext;
import dev.skychorus.client.config.Config;
import dev.skychorus.client.config.Setting;
import dev.skychorus.client.config.Setting.Range;
import dev.skychorus.client.sky.SkyRenderer;
import dev.skychorus.common.Told;
import net.minecraft.client.Minecraft;
import net.minecraft.commands.CommandSourceStack;
import net.minecraft.commands.Commands;
import net.minecraft.network.chat.ClickEvent;
import net.minecraft.network.chat.Component;

/** 查看和修改设置。只在本机生效，改完立即写进 config.json。 */
public final class ConfigCommands {
    private final Config config;
    private final SkyRenderer sky;

    public ConfigCommands(Config config, SkyRenderer sky) {
        this.config = config;
        this.sky = sky;
    }

    public void register(CommandDispatcher<CommandSourceStack> dispatcher) {
        var root = Commands.literal("config").executes(this::list);
        for (Setting<?> setting : config.all()) {
            root.then(Commands.literal(setting.key).executes(c -> show(c, setting))
                    .then(Commands.argument("value", StringArgumentType.greedyString()).suggests((c, b) -> {
                        for (String option : setting.options()) if (option.startsWith(b.getRemainingLowerCase())) b.suggest(option);
                        return b.buildFuture();
                    }).executes(c -> set(c, setting, StringArgumentType.getString(c, "value")))));
        }
        root.then(Commands.literal("reset").executes(c -> {
            config.resetAll();
            return changed(c, Told.say("config.reset"));
        }));
        root.then(Commands.literal("reload").executes(c -> {
            config.load();
            return changed(c, Told.say("config.read", config.file().getFileName()));
        }));
        dispatcher.register(Commands.literal("skychorus").then(root));
    }

    private int list(CommandContext<CommandSourceStack> context) {
        say(context, Told.say("config.list", config.file()));
        for (Setting<?> s : config.all()) {
            context.getSource().sendSuccess(() -> Component.literal("  " + s.key + " = " + s.show() + "  " + s.note()).withStyle(style ->
                    style.withClickEvent(new ClickEvent(ClickEvent.Action.SUGGEST_COMMAND, "/skychorus config " + s.key + " "))), false);
        }
        return config.all().size();
    }

    private int show(CommandContext<CommandSourceStack> context, Setting<?> s) {
        String choices = s instanceof Range r ? Told.say("config.range", r.min, r.max)
                : s instanceof Setting.Text ? "" : Told.say("config.choices", String.join(Told.say("comma"), s.options()));
        say(context, Told.say("config.line", s.key, s.show(), s.note(), choices));
        return 1;
    }

    private int set(CommandContext<CommandSourceStack> context, Setting<?> s, String value) {
        try {
            s.parse(value);
        } catch (IllegalArgumentException e) {
            say(context, Told.say("config.refused", s.key, e.getMessage()));
            return 0;
        }
        return changed(context, s.key + " = " + s.show(), s == config.font || s == config.fontCustom || s == config.latin || s == config.latinCustom);
    }

    private int changed(CommandContext<CommandSourceStack> context, String text) { return changed(context, text, true); }

    private int changed(CommandContext<CommandSourceStack> context, String text, boolean font) {
        say(context, text);
        String problem = config.problem();
        if (problem != null) say(context, problem);
        if (font) sky.restyle(report -> Minecraft.getInstance().execute(() -> say(context, report)));
        return 1;
    }
}
