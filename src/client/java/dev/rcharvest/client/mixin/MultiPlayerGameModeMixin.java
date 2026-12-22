package dev.rcharvest.client.mixin;

import dev.rcharvest.client.harvest.HarvestController;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.client.multiplayer.MultiPlayerGameMode;
import net.minecraft.client.player.LocalPlayer;
import net.minecraft.core.BlockPos;
import net.minecraft.network.protocol.game.ServerboundPlayerActionPacket;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.InteractionResult;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.phys.BlockHitResult;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

@Mixin(MultiPlayerGameMode.class)
public abstract class MultiPlayerGameModeMixin {
	@Inject(method = "useItemOn", at = @At("HEAD"), cancellable = true)
	private void rcharvest$useItemOn(
			LocalPlayer player,
			ClientLevel level,
			InteractionHand hand,
			BlockHitResult hitResult,
			CallbackInfoReturnable<InteractionResult> cir
	) {
		if (HarvestController.tryHarvest((MultiPlayerGameMode) (Object) this, player, hand, hitResult)) {
			cir.setReturnValue(InteractionResult.CONSUME);
		}
	}

	@Inject(method = "handleBlockBreakAck", at = @At("TAIL"))
	private void rcharvest$handleBlockBreakAck(
			ClientLevel level,
			BlockPos pos,
			BlockState state,
			ServerboundPlayerActionPacket.Action action,
			boolean allGood,
			CallbackInfo ci
	) {
		HarvestController.onBlockBreakAck(level, pos, state, action, allGood);
	}
}
