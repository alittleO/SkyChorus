package dev.skychorus.client.play;

import dev.skychorus.client.audio.Inbox;
import dev.skychorus.client.audio.Playing;
import dev.skychorus.client.audio.Track;
import dev.skychorus.client.config.Config;
import dev.skychorus.client.lyrics.LrcLib;
import dev.skychorus.client.lyrics.LyricMatch;
import dev.skychorus.client.lyrics.LyricProvider;
import dev.skychorus.client.lyrics.LyricQuery;
import dev.skychorus.client.lyrics.LyricStore;
import dev.skychorus.client.lyrics.LyricStore.Saved;
import dev.skychorus.client.lyrics.NetEaseLyrics;
import dev.skychorus.client.online.OnlineSong;
import dev.skychorus.common.Told;
import dev.skychorus.common.online.OnlineLink.Site;
import dev.skychorus.common.song.Tags;
import java.io.IOException;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.Callable;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CompletionException;
import java.util.concurrent.TimeUnit;
import java.util.function.BiConsumer;
import java.util.function.Consumer;
import java.util.function.Predicate;
import net.minecraft.Util;
import net.minecraft.client.Minecraft;

/**
 * 给正在放的歌找歌词、换歌词。在客户端主线程调用。
 * 只有打开了联网补词、这首歌本来就是在线取来的，或者正跟随电脑播放器和唱片机时，才会发出请求。
 */
public final class Lyricist {
    public static final int SHOWN = 8;
    /** 自动选用时，最多取几份够格的原文来看。有的条目登记了却没有歌词。 */
    private static final int TRIES = 3;
    /** 电脑播放器换歌后等这么久再去问，连着切歌时不会一首首都问一遍。 */
    private static final int SETTLE_MS = 1_200;

    private final Playing songs;
    private final Config config;
    private final LyricStore store;
    private final List<LyricProvider> providers;
    /** 上次查到的候选，只对那一首有效。 */
    private List<LyricMatch> candidates = List.of();
    private Track searched, busy;
    /** 这次启动里已经查过、没有查到的。循环播放时不再反复去问。 */
    private final Set<String> missed = new HashSet<>();
    private Predicate<Track> fetched = track -> false;
    private BiConsumer<Track, Long> matched = (track, ms) -> {};

    /** 查到的全部候选，以及够格自动用上的那一份。没有时 best 为 null。 */
    record Result(List<LyricMatch> all, LyricMatch best) {}

    public Lyricist(Playing songs, Config config, LyricStore store, List<LyricProvider> providers) {
        this.songs = songs;
        this.config = config;
        this.store = store;
        this.providers = List.copyOf(providers);
    }

    /** @param fetched 这首歌是不是在线取来的 @param matched 用上一份歌词时，告诉外面它写的全长 */
    void connect(Predicate<Track> fetched, BiConsumer<Track, Long> matched) {
        this.fetched = fetched;
        this.matched = matched;
    }

    LyricStore store() { return store; }

    /** 给正在放的这首歌查到的候选。没有查过时为空。 */
    public List<LyricMatch> candidates() { return songs.track() != null && songs.track() == searched ? candidates : List.of(); }

    /** 正在给现在这首找歌词。 */
    public boolean searching() { return busy != null && busy == songs.track(); }

    /** 可以为这首歌联网。 */
    public boolean allowed(Track track) { return track != null && (config.online.get() || track.isOutside() || fetched.test(track)); }

    /** 开播后本地没有歌词时调用。没有打开联网就只提示一句。 */
    void missing(Track track, Say say) {
        if (allowed(track)) search(track, false, say);
        else say.offline(Told.say("lyrics.ask"));
    }

    /**
     * 电脑播放器换了一首。先看以前存下的和收件箱里同一首的歌词，都没有再联网找。
     *
     * @param ask 这一首可以自动去问。网页标题要玩家同意才发出去
     */
    void outside(Track track, Inbox inbox, boolean ask) {
        found(track, inbox, false, () -> {
            if (!ask) return;
            busy = track;
            CompletableFuture.delayedExecutor(SETTLE_MS, TimeUnit.MILLISECONDS, Minecraft.getInstance()).execute(() -> {
                if (busy != track) return;
                busy = null;
                if (config.desktop.get()) search(track, false, text -> {});
            });
        });
    }

    /**
     * 跟上了一台唱片机。网易云的唱片写着编号，照着编号要，不会认错。
     * 唱片上只有网址的，歌名是刻的人随手写的，玩家打开了联网补词才拿它去找。
     */
    void disc(Track track, Inbox inbox, OnlineSong song) {
        found(track, inbox, true, () -> {
            if (song.site() == Site.NETEASE && config.words.get() != Config.Words.LRCLIB) exact(track, new LyricMatch(NetEaseLyrics.NAME, Long.parseLong(song.id()), song.title(), song.artist(), song.album(), song.durationMs() / 1000.0, false, false, null));
            else if (config.online.get()) search(track, false, text -> {});
        });
    }

