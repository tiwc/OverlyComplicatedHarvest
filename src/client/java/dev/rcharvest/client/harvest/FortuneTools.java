package dev.rcharvest.client.harvest;

import net.minecraft.client.player.LocalPlayer;
import net.minecraft.world.entity.player.Inventory;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.enchantment.EnchantmentHelper;
import net.minecraft.world.item.enchantment.Enchantments;

/**
 * Selects the best Fortune-enchanted tool in the hotbar for the break itself.
 *
 * <p>The server decides drops from the item held when the block is destroyed, so the
 * tool only needs to be selected for the break. The previously selected slot is restored
 * later, so the player's hotbar ends up unchanged.</p>
 */
public final class FortuneTools {
	private FortuneTools() {
	}

	/**
	 * Returns the hotbar slot of the best Fortune tool when it is strictly better than
	 * the item in {@code currentSlot}, or {@code -1} when the selected item should be
	 * used as-is. Tools that would break on the next use are skipped unless protection is
	 * disabled in the config.
	 */
	public static int findBetterSlot(LocalPlayer player, int currentSlot, boolean protectNearlyBrokenTools) {
		if (player.getAbilities().instabuild) {
			return -1;
		}

		Inventory inventory = player.getInventory();
		int bestSlot = -1;
		int bestLevel = fortuneLevel(inventory.getItem(currentSlot));

		for (int slot = 0; slot < Inventory.getSelectionSize(); slot++) {
			if (slot == currentSlot) {
				continue;
			}

			ItemStack stack = inventory.getItem(slot);
			if (stack.isEmpty()) {
				continue;
			}

			int enchantmentLevel = fortuneLevel(stack);
			if (enchantmentLevel <= bestLevel) {
				continue;
			}

			if (protectNearlyBrokenTools
					&& stack.isDamageableItem()
					&& stack.getDamageValue() >= stack.getMaxDamage() - 1) {
				// Do not sacrifice a nearly broken tool for one harvest.
				continue;
			}

			bestLevel = enchantmentLevel;
			bestSlot = slot;
		}

		return bestSlot;
	}

	private static int fortuneLevel(ItemStack stack) {
		if (stack.isEmpty()) {
			return 0;
		}

		return EnchantmentHelper.getItemEnchantmentLevel(Enchantments.BLOCK_FORTUNE, stack);
	}
}
