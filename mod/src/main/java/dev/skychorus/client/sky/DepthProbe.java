package dev.skychorus.client.sky;

import static org.lwjgl.opengl.GL33C.*;

import dev.skychorus.client.compat.DepthSource;
import org.lwjgl.system.MemoryStack;

/** 读回准星处一个像素的深度。会让显卡停下来等待，只给调试命令用一次。 */
final class DepthProbe {
    private DepthProbe() {}

    static String read(DepthSource source) {
        int[] names = {GL_PACK_ROW_LENGTH, GL_PACK_SKIP_ROWS, GL_PACK_SKIP_PIXELS, GL_PACK_ALIGNMENT};
        int[] old = new int[names.length];
        try (var saved = new GlSnapshot(); var stack = MemoryStack.stackPush()) {
            GlSnapshot.bind(0, source.texture());
            int width = glGetTexLevelParameteri(GL_TEXTURE_2D, 0, GL_TEXTURE_WIDTH);
            int height = glGetTexLevelParameteri(GL_TEXTURE_2D, 0, GL_TEXTURE_HEIGHT);
            int format = glGetTexLevelParameteri(GL_TEXTURE_2D, 0, GL_TEXTURE_INTERNAL_FORMAT);
            String text = "id=%d %dx%d 格式 0x%X 清屏值 %.1f 比例 %.2f×%.2f，%s".formatted(source.texture(),
                    width, height, format, source.clear(), source.scaleX(), source.scaleY(), source.origin());

            int target = glGenFramebuffers();
            int packBuffer = glGetInteger(GL_PIXEL_PACK_BUFFER_BINDING);
            glBindBuffer(GL_PIXEL_PACK_BUFFER, 0);
            for (int i = 0; i < names.length; i++) {
                old[i] = glGetInteger(names[i]);
                glPixelStorei(names[i], names[i] == GL_PACK_ALIGNMENT ? 4 : 0);
            }
            glBindFramebuffer(GL_FRAMEBUFFER, target);
            glFramebufferTexture2D(GL_FRAMEBUFFER, GL_DEPTH_ATTACHMENT, GL_TEXTURE_2D, source.texture(), 0);
            glDrawBuffer(GL_NONE);
            glReadBuffer(GL_NONE);
            if (glCheckFramebufferStatus(GL_FRAMEBUFFER) == GL_FRAMEBUFFER_COMPLETE) {
                var pixel = stack.mallocFloat(1);
                glReadPixels((int)(width * 0.5f * source.scaleX()), (int)(height * 0.5f * source.scaleY()),
                        1, 1, GL_DEPTH_COMPONENT, GL_FLOAT, pixel);
                float value = pixel.get(0);
                text += "，准星处 %.7f %s".formatted(value, value == source.clear() ? "空" : "有遮挡");
            } else {
                text += "，无法读回";
            }
            for (int i = 0; i < names.length; i++) glPixelStorei(names[i], old[i]);
            glBindBuffer(GL_PIXEL_PACK_BUFFER, packBuffer);
            // 先离开再删除，恢复状态时不会绑到已删除的对象。
            glBindFramebuffer(GL_FRAMEBUFFER, 0);
            glDeleteFramebuffers(target);
            return text;
        }
    }
}
