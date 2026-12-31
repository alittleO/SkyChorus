package dev.skychorus.client.debug;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertThrows;
import static org.junit.Assert.assertTrue;

import com.mojang.brigadier.CommandDispatcher;
import com.mojang.brigadier.exceptions.CommandSyntaxException;
import dev.skychorus.Fixtures;
import dev.skychorus.client.audio.Beat;
import dev.skychorus.client.audio.Inbox;
import dev.skychorus.client.audio.Playing;
import dev.skychorus.client.audio.Speakers;
import dev.skychorus.client.audio.Track;
import dev.skychorus.client.config.Config;
import dev.skychorus.client.config.Setting;
import dev.skychorus.common.Told;
import dev.skychorus.common.online.OnlineLink;
import dev.skychorus.common.song.AudioProbe;
import java.io.IOException;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.regex.Pattern;
import net.minecraft.commands.CommandSource;
import net.minecraft.commands.CommandSourceStack;
import net.minecraft.network.chat.Component;
import net.minecraft.world.phys.Vec2;
import net.minecraft.world.phys.Vec3;
import org.junit.After;
import org.junit.Rule;
import org.junit.Test;
import org.junit.function.ThrowingRunnable;
import org.junit.rules.TemporaryFolder;

/** 命令的回话和出错的原因，换成英文后还是一句完整的英文。 */
public class CommandTextTest {
    private static final Pattern HAN = Pattern.compile("[\\p{IsHan}\\u3000-\\u303f\\uff00-\\uffef]");
    @Rule public final TemporaryFolder temporary = new TemporaryFolder();
    private final List<String> heard = new ArrayList<>();

    @After
    public void backToChinese() { Fixtures.speak("zh_cn"); }

    /** 没有游戏在运行，只接住命令说的话。 */
    private CommandSourceStack player() {
        CommandSource source = new CommandSource() {
            @Override public void sendSystemMessage(Component text) { heard.add(text.getString()); }
            @Override public boolean acceptsSuccess() { return true; }
            @Override public boolean acceptsFailure() { return true; }
            @Override public boolean shouldInformAdmins() { return false; }
        };
        return new CommandSourceStack(source, Vec3.ZERO, Vec2.ZERO, null, 0, "player", Component.literal("player"), null, null);
    }

    private static final Playing SILENT = new Playing() {
        @Override public Track track() { return null; }
        @Override public double positionMs() { return 0; }
        @Override public boolean paused() { return false; }
        @Override public Beat.Level beat() { return null; }
    };

    private List<String> run(String... commands) throws CommandSyntaxException {
        var config = new Config(temporary.getRoot().toPath());
        var dispatcher = new CommandDispatcher<CommandSourceStack>();
        new ConfigCommands(config, null).register(dispatcher);
        new LyricCommands(SILENT, config, null).register(dispatcher);
        new SpeakerCommands(new Speakers(config), null, config).register(dispatcher);
        heard.clear();
        for (String command : commands) dispatcher.execute("skychorus " + command, player());
        return List.copyOf(heard);
    }

    private static void english(String text) {
        assertFalse(text, text.isBlank() || HAN.matcher(text).find());
        assertFalse("键没有翻成话：" + text, text.contains("skychorus.") && !text.contains("/skychorus"));
        assertFalse("还有没填上的空：" + text, text.contains("%s") || text.contains("null"));
    }

    @Test
    public void commandsAnswerInTheGamesLanguage() throws CommandSyntaxException {
        String[] all = {"config", "config font", "config font.size", "config desktop.player", "config volume loud", "config font comic", "config hifi maybe", "lyrics", "speaker clear", "speaker remove 3"};
        Fixtures.speak("en_us");
        List<String> said = run(all);
        said.forEach(CommandTextTest::english);
        assertTrue(said.toString(), said.contains("[SkyChorus] volume: Use a number from 0 to 100"));
        assertTrue(said.toString(), said.contains("[SkyChorus] Nothing is playing"));
        assertTrue(said.toString(), said.contains("[SkyChorus] There is no speaker with the ID 3"));
        assertTrue(said.toString(), said.stream().anyMatch(s -> s.startsWith("[SkyChorus] font = zhuque. Chinese font. Bundled:") && s.contains(", one of zhuque, chunfeng, longcang, yozai, kai, system, sans, custom")));
        Fixtures.speak("zh_cn");
        List<String> chinese = run(all);
        assertEquals("说的句数一样", said.size(), chinese.size());
        assertTrue(chinese.toString(), chinese.contains("[SkyChorus] volume 只能是 0 到 100 的数字"));
        assertTrue(chinese.toString(), chinese.contains("[SkyChorus] 没有在放歌"));
    }

    @Test
    public void everySettingIsExplained() {
        for (String code : List.of("en_us", "zh_cn")) {
            Fixtures.speak(code);
            for (Setting<?> s : new Config(temporary.getRoot().toPath()).all()) {
                assertFalse(s.key, s.note().equals("skychorus.note." + s.key));
                assertEquals(s.key + " " + s.note(), code.equals("zh_cn"), HAN.matcher(s.note()).find());
            }
        }
    }

    private static String refused(ThrowingRunnable what) { return Told.why(assertThrows(Exception.class, what)).getString(); }

    @Test
    public void refusalsAreEnglishToo() throws IOException {
        Path game = temporary.getRoot().toPath(), files = game.resolve("files");
        var inbox = new Inbox(game, null);
        String text = "RIFF nothing here";
        Path fake = Fixtures.put(files, "fake.wav", text), flac = Fixtures.put(files, "fake.flac", text), song = Fixtures.put(files, "fake.m4a", text);
        ThrowingRunnable[] all = {
            () -> OnlineLink.of("x".repeat(2001)), () -> OnlineLink.of("https://example.org/page.html"), () -> OnlineLink.of("https://music.163.com/#/song"),
            () -> OnlineLink.of("https://music.163.com/#/program?id=5"), () -> OnlineLink.of("https://y.qq.com/n/ryqq/playlist/123"), () -> OnlineLink.of("https://www.bilibili.com/bangumi/play/ep1"),
            () -> AudioProbe.read(fake), () -> AudioProbe.read(flac), () -> AudioProbe.read(song), () -> inbox.find("nothing")};
        List<String> chinese = new ArrayList<>(), english = new ArrayList<>();
        Fixtures.speak("zh_cn");
        for (var what : all) chinese.add(refused(what));
        Fixtures.speak("en_us");
        for (var what : all) english.add(refused(what));
        for (int i = 0; i < all.length; i++) {
            english(english.get(i));
            assertTrue(chinese.get(i), HAN.matcher(chinese.get(i)).find());
        }
        assertTrue("各说各的原因 " + english, new HashSet<>(english).size() >= all.length - 2);
    }
}
