package dev.skychorus.common.content;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.TreeSet;
import org.junit.Test;

/** 四张生存合成表：写法是 1.21.1 的，材料都真的存在，贵贱分得开。 */
public class RecipeTest {
    private static final Path DATA = Path.of("src/main/resources/data/skychorus");
    private static final Set<String> OURS = Set.of("sky_walkman", "cosmic_flicker", "sophon", "speaker");
    private static final Set<String> RARE = Set.of("minecraft:ender_eye", "minecraft:echo_shard", "minecraft:nether_star");

    private static JsonObject read(Path file) throws IOException { return JsonParser.parseString(Files.readString(file)).getAsJsonObject(); }

    private static Set<String> names(Path folder) throws IOException {
        try (var files = Files.list(folder)) {
            return new TreeSet<>(files.map(f -> f.getFileName().toString().replace(".json", "")).toList());
        }
    }

    /** 九个格子里各样材料的数目。 */
    private static Map<String, Integer> cost(String name) throws IOException {
        JsonObject recipe = read(DATA.resolve("recipe/" + name + ".json")), key = recipe.getAsJsonObject("key");
        assertEquals("minecraft:crafting_shaped", recipe.get("type").getAsString());
        List<String> rows = new ArrayList<>();
        for (JsonElement row : recipe.getAsJsonArray("pattern")) rows.add(row.getAsString());
        assertTrue(name, !rows.isEmpty() && rows.size() <= 3 && rows.getFirst().length() <= 3);
        Map<String, Integer> out = new HashMap<>();
        var used = new TreeSet<String>();
        for (String row : rows) {
            assertEquals("每一行一样长", rows.getFirst().length(), row.length());
            for (char c : row.toCharArray()) {
                if (c == ' ') continue;
                used.add(String.valueOf(c));
                // 1.21.1 的材料要写成对象，直接写名字是 1.21.2 以后的事。
                JsonObject one = key.getAsJsonObject(String.valueOf(c));
                assertEquals(name + " " + c, Set.of("item"), one.keySet());
                out.merge(one.get("item").getAsString(), 1, Integer::sum);
            }
        }
        assertEquals("没有用不上的字母", used, new TreeSet<>(key.keySet()));
        JsonObject result = recipe.getAsJsonObject("result");
        assertEquals("skychorus:" + name, result.get("id").getAsString());
        assertEquals(1, result.get("count").getAsInt());
        return out;
    }

    /** 只看有没有这个名字，不去加载游戏的物品表。 */
    private static boolean exists(String id) throws ReflectiveOperationException {
        if (id.startsWith("skychorus:")) return OURS.contains(id.substring(10));
        Class<?> items = Class.forName("net.minecraft.world.item.Items", false, RecipeTest.class.getClassLoader());
        try {
            return items.getField(id.substring("minecraft:".length()).toUpperCase(Locale.ROOT)) != null;
        } catch (NoSuchFieldException e) {
            return false;
        }
    }

    @Test
    public void everyDeviceCanBeMadeInSurvival() throws Exception {
        assertEquals(new TreeSet<>(OURS), names(DATA.resolve("recipe")));
        for (String name : OURS) {
            for (String id : cost(name).keySet()) assertTrue(name + " " + id, exists(id));
            assertFalse("不用自己做自己", cost(name).containsKey("skychorus:" + name));
        }
        assertFalse("查得出不存在的", exists("minecraft:iron_ignot"));
    }

    @Test
    public void onlyTheBroadcastDevicesAreExpensive() throws IOException {
        for (String name : List.of("sky_walkman", "speaker")) assertTrue(name, cost(name).keySet().stream().noneMatch(RARE::contains));
        assertTrue(cost("cosmic_flicker").keySet().containsAll(Set.of("minecraft:ender_eye", "minecraft:echo_shard")));
        assertTrue(cost("sophon").keySet().containsAll(RARE));
        assertEquals("一颗下界之星只做一件", 1, (int)cost("sophon").get("minecraft:nether_star"));
    }

    /** 拿到主要材料后，合成书里就会出现。 */
    @Test
    public void theRecipeBookLearnsThem() throws IOException {
        Path folder = DATA.resolve("advancement/recipes/tools");
        assertEquals(new TreeSet<>(OURS), names(folder));
        for (String name : OURS) {
            JsonObject advancement = read(folder.resolve(name + ".json")), criteria = advancement.getAsJsonObject("criteria");
            assertEquals("skychorus:" + name, advancement.getAsJsonObject("rewards").getAsJsonArray("recipes").get(0).getAsString());
            assertEquals("skychorus:" + name, criteria.getAsJsonObject("has_the_recipe").getAsJsonObject("conditions").get("recipe").getAsString());
            var any = new TreeSet<String>();
            advancement.getAsJsonArray("requirements").get(0).getAsJsonArray().forEach(e -> any.add(e.getAsString()));
            assertEquals(new TreeSet<>(criteria.keySet()), any);
            for (String c : criteria.keySet()) {
                if (c.equals("has_the_recipe")) continue;
                String item = criteria.getAsJsonObject(c).getAsJsonObject("conditions").getAsJsonArray("items").get(0).getAsJsonObject().get("items").getAsString();
                assertTrue("解锁用的材料在配方里：" + item, cost(name).containsKey(item));
            }
        }
    }
}
