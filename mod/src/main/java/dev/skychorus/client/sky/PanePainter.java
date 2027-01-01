package dev.skychorus.client.sky;

import static org.lwjgl.opengl.GL33C.*;

import dev.skychorus.common.Told;
import java.nio.FloatBuffer;
import org.joml.Matrix4fc;
import org.lwjgl.BufferUtils;

/** 画一张透光图：天空前面的玻璃让多少光透过来，窗框厚，玻璃面薄。只负责 OpenGL，离屏环境里也能用。 */
final class PanePainter implements AutoCloseable {
    private static final int ATLAS = 0;
    private static final float[] CLEAR = {1, 1, 1, 1};

    private int program, vertexArray, vertexBuffer, target, texture, sampler;
    private final int viewProjection, shift;
    private int width, height, version;

    PanePainter(String vertexSource, String fragmentSource) {
        try (var saved = new GlSnapshot()) {
            program = SkyPainter.link(vertexSource, fragmentSource, "position", "texCoord");
            viewProjection = glGetUniformLocation(program, "viewProjection");
            shift = glGetUniformLocation(program, "shift");
            glUseProgram(program);
            glUniform1i(glGetUniformLocation(program, "atlas"), ATLAS);
            vertexArray = glGenVertexArrays();
            vertexBuffer = glGenBuffers();
            glBindVertexArray(vertexArray);
            glBindBuffer(GL_ARRAY_BUFFER, vertexBuffer);
            glEnableVertexAttribArray(0);
            glVertexAttribPointer(0, 3, GL_FLOAT, false, PaneMesh.STRIDE * Float.BYTES, 0);
            glEnableVertexAttribArray(1);
            glVertexAttribPointer(1, 2, GL_FLOAT, false, PaneMesh.STRIDE * Float.BYTES, 3 * Float.BYTES);
            target = glGenFramebuffers();
            texture = glGenTextures();
            GlSnapshot.bind(ATLAS, texture);
            glTexParameteri(GL_TEXTURE_2D, GL_TEXTURE_MIN_FILTER, GL_NEAREST);
            glTexParameteri(GL_TEXTURE_2D, GL_TEXTURE_MAG_FILTER, GL_NEAREST);
            if (GlSnapshot.hasSamplers()) {
                // 方块贴图自己的采样方式会被别处改来改去，远处的窗框要从缩小图里取才不闪。
                sampler = glGenSamplers();
                glSamplerParameteri(sampler, GL_TEXTURE_MIN_FILTER, GL_NEAREST_MIPMAP_LINEAR);
                glSamplerParameteri(sampler, GL_TEXTURE_MAG_FILTER, GL_NEAREST);
            }
        } catch (RuntimeException e) {
            close();
            throw e;
        }
    }

    /**
     * 返回透光图的编号，1 是什么都没挡，0 是完全挡住。附近没有玻璃时返回 0。
     * 前后几层玻璃相乘，先画哪一层都一样，所以不用排序。
     *
     * @param x 从眼睛到网格原点的位移
     */
    int draw(PaneMesh mesh, Matrix4fc matrix, float x, float y, float z, int atlas, int width, int height) {
        if (mesh.size() == 0) return 0;
        try (var saved = new GlSnapshot()) {
            glBindFramebuffer(GL_FRAMEBUFFER, target);
            if (width != this.width || height != this.height) {
                GlSnapshot.bind(ATLAS, texture);
                glTexImage2D(GL_TEXTURE_2D, 0, GL_R8, width, height, 0, GL_RED, GL_UNSIGNED_BYTE, 0L);
                glFramebufferTexture2D(GL_FRAMEBUFFER, GL_COLOR_ATTACHMENT0, GL_TEXTURE_2D, texture, 0);
                int status = glCheckFramebufferStatus(GL_FRAMEBUFFER);
                if (status != GL_FRAMEBUFFER_COMPLETE) throw new IllegalStateException(Told.say("paint.target", Integer.toHexString(status)));
                this.width = width;
                this.height = height;
            }
            glViewport(0, 0, width, height);
            glDisable(GL_DEPTH_TEST);
            glDisable(GL_SCISSOR_TEST);
            glColorMask(true, true, true, true);
            glClearBufferfv(GL_COLOR, 0, CLEAR);
            // 背对着眼睛的那一面游戏也不画。
            glEnable(GL_CULL_FACE);
            glCullFace(GL_BACK);
            glFrontFace(GL_CCW);
            glEnable(GL_BLEND);
            glBlendEquation(GL_FUNC_ADD);
            glBlendFunc(GL_ZERO, GL_SRC_COLOR);

            GlSnapshot.bind(ATLAS, atlas);
            if (sampler != 0) glBindSampler(ATLAS, sampler);
            glUseProgram(program);
            glUniformMatrix4fv(viewProjection, false, matrix.get(new float[16]));
            glUniform3f(shift, x, y, z);
            glBindVertexArray(vertexArray);
            glBindBuffer(GL_ARRAY_BUFFER, vertexBuffer);
            if (version != mesh.version()) {
                FloatBuffer upload = BufferUtils.createFloatBuffer(mesh.size()).put(mesh.data(), 0, mesh.size()).flip();
                glBufferData(GL_ARRAY_BUFFER, upload, GL_DYNAMIC_DRAW);
                version = mesh.version();
            }
            glDrawArrays(GL_TRIANGLES, 0, mesh.size() / PaneMesh.STRIDE);
        }
        return texture;
    }

    @Override
    public void close() {
        glDeleteProgram(program);
        glDeleteVertexArrays(vertexArray);
        glDeleteBuffers(vertexBuffer);
        glDeleteFramebuffers(target);
        glDeleteTextures(texture);
        if (sampler != 0) glDeleteSamplers(sampler);
        program = vertexArray = vertexBuffer = target = texture = sampler = 0;
    }
}
