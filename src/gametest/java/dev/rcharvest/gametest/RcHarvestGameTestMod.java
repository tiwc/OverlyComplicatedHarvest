package dev.rcharvest.gametest;

import com.mojang.serialization.MapCodec;
import java.util.function.Function;
import net.fabricmc.api.ModInitializer;
import net.fabricmc.fabric.api.event.player.PlayerBlockBreakEvents;
import net.fabricmc.fabric.api.event.player.UseBlockCallback;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Registry;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.core.registries.Registries;
import net.minecraft.resources.Identifier;
import net.minecraft.resources.ResourceKey;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.InteractionResult;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.item.BlockItem;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.item.context.BlockPlaceContext;
import net.minecraft.world.item.enchantment.Enchantment;
import net.minecraft.world.item.enchantment.EnchantmentHelper;
import net.minecraft.world.level.BlockGetter;
import net.minecraft.world.level.ItemLike;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.LevelReader;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.CropBlock;
import net.minecraft.world.level.block.DoublePlantBlock;
import net.minecraft.world.level.block.SoundType;
import net.minecraft.world.level.block.VegetationBlock;
import net.minecraft.world.level.block.state.BlockBehaviour;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.block.state.StateDefinition;
import net.minecraft.world.level.block.state.properties.DoubleBlockHalf;
import net.minecraft.world.level.block.state.properties.IntegerProperty;
import net.minecraft.tags.FluidTags;
import net.minecraft.world.level.material.MapColor;
import net.minecraft.world.level.material.PushReaction;
import net.minecraft.world.phys.BlockHitResult;
import net.minecraft.world.phys.shapes.CollisionContext;
import net.minecraft.world.phys.shapes.VoxelShape;
import org.jspecify.annotations.Nullable;

/**
 * Test-only mod entrypoint. It registers a few representative modded plants and can act
 * as a server-side right-click-harvest mod so the client gametests can exercise modded
 * crops and server compatibility end to end.
 */
public final class RcHarvestGameTestMod implements ModInitializer {
	private static final String NAMESPACE = "rcharvest-gametest";

	public static Block testBush;
	public static Item testBushSeeds;
	public static Block testCrop;
	public static Item testCropSeeds;
	public static Block testDoubleCrop;
	public static Item testDoubleCropSeeds;
	public static Block unreplantableBush;
	public static Item unreplantableBushSeeds;
	public static Block rightClickBush;
	public static Item rightClickBushSeeds;
	public static Block rightClickCrop;
	public static Item rightClickCropSeeds;
	public static Item testProduce;

	public static volatile boolean serverHarvestEnabled;
	public static volatile int serverHarvests;
	public static volatile boolean rejectHarvests;
	public static volatile boolean rejectSeedUse;

	@Override
	public void onInitialize() {
		testBush = register("test_bush", "test_bush_seeds", TestBushBlock::new);
		testBushSeeds = testBush.asItem();

		testCrop = register("test_crop", "test_crop_seeds", TestCropBlock::new);
		testCropSeeds = testCrop.asItem();

		testDoubleCrop = register("test_double_crop", "test_double_crop_seeds", TestDoubleCropBlock::new);
		testDoubleCropSeeds = testDoubleCrop.asItem();

		unreplantableBush = register("unreplantable_bush", "unreplantable_bush_seeds", TestUnreplantableBushBlock::new);
		unreplantableBushSeeds = unreplantableBush.asItem();

		rightClickBush = register("right_click_bush", "right_click_bush_seeds", TestRightClickBushBlock::new);
		rightClickBushSeeds = rightClickBush.asItem();

		rightClickCrop = register("right_click_crop", "right_click_crop_seeds", TestRightClickCropBlock::new);
		rightClickCropSeeds = rightClickCrop.asItem();

		ResourceKey<Item> produceKey = ResourceKey.create(
				Registries.ITEM, Identifier.fromNamespaceAndPath(NAMESPACE, "test_produce"));
		testProduce = Registry.register(
				BuiltInRegistries.ITEM,
				produceKey,
				new Item(new Item.Properties().setId(produceKey)));

		UseBlockCallback.EVENT.register(RcHarvestGameTestMod::handleServerUse);
		PlayerBlockBreakEvents.BEFORE.register((world, player, pos, state, blockEntity) -> !rejectHarvests);
	}

	public static void giveEnchantedTool(
			Player player,
			int slot,
			Item item,
			ResourceKey<Enchantment> enchantment,
			int level
	) {
		ItemStack stack = new ItemStack(item);
		EnchantmentHelper.updateEnchantments(stack, enchantments -> enchantments.set(
				player.level().registryAccess()
						.lookupOrThrow(Registries.ENCHANTMENT)
						.getOrThrow(enchantment),
				level));
		player.getInventory().setItem(slot, stack);
	}

	public static void configureServerHarvest(boolean enabled, int harvests) {
		serverHarvestEnabled = enabled;
		serverHarvests = harvests;
	}

	public static void configureRejectHarvests(boolean reject) {
		rejectHarvests = reject;
	}

	public static void configureRejectSeedUse(boolean reject) {
		rejectSeedUse = reject;
	}

