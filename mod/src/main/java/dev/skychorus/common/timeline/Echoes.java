package dev.skychorus.common.timeline;

import dev.skychorus.common.timeline.Lyrics.Line;
import dev.skychorus.common.timeline.Scene.Echo;
import dev.skychorus.common.timeline.SongTimeline.Spread;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.Deque;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.stream.Stream;

/**
 * 唱过的词的回响。每个词像从远处穿过镜头的焦平面：先是远处小而淡的影子，靠近时变得锐利，
 * 越过以后放大、失焦，半透明地留在新来的词背后。多数停在主句两翼，其余越过头顶和身侧，铺满整片天空。
 * 在它们后面还有一层大号的柔影，是更早唱过的词，慢慢漂过。
 * 整首歌的词在开播时一次排好，每个词的路线只由出生时刻决定，所以跳播和中途加入看到的都一样。
 * 绕着人挂几份歌词时，每一面天空各有一份，词、先后、方向和大小都是各自抽的。
 */
final class Echoes {
    /** 两翼的词和远行的词各停留多久。 */
    static final int WING_LIFE = 13_000, LIFE = 14_000;
    /** 换句之后等一下再出现，先让眼睛读到新的主句。 */
    private static final int DELAY = 250;
    /** 同一个词在同一侧这么久以内不重复。换到另一侧，只要等先前那个已经失焦。 */
    private static final int REPEAT = LIFE + 500, ANSWER = 6_600;
    /** 主句一个汉字在远幕上的边长、行距、单行主句的上沿，回响与主句之间横向留出的角度。 */
    private static final float GLYPH = 0.122f, PITCH = 0.151f, TOP = 0.105f, GAP = 2.5f;
    /** 刚出现时和正在焦平面上时的字号，与主句之比。每个词在焦平面上的大小相差到 VARIED 这么多。 */
    private static final float START = 0.46f, FOCUS = 0.56f, VARIED = 0.40f;
    /** 清晰的一段从什么时候开始，到什么时候为止，再到什么时候完全失焦。与一生之比。 */
    private static final float SHARP = 0.15f, PAST = 0.36f, GONE = 0.54f;
    /** 失焦后一个词最宽占多少度。很长的英文词不会铺满半边天。 */
    private static final float WIDEST_GHOST = 46;
    /**
     * 同一侧先后出现的词朝不同方向走，高低错开。0 正上方，90 水平向外，留一点余地才不会贴着地面。
     * 前后两个停在两翼的词方向相近，新词清晰时，前一个正好成了它背后的虚影。每组第二个走远。
     * 轮到的方向会撞上另一个还清晰的词时，往后换一个。
     */
    private static final float[] LANES = {86, 38, 80, 56, 80, 50, 74, 28, 66};
    /** 同一个方向上由近到远排几圈。近处站满了，就往外、往高处铺。 */
    private static final int RINGS = 2;

    /**
     * 几种排布各自的取舍。
     *
     * @param pad     量两个词碰没碰到时，左右一共多留几个字宽
     * @param graze   边缘可以交错多少，以较小那个词的字高为 1
     * @param ring    两圈相隔多少度
     * @param far     每几个词有一个走远，去头顶、身侧和更后面
     * @param replies 没有新词时，一个词最多到另一侧再响几次
     * @param cover   有虚影垫在背后时有多可取
     * @param cling   挨着别的清晰词时有多可取
     * @param pace    出词的间隔，1 为照着词数来
     * @param away    比平常多离开主句多少度
     */
    private record Taste(float pad, float graze, float ring, int far, int replies, int cover, int cling, float pace, float away) {
        static Taste of(Spread spread) {
            return switch (spread) {
                case APART -> new Taste(0.5f, 0, 8, 3, 1, 3, 0, 1, 0);
                case LAYERED -> new Taste(0, 0.2f, 6, 4, 2, 4, 0, 1, 0);
                case TIGHT -> new Taste(0, 0.45f, 3, 6, 3, 4, 3, 0.72f, 0);
                case FAINT -> new Taste(0.5f, 0, 8, 3, 1, 0, 0, 1, 4);
            };
        }
    }
    /** 每侧至少要几个词，身侧才有回声，主句两侧才互相应答。 */
    private static final int RICH = 3;
    /** 每侧每多这么多个词，柔影就多一层。 */
    private static final int VEILED = 2;
    /** 柔影停留多久，依次停在哪个方向。 */
    private static final int VEIL_LIFE = 17_000;
    private static final float[] VEILS = {84, 46, 70, 88, 34, 60};
    /** 飘出去离歌词中心最远多少度。超过 90 度就是越过头顶到了背后，贴着地平线走的停在身侧。 */
    private static final float FARTHEST = 112;

