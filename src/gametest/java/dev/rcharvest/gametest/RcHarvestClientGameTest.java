package dev.rcharvest.gametest;

import dev.rcharvest.client.RcHarvestConfig;
import dev.rcharvest.client.harvest.HarvestController;
import java.util.Locale;
import net.fabricmc.fabric.api.client.gametest.v1.FabricClientGameTest;
import net.fabricmc.fabric.api.client.gametest.v1.context.ClientGameTestContext;
import net.fabricmc.fabric.api.client.gametest.v1.context.TestServerContext;
import net.fabricmc.fabric.api.client.gametest.v1.context.TestSingleplayerContext;
import com.mojang.blaze3d.platform.InputConstants;
import net.minecraft.client.player.LocalPlayer;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.item.enchantment.Enchantments;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.CocoaBlock;
import net.minecraft.world.level.block.CropBlock;
import net.minecraft.world.level.block.DoublePlantBlock;
import net.minecraft.world.level.block.NetherWartBlock;
import net.minecraft.world.level.block.PitcherCropBlock;
import net.minecraft.world.level.block.SweetBerryBushBlock;
import net.minecraft.world.level.block.TorchflowerCropBlock;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.block.state.properties.DoubleBlockHalf;
import net.minecraft.world.level.block.state.properties.IntegerProperty;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.BlockHitResult;
import net.minecraft.world.phys.HitResult;
import net.minecraft.world.phys.Vec3;

/**
 * End-to-end tests that join a real singleplayer world and use real mouse/key input.
 * The integrated server runs the unmodified vanilla logic, so every harvest exercises
 * the same packets and prediction acknowledgements as a multiplayer server.
 */
public final class RcHarvestClientGameTest implements FabricClientGameTest {
	private static final BlockPos CROP = new BlockPos(5, -60, 5);
	private static final BlockPos COCOA_POS = new BlockPos(5, -60, 6);
	private static final BlockPos PITCHER_UPPER = new BlockPos(5, -59, 5);
	private static final int HOTBAR_STONE = 0;
	private static final int HOTBAR_SEED = 2;

	@Override
	public void runTest(ClientGameTestContext context) {
		try (TestSingleplayerContext singleplayer = context.worldBuilder().create()) {
			singleplayer.getConnection().waitForChunksDownload();
			testWheatReplantAndSlotRestore(context, singleplayer);
			testSeedPreferenceOrder(context, singleplayer);
			testFortuneToolPriority(context, singleplayer);
			testRightClickHarvestBlocks(context, singleplayer);
			testGuardsAndToggle(context, singleplayer);
			testCocoa(context, singleplayer);
			testHeldRightClickCocoa(context, singleplayer);
			testNetherWart(context, singleplayer);
			testPitcherCrop(context, singleplayer);
			testTorchflower(context, singleplayer);
			testDropFallback(context, singleplayer);
			testModdedCrops(context, singleplayer);
			testServerRightClickHarvestDeferral(context, singleplayer);
			testServerHarvestWarningDetection(context, singleplayer);
		}
	}

	private static void testWheatReplantAndSlotRestore(ClientGameTestContext context, TestSingleplayerContext sp) {
		log("wheat replant and slot restore");
		prepare(context, sp);

		TestServerContext server = sp.getServer();
		server.runCommand("item replace entity @a hotbar.0 with minecraft:stone 1");
		server.runCommand("item replace entity @a hotbar.2 with minecraft:wheat_seeds 5");
		server.runCommand("setblock 5 -61 5 minecraft:farmland[moisture=7]");
		server.runCommand("setblock 5 -60 5 minecraft:wheat[age=7]");

		selectSlot(context, sp, HOTBAR_STONE);
		aimAt(context, sp, CROP, 5.5, -60.0, 8.5);
		assertNoPending(context);

		context.getInput().pressMouse(InputConstants.MOUSE_BUTTON_RIGHT);
		context.waitFor(client -> {
			BlockState state = client.level.getBlockState(CROP);
			return state.is(Blocks.WHEAT) && state.getValue(CropBlock.AGE) == 0;
		}, 100);
		settle(context, sp);

		assertBlockAge(sp, CROP, Blocks.WHEAT, CropBlock.AGE, 0, "Wheat should be replanted at age 0");
		check(serverSelected(sp) == HOTBAR_STONE, "Server selected slot should be restored to 0");
		check(clientSelected(context) == HOTBAR_STONE, "Client selected slot should be restored to 0");
		checkItem(serverItem(sp, HOTBAR_STONE), Items.STONE, 1, "Server slot 0");
		checkItem(clientItem(context, HOTBAR_STONE), Items.STONE, 1, "Client slot 0");
		checkItem(serverItem(sp, HOTBAR_SEED), Items.WHEAT_SEEDS, 4, "Server slot 2");
		checkItem(clientItem(context, HOTBAR_SEED), Items.WHEAT_SEEDS, 4, "Client slot 2");
		check(!context.computeOnClient(client -> HarvestController.hasDetectedServerHarvest()), "No server harvest mod should be detected");
		assertNoPending(context);
	}