	/**
	 * Mimics the server-side behaviour of Right Click Harvest for wheat: one ordinary
	 * use-block packet resets a mature crop to age 0.
	 */
	private static InteractionResult handleServerUse(Player player, Level level, InteractionHand hand, BlockHitResult hitResult) {
		if (level.isClientSide() || hand != InteractionHand.MAIN_HAND) {
			return InteractionResult.PASS;
		}

		if (rejectSeedUse && player.getMainHandItem().is(Items.WHEAT_SEEDS)) {
			return InteractionResult.FAIL;
		}

		if (!serverHarvestEnabled) {
			return InteractionResult.PASS;
		}

		if (player.isSpectator() || player.isCrouching()) {
			return InteractionResult.PASS;
		}

		BlockState state = level.getBlockState(hitResult.getBlockPos());
		if (state.is(Blocks.WHEAT) && state.getValue(CropBlock.AGE) == CropBlock.MAX_AGE) {
			level.setBlockAndUpdate(hitResult.getBlockPos(), state.setValue(CropBlock.AGE, 0));
			serverHarvests++;
			return InteractionResult.SUCCESS;
		}

		return InteractionResult.PASS;
	}

	private static Block register(String blockPath, String itemPath, Function<BlockBehaviour.Properties, Block> factory) {
		ResourceKey<Block> blockKey = ResourceKey.create(Registries.BLOCK, Identifier.fromNamespaceAndPath(NAMESPACE, blockPath));
		Block block = Registry.register(
				BuiltInRegistries.BLOCK,
				blockKey,
				factory.apply(BlockBehaviour.Properties.of()
						.setId(blockKey)
						.mapColor(MapColor.PLANT)
						.noCollision()
						.instabreak()
						.sound(SoundType.CROP)
						.pushReaction(PushReaction.DESTROY))
		);

		ResourceKey<Item> itemKey = ResourceKey.create(Registries.ITEM, Identifier.fromNamespaceAndPath(NAMESPACE, itemPath));
		BlockItem item = new BlockItem(block, new Item.Properties().setId(itemKey));
		Registry.register(BuiltInRegistries.ITEM, itemKey, item);
		item.registerBlocks(Item.BY_BLOCK, item);
		return block;
	}

	/**
	 * A non-CropBlock plant that follows the common "age property and self-placing block
	 * item" pattern, like a modded berry bush.
	 */
	public static final class TestBushBlock extends VegetationBlock {
		public static final MapCodec<TestBushBlock> CODEC = simpleCodec(TestBushBlock::new);
		public static final IntegerProperty AGE = IntegerProperty.create("age", 0, 3);
		private static final VoxelShape SHAPE = Block.column(12.0, 0.0, 12.0);

		public TestBushBlock(BlockBehaviour.Properties properties) {
			super(properties);
			registerDefaultState(stateDefinition.any().setValue(AGE, 0));
		}

		@Override
		public MapCodec<TestBushBlock> codec() {
			return CODEC;
		}

		@Override
		protected void createBlockStateDefinition(StateDefinition.Builder<Block, BlockState> builder) {
			builder.add(AGE);
		}

		@Override
		protected VoxelShape getShape(BlockState state, BlockGetter level, BlockPos pos, CollisionContext context) {
			return SHAPE;
		}

		@Override
		protected ItemStack getCloneItemStack(LevelReader level, BlockPos pos, BlockState state, boolean includeData) {
			return new ItemStack(RcHarvestGameTestMod.testBushSeeds);
		}
	}

	/**
	 * A modded CropBlock subclass with its own seed item.
	 */
	public static final class TestCropBlock extends CropBlock {
		public static final MapCodec<TestCropBlock> CODEC = simpleCodec(TestCropBlock::new);

		public TestCropBlock(BlockBehaviour.Properties properties) {
			super(properties);
		}

		@Override
		public MapCodec<TestCropBlock> codec() {
			return CODEC;
		}

		@Override
		protected ItemLike getBaseSeedId() {
			return RcHarvestGameTestMod.testCropSeeds;
		}
	}

	/**
	 * A tall age-based plant with a lower/upper half, like a modded double-high crop.
	 */
	public static final class TestDoubleCropBlock extends DoublePlantBlock {
		public static final MapCodec<TestDoubleCropBlock> CODEC = simpleCodec(TestDoubleCropBlock::new);
		public static final IntegerProperty AGE = IntegerProperty.create("age", 0, 3);

		public TestDoubleCropBlock(BlockBehaviour.Properties properties) {
			super(properties);
			registerDefaultState(stateDefinition.any()
					.setValue(HALF, DoubleBlockHalf.LOWER)
					.setValue(AGE, 0));
		}

		@Override
		public MapCodec<TestDoubleCropBlock> codec() {
			return CODEC;
		}

		@Override
		protected void createBlockStateDefinition(StateDefinition.Builder<Block, BlockState> builder) {
			super.createBlockStateDefinition(builder);
			builder.add(AGE);
		}