    /** 每个词稍后都会再响一次，走的是同样的三段。一半在背后，从地平线附近升起来。另一半在身侧，等正面的那个失焦了才来。 */
    private static final int BEHIND_DELAY = 4_000, BEHIND_FROM = 118, ASIDE_DELAY = 8_000;

    /**
     * @param bearing 从主句看去往哪个方向走，右侧为正
     * @param from    起点离歌词中心多少度
     * @param travel  一共走多少度。背后的词往头顶走，为负
     * @param focus   经过焦平面时的字号
     * @param ghost   失焦散去时的字号
     * @param veil    只以柔影出现，不经过焦平面
     */
    record Flight(String text, long born, int life, float bearing, float from, float travel, float focus, float ghost, float seed, boolean veil) {
        boolean behind() { return from >= BEHIND_FROM; }
        boolean alive(long ms) { return ms >= born && ms - born < life; }
    }

    private final List<Flight> flights = new ArrayList<>();
    /** 只当底纹时，一个词最浓到几成，虚化从多少起，再加上原来的几成。 */
    private static final float HAZE = 0.25f, HAZE_SOFT = 0.9f, HAZE_MORE = 0.7f;
    private final Taste taste;
    private final int widest, panel;
    private final boolean faces, faint;

    /**
     * @param count 每侧最多同时有几个词
     * @param size  主句的大小，1 为原始字号
     * @param widest 主句一行最多排多少个字宽
     * @param panel  第几面天空
     * @param uneven 时多时少，count 是最多的时候
     * @param faces  每个词各用一款字体
     */
    Echoes(List<Line> lines, int count, float size, Spread spread, int widest, int panel, boolean uneven, boolean faces) {
        this.widest = widest;
        this.panel = panel;
        this.faces = faces;
        faint = spread == Spread.FAINT;
        taste = Taste.of(spread);
        if (faint && count > 0) count = Math.max(Math.min(count, 2), Math.round(count * 0.45f));
        if (count <= 0) return;
        int usual = Math.round(LIFE * taste.pace / count);
        long[] free = new long[2];
        // 唱过一遍、等着在另一侧再响一次的词，和各自还能响几次。
        Deque<Answer> answers = new ArrayDeque<>();
        int side = panel % 2, lane = 5 * panel;
        for (int i = 0; i < lines.size(); i++) {
            Line line = lines.get(i);
            if (line.credit()) continue;
            int spacing = uneven ? Math.round(usual / plenty(i)) : usual;
            long begin = line.endMs() + DELAY;
            // 最多排到下一句唱完，跟不上的词就不要了。
            long limit = i + 1 < lines.size() ? Math.max(begin + spacing, lines.get(i + 1).endMs()) : begin + LIFE;
            int room = (int)Math.clamp(2 * (limit - begin) / spacing, 1, 2 * count);
            for (String text : words(lines, i, room)) {
                if (room == 0) break;
                if (free[side] > begin && free[1 - side] < free[side]) side = 1 - side;
                if (seen(text, Math.max(begin, free[side]), side)) side = 1 - side;
                long born = Math.max(begin, free[side]);
                if (born >= limit || seen(text, born, side)) continue;
                Flight flight = clearest(text, born, side, lane / 2, i, lines, size, false);
                flights.add(flight);
                answers.add(new Answer(flight, taste.replies));
                if (lane % 4 == 1 || lane % 4 == 2) flights.add(behind(flight, lane));
                room--;
                free[side] = born + (long)(spacing * ((count == 1 ? 1 : 0.75f) + 0.5f * chance(born, 1)));
                // 两侧轮流，间隔也错开，不会同时冒出两个。
                begin = Math.max(begin, born + (long)(spacing * (0.35f + 0.3f * chance(born, 2))));
                side = 1 - side;
                lane++;
            }
            // 新词用完了还有空位，就让先前的词到另一侧应一声。
            long next = i + 1 < lines.size() ? lines.get(i + 1).endMs() + DELAY : begin + LIFE;
            for (int left = count >= RICH ? answers.size() : 0; left > 0; left--) {
                Answer waiting = answers.poll();
                Flight first = waiting.flight;
                int other = first.bearing < 0 ? 1 : 0;
                long born = Math.max(Math.max(begin, free[other]), first.born + ANSWER);
                if (born >= next - spacing / 2) {
                    answers.add(waiting);
                    continue;
                }
                if (born - first.born > 2 * REPEAT || seen(first.text, born, other)) continue;
                Flight flight = clearest(first.text, born, other, lane / 2, i, lines, size, true);
                if (flight == null) continue;
                flights.add(flight);
                if (waiting.left > 1) answers.add(new Answer(flight, waiting.left - 1));
                free[other] = born + spacing;
                lane++;
            }
        }
        if (count >= RICH) {
            aside(size);
            if (!faint) veils(lines, count / VEILED, size);
        }
        flights.sort((a, b) -> Long.compare(a.born, b.born));
    }

