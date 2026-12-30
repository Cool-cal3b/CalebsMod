package com.calebsmod.graves.mixin;

import com.calebsmod.graves.GraveRecovery;
import com.mojang.logging.LogUtils;
import java.util.UUID;
import net.minecraft.core.BlockPos;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.player.Player;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

@Mixin(targets = "com.flanks255.simplygraves.DropEvent", remap = false)
abstract class DropEventMixin {
    @Inject(method = "successGrave", at = @At("HEAD"))
    private static void calebsmod$saveMarkerPosition(
            Player player, UUID graveId, BlockPos pos, String dimension, CallbackInfo callback) {
        GraveRecovery.storeMarkerPosition(graveId, pos);
    }

    @Inject(method = "failedGrave", at = @At("HEAD"), cancellable = true)
    private static void calebsmod$retryPlacement(Player player, UUID graveId, CallbackInfo callback) {
        if (player instanceof ServerPlayer serverPlayer) {
            try {
                if (GraveRecovery.tryAlternatePlacement(serverPlayer, graveId)) {
                    callback.cancel();
                }
            } catch (RuntimeException error) {
                LogUtils.getLogger().warn("Alternate grave placement failed for {}", graveId, error);
            }
        }
    }
}
