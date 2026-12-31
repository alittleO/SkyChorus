package dev.skychorus.client.debug;

import static dev.skychorus.client.debug.SkyCommands.say;

import com.mojang.brigadier.CommandDispatcher;
import com.mojang.brigadier.arguments.StringArgumentType;
import com.mojang.brigadier.builder.RequiredArgumentBuilder;
import com.mojang.brigadier.context.CommandContext;
import dev.skychorus.client.config.Config;
import dev.skychorus.client.config.Setting;
import dev.skychorus.client.config.Setting.Range;
import dev.skychorus.client.sky.SkyRenderer;
import dev.skychorus.common.Told;
import java.util.Locale;
import java.util.function.UnaryOperator;
import net.minecraft.client.Minecraft;
import net.minecraft.commands.CommandSourceStack;
import net.minecraft.commands.Commands;
import net.minecraft.network.chat.ClickEvent;
import net.minecraft.network.chat.Component;

/** 查看和修改设置，存下和切换预设。只在本机生效，改完立即写进文件。 */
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
            config.presets.reload();
            return changed(c, Told.say("config.read", config.file().getFileName()));
        }));
        var presets = Commands.literal("preset").executes(this::presets)
                .then(Commands.literal("save").then(name().executes(c -> preset(c, name -> Told.say("preset.saved", config.presets.save(name))))))
                .then(Commands.literal("use").then(name().executes(this::use)))
                .then(Commands.literal("delete").then(name().executes(c -> preset(c, name -> {
                    config.presets.remove(name);
                    return Told.say("preset.deleted", name);
                }))));
        dispatcher.register(Commands.literal("skychorus").then(root).then(presets));
    }

    /** 预设的名字，按已经打的几个字补全。 */
    private RequiredArgumentBuilder<CommandSourceStack, String> name() {
        return Commands.argument("name", StringArgumentType.greedyString()).suggests((c, b) -> {
            for (String name : config.presets.names()) if (name.toLowerCase(Locale.ROOT).startsWith(b.getRemainingLowerCase())) b.suggest(name);
            return b.buildFuture();
        });
    }

    private int presets(CommandContext<CommandSourceStack> context) {
        var names = config.presets.names();
        say(context, names.isEmpty() ? Told.say("preset.none") : Told.say("preset.list", config.presets.file()));
        for (String name : names) {
            String tail = !name.equals(config.presets.now()) ? "" : Told.say("brackets", Told.say(config.presets.changed() ? "preset.changed" : "preset.now"));
            context.getSource().sendSuccess(() -> Component.literal("  " + name + tail).withStyle(style ->
                    style.withClickEvent(new ClickEvent(ClickEvent.Action.SUGGEST_COMMAND, "/skychorus preset use " + name))), false);
        }
        return names.size();
    }

    private int use(CommandContext<CommandSourceStack> context) {
        boolean[] fonts = new boolean[1];
        int done = preset(context, name -> {
            fonts[0] = config.presets.use(name);
            return Told.say("preset.used", name);
        });
        if (fonts[0]) sky.restyle(report -> Minecraft.getInstance().execute(() -> say(context, report)));
        return done;
    }

    private int preset(CommandContext<CommandSourceStack> context, UnaryOperator<String> work) {
        try {
            say(context, work.apply(StringArgumentType.getString(context, "name").strip()));
        } catch (IllegalArgumentException e) {
            say(context, e.getMessage());
            return 0;
        }
        String problem = config.presets.problem();
        if (problem != null) say(context, problem);
        return 1;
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
