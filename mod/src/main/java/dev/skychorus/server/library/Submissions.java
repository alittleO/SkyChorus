package dev.skychorus.server.library;

import com.mojang.serialization.Codec;
import com.mojang.serialization.codecs.RecordCodecBuilder;
import dev.skychorus.SkyChorus;
import dev.skychorus.common.Told;
import dev.skychorus.common.library.Catalog.Paper;
import dev.skychorus.common.library.Catalog.Stage;
import dev.skychorus.common.library.LibraryAction.Submit;
import dev.skychorus.common.song.AudioProbe;
import dev.skychorus.common.song.Song;
import dev.skychorus.common.station.Part;
import dev.skychorus.common.station.SongRef;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.UUID;

/**
 * 玩家的投稿，一份一个目录，放在 server/pending/编号/。
 * 上传中 → 待审核 → 通过或退回，只能往前走。文件名由服务端按摘要起，和玩家写的名字无关。
 * 修改只在曲库线程上进行，查询给出快照。
 */
public final class Submissions {
    /** @param owner 投稿人。结果告诉他以后，这一份就从目录里删掉 */
    public record Held(UUID owner, Paper paper) {
        static final Codec<Held> CODEC = RecordCodecBuilder.create(i -> i.group(net.minecraft.core.UUIDUtil.STRING_CODEC.fieldOf("owner").forGetter(Held::owner),
                Paper.CODEC.fieldOf("paper").forGetter(Held::paper)).apply(i, Held::new));

        private Held at(Stage stage, SongRef song, String reason) {
            return new Held(owner, new Paper(paper.id(), paper.by(), stage, song, paper.artist(), paper.wordsOnly(), reason, paper.source()));
        }

        /** 要玩家传上来的内容。只投歌词时不要录音。 */
        List<Part> wanted() { return (paper.wordsOnly() ? paper.song().sheet().parts() : paper.song().parts()).stream().distinct().toList(); }

        private long bytes() { return wanted().stream().mapToLong(Part::size).sum(); }
        private boolean open() { return paper.stage() == Stage.UPLOADING || paper.stage() == Stage.PENDING; }
    }

    private static final String RECORD = "submission.json";
    private final ServerFolder folder;
    private final Library library;
    private volatile Map<String, Held> all = Map.of();

    public Submissions(ServerFolder folder, Library library) {
        this.folder = folder;
        this.library = library;
    }

    /** 读回上次的稿子。传到一半的接不上了，清掉。 */
    public void load() throws IOException {
        Map<String, Held> found = new LinkedHashMap<>();
        if (!Files.isDirectory(folder.pending())) return;
        List<Path> homes;
        try (var list = Files.list(folder.pending())) {
            homes = list.filter(p -> Files.exists(p.resolve(RECORD))).sorted().toList();
        }
        for (Path home : homes) {
            try {
                Held held = ServerFolder.read(home.resolve(RECORD), Held.CODEC);
                if (!held.paper.id().equals(home.getFileName().toString())) throw Told.io("entry.folder");
                if (held.paper.stage() == Stage.UPLOADING) ServerFolder.delete(home);
                else found.put(held.paper.id(), held);
            } catch (IOException e) {
                SkyChorus.LOG.error("[SkyChorus] 稿子 {} 读不了，已跳过：{}", home.getFileName(), e.getMessage());
            }
        }
        all = found;
    }

    public List<Held> all() { return List.copyOf(all.values()); }
    public Held get(String id) { return all.get(id); }
    Path home(String id) { return folder.pending().resolve(id); }

    /** 等着审核的稿子里的一份内容，给审核的人试听。没有时为 null。 */
    Path find(String hash) {
        for (Held held : all.values()) {
            if (held.paper.stage() != Stage.PENDING) continue;
            for (Part p : held.wanted()) if (p.hash().equals(hash)) return home(held.paper.id()).resolve(p.file());
        }
        return null;
    }

    /** 收下一份投稿的登记，内容随后再传。不合规矩时说明原因。 */
    public Held open(UUID owner, String by, Submit request, ServerConfig.Quota quota) throws IOException {
        SongRef song = request.song();
        if (!song.sane() || song.size() <= 0) throw Told.io("entry.info");
        var track = library.recording(song.hash());
        boolean wordsOnly = request.wordsOnly() || track != null;
        if (track == null && wordsOnly) throw Told.io("entry.recording");
        if (wordsOnly && (song.sheet().parts().isEmpty() || song.sheet().equals(track.current().sheet()))) throw Told.io("entry.same");
        if (!wordsOnly && song.size() > (long)quota.songMiB() << 20) throw Told.io("entry.big", quota.songMiB());
        if (song.durationMs() > quota.minutes() * 60_000L) throw Told.io("entry.long", quota.minutes());
        for (Part p : List.of(song.sheet().lyrics(), song.sheet().translation(), song.sheet().show())) {
            if (p.present() && (p.size() <= 0 || p.size() > (long)quota.textKiB() << 10)) throw Told.io("entry.text", quota.textKiB());
        }
        Part cover = song.sheet().cover();
        if (cover.present() && (cover.size() <= 0 || cover.size() > (long)quota.coverMiB() << 20)) throw Told.io("entry.cover", quota.coverMiB());
        List<Held> waiting = all.values().stream().filter(Held::open).toList();
        if (waiting.stream().filter(h -> h.owner.equals(owner)).count() >= quota.each()) throw Told.io("entry.each", quota.each());
        if (waiting.stream().anyMatch(h -> h.paper.song().parts().equals(song.parts()))) throw Told.io("entry.twice");
        String title = song.title().replaceAll("\\p{Cntrl}", " ").strip(), artist = request.artist().replaceAll("\\p{Cntrl}", " ").strip();
        if (artist.length() > 200) artist = artist.substring(0, 200);
        String source = request.source().replaceAll("\\p{Cntrl}", "").strip();
        if (source.length() > 500) throw Told.io("entry.source");
        String id;
        do id = UUID.randomUUID().toString().substring(0, 8);
        while (all.containsKey(id));
        var held = new Held(owner, new Paper(id, by, Stage.UPLOADING, new SongRef(song.hash(), song.file(), title, song.durationMs(), song.size(), "", 0, song.sheet()), artist, wordsOnly, "", source));
        // 前面没有别的稿子时只看单曲上限。总量设得比单曲还小，也不该一首都收不下。
        if (!waiting.isEmpty() && waiting.stream().mapToLong(Held::bytes).sum() + held.bytes() > (long)quota.totalMiB() << 20) throw Told.io("entry.full");
        put(held);
        return held;
    }

