import java.io.IOException;
import java.util.ArrayList;
import java.util.jar.JarFile;

/** 在仅有服务端依赖的类路径上检查成品。只解析类和成员签名，不启动服务器也不初始化游戏。 */
public final class CheckDedicated {
    public static void main(String[] args) throws IOException, ReflectiveOperationException {
        ClassLoader loader = CheckDedicated.class.getClassLoader();
        // NeoForge 服务端补丁包也有物理端过滤前的类。通过 JVM 的加载日志检查实际载入情况。
        if (loader.getResource("org/lwjgl/opengl/GL.class") != null) throw new IllegalStateException("服务端类路径混入 LWJGL");
        var classes = new ArrayList<String>();
        try (JarFile jar = new JarFile(args[0])) {
            for (var entry : jar.stream().toList()) {
                String name = entry.getName();
                if (!name.endsWith(".class") || !(name.startsWith("dev/skychorus/common/")
                        || name.startsWith("dev/skychorus/server/") || name.equals("dev/skychorus/SkyChorus.class"))) continue;
                try (var stream = jar.getInputStream(entry)) {
                    String bytes = new String(stream.readAllBytes(), java.nio.charset.StandardCharsets.ISO_8859_1);
                    for (String forbidden : new String[]{"dev/skychorus/client/", "net/minecraft/client/", "org/lwjgl/",
                            "me/cortex/voxy/", "net/irisshaders/", "net/caffeinemc/mods/sodium/"}) {
                        if (bytes.contains(forbidden)) throw new IllegalStateException(name + " 引用了 " + forbidden);
                    }
                }
                classes.add(name.substring(0, name.length() - 6).replace('/', '.'));
            }
        }
        if (!classes.contains("dev.skychorus.SkyChorus")) throw new IllegalStateException("找不到模组入口");
        for (String name : classes) {
            Class<?> type = Class.forName(name, false, loader);
            type.getDeclaredConstructors();
            type.getDeclaredFields();
            type.getDeclaredMethods();
        }
        // 额外走一次无 ICU 的实际分词，防止只检查签名掩盖运行时错误。
        var pick = Class.forName("dev.skychorus.common.timeline.Phrases", true, loader)
                .getDeclaredMethod("pick", String.class, int.class);
        pick.setAccessible(true);
        if (((java.util.List<?>)pick.invoke(null, "操场 晚风", 2)).isEmpty()) throw new IllegalStateException("分词结果为空");
        System.out.println("专用服务端已解析 " + classes.size() + " 个入口、公共和服务端类，分词通过");
    }
}
