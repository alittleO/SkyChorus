package dev.skychorus.server.disc;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNull;

import dev.skychorus.common.protocol.Payloads.Burn;
import java.util.List;
import org.junit.Test;

/** 客户端说的话不可信，写进唱片以前都要再查一遍。 */
public class DiscBurnerTest {
    private static Burn song(String url) { return new Burn(url, "晚风", List.of("甲"), 200); }

    @Test
    public void writtenTheWayNetMusicReadsIt() {
        assertEquals("{\"url\":\"https://songs.example/a.mp3\",\"name\":\"晚风\",\"time_second\":200,\"artists\":[\"甲\"]}", DiscBurner.write(song(" https://songs.example/a.mp3 ")).toString());
        var odd = DiscBurner.write(new Burn("https://songs.example/a.mp3", "§c晚\n风§", List.of("§l", " 乙 "), 1));
        assertEquals("颜色和换行不写进物品名", "晚风", odd.get("name").getAsString());
        assertEquals("[\"乙\"]", odd.get("artists").toString());
    }

    @Test
    public void onlyPublicAddressesAreWritten() {
        for (String good : List.of("http://songs.example/a.mp3", "https://8.8.8.8/a.mp3", "https://songs.example:8443/a?b=1")) assertNotNull(good, DiscBurner.write(song(good)));
        for (String bad : List.of("", "file:///C:/Users/x/a.mp3", "ftp://songs.example/a.mp3", "https://user:pass@songs.example/a.mp3", "http://localhost/a.mp3", "http://127.0.0.1/a.mp3", "http://192.168.1.1/a.mp3",
                "http://10.0.0.2:8080/a.mp3", "http://[::1]/a.mp3", "https://songs.example/a b.mp3", "https://songs.example/晚风.mp3", "https://songs.example/a\n.mp3")) assertNull(bad, DiscBurner.write(song(bad)));
    }

    @Test
    public void nonsenseIsRefused() {
        assertNull(DiscBurner.write(new Burn("https://songs.example/a.mp3", "§c \n", List.of(), 200)));
        for (int seconds : new int[] {-1, 0, 86_401}) assertNull(DiscBurner.write(new Burn("https://songs.example/a.mp3", "晚风", List.of(), seconds)));
    }
}
