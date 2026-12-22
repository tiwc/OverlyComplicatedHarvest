package dev.rcharvest.client.mixin;

import dev.rcharvest.client.harvest.HarvestController;
import net.minecraft.client.multiplayer.ClientPacketListener;
import net.minecraft.network.protocol.game.ClientboundBlockDestructionPacket;
import net.minecraft.network.protocol.game.ClientboundSystemChatPacket;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

@Mixin(ClientPacketListener.class)
public abstract class ClientPacketListenerMixin {
	@Inject(method = "handleSystemChat", at = @At("HEAD"))
	private void rcharvest$handleSystemChat(ClientboundSystemChatPacket packet, CallbackInfo ci) {
		HarvestController.onSystemMessage(packet.content());
	}

	@Inject(method = "handleBlockDestruction", at = @At("HEAD"), cancellable = true)
	private void rcharvest$handleBlockDestruction(ClientboundBlockDestructionPacket packet, CallbackInfo ci) {
		if (HarvestController.shouldMaskBlockDestruction(packet.getPos())) {
			ci.cancel();
		}
	}
}
