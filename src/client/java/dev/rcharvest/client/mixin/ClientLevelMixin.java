package dev.rcharvest.client.mixin;

import dev.rcharvest.client.harvest.HarvestController;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.core.BlockPos;
import net.minecraft.world.level.block.state.BlockState;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

@Mixin(ClientLevel.class)
public abstract class ClientLevelMixin {
	/**
	 * In 1.16 both single block updates and section updates (and the vanilla break-ack
	 * revert) all go through {@code setKnownState}. Recording and masking here lets a
	 * desync job keep its optimistic view while still knowing the server's real state.
	 */
	@Inject(method = "setKnownState", at = @At("HEAD"), cancellable = true)
	private void rcharvest$setKnownState(BlockPos pos, BlockState state, CallbackInfo ci) {
		if (HarvestController.onServerBlockUpdate((ClientLevel) (Object) this, pos, state)) {
			ci.cancel();
		}
	}
}
