package dev.skychorus.client.sky;

import java.util.Random;

/** Minecraft 偏航零度朝南，正仰角朝上。以单位球为基准，不保存玩家坐标。 */
public final class SkyLayout {
    public static final float DEFAULT_ELEVATION = 12, MAX_ELEVATION = 80;
    /** 天盖的半径为 USUAL 格、大小设为 100% 时，主句在眼里是原始字号的多少。以及最大能到多大，再大就排不下一整句。 */
    private static final float USUAL = 48, COMFORT = 0.55f, LARGEST = 1.3f;

    /** 字离得越远，看上去越小。size 为设置里的大小，radius 为天盖的半径，单位为格。 */
    static float seen(float size, float radius) { return Math.min(LARGEST, COMFORT * size * USUAL / radius); }

    /** 最长的一行最多占画面宽度的多少，按张开的角度算。 */
    private static final float FILL = 0.85f;
    /** 相邻两个方向的长句之间至少隔开多少度。 */
    private static final float APART = 10;

    /**
     * 一行最多排多少个字宽。照设置来，但不排到画面外面去。
     *
     * @param chars  设置里的上限
     * @param size   主句在眼里的大小
     * @param fov    设置里的视野，上下张开多少度
     * @param aspect 画面宽高比
     * @param sides  绕着人一共挂几份。每份只能排在自己那一扇天空里，两份之间还要留一点空
     */
    static int widest(int chars, float size, double fov, double aspect, int sides) {
        double across = Math.min(2 * Math.atan(Math.tan(Math.toRadians(fov) / 2) * aspect) * FILL, Math.toRadians(360.0 / sides - APART));
        return Math.clamp((int)(across / (SkyMesh.GLYPH * size * (1 + TextBlock.SPACING))), Math.min(8, chars), chars);
    }

    public record Direction(float x, float y, float z) {
        float dot(Direction o) { return x * o.x + y * o.y + z * o.z; }
    }
    public record Star(Direction direction, float size, float seed) {}

    /** 与视线垂直的一块远幕。直线投影到屏幕上仍是直线，长句的基线不会弯。 */
    public record Plane(Direction forward, Direction right, Direction up) {
        public Direction at(float x, float y) {
            return new Direction(forward.x + x * right.x + y * up.x,
                    forward.y + x * right.y + y * up.y, forward.z + x * right.z + y * up.z);
        }

        /** 绕竖直轴转开 yaw 度。 */
        Plane turn(float yaw) { return yaw == 0 ? this : new Plane(SkyLayout.turn(forward, yaw), SkyLayout.turn(right, yaw), SkyLayout.turn(up, yaw)); }

        /** 从中心沿 bearing 方向走开 distance 度，到了天球上的哪里。0 朝上，正数朝右。 */
        Direction away(float bearing, float distance) {
            double b = Math.toRadians(bearing), r = Math.toRadians(distance);
            Direction out = mix(right, (float)Math.sin(b), up, (float)Math.cos(b));
            return mix(forward, (float)Math.cos(r), out, (float)Math.sin(r));
        }

        /**
         * 在天球上的 at 处立一小块远幕，朝向正在看它的眼睛。eye 就是此刻的视线。
         * 眼睛的横轴永远水平，所以正对着哪个词，那个词就沿着当地的水平切向端正地排着，
         * 画面边缘和头顶的词也不会歪斜或拉长。
         */
        static Plane facing(Direction at, Plane eye) { return new Plane(at, eye.right, eye.up); }

        private static Direction mix(Direction a, float s, Direction b, float t) {
            return new Direction(a.x * s + b.x * t, a.y * s + b.y * t, a.z * s + b.z * t);
        }

        /** 星点落在远幕上的位置。背面返回 null。 */
        float[] locate(Direction d) {
            float w = d.dot(forward);
            return w <= 0.05f ? null : new float[] {d.dot(right) / w, d.dot(up) / w};
        }
    }

    /**
     * 「天圆地方」的天盖。一个半球扣在平地上，圆心在玩家脚下，所有的字都印在它的内壁上，把人包在里面。
     * 过圆心的平面切出最大的一圈，主句就站在这一圈上。预告和星尘站在与它平行的圆环上，切面不过圆心。
     * 回响词散在天盖各处，但总是水平摆放，不顺着圆环倾斜。
     *
     * 眼睛比圆心高出一人，所以主句看上去两端微微垂向地平线。天盖越大，眼睛离圆心相对越近，主句就越平。
     *
     * @param toward 主句正中在球面上的位置
     * @param pole   这些平行圆环共同的轴，指向头顶偏后
     * @param lift   眼睛高出圆心多少，以天盖半径为 1
     * @param base   主句的高度，站在这个高度上的字行就在最大的那一圈上
     * @param near   主句离眼睛多远，以天盖半径为 1
     * @param curve  0 为平面，1 为贴合天盖，更大时按比例弯得更多
     */
    record Dome(Plane plane, Direction toward, Direction pole, float lift, float base, float near, float curve) {
        /** 眼睛离地多少格。 */
        private static final float EYE = 1.62f;
        /** 平面上一个单位在天盖上占多少弧度，略小于 1，长句在画面里占的宽度就和平面时差不多。 */
        private static final float FIT = 0.94f;