    private record Answer(Flight flight, int left) {}

    /** 只由 n 和第几面天空决定的一个数，0 到 1。k 不同，得到的互不相干。 */
    private float chance(long n, int k) { return noise(n * 1_000_003L + k * 7_919L + panel * 15_485_863L); }

    /** 第 i 句附近热闹几成。几句一起慢慢疏下去，再慢慢密起来，每一面的起落都错开。 */
    private float plenty(int i) {
        int k = i / 3;
        float from = chance(k, 3), to = chance(k + 1, 3);
        return 0.28f + 0.72f * (from + (to - from) * Curves.smooth(i % 3 / 3f));
    }

    /** 这一句唱完时给出的词，次序打乱。正面以外的几面还会记起前几句里的词，转过身看到的就不是同样的一片。 */
    private List<String> words(List<Line> lines, int i, int room) {
        var found = new LinkedHashSet<>(Phrases.pick(lines.get(i).text(), room));
        if (panel > 0) for (int k = i - 1; k >= Math.max(0, i - 4); k--) if (!lines.get(k).credit()) found.addAll(Phrases.pick(lines.get(k).text(), 3));
        List<String> out = new ArrayList<>(found);
        out.sort(Comparator.comparingDouble(s -> chance(s.hashCode() * 31L + i, 4)));
        return out;
    }

    /** 这个词用第几款字体。 */
    private int face(Flight f) { return faces ? (int)(chance(f.born * 41 + f.text.hashCode(), 5) * (1 << 20)) : -1; }

