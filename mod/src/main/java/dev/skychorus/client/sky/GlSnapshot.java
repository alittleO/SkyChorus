package dev.skychorus.client.sky;

import static org.lwjgl.opengl.GL33C.*;

import org.lwjgl.opengl.GL;

/**
 * 绘制前记录会改动的状态，关闭时原样放回。这里直接读写驱动状态，不经过 GlStateManager，
 * 前后完全一致，因此原版、Sodium 与 Iris 各自的缓存都不需要通知。
 */
final class GlSnapshot implements AutoCloseable {
    static final int UNITS = 5;
    private static final int[] SWITCHES = {GL_BLEND, GL_DEPTH_TEST, GL_CULL_FACE, GL_SCISSOR_TEST};

    private final int program = glGetInteger(GL_CURRENT_PROGRAM);
    private final int vertexArray = glGetInteger(GL_VERTEX_ARRAY_BINDING);
    private final int arrayBuffer = glGetInteger(GL_ARRAY_BUFFER_BINDING);
    private final int drawTarget = glGetInteger(GL_DRAW_FRAMEBUFFER_BINDING);
    private final int readTarget = glGetInteger(GL_READ_FRAMEBUFFER_BINDING);
    private final int activeUnit = glGetInteger(GL_ACTIVE_TEXTURE);
    private final int[] textures = new int[UNITS], samplers = new int[UNITS];
    private final boolean[] switches = new boolean[SWITCHES.length];
    private final int[] viewport = new int[4], colorMask = new int[4];
    private final int srcRgb = glGetInteger(GL_BLEND_SRC_RGB), dstRgb = glGetInteger(GL_BLEND_DST_RGB);
    private final int srcAlpha = glGetInteger(GL_BLEND_SRC_ALPHA), dstAlpha = glGetInteger(GL_BLEND_DST_ALPHA);
    private final int cullFace = glGetInteger(GL_CULL_FACE_MODE), frontFace = glGetInteger(GL_FRONT_FACE);
    private final int equationRgb = glGetInteger(GL_BLEND_EQUATION_RGB);
    private final int equationAlpha = glGetInteger(GL_BLEND_EQUATION_ALPHA);

    GlSnapshot() {
        for (int i = 0; i < UNITS; i++) {
            glActiveTexture(GL_TEXTURE0 + i);
            textures[i] = glGetInteger(GL_TEXTURE_BINDING_2D);
            if (hasSamplers()) samplers[i] = glGetInteger(GL_SAMPLER_BINDING);
        }
        for (int i = 0; i < SWITCHES.length; i++) switches[i] = glIsEnabled(SWITCHES[i]);
        glGetIntegerv(GL_VIEWPORT, viewport);
        glGetIntegerv(GL_COLOR_WRITEMASK, colorMask);
    }

    /** 光影会把采样器对象留在纹理单元上，其设置会盖过纹理自身的最近邻采样。 */
    static boolean hasSamplers() { return GL.getCapabilities().glBindSampler != 0L; }

    static void bind(int unit, int texture) {
        glActiveTexture(GL_TEXTURE0 + unit);
        glBindTexture(GL_TEXTURE_2D, texture);
        if (hasSamplers()) glBindSampler(unit, 0);
    }

    @Override
    public void close() {
        for (int i = 0; i < UNITS; i++) {
            glActiveTexture(GL_TEXTURE0 + i);
            glBindTexture(GL_TEXTURE_2D, textures[i]);
            if (hasSamplers()) glBindSampler(i, samplers[i]);
        }
        glActiveTexture(activeUnit);
        for (int i = 0; i < SWITCHES.length; i++) {
            if (switches[i]) glEnable(SWITCHES[i]);
            else glDisable(SWITCHES[i]);
        }
        glCullFace(cullFace);
        glFrontFace(frontFace);
        glBlendFuncSeparate(srcRgb, dstRgb, srcAlpha, dstAlpha);
        glBlendEquationSeparate(equationRgb, equationAlpha);
        glColorMask(colorMask[0] != 0, colorMask[1] != 0, colorMask[2] != 0, colorMask[3] != 0);
        glViewport(viewport[0], viewport[1], viewport[2], viewport[3]);
        glBindFramebuffer(GL_DRAW_FRAMEBUFFER, drawTarget);
        glBindFramebuffer(GL_READ_FRAMEBUFFER, readTarget);
        glBindBuffer(GL_ARRAY_BUFFER, arrayBuffer);
        glBindVertexArray(vertexArray);
        glUseProgram(program);
    }
}
