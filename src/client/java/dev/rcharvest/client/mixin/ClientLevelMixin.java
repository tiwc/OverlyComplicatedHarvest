package dev.rcharvest.client.mixin;

import dev.rcharvest.client.harvest.HarvestController;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.world.level.block.state.BlockState;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

@Mixin(ClientLevel.class)
public abstract class ClientLevelMixin {
	@Inject(method = "handleBlockChangedAck", at = @At("TAIL"))
	private void rcharvest$handleBlockChangedAck(int sequence, CallbackInfo ci) {
		HarvestController.onBlockChangedAck((ClientLevel) (Object) this, sequence);
	}

	@Inject(method = "setServerVerifiedBlockState", at = @At("HEAD"), cancellable = true)
	private void rcharvest$setServerVerifiedBlockState(
			net.minecraft.core.BlockPos pos,
			BlockState state,
			int flags,
			CallbackInfo ci
	) {
		if (HarvestController.maskServerBlockUpdate((ClientLevel) (Object) this, pos, state)) {
			ci.cancel();
		}
	}
}