    /**
     * 每条路线都试一下。不能撞上还清晰的词，最好有虚影垫在背后，其余照轮到的先后。
     *
     * @param optional 可有可无的词。哪里都会撞上时给出 null
     */
    private Flight clearest(String text, long born, int side, int turn, int index, List<Line> lines, float size, boolean optional) {
        int life = far(turn) ? LIFE : WING_LIFE;
        // 别的词在哪里和这个词走哪条路无关，先算好。
        List<Crowd> crowds = new ArrayList<>();
        for (int k = 0; k < STEPS; k++) crowds.add(crowd(born + (long)(step(k) * life), size));
        Flight best = null;
        int least = Integer.MAX_VALUE, start = turn + (int)(3 * chance(born, 6));
        for (int ring = 0; ring < (far(turn) ? 1 : RINGS); ring++) {
            for (int shift = 0; shift < LANES.length; shift++) {
                Flight f = route(text, born, side, turn, start + shift, ring, index, lines, size);
                int hits = 0, covered = 0, close = 0;
                for (int k = 0; k < STEPS; k++) {
                    float[] mine = bounds(moving(f, step(k)), size, false);
                    if (mine == null) continue;
                    hits += touching(mine, crowds.get(k).clear, taste.graze);
                    covered += touching(mine, crowds.get(k).ghosts, 0);
                    close += touching(mine, crowds.get(k).clear, 0);
                }
                // 圈也换着来，词才不会都挤在主句边上。
                int cost = 100 * hits - taste.cover * Math.min(4, covered) - taste.cling * Math.min(6, close) + shift + 3 * Math.floorMod(ring - start, RINGS);
                if (cost < least) {
                    least = cost;
                    best = f;
                }
            }
        }
        return optional && least >= 100 ? null : best;
    }

    /** 清晰的一段上取这么多个时刻来比。 */
    private static final int STEPS = 10;
    private static float step(int k) { return 0.04f + 0.05f * k; }

    /** 有几个词和它叠在一起。只是边缘交错不到 graze 个字高的不算。 */
    private static int touching(float[] mine, List<float[]> others, float graze) {
        int hits = 0;
        for (float[] its : others) {
            float deep = graze * Math.min(mine[3] - mine[2], its[3] - its[2]);
            if (Math.min(mine[1], its[1]) - Math.max(mine[0], its[0]) > deep && Math.min(mine[3], its[3]) - Math.max(mine[2], its[2]) > deep) hits++;
        }
        return hits;
    }

    /** 这条路线上清晰的一段有几次碰到同样清晰的词。 */
    private int touching(Flight f, float size) {
        int hits = 0;
        for (int k = 0; k < STEPS; k++) {
            float[] mine = bounds(moving(f, step(k)), size, false);
            if (mine != null) hits += touching(mine, crowd(f.born + (long)(step(k) * f.life), size).clear, taste.graze);
        }
        return hits;
    }

    /** 某一刻别的词都占着哪里，清晰的和失焦的分开放。 */
    private record Crowd(List<float[]> clear, List<float[]> ghosts) {}

    private Crowd crowd(long ms, float size) {
        var out = new Crowd(new ArrayList<>(), new ArrayList<>());
        // 按出生先后排着，早于一生的不必再看。
        for (int i = flights.size() - 1; i >= 0 && flights.get(i).born > ms - 3L * LIFE; i--) {
            Flight other = flights.get(i);
            if (!other.alive(ms) || other.behind()) continue;
            Echo e = moving(other, (ms - other.born) / (float)other.life);
            boolean ghost = e.blur() > 0.6f;
            float[] its = bounds(e, size, ghost);
            if (its != null) (ghost ? out.ghosts : out.clear).add(its);
        }
        return out;
    }

    /** 清晰的词，或者已经失焦的词，在远幕上占的左、右、下、上。不属于这一类，或转到身侧时为 null。 */
    private float[] bounds(Echo e, float size, boolean ghost) {
        if (e.blur() > 0.6f != ghost || e.distance() > 75) return null;
        double b = Math.toRadians(e.bearing()), d = Math.toRadians(e.distance());
        float x = (float)(Math.tan(d) * Math.sin(b)), y = (float)(Math.tan(d) * Math.cos(b));
        float half = GLYPH * e.scale() * size / 2 / (float)Math.cos(d), wide = half * (Phrases.width(e.text()) + taste.pad);
        half *= 1 + taste.pad / 10;
        return new float[] {x - wide, x + wide, y - half, y + half};
    }