    /** 全部传完。按实际内容再核对一遍，没问题才算待审核，否则自动退回。 */
    public Held received(String id, ServerConfig.Quota quota) throws IOException {
        Held held = expect(id, Stage.UPLOADING);
        SongRef song = held.paper.song();
        try {
            Song files = files(held);
            if (files.audio() != null) {
                AudioProbe probe = AudioProbe.read(files.audio());
                if (!probe.type().equals(song.audio().type())) throw Told.io("entry.type", probe.codec());
                if (probe.durationMs() > quota.minutes() * 60_000L) throw Told.io("entry.long", quota.minutes());
                song = new SongRef(song.hash(), song.file(), song.title(), probe.durationMs(), song.size(), "", 0, song.sheet());
            }
            if (files.lyrics() != null) Library.checkWords(files.lyrics(), Told.tr("word.lyrics"));
            if (files.translation() != null) Library.checkWords(files.translation(), Told.tr("word.translation"));
            if (files.show() != null) Library.checkShow(files.show());
            if (files.cover() != null) Library.checkCover(files.cover());
        } catch (IOException e) {
            return finish(held, Stage.REJECTED, Told.pack(Told.why(e)));
        }
        return put(held.at(Stage.PENDING, song, ""));
    }

    /** 审核通过，连同歌词一起入库。 */
    public Library.Outcome approve(String id) throws IOException {
        Held held = expect(id, Stage.PENDING);
        Paper p = held.paper;
        // 曲目里记下是谁投的、取自哪里，以后查得到。
        var outcome = library.publish(files(held), p.song().hash(), p.song().title(), p.artist(), p.source().isEmpty() ? p.by() : p.by() + " · " + p.source());
        finish(held, Stage.APPROVED, "");
        return outcome;
    }

    public Held reject(String id, String reason) throws IOException {
        String why = reason.replaceAll("\\p{Cntrl}", " ").strip();
        if (why.isEmpty()) throw Told.io("entry.why");
        return finish(expect(id, Stage.PENDING), Stage.REJECTED, why.length() > 200 ? why.substring(0, 200) : why);
    }

    /** 投稿人自己撤回，或者没有传完。什么都不留。 */
    public void withdraw(String id) throws IOException {
        Held held = all.get(id);
        if (held == null) throw Told.io("entry.none", id);
        remove(id);
    }

    private Held expect(String id, Stage stage) throws IOException {
        Held held = all.get(id);
        if (held == null) throw Told.io("entry.none", id);
        if (held.paper.stage() != stage) throw Told.io("entry.already." + held.paper.stage().name().toLowerCase(Locale.ROOT));
        return held;
    }

    /** 有了结果。稿子里的文件不再需要，只留下一句话等投稿的人来看。 */
    private Held finish(Held held, Stage stage, String reason) throws IOException {
        Held done = put(held.at(stage, held.paper.song(), reason));
        for (Part p : held.wanted()) Files.deleteIfExists(home(held.paper.id()).resolve(p.file()));
        return done;
    }

    /** 这个人还没看到结果的稿子。取走后就从目录里删掉。 */
    public List<Paper> results(UUID owner) throws IOException {
        List<Paper> out = new ArrayList<>();
        for (Held held : all()) {
            if (!held.owner.equals(owner) || held.open()) continue;
            out.add(held.paper);
            remove(held.paper.id());
        }
        return out;
    }

    /** 传上来的文件，配成一组。 */
    private Song files(Held held) {
        Path home = home(held.paper.id());
        SongRef s = held.paper.song();
        return new Song(s.title(), held.paper.wordsOnly() ? null : home.resolve(s.audio().file()), at(home, s.sheet().lyrics()), at(home, s.sheet().translation()),
                at(home, s.sheet().show()), at(home, s.sheet().cover()));
    }

    private static Path at(Path home, Part part) { return part.present() ? home.resolve(part.file()) : null; }

    private Held put(Held held) throws IOException {
        ServerFolder.write(home(held.paper.id()).resolve(RECORD), Held.CODEC, held);
        Map<String, Held> next = new LinkedHashMap<>(all);
        next.put(held.paper.id(), held);
        all = next;
        return held;
    }

    private void remove(String id) throws IOException {
        Map<String, Held> next = new LinkedHashMap<>(all);
        next.remove(id);
        all = next;
        ServerFolder.delete(home(id));
    }
}
