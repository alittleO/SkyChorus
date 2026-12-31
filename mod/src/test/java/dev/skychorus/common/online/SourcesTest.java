package dev.skychorus.common.online;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

import java.net.InetAddress;
import java.util.List;
import org.junit.Test;

public class SourcesTest {
    @Test
    public void onlyListedDomainsPass() {
        List<String> all = List.of("music.163.com", "bilibili.com");
        assertTrue(Sources.allowed(all, "https://music.163.com/song?id=1"));
        assertTrue("子域名一起算", Sources.allowed(all, "https://www.bilibili.com/video/BV1"));
        for (String bad : List.of("https://163.com/", "https://evilbilibili.com/", "https://bilibili.com.evil.org/", "https://bilibili.com@evil.org/", "https://evil.org/?bilibili.com", "https://evil.org\\@bilibili.com/", "ftp://bilibili.com/", "bilibili.com", "")) {
            assertFalse(bad, Sources.allowed(all, bad));
        }
        assertFalse("空名单什么都不放行", Sources.allowed(List.of(), "https://music.163.com/song?id=1"));
    }

    @Test
    public void namesAreTidied() {
        assertEquals("music.163.com", Sources.domain(" https://Music.163.com/song?id=1 "));
        assertEquals("example.org", Sources.domain("*.example.org"));
        assertEquals("example.org", Sources.domain("example.org/a/b"));
        for (String bad : List.of("", "com", "*", "a b.org", "-a.org", "http://", "例子")) assertNull(bad, Sources.domain(bad));
        assertEquals("example.org", Sources.host("HTTPS://example.org:8443/x"));
        assertNull("不要带账号的", Sources.host("https://me:pw@example.org/"));
    }

    @Test
    public void theHomeNetworkIsOffLimits() throws Exception {
        for (String bad : List.of("127.0.0.1", "10.1.2.3", "172.16.0.1", "192.168.1.1", "169.254.169.254", "100.64.0.1", "0.0.0.0", "224.0.0.1", "255.255.255.255", "::1", "fe80::1", "fd00::1", "::ffff:192.168.1.1")) {
            assertFalse(bad, Sources.open(InetAddress.getByName(bad)));
        }
        for (String good : List.of("1.1.1.1", "198.18.0.5", "2606:4700:4700::1111")) assertTrue(good, Sources.open(InetAddress.getByName(good)));
    }
}
