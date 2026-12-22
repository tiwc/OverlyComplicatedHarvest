package dev.rcharvest.client.harvest;

import net.minecraft.world.InteractionHand;
import net.minecraft.world.entity.player.Inventory;
import net.minecraft.world.item.Item;
import net.minecraft.client.player.LocalPlayer;

/**
 * A seed that can be used without opening an inventory.
 *
 * <p>The order of preference is: the currently selected hotbar slot, the offhand (when
 * enabled), then the rest of the hotbar. Using the offhand when possible avoids changing
 * the selected slot at all.</p>
 */
public final class SeedSource {
	private final InteractionHand hand;
	private final int hotbarSlot;

	public SeedSource(InteractionHand hand, int hotbarSlot) {
		this.hand = hand;
		this.hotbarSlot = hotbarSlot;
	}

	public InteractionHand hand() {
		return hand;
	}

	public int hotbarSlot() {
		return hotbarSlot;
	}

	public static SeedSource find(LocalPlayer player, Item seed, boolean useOffhand) {
		Inventory inventory = player.inventory;
		int selected = inventory.selected;

		if (inventory.getItem(selected).getItem() == seed) {
			return new SeedSource(InteractionHand.MAIN_HAND, selected);
		}

		if (useOffhand && player.getOffhandItem().getItem() == seed) {
			return new SeedSource(InteractionHand.OFF_HAND, -1);
		}

		for (int slot = 0; slot < Inventory.getSelectionSize(); slot++) {
			if (slot != selected && inventory.getItem(slot).getItem() == seed) {
				return new SeedSource(InteractionHand.MAIN_HAND, slot);
			}
		}

		return null;
	}
}