    /** 照着编号要一份。别的歌插进来也要完，唱片机接着放时就用得上。 */
    private void exact(Track track, LyricMatch match) {
        busy = track;
        record Got(String key, LyricMatch full) {}
        background(() -> {
            String key = track.key();
            LyricMatch full = complete(match);
            if (full.text() != null) store.save(key, new Saved(full, false));
            return new Got(key, full);
        }, got -> {
            if (busy == track) busy = null;
            if (got.full.text() == null) {
                missed.add(got.key);
                return;
            }
            var words = Inbox.words(new Saved(got.full, false));
            track.lyrics(words.lyrics(), words.origin());
        }, reason -> { if (busy == track) busy = null; });
    }

    /**
     * 别处在放的一首，先看手上有没有它的歌词。没有，这次启动里也没有白找过的，再去做 otherwise。
     *
     * @param always 看的时候换到了别的歌，也照样做完。在几台唱片机之间走来走去时，回来就有
     */
    private void found(Track track, Inbox inbox, boolean always, Runnable otherwise) {
        busy = track;
        LyricQuery query = LyricQuery.of(track.tags(), track.tags().title(), track.durationMs());
        record Found(Inbox.Words words, long ms, String key) {}
        background(() -> {
            var file = inbox.same(query);
            if (file != null) track.same(file);
            String key = track.key();
            Saved saved = store.load(key);
            return new Found(Inbox.words(track.known(), tags(track), store, new ArrayList<>()), saved == null ? 0 : Math.round(saved.match().seconds() * 1000), key);
        }, found -> {
            if (songs.track() == track || busy == track) {
                if (!found.words.lyrics().lines().isEmpty()) track.lyrics(found.words.lyrics(), found.words.origin());
                matched.accept(track, found.ms);
            }
            if (busy != track && !always) return;
            if (busy == track) busy = null;
            if (found.words.lyrics().lines().isEmpty() && !missed.contains(found.key)) otherwise.run();
        }, reason -> { if (busy == track) busy = null; });
    }

    /** 歌词可能写在录音的标签里。跟随电脑播放器时，要看收件箱里那份录音的。 */
    private static Tags tags(Track track) throws IOException {
        return track.isOutside() && track.known().audio() != null ? Tags.read(track.known().audio()) : track.tags();
    }

    public void fetch(Say say) {
        if (absent(say)) return;
        if (allowed(songs.track())) search(songs.track(), true, say);
        else say.offline(Told.say("lyrics.closed"));
    }

    private void search(Track track, boolean chosen, Say say) {
        LyricQuery query = LyricQuery.of(track.tags(), track.name(), track.durationMs());
        say.line(Told.say("lyrics.searching", query.title(), (query.artist().isEmpty() ? "" : " - " + query.artist())));
        busy = track;
        background(() -> {
            Result result = look(providers, config.words.get(), query, chosen);
            if (result.best == null && track.isOutside() && query.sampled()) result = look(providers, config.words.get(), query.untimed(), chosen);
            String key = track.key();
            if (result.best != null) store.save(key, new Saved(result.best, chosen));
            return Map.entry(key, result);
        }, done -> {
            Result result = done.getValue();
            if (busy == track) busy = null;
            searched = track;
            candidates = result.all;
            if (result.best != null) {
                apply(track, new Saved(result.best, chosen), say);
                if (chosen && candidates.size() > 1) say.line(Told.say("lyrics.wrong"));
                return;
            }
            missed.add(done.getKey());
            if (candidates.isEmpty()) {
                say.line(Told.say("lyrics.none"));
            } else {
                say.line(candidates.getFirst().instrumental() ? Told.say("lyrics.instrumental") : Told.say("lyrics.unsure"));
                say.choices(candidates);
            }
        }, reason -> {
            if (busy == track) busy = null;
            say.line(Told.say("lyrics.failed", reason));
        });
    }

    /** 先问哪一家。 */
    static List<LyricProvider> order(List<LyricProvider> all, Config.Words wanted, LyricQuery query) {
        String first = switch (wanted) {
            case NETEASE -> NetEaseLyrics.NAME;
            case LRCLIB -> LrcLib.NAME;
            case AUTO -> query.chinese() ? NetEaseLyrics.NAME : LrcLib.NAME;
        };
        return all.stream().filter(p -> wanted == Config.Words.AUTO || p.name().equals(first)).sorted(Comparator.comparing(p -> !p.name().equals(first))).toList();
    }

