package dev.skychorus.client.debug;

import com.mojang.brigadier.CommandDispatcher;
import com.mojang.brigadier.arguments.FloatArgumentType;
import com.mojang.brigadier.context.CommandContext;
import dev.skychorus.client.audio.SongPlayer;
import dev.skychorus.client.lyrics.LyricMatch;
import dev.skychorus.client.play.Program;
import dev.skychorus.client.play.Say;
import dev.skychorus.client.play.Stage;
import dev.skychorus.client.sky.DemoState;
import dev.skychorus.client.sky.DemoState.Mode;
import dev.skychorus.client.sky.SkyLayout;
import dev.skychorus.client.sky.SkyRenderer;
import dev.skychorus.common.timeline.DemoTimeline.Demo;
import java.util.List;
import java.util.Locale;
import net.minecraft.client.Camera;
import net.minecraft.client.Minecraft;
import net.minecraft.commands.CommandSourceStack;
import net.minecraft.commands.Commands;
import net.minecraft.network.chat.ClickEvent;
import net.minecraft.network.chat.Component;
import net.minecraft.util.Mth;

/** 天空层的实测命令。只在本机生效，不发往服务器，不需要权限。 */
public final class SkyCommands {
    private final SkyRenderer sky;
    private final SongPlayer songs;
    private final Program program;
    private final Stage stage;

    public SkyCommands(SkyRenderer sky, SongPlayer songs, Program program, Stage stage) {
        this.sky = sky;
        this.songs = songs;
        this.program = program;
        this.stage = stage;
    }

    public void register(CommandDispatcher<CommandSourceStack> dispatcher) {
        var anchor = Commands.literal("anchor").executes(this::anchorToView)
                .then(Commands.argument("yaw", FloatArgumentType.floatArg(-360, 360))
                        .then(Commands.argument("elevation", FloatArgumentType.floatArg(0, SkyLayout.MAX_ELEVATION))
                                .executes(c -> anchor(c, FloatArgumentType.getFloat(c, "yaw"),
                                        FloatArgumentType.getFloat(c, "elevation")))));
        var demo = Commands.literal("demo");
        for (Demo value : Demo.values()) demo.then(Commands.literal(name(value)).executes(c -> demo(c, value)));
        var mode = Commands.literal("mode");
        for (Mode value : Mode.values()) mode.then(Commands.literal(name(value)).executes(c -> mode(c, value)));
        dispatcher.register(Commands.literal("skychorus")
                .then(Commands.literal("sky").then(anchor).then(demo).then(mode))
                .then(Commands.literal("debug").executes(c -> {
                    songs.describe().forEach(line -> say(c, line));
                    sky.inspect(line -> say(c, line));
                    return 1;
                })));
    }

    private int anchorToView(CommandContext<CommandSourceStack> context) {
        Camera camera = Minecraft.getInstance().gameRenderer.getMainCamera();
        return anchor(context, camera.getYRot(), Mth.clamp(-camera.getXRot(), 0, SkyLayout.MAX_ELEVATION));
    }

    private int anchor(CommandContext<CommandSourceStack> context, float yaw, float elevation) {
        DemoState state = sky.state;
        stage.anchor(yaw, elevation);
        say(context, "歌词锁定在方位 %.1f，仰角 %.1f".formatted(state.yaw(), state.elevation()));
        return 1;
    }

    private int demo(CommandContext<CommandSourceStack> context, Demo demo) {
        DemoState state = sky.state;
        if (program.track() != null) {
            say(context, "正在放歌，先用 /skychorus stop 停下再看演示");
            return 0;
        }
        sky.retry();
        state.play(demo, Mth.wrapDegrees(Minecraft.getInstance().gameRenderer.getMainCamera().getYRot()));
        say(context, switch (demo) {
            case OFF -> "演示已关闭";
            case STATIC -> "静态测试句，方位 %.1f 仰角 %.1f".formatted(state.yaw(), state.elevation());
            case CYCLE -> "模拟换句，每 4.4 秒一句";
            case BLOOM -> "重音齐亮一次，约 2 秒";
            case SONG -> "四句原创短歌，带逐字、译文、星尘和回响词，循环播放，没有声音";
        });
        return 1;
    }

    private int mode(CommandContext<CommandSourceStack> context, Mode mode) {
        sky.retry();
        sky.state.mode = mode;
        say(context, switch (mode) {
            case AUTO -> "自动选择绘制路径";
            case AFTER_SKY -> "强制在天空阶段绘制，仅供对照";
            case POST_DUAL_DEPTH -> "强制在世界画完后按深度合成";
            case SUBTITLE -> "改用屏幕小字幕，天空层停用";
        });
        return 1;
    }

    private static String name(Enum<?> value) { return value.name().toLowerCase(Locale.ROOT); }

    /** 后台做完以后写进聊天栏。需要点一下的地方带上可点击的命令。 */
    static Say say(CommandContext<CommandSourceStack> context) {
        return new Say() {
            @Override public void line(String text) { say(context, text); }
            @Override public void offline(String text) { suggest("[SkyChorus] " + text, "/skychorus config online on"); }
            @Override public void choices(List<LyricMatch> found) {
                for (int i = 0; i < found.size(); i++) suggest("  " + (i + 1) + "  " + found.get(i).describe(), "/skychorus lyrics use " + (i + 1));
            }

            private void suggest(String text, String command) {
                context.getSource().sendSuccess(() -> Component.literal(text).withStyle(style ->
                        style.withClickEvent(new ClickEvent(ClickEvent.Action.SUGGEST_COMMAND, command))), false);
            }
        };
    }

    static void say(CommandContext<CommandSourceStack> context, String text) {
        context.getSource().sendSuccess(() -> Component.literal("[SkyChorus] " + text), false);
    }
}
