package dev.skychorus.common.content;

import dev.skychorus.SkyChorus;
import net.minecraft.core.registries.Registries;
import net.minecraft.network.chat.Component;
import net.minecraft.world.item.BlockItem;
import net.minecraft.world.item.CreativeModeTab;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.Rarity;
import net.minecraft.world.level.block.SoundType;
import net.minecraft.world.level.block.state.BlockBehaviour;
import net.minecraft.world.level.material.MapColor;
import net.minecraft.world.level.material.PushReaction;
import net.neoforged.bus.api.IEventBus;
import net.neoforged.neoforge.registries.DeferredBlock;
import net.neoforged.neoforge.registries.DeferredHolder;
import net.neoforged.neoforge.registries.DeferredItem;
import net.neoforged.neoforge.registries.DeferredRegister;

/** 注册的全部内容：三件道具、一个方块和它们的创造模式物品栏。 */
public final class SkyContent {
    private static final DeferredRegister.Blocks BLOCKS = DeferredRegister.createBlocks(SkyChorus.ID);
    private static final DeferredRegister.Items ITEMS = DeferredRegister.createItems(SkyChorus.ID);
    private static final DeferredRegister<CreativeModeTab> TABS = DeferredRegister.create(Registries.CREATIVE_MODE_TAB, SkyChorus.ID);

    /** 活塞推不动它，名字和分组才不会因为挪了一格就丢掉。 */
    public static final DeferredBlock<SpeakerBlock> SPEAKER = BLOCKS.registerBlock("speaker", SpeakerBlock::new,
            BlockBehaviour.Properties.of().mapColor(MapColor.COLOR_LIGHT_GRAY).strength(1.5f, 6).sound(SoundType.COPPER)
                    .noOcclusion().pushReaction(PushReaction.BLOCK));

    public static final DeferredItem<DeviceItem> WALKMAN = device("sky_walkman", Devices.Kind.WALKMAN, Rarity.UNCOMMON);
    public static final DeferredItem<DeviceItem> FLICKER = device("cosmic_flicker", Devices.Kind.FLICKER, Rarity.RARE);
    public static final DeferredItem<DeviceItem> SOPHON = device("sophon", Devices.Kind.SOPHON, Rarity.EPIC);
    public static final DeferredItem<BlockItem> SPEAKER_ITEM = ITEMS.registerSimpleBlockItem(SPEAKER);

    public static final DeferredHolder<CreativeModeTab, CreativeModeTab> TAB = TABS.register("main", () -> CreativeModeTab.builder()
            .title(Component.translatable("itemGroup.skychorus")).icon(() -> WALKMAN.get().getDefaultInstance())
            .displayItems((parameters, out) -> {
                out.accept(WALKMAN);
                out.accept(FLICKER);
                out.accept(SPEAKER_ITEM);
                out.accept(SOPHON);
            }).build());

    private SkyContent() {}

    private static DeferredItem<DeviceItem> device(String name, Devices.Kind kind, Rarity rarity) {
        return ITEMS.registerItem(name, p -> new DeviceItem(kind, p), new Item.Properties().stacksTo(1).rarity(rarity));
    }

    public static void register(IEventBus modBus) {
        BLOCKS.register(modBus);
        ITEMS.register(modBus);
        TABS.register(modBus);
    }
}