    /**
     * 一家一家地问。自动找时有一家给出够格的就停，玩家亲自要找时都问一遍再比。
     * 有一家连不上不要紧，全都连不上才算失败。
     */
    static Result look(List<LyricProvider> providers, Config.Words wanted, LyricQuery query, boolean chosen) throws IOException, InterruptedException {
        List<LyricQuery> guesses = query.guesses();
        List<LyricMatch> all = new ArrayList<>();
        LyricMatch best = null;
        IOException failed = null;
        boolean answered = false;
        for (LyricProvider p : order(providers, wanted, query)) {
            try {
                LyricMatch found = null;
                for (int i = 0; i < guesses.size() && found == null; i++) {
                    LyricQuery q = guesses.get(i);
                    List<LyricMatch> got = p.find(q);
                    answered = true;
                    for (LyricMatch m : got) if (all.stream().noneMatch(o -> o.id() == m.id() && o.source().equals(m.source()))) all.add(m);
                    int tried = 0;
                    for (LyricMatch m : got.stream().filter(m -> !m.instrumental() && q.accepts(m)).sorted(Comparator.comparingDouble(m -> -q.score(m))).toList()) {
                        if (found != null || tried++ >= TRIES) break;
                        LyricMatch full = p.complete(m);
                        if (full.text() != null) found = full;
                    }
                }
                if (found != null && (best == null || score(guesses, found) > score(guesses, best))) best = found;
            } catch (IOException e) {
                failed = e;
            }
            if (best != null && !chosen) break;
        }
        if (!answered && failed != null) throw failed;
        all.sort(Comparator.comparingDouble(m -> -score(guesses, m)));
        return new Result(all.stream().limit(SHOWN).toList(), best);
    }

    private static double score(List<LyricQuery> guesses, LyricMatch m) { return guesses.stream().mapToDouble(q -> q.score(m)).max().orElse(0); }

    private LyricMatch complete(LyricMatch match) throws IOException, InterruptedException {
        for (LyricProvider p : providers) if (p.name().equals(match.source())) return p.complete(match);
        return match;
    }

    /** 换上第 index 份候选，从 0 数起。 */
    public void use(int index, Say say) {
        if (absent(say)) return;
        Track track = songs.track();
        if (index < 0 || index >= candidates().size()) {
            say.line(Told.say("lyrics.missing"));
            return;
        }
        LyricMatch match = candidates.get(index);
        if (match.text() == null && !match.instrumental() && !allowed(track)) {
            say.offline(Told.say("lyrics.again"));
            return;
        }
        background(() -> {
            LyricMatch full = complete(match);
            if (full.text() == null && !full.instrumental()) throw Told.io("lyrics.untimed");
            var saved = new Saved(full, true);
            store.save(track.key(), saved);
            return saved;
        }, saved -> apply(track, saved, say), reason -> say.line(Told.say("lyrics.kept", reason)));
    }

    public void reset(Say say) {
        if (absent(say)) return;
        Track track = songs.track();
        background(() -> {
            store.forget(track.key());
            return Inbox.local(track.known(), tags(track), new ArrayList<>());
        }, words -> {
            if (songs.track() == track) track.lyrics(words.lyrics(), words.origin());
            say.line(Told.say("lyrics.forgotten", words.origin()));
        }, reason -> say.line(Told.say("lyrics.unrestored", reason)));
    }

    private void apply(Track track, Saved saved, Say say) {
        // 等结果的时候可能已经换了歌。找到的已经存好，下次放它时会用上。
        if (songs.track() != track) return;
        var words = Inbox.words(saved);
        track.lyrics(words.lyrics(), words.origin());
        matched.accept(track, Math.round(saved.match().seconds() * 1000));
        say.line(Told.say("lyrics.now", saved.match().describe(), words.lyrics().lines().size()));
    }

    private boolean absent(Say say) {
        if (songs.track() != null) return false;
        say.line(Told.say("lyrics.idle"));
        return true;
    }

    /** 在后台做完再回到主线程。 */
    private static <T> void background(Callable<T> work, Consumer<T> then, Consumer<String> failed) {
        CompletableFuture.supplyAsync(() -> {
            try {
                return work.call();
            } catch (Exception e) {
                throw new CompletionException(e);
            }
        }, Util.ioPool()).whenCompleteAsync((result, error) -> {
            if (error == null) then.accept(result);
            else failed.accept(reason(error));
        }, Minecraft.getInstance());
    }

    static String reason(Throwable error) {
        Throwable cause = error instanceof CompletionException && error.getCause() != null ? error.getCause() : error;
        return cause.getMessage() == null ? Told.say("lyrics.offline") : cause.getMessage();
    }
}
