package dev.skychorus.client.play;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Random;

/** 随身听的播放单，从玩家点歌的那一栏抄来，之后那一栏再怎么变都不影响它。只管次序，不碰文件和网络。 */
final class PlayQueue<T> {
    private final Random dice;
    private final List<T> songs = new ArrayList<>();
    /** 打乱以后的次序，里面是 songs 的下标。每首各出现一次，放完一轮再洗。还没洗过时为空。 */
    private final List<Integer> round = new ArrayList<>();
    private int at;

    PlayQueue(Random dice) { this.dice = dice; }

    /** 换成 list，从 first 放起。 */
    void play(List<T> list, T first) {
        clear();
        songs.addAll(list);
        at = songs.indexOf(first);
        if (at < 0) songs.add(at = 0, first);
    }

    /** 插到正在放的那首后面，马上就放它。单子里已经有的，直接跳过去。 */
    void insert(T song) {
        int had = songs.indexOf(song);
        if (had >= 0) {
            at = had;
            return;
        }
        songs.add(at = songs.isEmpty() ? 0 : at + 1, song);
        round.clear();
    }

    void clear() {
        songs.clear();
        round.clear();
        at = 0;
    }

    int size() { return songs.size(); }

    /** 轮到的那一首。单子空着时为 null。 */
    T now() { return songs.isEmpty() ? null : songs.get(at); }

    /**
     * 往后一首。
     *
     * @param asked 玩家自己按了下一首。这时单曲循环和只放一首也照样往后走，到头了就回到开头
     * @return 该停下时为 null，仍停在原来那一首上
     */
    T next(PlayMode mode, boolean asked) {
        if (songs.isEmpty()) return null;
        if (!asked && mode == PlayMode.REPEAT) return now();
        if (!asked && (mode == PlayMode.ONCE || mode == PlayMode.ORDER && at == songs.size() - 1)) return null;
        at = mode == PlayMode.SHUFFLE ? drawn(1) : (at + 1) % songs.size();
        return now();
    }

    /** 往前一首。随机时回到刚才放过的那首。 */
    T back(PlayMode mode) {
        if (songs.isEmpty()) return null;
        at = mode == PlayMode.SHUFFLE ? drawn(-1) : (at + songs.size() - 1) % songs.size();
        return now();
    }

    private int drawn(int step) {
        // 玩家点的那首总是一轮的第一首。
        if (round.isEmpty()) {
            shuffle();
            round.remove((Integer)at);
            round.addFirst(at);
        }
        int i = round.indexOf(at) + step;
        if (i == round.size()) {
            shuffle();
            // 两轮相接处不会连放同一首。
            if (i > 1 && round.getFirst() == at) Collections.swap(round, 0, 1 + dice.nextInt(i - 1));
        }
        return round.get(Math.floorMod(i, round.size()));
    }

    private void shuffle() {
        round.clear();
        for (int i = 0; i < songs.size(); i++) round.add(i);
        Collections.shuffle(round, dice);
    }
}