    /** 刚才唱过、已经失焦的词，隔一阵又以柔影漂过两翼、主句上方和身侧，尽量垫在清晰的词背后。同一侧不会同时有两个一样的词。 */
    private void veils(List<Line> lines, int layers, float size) {
        if (layers <= 0 || flights.isEmpty()) return;
        List<Flight> sung = flights.stream().filter(f -> !f.behind()).toList();
        long end = lines.getLast().endMs(), step = VEIL_LIFE / layers / 2;
        List<Flight> veiled = new ArrayList<>();
        int turn = 0, index = 0;
        for (long born = sung.getFirst().born + ANSWER; born < end; born += step, turn++) {
            long now = born;
            int side = turn % 2 == 0 ? -1 : 1;
            String text = null;
            // 从最近的往前找。
            for (int i = sung.size() - 1; i >= 0 && text == null; i--) {
                Flight f = sung.get(i);
                if (f.born + ANSWER <= now && Stream.concat(flights.stream(), veiled.stream()).noneMatch(o -> o.text.equalsIgnoreCase(f.text) && o.bearing * side > 0
                        && o.born < now + VEIL_LIFE && o.born + o.life > now)) text = f.text;
            }
            if (text == null) continue;
            while (index + 1 < lines.size() && lines.get(index + 1).startMs() <= born) index++;
            float seed = chance(born * 29 + text.hashCode(), 10), ghost = ghost(text, FOCUS, seed, size);
            List<Crowd> crowds = new ArrayList<>();
            for (float t = 0.15f; t < 0.85f; t += 0.1f) crowds.add(crowd(born + (long)(t * VEIL_LIFE), size));
            Flight best = null;
            int most = -1;
            for (int i = 0; i < VEILS.length; i++) {
                float bearing = Math.min(88, VEILS[(turn / 2 + i) % VEILS.length] + 8 * (seed - 0.5f));
                float from = clear(bearing, lines, index, born + VEIL_LIFE, text, ghost, size) + 2 + 5 * seed + (turn % 4 < 2 ? 0 : 24);
                var f = new Flight(text, born, VEIL_LIFE, side * bearing, from, 4 + 5 * seed, ghost * 0.86f, ghost, seed, true);
                int covered = 0;
                for (int k = 0; k < crowds.size(); k++) {
                    float[] mine = bounds(moving(f, 0.15f + 0.1f * k), size, true);
                    // 和别的虚影叠得太多会糊成一团。
                    if (mine != null) covered += 2 * touching(mine, crowds.get(k).clear, 0) - touching(mine, crowds.get(k).ghosts, 0);
                }
                if (covered > most || best == null) {
                    most = covered;
                    best = f;
                }
            }
            veiled.add(best);
        }
        flights.addAll(veiled);
    }

    /** 这一侧刚有过同一个词，或者另一侧的那个还清晰着。背后的不算。 */
    private boolean seen(String text, long born, int side) {
        for (int i = flights.size() - 1; i >= 0 && flights.get(i).born > born - 2L * REPEAT; i--) {
            Flight f = flights.get(i);
            if (f.behind() || !f.text.equalsIgnoreCase(text)) continue;
            if (Math.abs(born - f.born) < (f.bearing < 0 == (side == 0) ? REPEAT : ANSWER)) return true;
        }
        return false;
    }

    /** 这个词要不要走远。 */
    private boolean far(int turn) { return turn % taste.far == 1; }

    /** 起点贴着主句外沿，一路让开这段时间里最宽最高的一句。 */
    private Flight route(String text, long born, int side, int turn, int way, int ring, int index, List<Line> lines, float size) {
        float seed = chance(born * 31 + text.hashCode(), 7), other = chance(born * 17 + text.hashCode(), 8);
        boolean far = far(turn);
        int life = far ? LIFE : WING_LIFE;
        long until = born + (far ? LIFE / 3 : life);
        float bearing = Math.min(88, LANES[way % LANES.length] + 15 * (chance(born, 9) - 0.5f));
        float focus = FOCUS + VARIED * other, ghost = ghost(text, focus, seed, size);
        float from = clear(bearing, lines, index, until, text, START, size) + taste.away + taste.ring * (0.7f * seed + ring);
        float reach = clear(bearing, lines, index, until, text, ghost, size) - from;
        float travel = far ? Math.min(50 + 26 * other, FARTHEST - Math.max(0, bearing - 66) - from) : 6 + 6 * other;
        return new Flight(text, born, life, side == 0 ? -bearing : bearing, from, Math.max(travel, reach), focus, ghost, seed, false);
    }

