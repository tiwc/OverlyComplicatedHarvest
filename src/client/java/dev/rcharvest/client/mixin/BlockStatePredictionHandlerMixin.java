package dev.rcharvest.client.mixin;

import dev.rcharvest.client.harvest.HarvestController;
import net.minecraft.client.multiplayer.prediction.BlockStatePredictionHandler;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

@Mixin(BlockStatePredictionHandler.class)
public abstract class BlockStatePredictionHandlerMixin {
	@Inject(method = "startPredicting", at = @At("RETURN"))
	private void rcharvest$startPredicting(CallbackInfoReturnable<BlockStatePredictionHandler> cir) {
		HarvestController.onPredictionStarted(((BlockStatePredictionHandler) (Object) this).currentSequence());
	}
}
