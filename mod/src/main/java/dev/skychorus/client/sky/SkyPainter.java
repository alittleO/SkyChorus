package dev.skychorus.client.sky;

import static org.lwjgl.opengl.GL33C.*;

import dev.skychorus.client.compat.DepthSource;
import dev.skychorus.common.Told;
import java.nio.FloatBuffer;
import org.joml.Matrix4fc;
import org.lwjgl.BufferUtils;

/** 只负责 OpenGL。不引用任何游戏类，离屏环境里也能用同一份代码画。 */
final class SkyPainter implements AutoCloseable {
    private static final int GLYPHS = 0, NEAR = 1, FAR = 2, CLOUDS = 3, PANES = 4;
    private static final String[] ATTRIBUTES = {"position", "offsetPx", "texCoord", "style", "color3", "veil", "heat"};
    private static final int[] SIZES = {3, 2, 2, 4, 3, 1, 2};

    private int program, vertexArray, vertexBuffer, target, blank, early;
    private final int viewProjection, viewport, depthCount, emptyDepth, nearScale, farScale, daylight, dawn, overClouds, glazed;
    private FloatBuffer upload = BufferUtils.createFloatBuffer(4096);

    /** 编译失败时抛出带日志的异常，由调用方停用天空层。 */
    SkyPainter(String vertexSource, String fragmentSource) {
        try (var saved = new GlSnapshot()) {
            program = link(vertexSource, fragmentSource, ATTRIBUTES);
            viewProjection = glGetUniformLocation(program, "viewProjection");
            viewport = glGetUniformLocation(program, "viewport");
            depthCount = glGetUniformLocation(program, "depthCount");
            emptyDepth = glGetUniformLocation(program, "emptyDepth");
            nearScale = glGetUniformLocation(program, "nearScale");
            farScale = glGetUniformLocation(program, "farScale");
            daylight = glGetUniformLocation(program, "daylight");
            dawn = glGetUniformLocation(program, "dawn");
            overClouds = glGetUniformLocation(program, "overClouds");
            glazed = glGetUniformLocation(program, "glazed");
            glUseProgram(program);
            glUniform1i(glGetUniformLocation(program, "glyphs"), GLYPHS);
            glUniform1i(glGetUniformLocation(program, "nearDepth"), NEAR);
            glUniform1i(glGetUniformLocation(program, "farDepth"), FAR);
            glUniform1i(glGetUniformLocation(program, "cloudDepth"), CLOUDS);
            glUniform1i(glGetUniformLocation(program, "panes"), PANES);

            vertexArray = glGenVertexArrays();
            vertexBuffer = glGenBuffers();
            glBindVertexArray(vertexArray);
            glBindBuffer(GL_ARRAY_BUFFER, vertexBuffer);
            long offset = 0;
            for (int i = 0; i < SIZES.length; i++) {
                glEnableVertexAttribArray(i);
                glVertexAttribPointer(i, SIZES[i], GL_FLOAT, false, SkyMesh.STRIDE * Float.BYTES, offset);
                offset += SIZES[i] * Float.BYTES;
            }
            target = glGenFramebuffers();
            blank = blankTexture();
        } catch (RuntimeException e) {
            close();
            throw e;
        }
    }

    static int link(String vertexSource, String fragmentSource, String... attributes) {
        int program = glCreateProgram();
        int vertex = compile(GL_VERTEX_SHADER, vertexSource), fragment = 0;
        try {
            fragment = compile(GL_FRAGMENT_SHADER, fragmentSource);
            glAttachShader(program, vertex);
            glAttachShader(program, fragment);
            for (int i = 0; i < attributes.length; i++) glBindAttribLocation(program, i, attributes[i]);
            glBindFragDataLocation(program, 0, "color");
            glLinkProgram(program);
            if (glGetProgrami(program, GL_LINK_STATUS) == GL_FALSE) {
                throw new IllegalStateException(Told.say("paint.link", glGetProgramInfoLog(program)));
            }
            return program;
        } catch (RuntimeException e) {
            glDeleteProgram(program);
            throw e;
        } finally {
            glDeleteShader(vertex);
            glDeleteShader(fragment);
        }
    }

    private static int compile(int type, String source) {
        int shader = glCreateShader(type);
        glShaderSource(shader, source);
        glCompileShader(shader);
        if (glGetShaderi(shader, GL_COMPILE_STATUS) == GL_FALSE) {
            String log = glGetShaderInfoLog(shader);
            glDeleteShader(shader);
            throw new IllegalStateException(Told.say("paint.compile", log));
        }
        return shader;
    }

    /** 星点不用字形，空着的采样器也要指向有效纹理，避免驱动报告未定义采样。 */
    private static int blankTexture() {
        int texture = glGenTextures();
        GlSnapshot.bind(GLYPHS, texture);
        glTexParameteri(GL_TEXTURE_2D, GL_TEXTURE_MIN_FILTER, GL_NEAREST);
        glTexParameteri(GL_TEXTURE_2D, GL_TEXTURE_MAG_FILTER, GL_NEAREST);
        glTexImage2D(GL_TEXTURE_2D, 0, GL_RG8, 1, 1, 0, GL_RG, GL_UNSIGNED_BYTE, 0L);
        return texture;
    }