		@Override
		protected ItemStack getCloneItemStack(LevelReader level, BlockPos pos, BlockState state, boolean includeData) {
			return new ItemStack(RcHarvestGameTestMod.testDoubleCropSeeds);
		}
	}

	/**
	 * Looks like an age-based bush crop, but its seed only places while the target cell
	 * holds water (similar to a rice crop). Replanting it by seed use cannot work on dry
	 * farmland, so the mod must leave it alone.
	 */
	public static final class TestUnreplantableBushBlock extends VegetationBlock {
		public static final MapCodec<TestUnreplantableBushBlock> CODEC = simpleCodec(TestUnreplantableBushBlock::new);
		public static final IntegerProperty AGE = IntegerProperty.create("age", 0, 3);
		private static final VoxelShape SHAPE = Block.column(12.0, 0.0, 12.0);

		public TestUnreplantableBushBlock(BlockBehaviour.Properties properties) {
			super(properties);
			registerDefaultState(stateDefinition.any().setValue(AGE, 0));
		}

		@Override
		public MapCodec<TestUnreplantableBushBlock> codec() {
			return CODEC;
		}

		@Override
		protected void createBlockStateDefinition(StateDefinition.Builder<Block, BlockState> builder) {
			builder.add(AGE);
		}

		@Override
		protected VoxelShape getShape(BlockState state, BlockGetter level, BlockPos pos, CollisionContext context) {
			return SHAPE;
		}

		@Override
		protected ItemStack getCloneItemStack(LevelReader level, BlockPos pos, BlockState state, boolean includeData) {
			return new ItemStack(RcHarvestGameTestMod.unreplantableBushSeeds);
		}

		@Override
		public @Nullable BlockState getStateForPlacement(BlockPlaceContext context) {
			return context.getLevel().getFluidState(context.getClickedPos()).is(FluidTags.WATER)
					? defaultBlockState()
					: null;
		}
	}

	/**
	 * An age-based bush whose right-click harvests produce and resets the bush to age 1.
	 * The mod must leave it to vanilla right-click handling instead of breaking it.
	 */
	public static final class TestRightClickBushBlock extends VegetationBlock {
		public static final MapCodec<TestRightClickBushBlock> CODEC = simpleCodec(TestRightClickBushBlock::new);
		public static final IntegerProperty AGE = IntegerProperty.create("age", 0, 3);
		private static final VoxelShape SHAPE = Block.column(12.0, 0.0, 12.0);

		public TestRightClickBushBlock(BlockBehaviour.Properties properties) {
			super(properties);
			registerDefaultState(stateDefinition.any().setValue(AGE, 0));
		}

		@Override
		public MapCodec<TestRightClickBushBlock> codec() {
			return CODEC;
		}

		@Override
		protected void createBlockStateDefinition(StateDefinition.Builder<Block, BlockState> builder) {
			builder.add(AGE);
		}

		@Override
		protected VoxelShape getShape(BlockState state, BlockGetter level, BlockPos pos, CollisionContext context) {
			return SHAPE;
		}

		@Override
		protected ItemStack getCloneItemStack(LevelReader level, BlockPos pos, BlockState state, boolean includeData) {
			return new ItemStack(RcHarvestGameTestMod.rightClickBushSeeds);
		}

		@Override
		protected InteractionResult useWithoutItem(
				BlockState state,
				Level level,
				BlockPos pos,
				Player player,
				BlockHitResult hitResult
		) {
			if (state.getValue(AGE) < 3) {
				return super.useWithoutItem(state, level, pos, player, hitResult);
			}

			if (level instanceof ServerLevel serverLevel) {
				Block.popResource(serverLevel, pos, new ItemStack(RcHarvestGameTestMod.testProduce));
				serverLevel.setBlock(pos, state.setValue(AGE, 1), 2);
			}

			return InteractionResult.SUCCESS;
		}
	}

	/**
	 * A modded CropBlock that delivers produce and resets itself when used with any item.
	 * The mod must not break or replant it.
	 */
	public static final class TestRightClickCropBlock extends CropBlock {
		public static final MapCodec<TestRightClickCropBlock> CODEC = simpleCodec(TestRightClickCropBlock::new);

		public TestRightClickCropBlock(BlockBehaviour.Properties properties) {
			super(properties);
		}

		@Override
		public MapCodec<TestRightClickCropBlock> codec() {
			return CODEC;
		}

		@Override
		protected ItemLike getBaseSeedId() {
			return RcHarvestGameTestMod.rightClickCropSeeds;
		}

		@Override
		protected InteractionResult useItemOn(
				ItemStack stack,
				BlockState state,
				Level level,
				BlockPos pos,
				Player player,
				InteractionHand hand,
				BlockHitResult hitResult
		) {
			if (!isMaxAge(state)) {
				return super.useItemOn(stack, state, level, pos, player, hand, hitResult);
			}

			if (level instanceof ServerLevel serverLevel) {
				Block.popResource(serverLevel, pos, new ItemStack(RcHarvestGameTestMod.testProduce));
				serverLevel.setBlock(pos, state.setValue(AGE, 0), 2);
			}

			return InteractionResult.SUCCESS;
		}
	}
}