	private static void testSeedPreferenceOrder(ClientGameTestContext context, TestSingleplayerContext sp) {
		log("seed preference order");
		prepare(context, sp);

		TestServerContext server = sp.getServer();
		server.runCommand("setblock 5 -61 5 minecraft:farmland[moisture=7]");
		server.runCommand("setblock 5 -60 5 minecraft:wheat[age=7]");
		server.runCommand("item replace entity @a hotbar.0 with minecraft:stone 1");
		server.runCommand("item replace entity @a hotbar.2 with minecraft:wheat_seeds 5");
		server.runCommand("item replace entity @a weapon.offhand with minecraft:wheat_seeds 7");

		selectSlot(context, sp, HOTBAR_STONE);
		aimAt(context, sp, CROP, 5.5, -60.0, 8.5);

		// Selected slot has no seeds, so the offhand should be used before other hotbar slots.
		context.getInput().pressMouse(InputConstants.MOUSE_BUTTON_RIGHT);
		context.waitFor(client -> {
			BlockState state = client.level.getBlockState(CROP);
			return state.is(Blocks.WHEAT) && state.getValue(CropBlock.AGE) == 0;
		}, 100);
		settle(context, sp);

		assertBlockAge(sp, CROP, Blocks.WHEAT, CropBlock.AGE, 0, "Wheat should be replanted using offhand seeds");
		check(serverSelected(sp) == HOTBAR_STONE, "Selected slot should stay on 0 when using offhand");
		checkItem(serverItem(sp, HOTBAR_STONE), Items.STONE, 1, "Server slot 0 after offhand use");
		checkItem(serverItem(sp, HOTBAR_SEED), Items.WHEAT_SEEDS, 5, "Hotbar seeds should be untouched when offhand is used");
		checkItem(serverOffhand(sp), Items.WHEAT_SEEDS, 6, "Offhand seeds should be consumed");
		assertNoPending(context);

		// Put seeds in the selected slot as well: the selected slot must win over the offhand.
		server.runCommand("setblock 5 -60 5 minecraft:wheat[age=7]");
		server.runCommand("item replace entity @a hotbar.0 with minecraft:wheat_seeds 3");
		context.waitTicks(2);

		selectSlot(context, sp, HOTBAR_STONE);
		aimAt(context, sp, CROP, 5.5, -60.0, 8.5);
		context.getInput().pressMouse(InputConstants.MOUSE_BUTTON_RIGHT);
		context.waitFor(client -> {
			BlockState state = client.level.getBlockState(CROP);
			return state.is(Blocks.WHEAT) && state.getValue(CropBlock.AGE) == 0;
		}, 100);
		settle(context, sp);

		assertBlockAge(sp, CROP, Blocks.WHEAT, CropBlock.AGE, 0, "Wheat should be replanted using selected-slot seeds");
		check(serverSelected(sp) == HOTBAR_STONE, "Selected slot should remain 0");
		checkItem(serverItem(sp, HOTBAR_STONE), Items.WHEAT_SEEDS, 2, "Selected-slot seeds should be consumed first");
		checkItem(serverOffhand(sp), Items.WHEAT_SEEDS, 6, "Offhand should be untouched when selected slot has seeds");
		checkItem(serverItem(sp, HOTBAR_SEED), Items.WHEAT_SEEDS, 5, "Other hotbar seeds should be untouched");
		assertNoPending(context);
	}

	private static void testFortuneToolPriority(ClientGameTestContext context, TestSingleplayerContext sp) {
		log("fortune tool priority");
		prepare(context, sp);

		TestServerContext server = sp.getServer();
		server.runCommand("item replace entity @a hotbar.0 with minecraft:stone 1");
		server.runCommand("item replace entity @a hotbar.2 with minecraft:cocoa_beans 5");
		server.runCommand("setblock 5 -60 5 minecraft:jungle_log");
		server.runCommand("setblock 5 -60 6 minecraft:cocoa[facing=north,age=2]");
		server.runOnServer(s -> {
			ServerPlayer player = serverPlayer(s);
			RcHarvestGameTestMod.giveEnchantedTool(player, 4, Items.DIAMOND_PICKAXE, Enchantments.FORTUNE, 1);
			RcHarvestGameTestMod.giveEnchantedTool(player, 5, Items.DIAMOND_HOE, Enchantments.FORTUNE, 3);
		});
		context.waitTicks(3);

		selectSlot(context, sp, HOTBAR_STONE);
		aimAt(context, sp, COCOA_POS, 5.5, -60.0, 8.5);
		assertNoPending(context);

		// Stone is selected; the Fortune III hoe in slot 5 is the best hotbar tool and
		// replaces the stone only for the break, then the original slot comes back.
		context.getInput().pressMouse(InputConstants.MOUSE_BUTTON_RIGHT);
		context.waitFor(client -> {
			BlockState state = client.level.getBlockState(COCOA_POS);
			return state.is(Blocks.COCOA) && state.getValue(CocoaBlock.AGE) == 0;
		}, 100);
		settle(context, sp);

		BlockState cocoa = serverState(sp, COCOA_POS);
		check(cocoa.is(Blocks.COCOA) && cocoa.getValue(CocoaBlock.AGE) == 0, "Cocoa should be replanted with Fortune tool, was " + cocoa);
		check(serverSelected(sp) == HOTBAR_STONE, "Selected slot should be restored after Fortune break");
		check(clientSelected(context) == HOTBAR_STONE, "Client selected slot should be restored after Fortune break");
		checkItem(serverItem(sp, HOTBAR_SEED), Items.COCOA_BEANS, 4, "Cocoa beans should be consumed once");
		check(serverItem(sp, 4).getDamageValue() == 0, "Lower-Fortune pickaxe should not be used");
		check(serverItem(sp, 5).getDamageValue() == 1, "Best Fortune tool should have been used for the break");
		assertNoPending(context);

		// When the best Fortune tool is already selected, it stays selected and is used.
		server.runCommand("setblock 5 -60 6 minecraft:cocoa[facing=north,age=2]");
		context.waitTicks(3);
		selectSlot(context, sp, 5);
		aimAt(context, sp, COCOA_POS, 5.5, -60.0, 8.5);
		context.getInput().pressMouse(InputConstants.MOUSE_BUTTON_RIGHT);
		context.waitFor(client -> {
			BlockState state = client.level.getBlockState(COCOA_POS);
			return state.is(Blocks.COCOA) && state.getValue(CocoaBlock.AGE) == 0;
		}, 100);
		settle(context, sp);

		check(serverSelected(sp) == 5, "Already-selected Fortune tool should stay selected");
		checkItem(serverItem(sp, HOTBAR_SEED), Items.COCOA_BEANS, 3, "Cocoa beans should be consumed once more");
		check(serverItem(sp, 5).getDamageValue() == 2, "Already-selected Fortune tool should be used");
		assertNoPending(context);

		// Disabling preferFortuneTool restores the previous behaviour: the selected stone
		// breaks the cocoa and no tool takes durability damage.
		context.runOnClient(client -> RcHarvestConfig.get().preferFortuneTool = false);
		server.runCommand("setblock 5 -60 6 minecraft:cocoa[facing=north,age=2]");
		context.waitTicks(3);
		selectSlot(context, sp, HOTBAR_STONE);
		aimAt(context, sp, COCOA_POS, 5.5, -60.0, 8.5);
		context.getInput().pressMouse(InputConstants.MOUSE_BUTTON_RIGHT);
		context.waitFor(client -> {
			BlockState state = client.level.getBlockState(COCOA_POS);
			return state.is(Blocks.COCOA) && state.getValue(CocoaBlock.AGE) == 0;
		}, 100);
		settle(context, sp);

		check(serverItem(sp, 5).getDamageValue() == 2, "Tool must not be used when preferFortuneTool is disabled");
		checkItem(serverItem(sp, HOTBAR_SEED), Items.COCOA_BEANS, 2, "Cocoa beans should still be consumed");
		context.runOnClient(client -> RcHarvestConfig.get().preferFortuneTool = true);
		selectSlot(context, sp, HOTBAR_STONE);
		assertNoPending(context);
	}

