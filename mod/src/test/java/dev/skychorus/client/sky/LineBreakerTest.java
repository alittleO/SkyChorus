package dev.skychorus.client.sky;

import static org.junit.Assert.assertArrayEquals;
import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNull;

import org.junit.Test;

public class LineBreakerTest {
    /** 汉字宽 2，其余宽 1。 */
    private static String[] split(String text, float max) {
        float[] x = new float[text.length() + 1];
        for (int i = 0; i < text.length(); i++) x[i + 1] = x[i] + (text.charAt(i) > 0x2E80 ? 2 : 1);
        int[] at = LineBreaker.split(text, x, max);
        return at == null ? null : new String[] {text.substring(0, at[0]), text.substring(at[1])};
    }

    @Test
    public void shortLinesStayWhole() { assertNull(split("晚风把操场吹成了海", 18)); }

    @Test
    public void breaksAtPunctuationBeforeBalance() {
        assertArrayEquals(new String[] {"晚风吹过，", "操场慢慢变成了海"}, split("晚风吹过，操场慢慢变成了海", 18));
        assertArrayEquals("汉字间的空格是停顿", new String[] {"我们都在等", "那一声放学的铃"}, split("我们都在等 那一声放学的铃", 16));
    }

    @Test
    public void slightlyWideRowsAreWorthAPause() {
        assertArrayEquals(new String[] {"我们坐在天台等星星亮起来，", "谁也没有先说要回家"},
                split("我们坐在天台等星星亮起来，谁也没有先说要回家", 21));
    }

    @Test
    public void keepsWordsWholeWhenThereIsNoPause() {
        assertArrayEquals(new String[] {"树影沿着台阶", "一步一步地游上来"}, split("树影沿着台阶一步一步地游上来", 20));
        assertArrayEquals(new String[] {"跌倒了就不敢", "继续往前走"}, split("跌倒了就不敢继续往前走", 20));
        assertArrayEquals("日文按文节断", new String[] {"夕焼けの風が", "校庭を海にした"}, split("夕焼けの風が校庭を海にした", 20));
    }

    @Test
    public void functionWordsStayWithTheirPhrase() {
        assertArrayEquals(new String[] {"我们一起走过的", "那些漫长岁月"}, split("我们一起走过的那些漫长岁月", 20));
        assertArrayEquals(new String[] {"我想在那里", "最蓝的大海扬帆"}, split("我想在那里最蓝的大海扬帆", 20));
        assertArrayEquals(new String[] {"我们坐在天台", "把每颗星星数完"}, split("我们坐在天台把每颗星星数完", 20));
    }

    @Test
    public void titleBreaksAfterTheDash() {
        assertArrayEquals(new String[] {"放学以后 -", "某某乐队 (Some Band)"}, split("放学以后 - 某某乐队 (Some Band)", 21));
    }

    @Test
    public void neverCutsLatinWordsOrLeadsWithPunctuation() {
        assertArrayEquals(new String[] {"When the evening", "bell is ringing"}, split("When the evening bell is ringing", 20));
        assertArrayEquals("两行都放得下时不必迁就标点，标点也不会落到行首",
                new String[] {"晚风把整个操场", "都吹成了，一片海"}, split("晚风把整个操场都吹成了，一片海", 16));
        assertNull("没有断点就交给缩小字号处理", split("Supercalifragilisticexpialidocious", 10));
    }

    @Test
    public void prefersAFitOverAPause() {
        String[] p = split("啊，晚风把整个操场都吹成了海", 18);
        assertEquals("标点太靠前会让另一行超宽", false, p[0].equals("啊，"));
    }
}
