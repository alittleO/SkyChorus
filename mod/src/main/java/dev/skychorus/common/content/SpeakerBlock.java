package dev.skychorus.common.content;

import com.mojang.serialization.MapCodec;
import dev.skychorus.server.station.StationServer;
import java.util.List;
import net.minecraft.ChatFormatting;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.network.chat.Component;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.InteractionResult;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.TooltipFlag;
import net.minecraft.world.item.context.BlockPlaceContext;
import net.minecraft.world.level.BlockGetter;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.HorizontalDirectionalBlock;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.block.state.StateDefinition;
import net.minecraft.world.level.block.state.properties.AttachFace;
import net.minecraft.world.level.block.state.properties.BlockStateProperties;
import net.minecraft.world.level.block.state.properties.EnumProperty;
import net.minecraft.world.phys.BlockHitResult;
import net.minecraft.world.phys.shapes.CollisionContext;
import net.minecraft.world.phys.shapes.Shapes;
import net.minecraft.world.phys.shapes.VoxelShape;

/**
 * 实体广播喇叭。可以立在地上、挂在墙上或吊在顶下，喇叭口朝向 FACING。
 * 自己不存任何数据，放下和消失时在世界音响总表里登记和注销。
 */
public final class SpeakerBlock extends HorizontalDirectionalBlock {
    public static final EnumProperty<AttachFace> FACE = BlockStateProperties.ATTACH_FACE;
    private static final VoxelShape ALONG_X = Block.box(0, 2, 1, 16, 15, 15), ALONG_Z = Block.box(1, 2, 0, 15, 15, 16);
    private static final VoxelShape STAND = Block.box(5, 0, 5, 11, 2, 11), HANGER = Block.box(5, 15, 5, 11, 16, 11);
    public static final MapCodec<SpeakerBlock> CODEC = simpleCodec(SpeakerBlock::new);

    public SpeakerBlock(Properties properties) {
        super(properties);
        registerDefaultState(stateDefinition.any().setValue(FACING, Direction.NORTH).setValue(FACE, AttachFace.WALL));
    }

    @Override
    protected MapCodec<SpeakerBlock> codec() { return CODEC; }

    @Override
    protected void createBlockStateDefinition(StateDefinition.Builder<Block, BlockState> builder) { builder.add(FACING, FACE); }

    /** 贴着墙放就背靠墙朝外，放在地上或顶下时喇叭口对着自己。 */
    @Override
    public BlockState getStateForPlacement(BlockPlaceContext context) {
        Direction side = context.getClickedFace();
        if (side.getAxis().isHorizontal()) return defaultBlockState().setValue(FACE, AttachFace.WALL).setValue(FACING, side);
        return defaultBlockState().setValue(FACE, side == Direction.UP ? AttachFace.FLOOR : AttachFace.CEILING)
                .setValue(FACING, context.getHorizontalDirection().getOpposite());
    }

    @Override
    protected VoxelShape getShape(BlockState state, BlockGetter level, BlockPos pos, CollisionContext context) {
        VoxelShape horn = state.getValue(FACING).getAxis() == Direction.Axis.X ? ALONG_X : ALONG_Z;
        return switch (state.getValue(FACE)) {
            case FLOOR -> Shapes.or(horn, STAND);
            case CEILING -> Shapes.or(horn, HANGER);
            case WALL -> horn;
        };
    }

    @Override
    protected void onPlace(BlockState state, Level level, BlockPos pos, BlockState old, boolean moved) {
        if (level instanceof ServerLevel server && !old.is(this)) StationServer.placed(server, pos);
    }

    @Override
    protected void onRemove(BlockState state, Level level, BlockPos pos, BlockState next, boolean moved) {
        if (level instanceof ServerLevel server && !next.is(this)) StationServer.removed(server, pos);
        super.onRemove(state, level, pos, next, moved);
    }

    /** 和三件道具一样，名字下面有一行说明。 */
    @Override
    public void appendHoverText(ItemStack stack, Item.TooltipContext context, List<Component> lines, TooltipFlag flag) {
        lines.add(Component.translatable(getDescriptionId() + ".note").withStyle(ChatFormatting.GRAY));
    }

    /** 空手点一下，看看它在总表里叫什么、归哪一组。 */
    @Override
    protected InteractionResult useWithoutItem(BlockState state, Level level, BlockPos pos, Player player, BlockHitResult hit) {
        if (level.isClientSide) Devices.look(pos);
        return InteractionResult.sidedSuccess(level.isClientSide);
    }
}