	private static void testRightClickHarvestBlocks(ClientGameTestContext context, TestSingleplayerContext sp) {
		log("right-click harvest blocks are left to vanilla");
		prepare(context, sp);

		TestServerContext server = sp.getServer();
		server.runCommand("item replace entity @a hotbar.0 with minecraft:stone 1");

		// A modded age-based bush whose own right-click harvest resets it to age 1 and
		// drops produce must not be broken even when the player carries its seed item.
		server.runCommand("item replace entity @a hotbar.2 with rcharvest-gametest:right_click_bush_seeds 5");
		server.runCommand("setblock 5 -61 5 minecraft:dirt");
		server.runCommand("setblock 5 -60 5 rcharvest-gametest:right_click_bush[age=3]");
		context.waitTicks(3);
		selectSlot(context, sp, HOTBAR_STONE);
		aimAt(context, sp, CROP, 5.5, -60.0, 8.5);
		context.getInput().pressMouse(InputConstants.MOUSE_BUTTON_RIGHT);
		context.waitFor(client -> {
			BlockState state = client.level.getBlockState(CROP);
			return state.is(RcHarvestGameTestMod.rightClickBush)
					&& state.getValue(RcHarvestGameTestMod.TestRightClickBushBlock.AGE) == 1;
		}, 100);
		settle(context, sp);

		assertBlockAge(sp, CROP, RcHarvestGameTestMod.rightClickBush,
				RcHarvestGameTestMod.TestRightClickBushBlock.AGE, 1,
				"Right-click bush should be harvested by its own right-click handler");
		check(serverSelected(sp) == HOTBAR_STONE, "Selected slot should not change for a right-click harvest");
		checkItem(serverItem(sp, HOTBAR_SEED), RcHarvestGameTestMod.rightClickBushSeeds, 5,
				"Right-click bush seeds must not be consumed");
		assertNoPending(context);

		// A modded CropBlock subclass with a custom right-click harvest must be skipped too.
		server.runCommand("item replace entity @a hotbar.2 with rcharvest-gametest:right_click_crop_seeds 5");
		server.runCommand("setblock 5 -61 5 minecraft:farmland[moisture=7]");
		server.runCommand("setblock 5 -60 5 rcharvest-gametest:right_click_crop[age=7]");
		context.waitTicks(3);
		aimAt(context, sp, CROP, 5.5, -60.0, 8.5);
		context.getInput().pressMouse(InputConstants.MOUSE_BUTTON_RIGHT);
		context.waitFor(client -> {
			BlockState state = client.level.getBlockState(CROP);
			return state.is(RcHarvestGameTestMod.rightClickCrop) && state.getValue(CropBlock.AGE) == 0;
		}, 100);
		settle(context, sp);

		assertBlockAge(sp, CROP, RcHarvestGameTestMod.rightClickCrop, CropBlock.AGE, 0,
				"Right-click crop should be reset by its own right-click handler");
		checkItem(serverItem(sp, HOTBAR_SEED), RcHarvestGameTestMod.rightClickCropSeeds, 5,
				"Right-click crop seeds must not be consumed");
		check(serverSelected(sp) == HOTBAR_STONE, "Selected slot should not change for a right-click crop");
		assertNoPending(context);
	}

	private static void testGuardsAndToggle(ClientGameTestContext context, TestSingleplayerContext sp) {
		log("sneak bypass, toggle key, spectator and adventure guards");
		prepare(context, sp);

		TestServerContext server = sp.getServer();
		server.runCommand("setblock 5 -61 5 minecraft:farmland[moisture=7]");
		server.runCommand("setblock 5 -60 5 minecraft:wheat[age=7]");
		server.runCommand("item replace entity @a hotbar.2 with minecraft:wheat_seeds 5");

		selectSlot(context, sp, HOTBAR_STONE);
		aimAt(context, sp, CROP, 5.5, -60.0, 8.5);

		// Sneaking bypasses the mod and leaves vanilla behaviour in charge.
		context.getInput().holdShift();
		context.waitTick();
		context.getInput().pressMouse(InputConstants.MOUSE_BUTTON_RIGHT);
		context.waitTicks(5);
		context.getInput().releaseShift();
		context.waitTick();
		settle(context, sp);

		assertBlockAge(sp, CROP, Blocks.WHEAT, CropBlock.AGE, 7, "Sneak-right-click should not harvest");
		checkItem(serverItem(sp, HOTBAR_SEED), Items.WHEAT_SEEDS, 5, "Sneak bypass should not consume seeds");
		assertNoPending(context);

		// The toggle key disables and re-enables the mod.
		context.getInput().pressKey(InputConstants.KEY_G);
		context.waitTick();
		check(!configEnabled(context), "Pressing G should disable harvesting");

		aimAt(context, sp, CROP, 5.5, -60.0, 8.5);
		context.getInput().pressMouse(InputConstants.MOUSE_BUTTON_RIGHT);
		context.waitTicks(5);
		settle(context, sp);
		assertBlockAge(sp, CROP, Blocks.WHEAT, CropBlock.AGE, 7, "Disabled mod should not harvest");
		checkItem(serverItem(sp, HOTBAR_SEED), Items.WHEAT_SEEDS, 5, "Disabled mod should not consume seeds");

		context.getInput().pressKey(InputConstants.KEY_G);
		context.waitTick();
		check(configEnabled(context), "Pressing G again should re-enable harvesting");

		// Spectators cannot harvest.
		server.runCommand("gamemode spectator @a");
		context.waitTicks(3);
		context.getInput().pressMouse(InputConstants.MOUSE_BUTTON_RIGHT);
		context.waitTicks(5);
		settle(context, sp);
		assertBlockAge(sp, CROP, Blocks.WHEAT, CropBlock.AGE, 7, "Spectator should not harvest");
		checkItem(serverItem(sp, HOTBAR_SEED), Items.WHEAT_SEEDS, 5, "Spectator should not consume seeds");

		// Adventure mode with an empty hand cannot break the crop, so the mod must not either.
		server.runCommand("gamemode adventure @a");
		context.waitTicks(3);
		aimAt(context, sp, CROP, 5.5, -60.0, 8.5);
		context.getInput().pressMouse(InputConstants.MOUSE_BUTTON_RIGHT);
		context.waitTicks(5);
		settle(context, sp);
		assertBlockAge(sp, CROP, Blocks.WHEAT, CropBlock.AGE, 7, "Adventure restriction should prevent harvesting");
		checkItem(serverItem(sp, HOTBAR_SEED), Items.WHEAT_SEEDS, 5, "Adventure restriction should not consume seeds");

		// Back to normal survival: harvesting works again.
		server.runCommand("gamemode survival @a");
		context.waitTicks(3);
		aimAt(context, sp, CROP, 5.5, -60.0, 8.5);
		context.getInput().pressMouse(InputConstants.MOUSE_BUTTON_RIGHT);
		context.waitFor(client -> {
			BlockState state = client.level.getBlockState(CROP);
			return state.is(Blocks.WHEAT) && state.getValue(CropBlock.AGE) == 0;
		}, 100);
		settle(context, sp);
		assertBlockAge(sp, CROP, Blocks.WHEAT, CropBlock.AGE, 0, "Harvesting should work after returning to survival");
		checkItem(serverItem(sp, HOTBAR_SEED), Items.WHEAT_SEEDS, 4, "Survival harvest should consume one seed");
		assertNoPending(context);
	}

