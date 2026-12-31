package dev.skychorus.server.station;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

import dev.skychorus.common.station.Action;
import dev.skychorus.common.station.Aim;
import dev.skychorus.common.station.Airwaves.Lead;
import dev.skychorus.common.station.SongRef;
import dev.skychorus.common.station.Spot;
import dev.skychorus.common.station.Target;
import dev.skychorus.common.station.Tuning;
import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.util.List;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.NbtAccounter;
import net.minecraft.nbt.NbtIo;
import org.junit.Test;

/** 用真正的 NBT 存一遍再读回来。 */
public class WorldStationTest {
    @Test
    public void theRegistryIsKeptInTheSave() throws Exception {
        var station = new WorldStation();
        assertFalse(station.isDirty());
        var desk = station.desk;
        int a = desk.book.register(new Spot("minecraft:overworld", 10, 70, -3)).id();
        int b = desk.book.register(new Spot("minecraft:the_nether", 10, 70, -3)).id();
        assertTrue("放下音响后要写盘", station.isDirty());
        desk.apply(new Action.Name(a, "大门"), 0, Lead.NONE);
        desk.apply(new Action.Assign(List.of(a, b), "操场"), 0, Lead.NONE);
        desk.apply(new Action.Tune("操场", new Tuning(100, 70, 60, 50, Aim.at(-90, 25))), 0, Lead.NONE);
        desk.apply(new Action.Air(Target.speakers("操场"), new SongRef("0f".repeat(32), "天际测试.flac", "天际测试", 60_000), "", Aim.OWN, 12_345), 0, Lead.NONE);

        var out = new ByteArrayOutputStream();
        NbtIo.writeCompressed(station.save(new CompoundTag(), 0), out);
        station.desk.apply(new Action.Cease(Target.channelOf("")), 0, Lead.NONE);
        station.setDirty(false);
        assertFalse("写完就干净了", station.isDirty());

        var back = WorldStation.load(NbtIo.readCompressed(new ByteArrayInputStream(out.toByteArray()), NbtAccounter.unlimitedHeap()), 70_000);
        assertEquals(desk.book.snapshot(), back.desk.book.snapshot());
        assertEquals("备份认得是同一个世界", station.world(), back.world());
        assertEquals("大门", back.desk.book.get(a).name());
        var air = back.desk.air.all();
        assertEquals(1, air.size());
        assertTrue(air.getFirst().paused());
        assertEquals(12_345, air.getFirst().position());
    }

    @Test
    public void anEmptyOrForeignTagGivesAnEmptyStation() {
        assertTrue(WorldStation.load(new CompoundTag(), 0).desk.book.speakers().isEmpty());
        var foreign = new CompoundTag();
        foreign.putInt("station", 5);
        assertTrue(WorldStation.load(foreign, 0).desk.book.speakers().isEmpty());
    }
}
