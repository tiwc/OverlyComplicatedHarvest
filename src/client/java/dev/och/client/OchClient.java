package dev.och.client;

import com.mojang.blaze3d.platform.InputConstants;
import dev.och.client.harvest.HarvestController;
import net.fabricmc.api.ClientModInitializer;
import net.fabricmc.fabric.api.client.event.lifecycle.v1.ClientTickEvents;
import net.fabricmc.fabric.api.client.keybinding.v1.KeyBindingHelper;
import net.fabricmc.fabric.api.client.networking.v1.ClientPlayConnectionEvents;
import net.minecraft.ChatFormatting;
import net.minecraft.client.KeyMapping;
import net.minecraft.client.Minecraft;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.Identifier;
import org.lwjgl.glfw.GLFW;

public final class OchClient implements ClientModInitializer {
	private static KeyMapping toggleKey;

	@Override
	public void onInitializeClient() {
		OchConfig.load();

		KeyMapping.Category category = KeyMapping.Category.register(Identifier.fromNamespaceAndPath("och", "main"));
		// Unbound by default: players who want a quick toggle can bind it in Controls.
		toggleKey = KeyBindingHelper.registerKeyBinding(new KeyMapping(
				"key.och.toggle",
				InputConstants.Type.KEYSYM,
				GLFW.GLFW_KEY_UNKNOWN,
				category
		));

		ClientTickEvents.END_CLIENT_TICK.register(client -> {
			while (toggleKey.consumeClick()) {
				boolean enabled = !OchConfig.get().enabled;
				OchConfig.setEnabled(enabled);
				showToggleMessage(client, enabled);
			}

			HarvestController.tick(client);
		});

		ClientPlayConnectionEvents.DISCONNECT.register((handler, client) -> HarvestController.clear());
	}

	private static void showToggleMessage(Minecraft client, boolean enabled) {
		if (client.player == null || !OchConfig.get().showActionBarMessages) {
			return;
		}

		Component message = Component.translatable(enabled ? "och.toggle.enabled" : "och.toggle.disabled")
				.withStyle(enabled ? ChatFormatting.GREEN : ChatFormatting.RED);
		client.player.displayClientMessage(message, true);
	}

	public static KeyMapping toggleKey() {
		return toggleKey;
	}
}
