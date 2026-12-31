package dev.skychorus.client.sky;

import java.nio.ByteBuffer;

/**
 * 一句词排好版的样子。每行占一条等高的字带，上下叠放在同一张图里，各自水平居中。
 *
 * @param size      字号与正常字号之比。太长的句子会缩小，字带高度不变
 * @param rowStarts 每行第一个字符的下标
 * @param rowWidths 每行字宽，单位为像素，不含两侧留白
 * @param x         每个字符左缘在图中的横坐标，末尾多一项。换行处以新行为准
 * @param rightEdge 每个字符右缘在图中的横坐标
 * @param unit      每个字符属于这一行的第几个单元。单元是拉开字距时不可再分的一小块，平常就是一个字
 * @param pixels    三个通道分别是双数单元的笔画、模糊遮罩、单数单元的笔画。相邻两个字各在一个通道，拉开以后互不带走对方的笔画。上传后释放引用
 */
record TextBlock(String text, int width, int height, float size, int[] rowStarts, float[] rowWidths,
        float[] x, float[] rightEdge, int[] unit, ByteBuffer pixels) {
    /** 正常字号和字带高度。 */
    static final int FONT = 144, ROW = 256;
    /** 软晕和失焦需要的留白。 */
    static final int MARGIN = 60;

    /** 唱完一句时，每两个字之间多出多少个字宽。字本身始终不变形。 */
    static final float SPACING = 0.1f;

    int rows() { return rowStarts.length; }

    /** 这一行最后一个字符之后的下标。 */
    int end(int row) { return row + 1 < rows() ? rowStarts[row + 1] : text.length(); }

    /** 唱到 phase 时，这一行每两个字之间多出多少像素。西文一行里字母多，太长时少张开一些，不排到画面外面去。 */
    float gap(int row, float phase, int widest) {
        int last = end(row) - 1, gaps = last < rowStarts[row] ? 0 : unit[last];
        if (gaps == 0) return 0;
        return phase * Math.min(SPACING * FONT * size, Math.max(0, widest * FONT * (1 + SPACING) - rowWidths[row]) / gaps);
    }

    /** 拉开以后，第 at 个字符从原来的位置挪了多少像素。整行仍然居中。 */
    float shift(int at, int row, float gap) { return gap == 0 ? 0 : (unit[at] - unit[end(row) - 1] / 2f) * gap; }

    /** 第 at 个字符在哪一行。 */
    int rowOf(int at) {
        int row = rows() - 1;
        while (row > 0 && rowStarts[row] > at) row--;
        return row;
    }

    /** 唱到 sung 时，这一行亮到图中的哪个横坐标。整行都亮或都不亮时给出图外的值。 */
    float litTo(int row, float sung) {
        int at = (int)Math.floor(sung);
        if (at >= text.length()) return width * 9f;
        int current = rowOf(at);
        if (row != current) return row < current ? width * 9f : -width * 9f;
        return at < 0 || sung <= 0 ? -width * 9f : x[at] + (rightEdge[at] - x[at]) * (sung - at);
    }
}
