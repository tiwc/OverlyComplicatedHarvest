package dev.rcharvest.client.mixin;

import dev.rcharvest.client.harvest.HarvestController;
import net.minecraft.client.Minecraft;
import net.minecraft.world.phys.BlockHitResult;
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

	/**
	 * Catch the right-click before vanilla's {@code startUseItem} drops it while a slow
	 * break is active or starts sending its own use packet. This also lets rapid clicks
	 * be queued instead of leaking through as vanilla item placement.
	 */
	@Inject(method = "startUseItem", at = @At("HEAD"), cancellable = true)
	private void rcharvest$startUseItem(CallbackInfo ci) {
		Minecraft minecraft = (Minecraft) (Object) this;
		if (minecraft.hitResult instanceof BlockHitResult) {
			BlockHitResult hitResult = (BlockHitResult) minecraft.hitResult;
			if (HarvestController.tryHarvestFromClick(minecraft, hitResult)) {
				((MinecraftAccessor) minecraft).rcharvest$setRightClickDelay(4);
				ci.cancel();
			}
		}
	}
}
