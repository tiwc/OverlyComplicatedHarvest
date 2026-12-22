package dev.rcharvest.client.mixin;

import dev.rcharvest.client.harvest.HarvestController;
import net.minecraft.client.multiplayer.ClientPacketListener;
import net.minecraft.network.protocol.game.ClientboundBlockUpdatePacket;
import net.minecraft.network.protocol.game.ClientboundChatPacket;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

@Mixin(ClientPacketListener.class)
public abstract class ClientPacketListenerMixin {
	@Inject(method = "handleChat", at = @At("HEAD"))
	private void rcharvest$handleChat(ClientboundChatPacket packet, CallbackInfo ci) {
		HarvestController.onSystemMessage(packet.getMessage());
	}

	@Inject(method = "handleBlockUpdate", at = @At("TAIL"))
	private void rcharvest$handleBlockUpdate(ClientboundBlockUpdatePacket packet, CallbackInfo ci) {
		HarvestController.onBlockUpdate(packet.getPos());
	}
}
