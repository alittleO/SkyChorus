package dev.skychorus.client.compat;

/**
 * Voxy 远景这一帧的情况。
 *
 * @param source  只有 SEPARATE 时存在
 * @param renderX 远景自身的渲染比例，用来核对纹理尺寸
 * @param sceneX  近景深度需要乘的比例
 */
public record FarDepth(Kind kind, DepthSource source, float renderX, float renderY,
        float sceneX, float sceneY, String note) {
    public enum Kind {
        /** 没有远景。 */
        NONE,
        /** 远景已写进场景深度，查近景即可。 */
        MERGED,
        /** 远景单独存放，两张都要查。 */
        SEPARATE,
        /** 确有单独的远景，但这一帧取不到。 */
        UNAVAILABLE
    }

    static FarDepth of(Kind kind, String note) { return new FarDepth(kind, null, 1, 1, 1, 1, note); }
}