	private static void testCocoa(ClientGameTestContext context, TestSingleplayerContext sp) {
		log("cocoa (non-instant break)");
		prepare(context, sp);

		TestServerContext server = sp.getServer();
		server.runCommand("item replace entity @a hotbar.0 with minecraft:stone 1");
		server.runCommand("item replace entity @a hotbar.2 with minecraft:cocoa_beans 5");
		server.runCommand("setblock 5 -60 5 minecraft:jungle_log");
		server.runCommand("setblock 5 -60 6 minecraft:cocoa[facing=north,age=2]");

		selectSlot(context, sp, HOTBAR_STONE);
		aimAt(context, sp, COCOA_POS, 5.5, -60.0, 8.5);
		assertNoPending(context);

		context.getInput().pressMouse(InputConstants.MOUSE_BUTTON_RIGHT);
		context.waitFor(client -> {
			BlockState state = client.level.getBlockState(COCOA_POS);
			return state.is(Blocks.COCOA) && state.getValue(CocoaBlock.AGE) == 0;
		}, 100);
		settle(context, sp);

		BlockState cocoa = serverState(sp, COCOA_POS);
		check(cocoa.is(Blocks.COCOA) && cocoa.getValue(CocoaBlock.AGE) == 0, "Cocoa should be replanted at age 0, was " + cocoa);
		check(cocoa.getValue(CocoaBlock.FACING) == Direction.NORTH, "Cocoa should keep its north-facing attachment, was " + cocoa);
		check(serverState(sp, new BlockPos(5, -60, 5)).is(Blocks.JUNGLE_LOG), "Jungle log support should remain");
		check(serverSelected(sp) == HOTBAR_STONE, "Selected slot should be restored after cocoa harvest");
		checkItem(serverItem(sp, HOTBAR_SEED), Items.COCOA_BEANS, 4, "Cocoa beans should be consumed once");
		assertNoPending(context);
	}

	private static void testHeldRightClickCocoa(ClientGameTestContext context, TestSingleplayerContext sp) {
		log("holding right click through cocoa harvest");
		prepare(context, sp);

		TestServerContext server = sp.getServer();
		server.runCommand("item replace entity @a hotbar.0 with minecraft:stone 1");
		server.runCommand("item replace entity @a hotbar.2 with minecraft:cocoa_beans 5");
		server.runCommand("setblock 5 -60 5 minecraft:jungle_log");
		server.runCommand("setblock 5 -60 6 minecraft:cocoa[facing=north,age=2]");

		selectSlot(context, sp, HOTBAR_STONE);
		aimAt(context, sp, COCOA_POS, 5.5, -60.0, 8.5);

		context.getInput().holdMouse(InputConstants.MOUSE_BUTTON_RIGHT);
		context.waitFor(client -> {
			BlockState state = client.level.getBlockState(COCOA_POS);
			return state.is(Blocks.COCOA) && state.getValue(CocoaBlock.AGE) == 0;
		}, 100);
		context.waitTicks(2);
		context.getInput().releaseMouse(InputConstants.MOUSE_BUTTON_RIGHT);
		settle(context, sp);

		BlockState cocoa = serverState(sp, COCOA_POS);
		check(cocoa.is(Blocks.COCOA) && cocoa.getValue(CocoaBlock.AGE) == 0, "Held click should still replant cocoa, was " + cocoa);
		check(serverState(sp, new BlockPos(5, -60, 7)).isAir(), "Holding right click must not place the selected stone");
		checkItem(serverItem(sp, HOTBAR_STONE), Items.STONE, 1, "Selected stone stack should be untouched");
		checkItem(serverItem(sp, HOTBAR_SEED), Items.COCOA_BEANS, 4, "Cocoa beans should be consumed once");
		check(serverSelected(sp) == HOTBAR_STONE, "Selected slot should be restored after held click");
		assertNoPending(context);
	}

