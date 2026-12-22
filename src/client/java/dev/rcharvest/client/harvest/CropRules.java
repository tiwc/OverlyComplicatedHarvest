package dev.rcharvest.client.harvest;

import java.lang.reflect.InvocationHandler;
import java.lang.reflect.InvocationTargetException;
import java.lang.reflect.Method;
import java.lang.reflect.Proxy;
import java.util.Collections;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.item.BlockItem;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.item.context.BlockPlaceContext;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.LevelReader;
import net.minecraft.world.level.block.AttachedStemBlock;
import net.minecraft.world.level.block.BambooBlock;
import net.minecraft.world.level.block.BambooSaplingBlock;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.BushBlock;
import net.minecraft.world.level.block.CactusBlock;
import net.minecraft.world.level.block.ChorusFlowerBlock;
import net.minecraft.world.level.block.CocoaBlock;
import net.minecraft.world.level.block.CropBlock;
import net.minecraft.world.level.block.GrowingPlantBlock;
import net.minecraft.world.level.block.NetherWartBlock;
import net.minecraft.world.level.block.SaplingBlock;
import net.minecraft.world.level.block.StemBlock;
import net.minecraft.world.level.block.SugarCaneBlock;
import net.minecraft.world.level.block.state.BlockBehaviour;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.block.state.properties.DoubleBlockHalf;
import net.minecraft.world.level.block.state.properties.EnumProperty;
import net.minecraft.world.level.block.state.properties.IntegerProperty;
import net.minecraft.world.level.block.state.properties.Property;
import net.minecraft.world.level.material.Fluids;
import net.minecraft.world.phys.BlockHitResult;
import net.minecraft.world.phys.Vec3;

/**
 * Recognises mature, replantable crops and resolves the seed used to put them back.
 *
 * <p>Supported families:</p>
 * <ul>
 *     <li>Vanilla crops, cocoa, nether wart and modded {@link CropBlock} subclasses:
 *         the seed comes from the block's clone item stack, which is the same item
 *         vanilla shows in the pick-block menu.</li>
 *     <li>Auto-detected modded (or vanilla) plants that expose a numeric age property,
 *         are mature at its maximum value, and whose own block item replants them
 *         (for example chorus flowers and many modded bush crops including double-high
 *         ones). These always use a ground support below.</li>
 * </ul>
 *
 * <p>Before a crop is broken, the candidate seed is simulated as a normal block
 * placement on the support block. Crops whose seed cannot actually be placed back
 * (for example crops that need water or another special placement context) are left
 * alone rather than harvested without a replant.</p>
 */
public final class CropRules {
	private CropRules() {
	}

	public static HarvestTarget findTarget(Level level, Player player, BlockPos clickedPos, BlockState clickedState) {
		Block block = clickedState.getBlock();

		if (block instanceof CropBlock) {
			CropBlock crop = (CropBlock) block;
			if (RightClickInteraction.hasCustomUse(block, CropBlock.class) || !crop.isMaxAge(clickedState)) {
				return null;
			}

			ItemStack cloneStack = block.getCloneItemStack(level, clickedPos, clickedState);
			Item seed = cloneStack.isEmpty() ? block.asItem() : cloneStack.getItem();
			if (seed == Items.AIR) {
				return null;
			}

			HarvestTarget target = groundTarget(clickedPos, seed, block, true, false, true);
			// A BlockItem seed can be checked against the real placement rules. Custom seed
			// items that are not BlockItems are trusted, as only the crop itself knows how
			// they plant.
			return canReplant(level, player, block, seed, target, false, false) ? target : null;
		}

		if (block instanceof CocoaBlock) {
			if (RightClickInteraction.hasCustomUse(block, CocoaBlock.class)
					|| clickedState.getValue(CocoaBlock.AGE)
							.intValue() < Collections.max(CocoaBlock.AGE.getPossibleValues()).intValue()) {
				return null;
			}

			Direction facing = clickedState.getValue(CocoaBlock.FACING);
			BlockPos supportPos = clickedPos.relative(facing);
			return new HarvestTarget(
					clickedPos,
					supportPos,
					facing.getOpposite(),
					Items.COCOA_BEANS,
					Blocks.COCOA,
					true,
					false,
					true
			);
		}

		if (block instanceof NetherWartBlock) {
			if (RightClickInteraction.hasCustomUse(block, NetherWartBlock.class)
					|| clickedState.getValue(NetherWartBlock.AGE)
							.intValue() < Collections.max(NetherWartBlock.AGE.getPossibleValues()).intValue()) {
				return null;
			}

			return groundTarget(clickedPos, Items.NETHER_WART, Blocks.NETHER_WART, true, false, true);
		}

		return findGenericTarget(level, player, clickedPos, clickedState);
	}

