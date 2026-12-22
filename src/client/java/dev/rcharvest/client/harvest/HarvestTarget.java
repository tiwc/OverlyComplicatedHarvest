package dev.rcharvest.client.harvest;

import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.world.item.Item;
import net.minecraft.world.level.block.Block;

/**
 * Everything needed to break one crop and put the right thing back in its place.
 *
 * <p>{@code cropPos} is the block that is actually broken. For tall crops such as the
 * pitcher crop or a double-high modded crop this is the lower half even when the player
 * clicked the upper half.</p>
 *
 * <p>{@code serverHarvestable} marks crops that common server-side right-click-harvest
 * mods (such as Right Click Harvest) harvest themselves when they receive an ordinary
 * use-block packet. Those crops are used to detect such a mod, after which the server
 * mod is left in charge of them.</p>
 */
public record HarvestTarget(
		BlockPos cropPos,
		BlockPos supportPos,
		Direction face,
		Item seed,
		Block plantedBlock,
		boolean allowDropReplant,
		boolean seedRequired,
		boolean serverHarvestable
) {
}