	private static void testNetherWart(ClientGameTestContext context, TestSingleplayerContext sp) {
		log("nether wart");
		prepare(context, sp);

		TestServerContext server = sp.getServer();
		server.runCommand("item replace entity @a hotbar.0 with minecraft:stone 1");
		server.runCommand("item replace entity @a hotbar.2 with minecraft:nether_wart 5");
		server.runCommand("setblock 5 -61 5 minecraft:soul_sand");
		server.runCommand("setblock 5 -60 5 minecraft:nether_wart[age=3]");

		selectSlot(context, sp, HOTBAR_STONE);
		aimAt(context, sp, CROP, 5.5, -60.0, 8.5);
		assertNoPending(context);

		context.getInput().pressMouse(InputConstants.MOUSE_BUTTON_RIGHT);
		context.waitFor(client -> {
			BlockState state = client.level.getBlockState(CROP);
			return state.is(Blocks.NETHER_WART) && state.getValue(NetherWartBlock.AGE) == 0;
		}, 100);
		settle(context, sp);

		assertBlockAge(sp, CROP, Blocks.NETHER_WART, NetherWartBlock.AGE, 0, "Nether wart should be replanted at age 0");
		check(serverSelected(sp) == HOTBAR_STONE, "Selected slot should be restored after nether wart harvest");
		checkItem(serverItem(sp, HOTBAR_SEED), Items.NETHER_WART, 4, "Nether wart should be consumed once");
		assertNoPending(context);
	}

	private static void testPitcherCrop(ClientGameTestContext context, TestSingleplayerContext sp) {
		log("pitcher crop (clicked upper half)");
		prepare(context, sp);

		TestServerContext server = sp.getServer();
		server.runCommand("item replace entity @a hotbar.0 with minecraft:stone 1");
		server.runCommand("item replace entity @a hotbar.2 with minecraft:pitcher_pod 5");
		server.runCommand("setblock 5 -61 5 minecraft:farmland[moisture=7]");
		server.runCommand("setblock 5 -60 5 minecraft:pitcher_crop[half=lower,age=4]");
		server.runCommand("setblock 5 -59 5 minecraft:pitcher_crop[half=upper,age=4]");

		selectSlot(context, sp, HOTBAR_STONE);
		aimAt(context, sp, PITCHER_UPPER, 5.5, -60.0, 8.5);
		assertNoPending(context);

		context.getInput().pressMouse(InputConstants.MOUSE_BUTTON_RIGHT);
		context.waitFor(client -> {
			BlockState lower = client.level.getBlockState(CROP);
			return lower.is(Blocks.PITCHER_CROP)
					&& lower.getValue(PitcherCropBlock.HALF) == DoubleBlockHalf.LOWER
					&& lower.getValue(PitcherCropBlock.AGE) == 0;
		}, 100);
		settle(context, sp);

		BlockState lower = serverState(sp, CROP);
		check(lower.is(Blocks.PITCHER_CROP)
				&& lower.getValue(PitcherCropBlock.HALF) == DoubleBlockHalf.LOWER
				&& lower.getValue(PitcherCropBlock.AGE) == 0, "Pitcher crop should be replanted at age 0 lower half, was " + lower);
		check(serverState(sp, PITCHER_UPPER).isAir(), "Pitcher crop upper half should be gone after replanting a pod");
		check(serverSelected(sp) == HOTBAR_STONE, "Selected slot should be restored after pitcher harvest");
		checkItem(serverItem(sp, HOTBAR_SEED), Items.PITCHER_POD, 4, "Pitcher pod should be consumed once");
		assertNoPending(context);
	}

	private static void testTorchflower(ClientGameTestContext context, TestSingleplayerContext sp) {
		log("torchflower with and without seeds");
		prepare(context, sp);

		TestServerContext server = sp.getServer();
		server.runCommand("setblock 5 -61 5 minecraft:farmland[moisture=7]");
		server.runCommand("setblock 5 -60 5 minecraft:torchflower");

		selectSlot(context, sp, HOTBAR_STONE);
		aimAt(context, sp, CROP, 5.5, -60.0, 8.5);
		assertNoPending(context);

		// Without torchflower seeds the flower must not be broken.
		context.getInput().pressMouse(InputConstants.MOUSE_BUTTON_RIGHT);
		context.waitTicks(5);
		settle(context, sp);
		check(serverState(sp, CROP).is(Blocks.TORCHFLOWER), "Torchflower without seeds should be left untouched");
		assertNoPending(context);

		// With seeds it is harvested and replanted as a fresh crop.
		server.runCommand("item replace entity @a hotbar.2 with minecraft:torchflower_seeds 3");
		context.waitTicks(2);

		aimAt(context, sp, CROP, 5.5, -60.0, 8.5);
		context.getInput().pressMouse(InputConstants.MOUSE_BUTTON_RIGHT);
		context.waitFor(client -> {
			BlockState state = client.level.getBlockState(CROP);
			return state.is(Blocks.TORCHFLOWER_CROP) && state.getValue(TorchflowerCropBlock.AGE) == 0;
		}, 100);
		settle(context, sp);

		assertBlockAge(sp, CROP, Blocks.TORCHFLOWER_CROP, TorchflowerCropBlock.AGE, 0, "Torchflower should be replanted as a fresh crop");
		check(serverSelected(sp) == HOTBAR_STONE, "Selected slot should be restored after torchflower harvest");
		checkItem(serverItem(sp, HOTBAR_SEED), Items.TORCHFLOWER_SEEDS, 2, "Torchflower seeds should be consumed once");
		assertNoPending(context);
	}

	private static void testDropFallback(ClientGameTestContext context, TestSingleplayerContext sp) {
		log("drop pickup fallback with carrots");
		prepare(context, sp);

		TestServerContext server = sp.getServer();
		server.runCommand("gamerule block_drops true");
		server.runCommand("setblock 5 -61 5 minecraft:farmland[moisture=7]");
		server.runCommand("setblock 5 -60 5 minecraft:carrots[age=7]");

		selectSlot(context, sp, HOTBAR_STONE);
		// Stand close enough that the carrot drops are always inside the item pickup box.
		aimAt(context, sp, CROP, 5.5, -60.0, 6.2);
		assertNoPending(context);

		// No seeds in the inventory: the mod breaks the crop, waits for the carrot drops
		// to be picked up and then replants from the freshly picked up carrots.
		context.getInput().pressMouse(InputConstants.MOUSE_BUTTON_RIGHT);
		context.waitFor(client -> {
			BlockState state = client.level.getBlockState(CROP);
			return state.is(Blocks.CARROTS) && state.getValue(CropBlock.AGE) == 0;
		}, 200);
		settle(context, sp);

		assertBlockAge(sp, CROP, Blocks.CARROTS, CropBlock.AGE, 0, "Carrots should be replanted from picked-up drops");
		check(serverSelected(sp) == HOTBAR_STONE, "Selected slot should be restored after drop-replant");
		assertNoPending(context);
	}