    /** 失焦后的字号，在主句的 1.5 到 2.2 倍之间。长词少放大一些，但总比清晰时大得多。 */
    private static float ghost(String text, float focus, float seed, float size) {
        double limit = 2 * Math.tan(Math.toRadians(WIDEST_GHOST / 2)) / (Phrases.width(text) * GLYPH * size);
        return (float)Math.max(1.5f * focus, Math.min(1.5f + 0.7f * seed, limit));
    }

    private static Flight behind(Flight f, int lane) {
        float bearing = (lane / 2 % 4) * 11 + 6 + 6 * f.seed, from = 146 - 6 * noise(f.born * 13 + lane);
        return new Flight(f.text, f.born + BEHIND_DELAY, LIFE, f.bearing < 0 ? -bearing : bearing, from, 121 - from,
                f.focus + 0.15f, f.ghost, f.seed, false);
    }

    /** 没有在背后再响的词，在身侧再响一次。这个词正好又被唱到，或者没有空位时就算了。 */
    private void aside(float size) {
        List<Flight> front = flights.stream().filter(f -> !f.behind()).toList();
        for (int i = 0; i < front.size(); i++) {
            Flight f = front.get(i);
            long born = f.born + ASIDE_DELAY;
            if (i % 4 == 1 || i % 4 == 2 || front.stream().anyMatch(o -> o != f && o.bearing < 0 == f.bearing < 0 && o.text.equalsIgnoreCase(f.text) && o.born > f.born && o.born < born + LIFE)) continue;
            for (int shift = 0; shift < 4; shift++) {
                float other = noise(f.born * 19 + shift), bearing = 63 + (i / 2 + shift) % 4 * 7 + 4 * other;
                var side = new Flight(f.text, born, LIFE, f.bearing < 0 ? -bearing : bearing, 58 + 10 * other, 20 + 10 * f.seed, f.focus + 0.1f, f.ghost, 1 - f.seed, false);
                if (touching(side, size) > 0) continue;
                flights.add(side);
                break;
            }
        }
    }

    /** 从第 index 句起，到 until 为止，让开其间最宽最高的一句。 */
    private float clear(float bearing, List<Line> lines, int index, long until, String text, float scale, float size) {
        float longest = 0, rows = 1;
        for (int i = index; i < lines.size() && lines.get(i).startMs() < until; i++) {
            String line = lines.get(i).text();
            float width = Phrases.width(line);
            // 唱的时候字距慢慢张开，按唱完时的宽度让。
            longest = Math.max(longest, Math.min(1.1f * widest, width + 0.1f * line.length()));
            rows = Math.max(rows, (float)Math.ceil(width / widest));
        }
        return clear(bearing, longest, rows, text, scale, size);
    }

    /** 这个字号的词沿这个方向至少要离中心多少度，才碰不到主句。从侧面或从上面让开，取近的一边。 */
    static float clear(float bearing, float widest, float rows, String text, float scale, float size) {
        double angle = Math.toRadians(bearing);
        float half = widest * 1.01f * size * GLYPH / 2, word = Phrases.width(text) * scale * size * GLYPH / 2;
        double across = Math.tan(Math.atan(half) + Math.atan(word) + Math.toRadians(GAP));
        double above = (TOP + (rows - 1) * PITCH + 0.6f * GLYPH * scale + 0.10f) * size;
        return (float)Math.toDegrees(Math.atan(Math.min(across / Math.sin(angle), above / Math.cos(angle))));
    }