        /**
         * @param radius 天盖的半径，单位为格，也就是字离玩家多远
         * @param size   主句在眼里的大小，1 为原始字号
         * @param widest 一行最多排多少个字宽
         */
        static Dome of(Plane plane, float curve, float radius, float size, int widest) {
            // 锚点很低，或者一行排得很长时，弯得浅一些，最长的句子两端才不会沉进地里。
            float end = (float)Math.cos(Math.min(1.5f, FIT * widest * SkyMesh.GLYPH * size * (1 + TextBlock.SPACING) / 2)), low = 0.9f * end / (1 - end) * Math.max(0, plane.forward.y);
            float lift = Math.min(EYE / radius * Math.max(1, curve), low), base = SkyMesh.BASE * size;
            // 眼睛看到主句在 up 这个仰角。从圆心看过去要再高一点。
            double raise = Math.atan(base), sin = Math.sin(raise) * plane.up.y + Math.cos(raise) * plane.forward.y, turn = raise + Math.asin(lift * Math.sqrt(Math.max(0, 1 - sin * sin)));
            float c = (float)Math.cos(turn), s = (float)Math.sin(turn);
            Direction toward = Plane.mix(plane.forward, c, plane.up, s);
            return new Dome(plane, toward, Plane.mix(plane.up, c, plane.forward, -s), lift, base, length(toward.x, toward.y - lift, toward.z), curve);
        }

        /** 平面上的 (x, y) 贴到天盖以后在哪里。row 是这一行中线的高度，同一行的字宽才一致。 */
        Direction at(float x, float y, float row) {
            if (curve <= 0) return plane.at(x, y);
            float fit = FIT * near;
            Direction ring = ring(x * fit / (float)Math.cos((row - base) * fit), (y - base) * fit);
            return curve >= 1 ? ring : blend(plane.at(x, y), ring);
        }

        /** 天盖上的坐标，与 at 完全贴合时互逆。 */
        float[] locate(Direction d) {
            float[] spot = spot(d);
            float fit = FIT * near;
            return new float[] {spot[0] * (float)Math.cos(spot[1]) / fit, spot[1] / fit + base};
        }

        /** 沿圆环走 along 弧度，再离开最大的那一圈 off 弧度。从眼睛看过去在哪个方向。 */
        private Direction ring(float along, float off) {
            float c = (float)Math.cos(off);
            Direction out = Plane.mix(toward, c * (float)Math.cos(along), plane.right, c * (float)Math.sin(along));
            Direction on = Plane.mix(out, 1, pole, (float)Math.sin(off));
            return new Direction(on.x, on.y - lift, on.z);
        }

        /** ring 的反面。第三个数是那里离眼睛多远，以天盖半径为 1。 */
        private float[] spot(Direction d) {
            float n = length(d.x, d.y, d.z), y = d.y / n, far = (float)Math.sqrt(1 - lift * lift * (1 - y * y)) - lift * y;
            Direction on = new Direction(d.x / n * far, y * far + lift, d.z / n * far);
            return new float[] {(float)Math.atan2(on.dot(plane.right), on.dot(toward)), (float)Math.asin(Math.clamp(on.dot(pole), -1, 1)), far};
        }

        private Direction blend(Direction flat, Direction ring) {
            return Plane.mix(flat, (1 - curve) / length(flat.x, flat.y, flat.z), ring, curve / length(ring.x, ring.y, ring.z));
        }

        private static float length(float x, float y, float z) { return (float)Math.sqrt(x * x + y * y + z * z); }
    }

    /** 一块面片上的坐标对应天上哪个方向。 */
    interface Surface { Direction at(float x, float y); }

    public static Direction direction(double yaw, double elevation) {
        double a = Math.toRadians(yaw), e = Math.toRadians(elevation);
        return new Direction((float)(-Math.sin(a) * Math.cos(e)), (float)Math.sin(e),
                (float)(Math.cos(a) * Math.cos(e)));
    }

    public static Plane plane(double yaw, double elevation) {
        return new Plane(direction(yaw, elevation), direction(yaw + 90, 0), direction(yaw + 180, 90 - elevation));
    }

    /** 绕竖直轴转到歌词所在的方位。 */
    public static Direction turn(Direction d, double yaw) {
        double a = Math.toRadians(yaw), c = Math.cos(a), s = Math.sin(a);
        return new Direction((float)(d.x * c - d.z * s), d.y, (float)(d.z * c + d.x * s));
    }

    /** 天空有多亮。太阳落到地平线以前就已经归零，黄昏的字只剩柔光。 */
    static float daylight(float timeOfDay) {
        float t = Math.clamp(((float)Math.cos(timeOfDay * 2 * Math.PI) - 0.12f) / 0.45f, 0f, 1f);
        return t * t * (3 - 2 * t);
    }

    /** 太阳贴着地平线时，天空亮而且艳的程度。日出和日落时为 1，天黑以后、太阳升高以后都是 0。 */
    static float dawn(float timeOfDay) {
        float high = (float)Math.cos(timeOfDay * 2 * Math.PI), dark = Math.clamp((high + 0.16f) / 0.14f, 0f, 1f), day = Math.clamp((high - 0.22f) / 0.25f, 0f, 1f);
        return dark * dark * (3 - 2 * dark) * (1 - day * day * (3 - 2 * day));
    }

    /** 密度 100% 时的星数。数组多准备一倍，按密度取前面一段。 */
    static final int STARS = 72;

    public static Star[] stars() {
        Random random = new Random(17031L);
        Star[] result = new Star[STARS * 2];
        for (int i = 0; i < result.length; i++) {
            // 在视线前方略密，天顶和背后也有星点。
            boolean front = i % 9 < 4;
            double a = (random.nextDouble() - 0.5) * (front ? 102 : 360);
            double e = 5 + random.nextDouble() * (front ? 38 : 80);
            if (Math.abs(a) < 36 && e > 5 && e < 19) e += 15;
            // 大多数是细小的，少数几颗明亮，天空才有远近。
            float size = random.nextFloat();
            result[i] = new Star(direction(a, e), 0.45f + 1.1f * size * size * size + 0.25f * size, random.nextFloat() * 6.28f);
        }
        return result;
    }
}
