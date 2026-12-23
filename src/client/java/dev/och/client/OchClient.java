package dev.och.client;

import dev.och.client.harvest.HarvestController;
import net.fabricmc.api.ClientModInitializer;
import net.fabricmc.fabric.api.client.event.lifecycle.v1.ClientTickEvents;
import net.fabricmc.fabric.api.client.keybinding.v1.KeyBindingHelper;
import net.minecraft.ChatFormatting;
import net.minecraft.client.KeyMapping;
import net.minecraft.client.Minecraft;
import net.minecraft.network.chat.Component;
import net.minecraft.network.chat.TranslatableComponent;
import org.lwjgl.glfw.GLFW;

public final class OchClient implements ClientModInitializer {
	private static final String KEY_CATEGORY = "key.categories.och";
	private static KeyMapping toggleKey;

	@Override
	public void onInitializeClient() {
		OchConfig.load();

		// Unbound by default: players who want a quick toggle can bind it in Controls.
		toggleKey = KeyBindingHelper.registerKeyBinding(new KeyMapping(
				"key.och.toggle",
				GLFW.GLFW_KEY_UNKNOWN,
				KEY_CATEGORY
		));

		ClientTickEvents.END_CLIENT_TICK.register(client -> {
			while (toggleKey.consumeClick()) {
				boolean enabled = !OchConfig.get().enabled;
				OchConfig.setEnabled(enabled);
				showToggleMessage(client, enabled);
			}

			HarvestController.tick(client);
		});
	}

	private static void showToggleMessage(Minecraft client, boolean enabled) {
		if (client.player == null || !OchConfig.get().showActionBarMessages) {
			return;
		}

		Component message = new TranslatableComponent(
				enabled ? "och.toggle.enabled" : "och.toggle.disabled")
				.withStyle(enabled ? ChatFormatting.GREEN : ChatFormatting.RED);
		client.player.displayClientMessage(message, true);
	}

	public static KeyMapping toggleKey() {
		return toggleKey;
	}
}
