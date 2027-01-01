package dev.skychorus.client.sky;

import java.util.Arrays;
import java.util.HashMap;
import java.util.Map;
import java.util.function.LongPredicate;
import net.minecraft.core.SectionPos;

/** 附近半透明方块露在外面的面，按区段存着，要画时接成一整串三角形。 */
final class PaneMesh {
    /** 位置三个数，贴图坐标两个数。 */
    static final int STRIDE = 5;
    private static final int[] CORNERS = {0, 1, 2, 2, 3, 0};

    /** 一个区段里的面。坐标从区段的角上算起。mark 用来认出方块有没有变过。 */
    static final class Patch {
        private final long mark;
        private float[] data = new float[6 * STRIDE * 16];
        private int size;

        Patch(long mark) { this.mark = mark; }

        /** 加一个四边形。vertices 是游戏的顶点数据，后面三个数说明怎么读它。 */
        void add(int[] vertices, int stride, int position, int uv, float x, float y, float z) {
            if (size + CORNERS.length * STRIDE > data.length) data = Arrays.copyOf(data, data.length * 2);
            for (int corner : CORNERS) {
                int p = corner * stride + position, t = corner * stride + uv;
                data[size++] = Float.intBitsToFloat(vertices[p]) + x;
                data[size++] = Float.intBitsToFloat(vertices[p + 1]) + y;
                data[size++] = Float.intBitsToFloat(vertices[p + 2]) + z;
                data[size++] = Float.intBitsToFloat(vertices[t]);
                data[size++] = Float.intBitsToFloat(vertices[t + 1]);
            }
        }
    }

    private final Map<Long, Patch> patches = new HashMap<>();
    private float[] data = new float[0];
    private int size, version;
    private long origin;
    private boolean stale;

    boolean same(long at, long mark) {
        Patch patch = patches.get(at);
        return patch != null && patch.mark == mark;
    }

    /** patch 为 null 时，这个区段里没有半透明方块。 */
    void put(long at, Patch patch) { stale |= patch == null ? patches.remove(at) != null : patches.put(at, patch) != patch; }

    void keep(LongPredicate near) { stale |= patches.keySet().removeIf(at -> !near.test(at)); }

    /** 有变化时重新接一遍。坐标改从 from 这个区段的角上算起，离玩家近，用单精度也不会抖。 */
    void join(long from) {
        if (!stale) return;
        stale = false;
        version++;
        origin = from;
        size = 0;
        int total = patches.values().stream().mapToInt(p -> p.size).sum();
        if (data.length < total) data = new float[total];
        patches.forEach((at, patch) -> {
            int x = SectionPos.x(at) - SectionPos.x(from) << 4, y = SectionPos.y(at) - SectionPos.y(from) << 4, z = SectionPos.z(at) - SectionPos.z(from) << 4;
            for (int i = 0; i < patch.size; i += STRIDE) {
                data[size++] = patch.data[i] + x;
                data[size++] = patch.data[i + 1] + y;
                data[size++] = patch.data[i + 2] + z;
                data[size++] = patch.data[i + 3];
                data[size++] = patch.data[i + 4];
            }
        });
    }

    float[] data() { return data; }

    int size() { return size; }

    /** 每接一遍加一，显卡上的那一份凭它知道要不要换。 */
    int version() { return version; }

    /** 坐标从哪个区段的角上算起。 */
    long origin() { return origin; }
}
