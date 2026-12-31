package dev.skychorus.client.compat;

/**
 * 一张深度纹理以及读它所需的全部约定。每帧重新取得，不跨帧保存。
 *
 * @param clear  该投影的清屏值，等于它才算空
 * @param scaleX 画面坐标到纹理坐标的横向比例。光影降分辨率渲染时只占用左下一部分
 * @param origin 来源说明，供调试命令显示
 */
public record DepthSource(int texture, int width, int height, float clear,
        float scaleX, float scaleY, String origin) {
    DepthSource scaled(float x, float y) {
        return new DepthSource(texture, width, height, clear, x, y, origin);
    }
}
