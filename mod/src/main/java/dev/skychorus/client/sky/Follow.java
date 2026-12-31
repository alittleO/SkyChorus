package dev.skychorus.client.sky;

/**
 * 歌词缓慢跟随视角。小幅转头时字停在天上不动，转开得多了，整片歌词才平缓地滑到面前，起步和停下都没有突兀的一顿。
 * 只看方向和时间，不碰游戏对象，可以单测。
 */
final class Follow {
    /** 视线离歌词中心超过 LEAVE 度才动身，滑到相差 ARRIVE 度以内就停下。 */
    static final float LEAVE = 16, ARRIVE = 1.5f;
    /** 最慢和最快时，大约多少秒滑到面前的一半。 */
    private static final float SLOWEST = 2.6f, FASTEST = 0.25f;

    private float yaw, elevation, yawSpeed, elevationSpeed, homeYaw = Float.NaN, homeElevation;
    private boolean moving;
    private long last;

    float yaw() { return yaw; }
    float elevation() { return elevation; }

    /**
     * 每帧走一次。
     *
     * @param homeYaw       锁定的方位。它一变，歌词立刻回到那里
     * @param homeElevation 设置里的仰角。平视和低头时停在这个高度，仰头看天时才跟着升高。单独改它时只升降，不左右移动
     * @param eyeYaw        视线的方位
     * @param eyeElevation  视线的仰角
     * @param pace          跟得多快，0 为不跟随，1 最快
     * @param sides         绕着人一共挂几份歌词。离视线最近的那一份滑过来
     */
    void step(float homeYaw, float homeElevation, float eyeYaw, float eyeElevation, float pace, int sides, long nanos) {
        float passed = Math.clamp((nanos - last) / 1e9f, 0, 0.1f);
        last = nanos;
        if (homeYaw == this.homeYaw && homeElevation != this.homeElevation) {
            elevation = Math.clamp(elevation == this.homeElevation ? homeElevation : elevation + homeElevation - this.homeElevation, 0, SkyLayout.MAX_ELEVATION);
            this.homeElevation = homeElevation;
        }
        if (homeYaw != this.homeYaw) {
            this.homeYaw = yaw = homeYaw;
            this.homeElevation = elevation = homeElevation;
            yawSpeed = elevationSpeed = 0;
            moving = false;
            return;
        }
        // 关掉以后滑回锁定的方位，不会一下子跳走。
        boolean home = pace <= 0;
        float toYaw = turn((home ? homeYaw : eyeYaw) - yaw), apart = 360f / sides;
        toYaw -= apart * Math.round(toYaw / apart);
        float toElevation = (home ? homeElevation : Math.clamp(eyeElevation, homeElevation, SkyLayout.MAX_ELEVATION)) - elevation;
        double away = Math.hypot(toYaw * Math.cos(Math.toRadians(elevation)), toElevation);
        if (away > (home ? ARRIVE : LEAVE)) moving = true;
        else if (away < ARRIVE) moving = false;
        // 停下时余速照样平缓地收住。
        if (!moving) toYaw = toElevation = 0;
        float time = home ? 0.5f : SLOWEST * (float)Math.pow(FASTEST / SLOWEST, Math.min(1, pace));
        float[] a = glide(toYaw, yawSpeed, time, passed), b = glide(toElevation, elevationSpeed, time, passed);
        yaw = turn(yaw + a[0]);
        yawSpeed = a[1];
        elevation = Math.clamp(elevation + b[0], 0, SkyLayout.MAX_ELEVATION);
        elevationSpeed = b[1];
    }

    /** 临界阻尼的弹簧，精确解，和帧率无关。给出这一步走了多少，以及走完时的速度。 */
    private static float[] glide(float distance, float speed, float time, float passed) {
        double w = 1.68 / time, decay = Math.exp(-w * passed), k = speed - w * distance;
        double left = (-distance + k * passed) * decay;
        return new float[] {(float)(left + distance), (float)((speed - w * k * passed) * decay)};
    }

    /** 化到 -180 到 180 度之间。 */
    static float turn(float degrees) {
        float t = degrees % 360;
        return t >= 180 ? t - 360 : t < -180 ? t + 360 : t;
    }
}