    /**
     * 先给远的，再给近的虚影，最后是清晰的。照这个顺序画，虚影总在清晰的词背后。
     *
     * @param still 减少动态效果。词停在焦平面上，只淡入淡出
     */
    List<Echo> at(long ms, boolean still) {
        List<Echo> out = new ArrayList<>();
        for (Flight f : flights) {
            if (f.born > ms) break;
            if (ms - f.born >= f.life) continue;
            float t = (ms - f.born) / (float)f.life;
            Echo e = still ? still(f, t) : moving(f, t);
            float alpha = faint ? HAZE * Math.min(1, e.alpha() / 0.45f) : e.alpha(), blur = faint ? HAZE_SOFT + HAZE_MORE * e.blur() : e.blur();
            out.add(new Echo(e.text(), e.bearing(), e.distance(), e.scale(), blur, alpha, e.hue(), panel, face(f)));
        }
        out.sort(Comparator.comparingDouble(e -> -e.blur()));
        return out;
    }

    private static Echo still(Flight f, float t) {
        if (f.veil) return veil(f, t, 0.5f);
        float alpha = 0.85f * Curves.smooth(t / 0.1f) * (1 - Curves.smooth((t - 0.7f) / 0.3f));
        return new Echo(f.text, f.bearing, f.from + 0.3f * f.travel, f.focus, 0, alpha, f.seed);
    }

    /** @param at 走到了哪里，减少动态效果时固定不动 */
    private static Echo veil(Flight f, float t, float at) {
        float alpha = (0.33f - 0.10f * f.seed) * Curves.smooth(t / 0.2f) * (1 - Curves.smooth((t - 0.68f) / 0.32f));
        return new Echo(f.text, f.bearing, f.from + f.travel * at, f.focus + (f.ghost - f.focus) * at, 0.78f + 0.22f * at, alpha, f.seed);
    }

    private static Echo moving(Flight f, float t) {
        if (f.veil) return veil(f, t, t);
        float arrive = Curves.smooth(t / SHARP), past = Curves.smooth((t - PAST) / (GONE - PAST));
        // 焦平面附近长得慢，读得清楚，越过以后迎面涌来，散开时还在缓缓变大。
        float scale = START + (f.focus - START) * Curves.smooth(t / (SHARP * 1.6f))
                + (f.ghost - f.focus) * (0.06f * Math.min(1, t / PAST) + 0.94f * swell((t - PAST) / (1 - PAST)));
        float ghostAlpha = 0.38f - 0.14f * f.seed;
        float alpha = Curves.smooth(t / 0.07f) * (0.42f + 0.50f * arrive);
        alpha = (alpha + (ghostAlpha - alpha) * past) * (1 - Curves.smooth((t - 0.82f) / 0.18f));
        // 往外走得比长得早一点，一路都离主句有余地。
        float way = 0.30f * Math.min(1, t / PAST) + 0.70f * swell((t - PAST * 0.86f) / (1 - PAST * 0.86f));
        if (f.life == LIFE) way = t * (0.75f + 0.25f * t);
        return new Echo(f.text, f.bearing, f.from + f.travel * way, scale, 0.32f * (1 - arrive) + past, alpha, f.seed);
    }

    /** 起步平缓，中段快，末尾仍在走。 */
    private static float swell(float t) {
        t = Math.clamp(t, 0f, 1f);
        return 0.75f * Curves.smooth(t / 0.7f) + 0.25f * t;
    }

    /** 从现在起 within 毫秒内要用到的词。 */
    List<Scene.Need> upcoming(long ms, long within) {
        return flights.stream().filter(f -> f.born + f.life > ms && f.born < ms + within).map(f -> new Scene.Need(f.text, face(f))).toList();
    }

    List<Flight> flights() { return flights; }

    /** 由整数得到 0 到 1 之间固定不变的散布值。 */
    static float noise(long n) {
        n = (n ^ n >>> 30) * 0xBF58476D1CE4E5B9L;
        n = (n ^ n >>> 27) * 0x94D049BB133111EBL;
        return ((n ^ n >>> 31) >>> 40) / (float)(1 << 24);
    }
}