	private static void testModdedCrops(ClientGameTestContext context, TestSingleplayerContext sp) {
		log("modded plant support");
		prepare(context, sp);

		TestServerContext server = sp.getServer();
		server.runCommand("item replace entity @a hotbar.0 with minecraft:stone 1");
		server.runCommand("item replace entity @a hotbar.2 with rcharvest-gametest:test_bush_seeds 5");
		server.runCommand("setblock 5 -61 5 minecraft:farmland[moisture=7]");
		server.runCommand("setblock 5 -60 5 rcharvest-gametest:test_bush[age=3]");

		selectSlot(context, sp, HOTBAR_STONE);
		aimAt(context, sp, CROP, 5.5, -60.0, 8.5);
		assertNoPending(context);

		// A non-CropBlock modded bush with an age property and a self-placing seed item.
		context.getInput().pressMouse(InputConstants.MOUSE_BUTTON_RIGHT);
		context.waitFor(client -> {
			BlockState state = client.level.getBlockState(CROP);
			return state.is(RcHarvestGameTestMod.testBush)
					&& state.getValue(RcHarvestGameTestMod.TestBushBlock.AGE) == 0;
		}, 100);
		settle(context, sp);

		assertBlockAge(sp, CROP, RcHarvestGameTestMod.testBush, RcHarvestGameTestMod.TestBushBlock.AGE, 0,
				"Modded bush should be replanted at age 0");
		check(serverSelected(sp) == HOTBAR_STONE, "Selected slot should be restored after modded bush harvest");
		checkItem(serverItem(sp, HOTBAR_SEED), RcHarvestGameTestMod.testBushSeeds, 4,
				"Modded bush seeds should be consumed once");
		assertNoPending(context);

		// A modded CropBlock subclass resolves its seed through its clone stack.
		server.runCommand("item replace entity @a hotbar.2 with rcharvest-gametest:test_crop_seeds 5");
		server.runCommand("setblock 5 -61 5 minecraft:farmland[moisture=7]");
		server.runCommand("setblock 5 -60 5 rcharvest-gametest:test_crop[age=7]");
		context.waitTicks(3);
		aimAt(context, sp, CROP, 5.5, -60.0, 8.5);
		context.getInput().pressMouse(InputConstants.MOUSE_BUTTON_RIGHT);
		context.waitFor(client -> {
			BlockState state = client.level.getBlockState(CROP);
			return state.is(RcHarvestGameTestMod.testCrop) && state.getValue(CropBlock.AGE) == 0;
		}, 100);
		settle(context, sp);

		assertBlockAge(sp, CROP, RcHarvestGameTestMod.testCrop, CropBlock.AGE, 0,
				"Modded CropBlock should be replanted at age 0");
		check(serverSelected(sp) == HOTBAR_STONE, "Selected slot should be restored after modded CropBlock harvest");
		checkItem(serverItem(sp, HOTBAR_SEED), RcHarvestGameTestMod.testCropSeeds, 4,
				"Modded CropBlock seeds should be consumed once");
		assertNoPending(context);

		// A tall age-based modded plant with lower and upper halves.
		server.runCommand("item replace entity @a hotbar.2 with rcharvest-gametest:test_double_crop_seeds 5");
		server.runCommand("setblock 5 -61 5 minecraft:farmland[moisture=7]");
		server.runCommand("setblock 5 -60 5 rcharvest-gametest:test_double_crop[half=lower,age=3]");
		server.runCommand("setblock 5 -59 5 rcharvest-gametest:test_double_crop[half=upper,age=3]");
		context.waitTicks(3);
		aimAt(context, sp, PITCHER_UPPER, 5.5, -60.0, 8.5);
		context.getInput().pressMouse(InputConstants.MOUSE_BUTTON_RIGHT);
		context.waitFor(client -> {
			BlockState lower = client.level.getBlockState(CROP);
			BlockState upper = client.level.getBlockState(PITCHER_UPPER);
			return lower.is(RcHarvestGameTestMod.testDoubleCrop)
					&& lower.getValue(RcHarvestGameTestMod.TestDoubleCropBlock.AGE) == 0
					&& upper.is(RcHarvestGameTestMod.testDoubleCrop)
					&& upper.getValue(RcHarvestGameTestMod.TestDoubleCropBlock.AGE) == 0;
		}, 100);
		settle(context, sp);

		assertBlockAge(sp, CROP, RcHarvestGameTestMod.testDoubleCrop,
				RcHarvestGameTestMod.TestDoubleCropBlock.AGE, 0,
				"Double crop lower half should be replanted at age 0");
		assertBlockAge(sp, PITCHER_UPPER, RcHarvestGameTestMod.testDoubleCrop,
				RcHarvestGameTestMod.TestDoubleCropBlock.AGE, 0,
				"Double crop upper half should be replanted at age 0");
		check(serverState(sp, CROP).getValue(DoublePlantBlock.HALF) == DoubleBlockHalf.LOWER,
				"Double crop lower half should keep the lower half property");
		check(serverState(sp, PITCHER_UPPER).getValue(DoublePlantBlock.HALF) == DoubleBlockHalf.UPPER,
				"Double crop upper half should keep the upper half property");
		check(serverSelected(sp) == HOTBAR_STONE, "Selected slot should be restored after double crop harvest");
		checkItem(serverItem(sp, HOTBAR_SEED), RcHarvestGameTestMod.testDoubleCropSeeds, 4,
				"Double crop seeds should be consumed once");
		assertNoPending(context);

		// A plant whose seed cannot be placed back on dry farmland must be left alone.
		server.runCommand("item replace entity @a hotbar.2 with rcharvest-gametest:unreplantable_bush_seeds 5");
		server.runCommand("setblock 5 -61 5 minecraft:farmland[moisture=7]");
		server.runCommand("setblock 5 -60 5 rcharvest-gametest:unreplantable_bush[age=3]");
		context.waitTicks(3);
		aimAt(context, sp, CROP, 5.5, -60.0, 8.5);
		context.getInput().pressMouse(InputConstants.MOUSE_BUTTON_RIGHT);
		context.waitTicks(8);
		settle(context, sp);

		assertBlockAge(sp, CROP, RcHarvestGameTestMod.unreplantableBush,
				RcHarvestGameTestMod.TestUnreplantableBushBlock.AGE, 3,
				"Unreplantable plant should be left untouched");
		checkItem(serverItem(sp, HOTBAR_SEED), RcHarvestGameTestMod.unreplantableBushSeeds, 5,
				"Unreplantable plant should not consume seeds");
		assertNoPending(context);
		// The click fell through to vanilla, which placed the held stone beside the bush.
		server.runCommand("setblock 5 -60 6 minecraft:air");

		// Vanilla sweet berry bushes deliver berries on right-click, so the mod must leave
		// them to vanilla: the bush stays in place and resets to age 1 without consuming
		// the carried sweet berries.
		server.runCommand("item replace entity @a hotbar.2 with minecraft:sweet_berries 5");
		server.runCommand("setblock 5 -61 5 minecraft:dirt");
		server.runCommand("setblock 5 -60 5 minecraft:sweet_berry_bush[age=3]");
		context.waitTicks(3);
		aimAt(context, sp, CROP, 5.5, -60.0, 8.5);
		context.getInput().pressMouse(InputConstants.MOUSE_BUTTON_RIGHT);
		context.waitFor(client -> {
			BlockState state = client.level.getBlockState(CROP);
			return state.is(Blocks.SWEET_BERRY_BUSH) && state.getValue(SweetBerryBushBlock.AGE) == 1;
		}, 100);
		settle(context, sp);

		assertBlockAge(sp, CROP, Blocks.SWEET_BERRY_BUSH, SweetBerryBushBlock.AGE, 1,
				"Sweet berry bush should be harvested by its own right-click handler");
		check(serverSelected(sp) == HOTBAR_STONE, "Selected slot should not change for sweet berry right-click");
		check(serverItem(sp, HOTBAR_SEED).getCount() >= 5,
				"Carried sweet berries must not be consumed by a right-click harvest");
		assertNoPending(context);
	}

