package dev.rcharvest.client.harvest;

import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.world.item.Item;
import net.minecraft.world.level.block.Block;

/**
 * Everything needed to break one crop and put the right thing back in its place.
 *
 * <p>{@code cropPos} is the block that is actually broken. For double-high crops this
 * is the lower half even when the player clicked the upper half.</p>
 *
 * <p>{@code serverHarvestable} marks crops that common server-side right-click-harvest
 * mods (such as Right Click Harvest) harvest themselves when they receive an ordinary
 * use-block packet. Those crops are used to detect such a mod, after which the server
 * mod is left in charge of them.</p>
 */
public final class HarvestTarget {
	private final BlockPos cropPos;
	private final BlockPos supportPos;
	private final Direction face;
	private final Item seed;
	private final Block plantedBlock;
	private final boolean allowDropReplant;
	private final boolean seedRequired;
	private final boolean serverHarvestable;

	public HarvestTarget(
			BlockPos cropPos,
			BlockPos supportPos,
			Direction face,
			Item seed,
			Block plantedBlock,
			boolean allowDropReplant,
			boolean seedRequired,
			boolean serverHarvestable
	) {
		this.cropPos = cropPos;
		this.supportPos = supportPos;
		this.face = face;
		this.seed = seed;
		this.plantedBlock = plantedBlock;
		this.allowDropReplant = allowDropReplant;
		this.seedRequired = seedRequired;
		this.serverHarvestable = serverHarvestable;
	}

	public BlockPos cropPos() {
		return cropPos;
	}

	public BlockPos supportPos() {
		return supportPos;
	}

	public Direction face() {
		return face;
	}

	public Item seed() {
		return seed;
	}

	public Block plantedBlock() {
		return plantedBlock;
	}

	public boolean allowDropReplant() {
		return allowDropReplant;
	}

	public boolean seedRequired() {
		return seedRequired;
	}

	public boolean serverHarvestable() {
		return serverHarvestable;
	}
}
