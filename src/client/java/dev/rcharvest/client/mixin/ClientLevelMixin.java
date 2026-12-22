package dev.rcharvest.client.mixin;

import dev.rcharvest.client.harvest.HarvestController;
import net.minecraft.client.multiplayer.ClientLevel;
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
}
