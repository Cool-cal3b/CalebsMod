package com.calebsmod.graves;

import com.flanks255.simplygraves.GraveData;
import com.flanks255.simplygraves.GraveEntity;
import com.flanks255.simplygraves.SGBlocks;
import com.flanks255.simplygraves.WSD.GraveStorage;
import com.mojang.logging.LogUtils;
import java.util.UUID;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.network.chat.ClickEvent;
import net.minecraft.network.chat.Component;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraftforge.event.entity.player.PlayerEvent;
import net.minecraftforge.eventbus.api.SubscribeEvent;
import net.minecraftforge.fml.common.Mod;
import net.minecraftforge.items.ItemHandlerHelper;
import net.minecraftforge.items.wrapper.PlayerMainInvWrapper;
import org.slf4j.Logger;

@Mod(GraveRecovery.MOD_ID)
@Mod.EventBusSubscriber(modid = GraveRecovery.MOD_ID)
public final class GraveRecovery {
    public static final String MOD_ID = "calebs_grave_recovery";
    private static final Logger LOGGER = LogUtils.getLogger();
    private static final int HORIZONTAL_RANGE = 12;
    private static final int VERTICAL_RANGE = 8;

    public static void storeMarkerPosition(UUID graveId, BlockPos markerPosition) {
        var storage = GraveStorage.get();
        storage.getGrave(graveId).ifPresent(grave -> {
            grave.blockPos = markerPosition.immutable();
            storage.setDirty();
        });
    }

    public static boolean tryAlternatePlacement(ServerPlayer player, UUID graveId) {
        var storage = GraveStorage.get();
        var grave = storage.getGrave(graveId).orElse(null);
        if (grave == null || !grave.playerUUID.equals(player.getUUID())) {
            return false;
        }

        ServerLevel level = player.serverLevel();
        BlockState marker = SGBlocks.GRAVES.get(0).get().defaultBlockState();
        // withinManhattan reuses its mutable cursor. Keep an immutable position for the save.
        for (BlockPos candidate : BlockPos.withinManhattan(
                grave.blockPos, HORIZONTAL_RANGE, VERTICAL_RANGE, HORIZONTAL_RANGE)) {
            if (!canPlaceAt(level, candidate)) {
                continue;
            }
            BlockPos pos = candidate.immutable();
            if (!placeMarker(level, pos, marker, grave)) {
                continue;
            }
            grave.blockPos = pos;
            storage.setDirty();
            LOGGER.info("Placed an alternate grave for {} at {} in {}",
                    grave.playerName, pos.toShortString(), level.dimension().location());
            player.sendSystemMessage(Component.translatable(
                    "simplygraves.success", pos.toShortString(),
                    level.dimension().location().toString(), graveId.toString()));
            return true;
        }
        return false;
    }

    private static boolean canPlaceAt(ServerLevel level, BlockPos pos) {
        BlockPos below = pos.below();
        BlockPos above = pos.above();
        if (level.isOutsideBuildHeight(below) || level.isOutsideBuildHeight(above)
                || !level.getWorldBorder().isWithinBounds(pos) || !level.hasChunkAt(pos)
                || !level.isEmptyBlock(pos) || !level.isEmptyBlock(above)) {
            return false;
        }
        BlockState floor = level.getBlockState(below);
        return !floor.is(Blocks.MAGMA_BLOCK) && floor.isFaceSturdy(level, below, Direction.UP);
    }

    private static boolean placeMarker(ServerLevel level, BlockPos pos, BlockState marker, GraveData grave) {
        BlockState previous = level.getBlockState(pos);
        if (!level.setBlock(pos, marker, Block.UPDATE_CLIENTS)) {
            return false;
        }
        if (level.getBlockEntity(pos) instanceof GraveEntity graveEntity) {
            graveEntity.setGrave(grave.graveUUID, grave.playerUUID, grave.playerName, grave.deathTime);
            graveEntity.setChanged();
            return true;
        }
        if (level.getBlockState(pos) == marker) {
            level.setBlock(pos, previous, Block.UPDATE_CLIENTS);
        }
        return false;
    }

    public static int claimFailedGrave(ServerPlayer player) {
        var storage = GraveStorage.get();
        var grave = storage.getFailedGrave(player).orElse(null);
        if (grave == null) {
            player.sendSystemMessage(Component.translatable("simplygraves.no_graves"));
            return 0;
        }

        var inventory = new PlayerMainInvWrapper(player.getInventory());
        boolean itemsRemain = false;
        for (int slot = 0; slot < grave.inventory.getSlots(); slot++) {
            ItemStack stack = grave.inventory.getStackInSlot(slot);
            if (stack.isEmpty()) {
                continue;
            }
            ItemStack remainder = ItemHandlerHelper.insertItemStacked(inventory, stack.copy(), false);
            if (remainder.getCount() != stack.getCount()) {
                grave.inventory.setStackInSlot(slot, remainder);
                storage.setDirty();
            }
            itemsRemain |= !remainder.isEmpty();
        }

        if (itemsRemain) {
            player.sendSystemMessage(Component.literal(
                    "Some items are still safe in your grave. Make room and run /sg failed again."));
        } else {
            storage.removeGrave(grave.graveUUID);
            player.sendSystemMessage(Component.literal("Your failed grave has been recovered."));
        }
        return 1;
    }

    @SubscribeEvent
    public static void remindAfterRespawn(PlayerEvent.PlayerRespawnEvent event) {
        if (event.getEntity() instanceof ServerPlayer player
                && player.getServer().isDedicatedServer()
                && GraveStorage.get().getFailedGrave(player).isPresent()) {
            player.sendSystemMessage(Component.literal("Your grave items are saved. Click to recover them.")
                    .withStyle(style -> style.withClickEvent(new ClickEvent(ClickEvent.Action.RUN_COMMAND, "/sg failed"))));
        }
    }
}