	/**
	 * Handles plants outside the CropBlock hierarchy that follow the very common
	 * "age property plus self-placing block item" crop pattern.
	 */
	private static HarvestTarget findGenericTarget(
			Level level,
			Player player,
			BlockPos clickedPos,
			BlockState clickedState
	) {
		Block block = clickedState.getBlock();
		if (!isAutoDetectablePlant(block)) {
			return null;
		}

		BlockPos cropPos = clickedPos;
		BlockState cropState = clickedState;
		EnumProperty<DoubleBlockHalf> halfProperty = findHalfProperty(cropState);
		boolean doublePlant = halfProperty != null;

		if (doublePlant) {
			if (cropState.getValue(halfProperty) == DoubleBlockHalf.UPPER) {
				cropPos = clickedPos.below();
				cropState = level.getBlockState(cropPos);
				if (cropState.getBlock() != block) {
					return null;
				}
			}

			if (!cropState.hasProperty(halfProperty) || cropState.getValue(halfProperty) != DoubleBlockHalf.LOWER) {
				return null;
			}

			// A double-high plant is only a harvestable crop when both halves are present.
			BlockState upperState = level.getBlockState(cropPos.above());
			if (upperState.getBlock() != block
					|| !upperState.hasProperty(halfProperty)
					|| upperState.getValue(halfProperty) != DoubleBlockHalf.UPPER) {
				return null;
			}
		}

		IntegerProperty ageProperty = findAgeProperty(cropState);
		if (ageProperty == null) {
			return null;
		}

		if (cropState.getValue(ageProperty).intValue()
				< Collections.max(ageProperty.getPossibleValues()).intValue()) {
			return null;
		}

		ItemStack cloneStack = block.getCloneItemStack(level, cropPos, cropState);
		Item seed = cloneStack.isEmpty() ? block.asItem() : cloneStack.getItem();
		if (!(seed instanceof BlockItem)) {
			return null;
		}

		BlockItem blockItem = (BlockItem) seed;
		if (blockItem.getBlock() != block) {
			return null;
		}

		// Unknown plants are only harvested when the player already carries their
		// seed/plant item, and the seed must really place the same block back.
		HarvestTarget target = groundTarget(cropPos, seed, block, false, false, false);
		return canReplant(level, player, block, seed, target, true, doublePlant) ? target : null;
	}

	private static boolean isAutoDetectablePlant(Block block) {
		if (block instanceof CropBlock
				|| block instanceof CocoaBlock
				|| block instanceof NetherWartBlock) {
			return false;
		}

		if (RightClickInteraction.hasCustomUse(block, BlockBehaviour.class)) {
			// Blocks with their own right-click behaviour (sweet berry bushes, modded
			// right-click crops, and similar plants) already deliver their harvest on a
			// normal use. Never break them.
			return false;
		}

		if (block instanceof StemBlock
				|| block instanceof AttachedStemBlock
				|| block instanceof GrowingPlantBlock
				|| block instanceof SaplingBlock
				|| block instanceof BambooBlock
				|| block instanceof BambooSaplingBlock
				|| block instanceof CactusBlock
				|| block instanceof SugarCaneBlock) {
			return false;
		}

		return block instanceof BushBlock || block instanceof ChorusFlowerBlock;
	}

