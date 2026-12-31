import org.lwjgl.opengl.GL;
import static org.lwjgl.glfw.GLFW.*;
import static org.lwjgl.opengl.GL33C.*;

/** 独立验证天空遮挡判定。使用合成深度，既不打开存档，也不加载任何 Mod。 */
public final class SkyDepthProbe {
    private static final int W = 16, H = 8;
    private static final String VERTEX = """
        #version 330 core
        out vec2 uv;
        void main() {
            uv = vec2((gl_VertexID << 1) & 2, gl_VertexID & 2);
            gl_Position = vec4(uv * 2.0 - 1.0, 0.0, 1.0);
        }
        """;
    private static final String FRAGMENT = """
        #version 330 core
        in vec2 uv;
        out vec4 result;
        uniform sampler2D sceneDepth;
        uniform sampler2D distantDepth;
        uniform vec2 emptyDepth;
        void main() {
            // 两张深度纹理各自判断背景，不能直接比较不同投影下的深度值。
            // 这里只测试清屏值已知且使用最近邻采样的情况。
            bool clearScene = texture(sceneDepth, uv).r == emptyDepth.x;
            bool clearDistant = texture(distantDepth, uv).r == emptyDepth.y;
            // 红色记录只看原版深度的对照结果，绿色记录双重遮挡结果。
            result = vec4(float(clearScene), float(clearScene && clearDistant), 0.0, 1.0);
        }
        """;

    private static int compile(int type, String source) {
        int shader = glCreateShader(type);
        glShaderSource(shader, source);
        glCompileShader(shader);
        if (glGetShaderi(shader, GL_COMPILE_STATUS) == GL_FALSE)
            throw new IllegalStateException(glGetShaderInfoLog(shader));
        return shader;
    }

    private static int depth(int unit, int w, int h, float clear, boolean distant) {
        // 左半边模拟近墙，下半边模拟远山。远山深度刻意靠近远裁剪面。
        float[] values = new float[w * h];
        float surface = distant ? (clear == 1f ? 0.9999998f : 0.0000002f) : 0.45f;
        for (int y = 0; y < h; y++) {
            for (int x = 0; x < w; x++) {
                boolean covered = distant ? y < h / 2 : x < w / 2;
                values[y * w + x] = covered ? surface : clear;
            }
        }
        glActiveTexture(GL_TEXTURE0 + unit);
        int id = glGenTextures();
        glBindTexture(GL_TEXTURE_2D, id);
        glTexParameteri(GL_TEXTURE_2D, GL_TEXTURE_MIN_FILTER, GL_NEAREST);
        glTexParameteri(GL_TEXTURE_2D, GL_TEXTURE_MAG_FILTER, GL_NEAREST);
        glTexImage2D(GL_TEXTURE_2D, 0, GL_DEPTH_COMPONENT32F, w, h, 0,
                     GL_DEPTH_COMPONENT, GL_FLOAT, values);
        return id;
    }

    private static void check(int program, int divisor, float nearClear, float lodClear) {
        int scene = depth(0, W, H, nearClear, false);
        int lod = depth(1, W / divisor, H / divisor, lodClear, true);
        glUniform2f(glGetUniformLocation(program, "emptyDepth"), nearClear, lodClear);
        glDrawArrays(GL_TRIANGLES, 0, 3);
        // 只在这个离屏测试里回读，正式渲染时应在显卡上完成遮挡判断。
        float[] pixels = new float[W * H * 4];
        glReadPixels(0, 0, W, H, GL_RGBA, GL_FLOAT, pixels);
        int error = glGetError();
        if (error != GL_NO_ERROR) throw new IllegalStateException("OpenGL 错误 " + error);
        int leaks = 0;
        for (int i = 0; i < W * H; i++) {
            boolean sky = i % W >= W / 2 && i / W >= H / 2;
            boolean originalOnly = pixels[4 * i] > 0.5f;
            boolean combined = pixels[4 * i + 1] > 0.5f;
            if (originalOnly && !sky) leaks++;
            if (combined != sky) throw new AssertionError("双深度遮挡错误，像素 " + i);
        }
        if (leaks != W * H / 4) throw new AssertionError("对照区域不符");
        System.out.printf("通过  远景 %dx%d  清屏值 %.0f/%.0f  单深度误画 %d  双深度误画 0  漏画 0%n",
                          W / divisor, H / divisor, nearClear, lodClear, leaks);
        glDeleteTextures(scene);
        glDeleteTextures(lod);
    }

    public static void main(String[] args) {
        if (!glfwInit()) throw new IllegalStateException("GLFW 初始化失败");
        long window = 0;
        try {
            // 单独的隐藏上下文，与游戏进程的画面和设置完全隔离。
            glfwWindowHint(GLFW_VISIBLE, GLFW_FALSE);
            glfwWindowHint(GLFW_CONTEXT_VERSION_MAJOR, 3);
            glfwWindowHint(GLFW_CONTEXT_VERSION_MINOR, 3);
            glfwWindowHint(GLFW_OPENGL_PROFILE, GLFW_OPENGL_CORE_PROFILE);
            window = glfwCreateWindow(W, H, "SkyChorus", 0, 0);
            if (window == 0) throw new IllegalStateException("无法创建离屏上下文");
            glfwMakeContextCurrent(window);
            GL.createCapabilities();
            System.out.println(glGetString(GL_RENDERER) + " / " + glGetString(GL_VERSION));
            int program = glCreateProgram();
            glAttachShader(program, compile(GL_VERTEX_SHADER, VERTEX));
            glAttachShader(program, compile(GL_FRAGMENT_SHADER, FRAGMENT));
            glLinkProgram(program);
            if (glGetProgrami(program, GL_LINK_STATUS) == GL_FALSE)
                throw new IllegalStateException(glGetProgramInfoLog(program));
            glUseProgram(program);
            glUniform1i(glGetUniformLocation(program, "sceneDepth"), 0);
            glUniform1i(glGetUniformLocation(program, "distantDepth"), 1);
            glBindVertexArray(glGenVertexArrays());
            glBindFramebuffer(GL_FRAMEBUFFER, glGenFramebuffers());
            int color = glGenRenderbuffers();
            glBindRenderbuffer(GL_RENDERBUFFER, color);
            glRenderbufferStorage(GL_RENDERBUFFER, GL_RGBA8, W, H);
            glFramebufferRenderbuffer(GL_FRAMEBUFFER, GL_COLOR_ATTACHMENT0, GL_RENDERBUFFER, color);
            if (glCheckFramebufferStatus(GL_FRAMEBUFFER) != GL_FRAMEBUFFER_COMPLETE)
                throw new IllegalStateException("离屏缓冲区不完整");
            glViewport(0, 0, W, H);
            for (int divisor : new int[] {1, 2}) {
                check(program, divisor, 1f, 1f);
                check(program, divisor, 1f, 0f);
                check(program, divisor, 0f, 0f);
            }
        } finally {
            if (window != 0) glfwDestroyWindow(window);
            glfwTerminate();
        }
    }
}
