package dev.skychorus.client.gui;

import com.mojang.blaze3d.font.GlyphInfo;
import com.mojang.blaze3d.font.GlyphProvider;
import dev.skychorus.SkyChorus;
import it.unimi.dsi.fastutil.ints.IntSet;
import java.io.IOException;
import java.util.List;
import java.util.Set;
import java.util.function.Function;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.Font;
import net.minecraft.client.gui.font.FontOption;
import net.minecraft.client.gui.font.FontSet;
import net.minecraft.client.gui.font.glyphs.BakedGlyph;
import net.minecraft.client.gui.font.providers.TrueTypeGlyphProviderDefinition;
import net.minecraft.client.gui.font.providers.TrueTypeGlyphProviderDefinition.Shift;
import net.minecraft.client.renderer.MultiBufferSource;
import net.minecraft.network.chat.Component;
import net.minecraft.network.chat.Style;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.util.FormattedCharSequence;
import net.neoforged.fml.util.ObfuscationReflectionHelper;
import org.joml.Matrix4f;

/**
 * 界面里的字。随模组带的思源黑体，按当前界面尺寸的实际像素画，笔画不会被放大成锯齿。
 * 只在打开界面时才准备，字体里没有的字照旧用游戏自己的。数字等宽，时间跳动时不会左右晃。
 */
final class UiFont extends Font {
    private static final ResourceLocation FILE = id("noto_sans_sc/noto_sans_sc_medium.ttf"), NAME = id("ui_font");
    private static final float SIZE = 8.5f;

    private static ResourceLocation id(String path) { return ResourceLocation.fromNamespaceAndPath(SkyChorus.ID, path); }

    private static UiFont ready;
    private static Blend glyphs;
    private static int scale;
    private static boolean broken;

    private UiFont(Function<ResourceLocation, FontSet> sets) { super(sets, false); }

    /** 每次用的时候都来取。界面尺寸变了会换一套，准备不出来就用游戏自己的字体。 */
    static Font get() {
        var mc = Minecraft.getInstance();
        int wanted = Math.max(1, (int)Math.round(mc.getWindow().getGuiScale()));
        if (broken || ready != null && scale == wanted) return broken ? mc.font : ready;
        try {
            Function<ResourceLocation, FontSet> usual = ObfuscationReflectionHelper.getPrivateValue(Font.class, mc.font, "fonts");
            var loader = new TrueTypeGlyphProviderDefinition(FILE, SIZE, wanted, new Shift(0, 0), "").unpack().left().orElseThrow();
            var next = new Blend(loader.load(mc.getResourceManager()), () -> usual.apply(Style.DEFAULT_FONT));
            if (glyphs != null) glyphs.close();
            glyphs = next;
            next.reload(List.of(new GlyphProvider.Conditional(next.own, FontOption.Filter.ALWAYS_PASS)), Set.of());
            ready = new UiFont(id -> id.equals(Style.DEFAULT_FONT) ? next : usual.apply(id));
            scale = wanted;
            return ready;
        } catch (IOException | RuntimeException e) {
            SkyChorus.LOG.warn("[SkyChorus] 界面字体没有准备好，改用游戏自己的", e);
            broken = true;
            return mc.font;
        }
    }

    /** 自己的字体里有的字用自己的，别的交给游戏。 */
    private static final class Blend extends FontSet {
        private final IntSet covered;
        private final GlyphProvider own;
        private final java.util.function.Supplier<FontSet> rest;

        Blend(GlyphProvider file, java.util.function.Supplier<FontSet> rest) {
            super(Minecraft.getInstance().getTextureManager(), NAME);
            this.rest = rest;
            covered = file.getSupportedGlyphs();
            own = new GlyphProvider() {
                @Override public GlyphInfo getGlyph(int c) { return file.getGlyph(c); }
                /** 载入时会把这里列出的字逐个量一遍。只列常用的，其余等用到再说，打开界面就不会顿一下。 */
                @Override public IntSet getSupportedGlyphs() { return IntSet.of('0', 'a', ' '); }
                @Override public void close() { file.close(); }
            };
        }

        @Override public GlyphInfo getGlyphInfo(int c, boolean filter) { return covered.contains(c) ? super.getGlyphInfo(c, filter) : rest.get().getGlyphInfo(c, filter); }
        @Override public BakedGlyph getGlyph(int c) { return covered == null || covered.contains(c) ? super.getGlyph(c) : rest.get().getGlyph(c); }
    }

    // 输入框总给字加一层错位的阴影，在深色底上只会显得脏。

    @Override
    public int drawInBatch(String s, float x, float y, int color, boolean shadow, Matrix4f m, MultiBufferSource b, DisplayMode mode, int back, int light) {
        return super.drawInBatch(s, x, y, color, false, m, b, mode, back, light);
    }

    @Override
    public int drawInBatch(String s, float x, float y, int color, boolean shadow, Matrix4f m, MultiBufferSource b, DisplayMode mode, int back, int light, boolean bidi) {
        return super.drawInBatch(s, x, y, color, false, m, b, mode, back, light, bidi);
    }

    @Override
    public int drawInBatch(Component s, float x, float y, int color, boolean shadow, Matrix4f m, MultiBufferSource b, DisplayMode mode, int back, int light) {
        return super.drawInBatch(s, x, y, color, false, m, b, mode, back, light);
    }

    @Override
    public int drawInBatch(FormattedCharSequence s, float x, float y, int color, boolean shadow, Matrix4f m, MultiBufferSource b, DisplayMode mode, int back, int light) {
        return super.drawInBatch(s, x, y, color, false, m, b, mode, back, light);
    }
}
