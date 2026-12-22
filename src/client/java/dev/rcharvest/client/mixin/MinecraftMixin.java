package dev.rcharvest.client.mixin;

import dev.rcharvest.client.harvest.HarvestController;
import net.minecraft.client.Minecraft;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

@Mixin(Minecraft.class)
public abstract class MinecraftMixin {
	/**
	 * Vanilla calls {@code continueAttack(false)} every tick the left button is up,
	 * which aborts any client-side destroy started from the right-click handler. Keep
	 * vanilla from cancelling the destroy loop this mod is driving for slower crops.
	 */
	@Inject(method = "continueAttack", at = @At("HEAD"), cancellable = true)
	private void rcharvest$continueAttack(boolean attacking, CallbackInfo ci) {
		if (HarvestController.isMining()) {
			ci.cancel();
		}
	}
}