	private static void testServerRightClickHarvestDeferral(ClientGameTestContext context, TestSingleplayerContext sp) {
		log("server-side right-click-harvest compatibility");
		prepare(context, sp);

		TestServerContext server = sp.getServer();
		server.runCommand("item replace entity @a hotbar.0 with minecraft:stone 1");
		server.runCommand("item replace entity @a hotbar.2 with minecraft:wheat_seeds 5");
		server.runCommand("setblock 5 -61 5 minecraft:farmland[moisture=7]");
		server.runCommand("setblock 5 -60 5 minecraft:wheat[age=7]");
		setServerHarvest(sp, true, 0);

		selectSlot(context, sp, HOTBAR_STONE);
		aimAt(context, sp, CROP, 5.5, -60.0, 8.5);
		assertNoPending(context);

		// The first click is forwarded as a probe and the server-side harvest mod answers it.
		context.getInput().pressMouse(InputConstants.MOUSE_BUTTON_RIGHT);
		context.waitFor(client -> {
			BlockState state = client.level.getBlockState(CROP);
			return state.is(Blocks.WHEAT) && state.getValue(CropBlock.AGE) == 0;
		}, 100);
		settle(context, sp);

		assertBlockAge(sp, CROP, Blocks.WHEAT, CropBlock.AGE, 0, "Server harvest should replant wheat");
		check(serverHarvestCount(sp) == 1,
				"Server-side harvest handler should have handled the first click, was " + serverHarvestCount(sp));
		check(context.computeOnClient(client -> HarvestController.hasDetectedServerHarvest()),
				"Client should detect the server-side harvest mod");
		checkItem(serverItem(sp, HOTBAR_SEED), Items.WHEAT_SEEDS, 5,
				"Server-side harvest should not consume the client's seeds");
		check(serverSelected(sp) == HOTBAR_STONE, "Selected slot should stay unchanged for a server-side harvest");
		assertNoPending(context);

		// Later clicks go straight to the server without any client-side break or probe.
		server.runCommand("setblock 5 -60 5 minecraft:wheat[age=7]");
		context.waitTicks(3);
		aimAt(context, sp, CROP, 5.5, -60.0, 8.5);
		context.getInput().pressMouse(InputConstants.MOUSE_BUTTON_RIGHT);
		context.waitFor(client -> {
			BlockState state = client.level.getBlockState(CROP);
			return state.is(Blocks.WHEAT) && state.getValue(CropBlock.AGE) == 0;
		}, 100);
		settle(context, sp);

		check(serverHarvestCount(sp) == 2,
				"Server-side harvest handler should handle later clicks directly, was " + serverHarvestCount(sp));
		assertNoPending(context);

		// Crops the server mod does not handle still fall back to this mod.
		server.runCommand("item replace entity @a hotbar.2 with rcharvest-gametest:test_bush_seeds 5");
		server.runCommand("setblock 5 -61 5 minecraft:farmland[moisture=7]");
		server.runCommand("setblock 5 -60 5 rcharvest-gametest:test_bush[age=3]");
		context.waitTicks(3);
		aimAt(context, sp, CROP, 5.5, -60.0, 8.5);
		context.getInput().pressMouse(InputConstants.MOUSE_BUTTON_RIGHT);
		context.waitFor(client -> {
			BlockState state = client.level.getBlockState(CROP);
			return state.is(RcHarvestGameTestMod.testBush)
					&& state.getValue(RcHarvestGameTestMod.TestBushBlock.AGE) == 0;
		}, 100);
		settle(context, sp);

		assertBlockAge(sp, CROP, RcHarvestGameTestMod.testBush, RcHarvestGameTestMod.TestBushBlock.AGE, 0,
				"Client should still harvest crops the server mod cannot handle");
		check(serverHarvestCount(sp) == 2, "Unsupported crop must not be counted as a server harvest");
		checkItem(serverItem(sp, HOTBAR_SEED), RcHarvestGameTestMod.testBushSeeds, 4,
				"Client fallback should still consume the bush seeds once");
		assertNoPending(context);

		setServerHarvest(sp, false, 0);
	}

