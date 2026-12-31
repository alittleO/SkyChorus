package dev.skychorus.common.station;

import com.mojang.serialization.Codec;
import com.mojang.serialization.DataResult;
import com.mojang.serialization.MapCodec;
import com.mojang.serialization.codecs.RecordCodecBuilder;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.function.Function;

/** 玩家在智子或宇宙闪烁仪上按下的一个动作。由客户端发出，在服务端生效。 */
public sealed interface Action {
    /** 给一只音响起名。 */
    record Name(int speaker, String name) implements Action {}
    /** 把几只音响编进一组，组不存在时新建。空名表示移出。 */
    record Assign(List<Integer> speakers, String group) implements Action {}
    record Enable(List<Integer> speakers, boolean on) implements Action {}
    record Reach(List<Integer> speakers, int range) implements Action {}
    record AddGroup(String name) implements Action {}
    record RenameGroup(String from, String to) implements Action {}
    record DropGroup(String name) implements Action {}
    /** 空名表示全世界的音响。 */
    record Tune(String group, Tuning tuning) implements Action {}
    record Air(Target target, SongRef song, String stars, Aim aim, long position) implements Action {}
    record Hold(String channel, boolean paused) implements Action {}
    record Seek(String channel, long position) implements Action {}
    record Cease(String channel) implements Action {}

    Codec<Action> CODEC = Codecs.ALL;

    final class Codecs {
        private static final Map<String, MapCodec<? extends Action>> BY_NAME = new LinkedHashMap<>();
        private static final Map<Class<?>, String> NAMES = new LinkedHashMap<>();
        private static final Codec<List<Integer>> IDS = Codec.INT.listOf(0, SpeakerBook.MAX_SPEAKERS);

        private static <A extends Action> void add(String name, Class<A> type, MapCodec<A> codec) {
            BY_NAME.put(name, codec);
            NAMES.put(type, name);
        }

        static {
            add("name", Name.class, RecordCodecBuilder.mapCodec(i -> i.group(Codec.INT.fieldOf("speaker").forGetter(Name::speaker),
                    Codec.STRING.fieldOf("name").forGetter(Name::name)).apply(i, Name::new)));
            add("assign", Assign.class, RecordCodecBuilder.mapCodec(i -> i.group(IDS.fieldOf("speakers").forGetter(Assign::speakers),
                    Codec.STRING.fieldOf("group").forGetter(Assign::group)).apply(i, Assign::new)));
            add("enable", Enable.class, RecordCodecBuilder.mapCodec(i -> i.group(IDS.fieldOf("speakers").forGetter(Enable::speakers),
                    Codec.BOOL.fieldOf("on").forGetter(Enable::on)).apply(i, Enable::new)));
            add("reach", Reach.class, RecordCodecBuilder.mapCodec(i -> i.group(IDS.fieldOf("speakers").forGetter(Reach::speakers),
                    Codec.INT.fieldOf("range").forGetter(Reach::range)).apply(i, Reach::new)));
            add("add_group", AddGroup.class, one("name", AddGroup::name, AddGroup::new));
            add("rename_group", RenameGroup.class, RecordCodecBuilder.mapCodec(i -> i.group(Codec.STRING.fieldOf("from").forGetter(RenameGroup::from),
                    Codec.STRING.fieldOf("to").forGetter(RenameGroup::to)).apply(i, RenameGroup::new)));
            add("drop_group", DropGroup.class, one("name", DropGroup::name, DropGroup::new));
            add("tune", Tune.class, RecordCodecBuilder.mapCodec(i -> i.group(Codec.STRING.fieldOf("group").forGetter(Tune::group),
                    Tuning.CODEC.fieldOf("tuning").forGetter(Tune::tuning)).apply(i, Tune::new)));
            add("air", Air.class, RecordCodecBuilder.mapCodec(i -> i.group(Target.CODEC.fieldOf("target").forGetter(Air::target),
                    SongRef.CODEC.fieldOf("song").forGetter(Air::song), Codec.STRING.fieldOf("stars").forGetter(Air::stars),
                    Aim.CODEC.fieldOf("aim").forGetter(Air::aim), Codec.LONG.fieldOf("position").forGetter(Air::position)).apply(i, Air::new)));
            add("hold", Hold.class, RecordCodecBuilder.mapCodec(i -> i.group(Codec.STRING.fieldOf("channel").forGetter(Hold::channel),
                    Codec.BOOL.fieldOf("paused").forGetter(Hold::paused)).apply(i, Hold::new)));
            add("seek", Seek.class, RecordCodecBuilder.mapCodec(i -> i.group(Codec.STRING.fieldOf("channel").forGetter(Seek::channel),
                    Codec.LONG.fieldOf("position").forGetter(Seek::position)).apply(i, Seek::new)));
            add("cease", Cease.class, one("channel", Cease::channel, Cease::new));
        }

        private static <A extends Action> MapCodec<A> one(String field, Function<A, String> get, Function<String, A> make) {
            return RecordCodecBuilder.mapCodec(i -> i.group(Codec.STRING.fieldOf(field).forGetter(get)).apply(i, make));
        }

        private static final Codec<Action> ALL = Codec.STRING.<String>comapFlatMap(
                name -> BY_NAME.containsKey(name) ? DataResult.success(name) : DataResult.error(() -> "unknown action " + name), name -> name)
                .dispatch("do", a -> NAMES.get(a.getClass()), BY_NAME::get);

        private Codecs() {}
    }
}
