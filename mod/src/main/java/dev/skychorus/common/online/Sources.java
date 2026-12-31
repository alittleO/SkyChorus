package dev.skychorus.common.online;

import java.net.Inet6Address;
import java.net.InetAddress;
import java.util.Collection;
import java.util.Locale;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/** 网址的几条安全规矩：主机名怎么取，服主的名单放不放行，哪些地址不许碰。 */
public final class Sources {
    private static final Pattern HOST = Pattern.compile("^https?://([^/?#\\\\@\\s]+?)(?::[0-9]{1,5})?(?:[/?#].*)?$", Pattern.CASE_INSENSITIVE | Pattern.DOTALL);
    private static final Pattern NAME = Pattern.compile("(?=.{1,253}$)[a-z0-9](?:[a-z0-9-]{0,61}[a-z0-9])?(?:\\.[a-z0-9](?:[a-z0-9-]{0,61}[a-z0-9])?)+");

    private Sources() {}

    /** 网址里的主机名，小写。不是 http 或 https、带着账号密码，或者写法不对时为 null。 */
    public static String host(String url) {
        Matcher m = HOST.matcher(url.strip());
        if (!m.matches()) return null;
        String host = m.group(1).toLowerCase(Locale.ROOT);
        return NAME.matcher(host).matches() || host.startsWith("[") && host.endsWith("]") ? host : null;
    }

    /** 服主写进名单的一项，可以是域名，也可以是整条网址。认不出时为 null。 */
    public static String domain(String typed) {
        String s = typed.strip().toLowerCase(Locale.ROOT).replaceFirst("^\\*\\.", "");
        String host = s.contains("://") ? host(s) : s.replaceFirst("/.*$", "");
        return host != null && NAME.matcher(host).matches() ? host : null;
    }

    /** 名单里写了这个域名，或者它的上一级。空名单什么都不放行。 */
    public static boolean allowed(Collection<String> domains, String url) {
        String host = host(url);
        return host != null && domains.stream().anyMatch(d -> host.equals(d) || host.endsWith("." + d));
    }

    /**
     * 是不是公网上的地址。唱片和链接可能是陌生人给的，不能借玩家的电脑去碰家里的路由器和别的设备。
     * 198.18.0.0/15 不算内网，代理软件常拿它当作域名的替身。
     */
    public static boolean open(InetAddress a) {
        if (a.isLoopbackAddress() || a.isAnyLocalAddress() || a.isLinkLocalAddress() || a.isSiteLocalAddress() || a.isMulticastAddress()) return false;
        byte[] b = a.getAddress();
        int first = b[0] & 255, second = b[1] & 255;
        if (a instanceof Inet6Address) return (first & 0xFE) != 0xFC;
        return first != 0 && first < 240 && !(first == 100 && second >= 64 && second < 128) && !(first == 192 && second == 0 && b[2] == 0);
    }
}