	private static void testServerHarvestWarningDetection(ClientGameTestContext context, TestSingleplayerContext sp) {
		log("server-side harvest warning detection");
		prepare(context, sp);

		TestServerContext server = sp.getServer();
		server.runCommand("tellraw @a {\"translate\":\"text.rightclickharvest.use_a_hoe_warning\"}");
		context.waitTicks(3);

		check(context.computeOnClient(client -> HarvestController.hasDetectedServerHarvest()),
				"Right Click Harvest's hoe warning should reveal the server-side mod");
		assertNoPending(context);
		context.runOnClient(client -> HarvestController.clear());
	}

	private static void setServerHarvest(TestSingleplayerContext sp, boolean enabled, int harvests) {
		sp.getServer().runOnServer(server -> RcHarvestGameTestMod.configureServerHarvest(enabled, harvests));
	}

	private static int serverHarvestCount(TestSingleplayerContext sp) {
		return sp.getServer().computeOnServer(server -> RcHarvestGameTestMod.serverHarvests);
	}

	private static void prepare(ClientGameTestContext context, TestSingleplayerContext sp) {
		setServerHarvest(sp, false, 0);
		context.runOnClient(client -> HarvestController.clear());

		TestServerContext server = sp.getServer();
		server.runCommand("gamemode survival @a");
		server.runCommand("gamerule block_drops false");
		server.runCommand("time set day");
		server.runCommand("weather clear");
		server.runCommand("kill @e[type=minecraft:item]");
		server.runCommand("clear @a");
		server.runCommand("fill 0 -60 0 12 -56 12 minecraft:air");
		context.waitTicks(3);
	}

	private static void selectSlot(ClientGameTestContext context, TestSingleplayerContext sp, int slot) {
		context.runOnClient(client -> {
			if (client.player != null) {
				client.player.getInventory().setSelectedSlot(slot);
			}
		});
		context.waitTicks(3);
	}

	private static void aimAt(
			ClientGameTestContext context,
			TestSingleplayerContext sp,
			BlockPos target,
			double playerX,
			double playerY,
			double playerZ
	) {
		Vec3 targetPoint = context.computeOnClient(client -> {
			BlockState state = client.level.getBlockState(target);
			AABB box = state.getShape(client.level, target).bounds();
			return new Vec3(
					target.getX() + (box.minX + box.maxX) * 0.5,
					target.getY() + (box.minY + box.maxY) * 0.5,
					target.getZ() + (box.minZ + box.maxZ) * 0.5
			);
		});

		double eyeY = playerY + 1.62;
		double dx = targetPoint.x - playerX;
		double dy = targetPoint.y - eyeY;
		double dz = targetPoint.z - playerZ;
		double horizontal = Math.sqrt(dx * dx + dz * dz);
		float yaw = (float) Math.toDegrees(Math.atan2(-dx, dz));
		float pitch = (float) Math.toDegrees(Math.atan2(-dy, horizontal));

		sp.getServer().runCommand(String.format(
				Locale.ROOT,
				"tp @a %.4f %.4f %.4f %.3f %.3f",
				playerX, playerY, playerZ, yaw, pitch
		));
		context.waitTicks(3);

		context.waitFor(client -> {
			HitResult hit = client.hitResult;
			return hit instanceof BlockHitResult blockHit && blockHit.getBlockPos().equals(target);
		}, 40);
	}

	private static void settle(ClientGameTestContext context, TestSingleplayerContext sp) {
		context.waitTicks(4);
	}

	private static boolean configEnabled(ClientGameTestContext context) {
		return context.computeOnClient(client -> RcHarvestConfig.get().enabled);
	}

	private static void assertNoPending(ClientGameTestContext context) {
		boolean pending = context.computeOnClient(client -> HarvestController.hasPendingWork());
		check(!pending, "Expected no pending harvest work");
	}

	private static BlockState serverState(TestSingleplayerContext sp, BlockPos pos) {
		return sp.getServer().computeOnServer(server -> serverPlayer(server).level().getBlockState(pos));
	}

	private static void assertBlockAge(
			TestSingleplayerContext sp,
			BlockPos pos,
			Block block,
			IntegerProperty ageProperty,
			int expectedAge,
			String message
	) {
		BlockState state = serverState(sp, pos);
		check(state.is(block), message + " (block was " + state + ")");
		check(state.getValue(ageProperty) == expectedAge, message + " (age was " + state.getValue(ageProperty) + ")");
	}

	private static ItemStack serverItem(TestSingleplayerContext sp, int slot) {
		return sp.getServer().computeOnServer(server -> serverPlayer(server).getInventory().getItem(slot).copy());
	}

	private static ItemStack serverOffhand(TestSingleplayerContext sp) {
		return sp.getServer().computeOnServer(server -> serverPlayer(server).getOffhandItem().copy());
	}

	private static ItemStack clientItem(ClientGameTestContext context, int slot) {
		return context.computeOnClient(client -> {
			LocalPlayer player = client.player;
			return player.getInventory().getItem(slot).copy();
		});
	}

	private static int serverSelected(TestSingleplayerContext sp) {
		return sp.getServer().computeOnServer(server -> serverPlayer(server).getInventory().getSelectedSlot());
	}

	private static int clientSelected(ClientGameTestContext context) {
		return context.computeOnClient(client -> client.player.getInventory().getSelectedSlot());
	}

	private static ServerPlayer serverPlayer(net.minecraft.server.MinecraftServer server) {
		return server.getPlayerList().getPlayers().getFirst();
	}

	private static void checkItem(ItemStack stack, Item item, int count, String label) {
		check(stack.is(item), label + " should contain " + item + " but was " + stack);
		check(stack.getCount() == count, label + " should have count " + count + " but was " + stack.getCount());
	}

	private static void check(boolean condition, String message) {
		if (!condition) {
			throw new AssertionError(message);
		}
	}

	private static void log(String message) {
		System.out.println("[rcharvest-gametest] " + message);
	}
}