    /**
     * 画进指定的颜色纹理。目标只挂颜色，主画面自己的深度也因此可以安全采样。
     *
     * @param near  为 null 时不裁切
     * @param far   为 null 时只查近景
     * @param cloud 不为 null 时只补画被云盖住的地方。它是云画完以后的深度
     * @param panes 天空前面的玻璃让多少光透过来的那张图，见 {@link PanePainter}。没有玻璃时为 0
     * @param light 天空有多亮，0 到 1
     * @param low   太阳贴着地平线、天空又亮又艳的程度，0 到 1
     */
    void draw(SkyMesh mesh, Matrix4fc matrix, DepthSource near, DepthSource far, DepthSource cloud, int panes, float light, float low,
            int colorTexture, int width, int height) {
        if (mesh.size() == 0) return;
        try (var saved = new GlSnapshot()) {
            glBindFramebuffer(GL_FRAMEBUFFER, target);
            // 改窗口大小后编号可能不变而内容已换，每帧重新挂接。
            glFramebufferTexture2D(GL_FRAMEBUFFER, GL_COLOR_ATTACHMENT0, GL_TEXTURE_2D, colorTexture, 0);
            int status = glCheckFramebufferStatus(GL_FRAMEBUFFER);
            if (status != GL_FRAMEBUFFER_COMPLETE) {
                throw new IllegalStateException(Told.say("paint.target", Integer.toHexString(status)));
            }
            glViewport(0, 0, width, height);
            glDisable(GL_DEPTH_TEST);
            glDisable(GL_CULL_FACE);
            glDisable(GL_SCISSOR_TEST);
            glEnable(GL_BLEND);
            glBlendEquation(GL_FUNC_ADD);
            // 颜色已预乘。主画面的透明度通道保持原值。
            glBlendFuncSeparate(GL_ONE, GL_ONE_MINUS_SRC_ALPHA, GL_ZERO, GL_ONE);
            glColorMask(true, true, true, true);

            int nearTexture = near == null ? blank : near.texture();
            GlSnapshot.bind(NEAR, nearTexture);
            GlSnapshot.bind(FAR, far == null ? nearTexture : far.texture());
            GlSnapshot.bind(CLOUDS, cloud == null ? blank : cloud.texture());
            GlSnapshot.bind(PANES, panes == 0 ? blank : panes);

            glUseProgram(program);
            glUniformMatrix4fv(viewProjection, false, matrix.get(new float[16]));
            glUniform2f(viewport, width, height);
            glUniform1f(daylight, light);
            glUniform1f(dawn, low);
            glUniform1i(overClouds, cloud == null ? 0 : 1);
            glUniform1i(glazed, panes == 0 ? 0 : 1);
            glUniform1i(depthCount, near == null ? 0 : far == null ? 1 : 2);
            glUniform2f(emptyDepth, near == null ? 1 : near.clear(), far == null ? 1 : far.clear());
            glUniform2f(nearScale, near == null ? 1 : near.scaleX(), near == null ? 1 : near.scaleY());
            glUniform2f(farScale, far == null ? 1 : far.scaleX(), far == null ? 1 : far.scaleY());

            if (upload.capacity() < mesh.size()) upload = BufferUtils.createFloatBuffer(mesh.size() * 2);
            upload.clear().put(mesh.data(), 0, mesh.size()).flip();
            glBindVertexArray(vertexArray);
            glBindBuffer(GL_ARRAY_BUFFER, vertexBuffer);
            glBufferData(GL_ARRAY_BUFFER, upload, GL_STREAM_DRAW);
            for (SkyMesh.Batch batch : mesh.batches()) {
                GlSnapshot.bind(GLYPHS, batch.texture() == 0 ? blank : batch.texture());
                glDrawArrays(GL_TRIANGLES, batch.first(), batch.count());
            }
            // 松开主画面纹理，窗口改变大小时旧纹理能及时释放。
            glFramebufferTexture2D(GL_FRAMEBUFFER, GL_COLOR_ATTACHMENT0, GL_TEXTURE_2D, 0, 0);
        }
    }

    /** 云还没画时留下一份深度。之后凭它分清哪里是天空，哪里是挡在前面的东西。 */
    DepthSource keepDepth(int framebuffer, int width, int height) {
        try (var saved = new GlSnapshot()) {
            if (early == 0) {
                early = glGenTextures();
                GlSnapshot.bind(GLYPHS, early);
                glTexParameteri(GL_TEXTURE_2D, GL_TEXTURE_MIN_FILTER, GL_NEAREST);
                glTexParameteri(GL_TEXTURE_2D, GL_TEXTURE_MAG_FILTER, GL_NEAREST);
            }
            GlSnapshot.bind(GLYPHS, early);
            glBindFramebuffer(GL_READ_FRAMEBUFFER, framebuffer);
            glCopyTexImage2D(GL_TEXTURE_2D, 0, GL_DEPTH_COMPONENT24, 0, 0, width, height, 0);
        }
        return new DepthSource(early, width, height, 1, 1, 1, Told.say("depth.clouds"));
    }

    @Override
    public void close() {
        glDeleteProgram(program);
        glDeleteVertexArrays(vertexArray);
        glDeleteBuffers(vertexBuffer);
        glDeleteFramebuffers(target);
        glDeleteTextures(blank);
        glDeleteTextures(early);
        program = vertexArray = vertexBuffer = target = blank = early = 0;
    }
}