	/**
	 * Checks that using the seed item on the support block really results in a valid
	 * block at the crop position. For BlockItem seeds this mirrors vanilla placement
	 * without touching the world.
	 */
	private static boolean canReplant(
			Level level,
			Player player,
			Block block,
			Item seed,
			HarvestTarget target,
			boolean requireSameBlock,
			boolean doublePlant
	) {
		if (!(seed instanceof BlockItem)) {
			return !requireSameBlock;
		}

		BlockItem blockItem = (BlockItem) seed;
		if (requireSameBlock && blockItem.getBlock() != block) {
			return false;
		}

		BlockHitResult hitResult = new BlockHitResult(
				faceCenter(target.supportPos(), target.face()),
				target.face(),
				target.supportPos(),
				false
		);
		if (player == null) {
			return false;
		}

		BlockPlaceContext context = new BlockPlaceContext(
				player,
				InteractionHand.MAIN_HAND,
				new ItemStack(seed),
				hitResult
		);

		if (!target.cropPos().equals(context.getClickedPos())) {
			// The support block itself is replaceable, so the use would not target the crop.
			return false;
		}

		BlockState placement = blockItem.getBlock().getStateForPlacement(context);
		if (placement == null) {
			// Double-high plants only report a placement while the cell above is free;
			// the mature upper half is still standing until the crop is broken.
			return doublePlant && blockItem.getBlock().defaultBlockState()
					.canSurvive(withoutMatureCrop(level, target.cropPos()), target.cropPos());
		}

		if (requireSameBlock && placement.getBlock() != block) {
			return false;
		}

		// The mature crop is still present while we simulate placement. Some plants
		// (for example rice, whose own fluid state is water) would otherwise pass
		// canSurvive only because of the block that is about to be broken. Evaluate
		// survival as if the crop position had already been cleared.
		return placement.canSurvive(withoutMatureCrop(level, target.cropPos()), target.cropPos());
	}

	/**
	 * Returns a read-only view of {@code level} where the mature crop at {@code cropPos}
	 * has already been removed. Only the block and fluid lookups used by crop survival
	 * checks are overridden; everything else is delegated to the real level.
	 */
	private static LevelReader withoutMatureCrop(final Level level, final BlockPos cropPos) {
		InvocationHandler handler = new InvocationHandler() {
			@Override
			public Object invoke(Object proxy, Method method, Object[] args) throws Throwable {
				if (method.getDeclaringClass() == Object.class) {
					String name = method.getName();
					if ("toString".equals(name)) {
						return "CropRulesLevelView[" + cropPos.toShortString() + "]";
					}
					if ("hashCode".equals(name)) {
						return System.identityHashCode(proxy);
					}
					if ("equals".equals(name)) {
						return proxy == args[0];
					}
					return null;
				}

				if (args != null && args.length == 1 && cropPos.equals(args[0])) {
					if ("getBlockState".equals(method.getName())) {
						return Blocks.AIR.defaultBlockState();
					}
					if ("getFluidState".equals(method.getName())) {
						return Fluids.EMPTY.defaultFluidState();
					}
					if ("getBlockEntity".equals(method.getName())) {
						return null;
					}
				}

				try {
					return method.invoke(level, args);
				} catch (InvocationTargetException exception) {
					throw exception.getCause();
				}
			}
		};
		return (LevelReader) Proxy.newProxyInstance(
				LevelReader.class.getClassLoader(),
				new Class<?>[]{LevelReader.class},
				handler
		);
	}

	@SuppressWarnings("unchecked")
	private static EnumProperty<DoubleBlockHalf> findHalfProperty(BlockState state) {
		for (Property<?> property : state.getProperties()) {
			if (property instanceof EnumProperty
					&& ((EnumProperty<?>) property).getValueClass() == DoubleBlockHalf.class) {
				return (EnumProperty<DoubleBlockHalf>) property;
			}
		}

		return null;
	}

	private static IntegerProperty findAgeProperty(BlockState state) {
		IntegerProperty single = null;
		int candidates = 0;

		for (Property<?> property : state.getProperties()) {
			if (!(property instanceof IntegerProperty)) {
				continue;
			}

			IntegerProperty integerProperty = (IntegerProperty) property;
			if (Collections.max(integerProperty.getPossibleValues()).intValue() <= 0) {
				continue;
			}

			if ("age".equalsIgnoreCase(integerProperty.getName())) {
				return integerProperty;
			}

			single = integerProperty;
			candidates++;
		}

		return candidates == 1 ? single : null;
	}

	private static HarvestTarget groundTarget(
			BlockPos cropPos,
			Item seed,
			Block plantedBlock,
			boolean allowDropReplant,
			boolean seedRequired,
			boolean serverHarvestable
	) {
		return new HarvestTarget(
				cropPos,
				cropPos.below(),
				Direction.UP,
				seed,
				plantedBlock,
				allowDropReplant,
				seedRequired,
				serverHarvestable
		);
	}

	private static Vec3 faceCenter(BlockPos supportPos, Direction face) {
		return new Vec3(
				supportPos.getX() + 0.5 + face.getStepX() * 0.5,
				supportPos.getY() + 0.5 + face.getStepY() * 0.5,
				supportPos.getZ() + 0.5 + face.getStepZ() * 0.5
		);
	}
}
