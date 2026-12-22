package dev.rcharvest.client.harvest;

import net.minecraft.client.player.LocalPlayer;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.entity.player.Inventory;
import net.minecraft.world.item.Item;
import org.jspecify.annotations.Nullable;

/**
 * A seed that can be used without opening an inventory.
 *
 * <p>The order of preference is: the currently selected hotbar slot, the offhand (when
 * enabled), then the rest of the hotbar. Using the offhand when possible avoids changing
 * the selected slot at all.</p>
 */
public record SeedSource(InteractionHand hand, int hotbarSlot) {
	public static @Nullable SeedSource find(LocalPlayer player, Item seed, boolean useOffhand) {
		Inventory inventory = player.getInventory();
		int selected = inventory.getSelectedSlot();

		if (inventory.getItem(selected).is(seed)) {
			return new SeedSource(InteractionHand.MAIN_HAND, selected);
		}

		if (useOffhand && player.getOffhandItem().is(seed)) {
			return new SeedSource(InteractionHand.OFF_HAND, -1);
		}

		for (int slot = 0; slot < Inventory.getSelectionSize(); slot++) {
			if (slot != selected && inventory.getItem(slot).is(seed)) {
				return new SeedSource(InteractionHand.MAIN_HAND, slot);
			}
		}

		return null;
	}
}
