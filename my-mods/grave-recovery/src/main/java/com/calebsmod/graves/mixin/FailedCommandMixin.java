package com.calebsmod.graves.mixin;

import com.calebsmod.graves.GraveRecovery;
import com.mojang.brigadier.context.CommandContext;
import com.mojang.brigadier.exceptions.CommandSyntaxException;
import net.minecraft.commands.CommandSourceStack;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

@Mixin(targets = "com.flanks255.simplygraves.commands.Failed", remap = false)
abstract class FailedCommandMixin {
    @Inject(method = "failed", at = @At("HEAD"), cancellable = true)
    private static void calebsmod$keepOverflowInGrave(
            CommandContext<CommandSourceStack> context, CallbackInfoReturnable<Integer> callback)
            throws CommandSyntaxException {
        callback.setReturnValue(GraveRecovery.claimFailedGrave(context.getSource().getPlayerOrException()));
    }
}
