package dev.rcharvest.gametest;

import com.mojang.blaze3d.platform.InputConstants;
import com.mrcrayfish.configured.api.ActionResult;
import com.mrcrayfish.configured.api.ConfigType;
import com.mrcrayfish.configured.api.IConfigEntry;
import com.mrcrayfish.configured.api.IConfigValue;
import com.mrcrayfish.configured.api.IModConfig;
import com.mrcrayfish.configured.api.ModContext;
import dev.rcharvest.client.RcHarvestClient;
import dev.rcharvest.client.RcHarvestConfig;
import dev.rcharvest.client.RcHarvestConfig.Mode;
import dev.rcharvest.client.harvest.HarvestController;
import dev.rcharvest.client.harvest.HarvestController.ActionRecord;
import dev.rcharvest.client.integration.configured.RcHarvestConfiguredProvider;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import net.fabricmc.fabric.api.client.gametest.v1.FabricClientGameTest;
import net.fabricmc.fabric.api.client.gametest.v1.ClientGameTestContext;
import net.fabricmc.fabric.api.client.gametest.v1.TestServerContext;
import net.fabricmc.fabric.api.client.gametest.v1.TestSingleplayerContext;
import net.fabricmc.loader.api.FabricLoader;
import net.minecraft.client.player.LocalPlayer;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.core.Holder;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.core.registries.Registries;
import net.minecraft.client.gui.screens.TitleScreen;
import net.minecraft.client.gui.screens.worldselection.WorldCreationUiState;
import net.minecraft.resources.ResourceLocation;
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
import net.minecraft.world.level.block.state.properties.Property;
import net.minecraft.world.level.levelgen.presets.WorldPreset;
import net.minecraft.world.level.levelgen.presets.WorldPresets;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.BlockHitResult;
import net.minecraft.world.phys.HitResult;
import net.minecraft.world.phys.Vec3;
import org.lwjgl.glfw.GLFW;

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
		try (TestSingleplayerContext singleplayer = context.worldBuilder()
				.setUseConsistentSettings(false)
				.adjustSettings(uiState -> {
					Holder<WorldPreset> flat = uiState.getSettings().worldgenRegistries()
							.compositeAccess()
							.registryOrThrow(Registries.WORLD_PRESET)
							.getHolderOrThrow(WorldPresets.FLAT);
					uiState.setWorldType(new WorldCreationUiState.WorldTypeEntry(flat));
					uiState.setName("och-gametest");
					uiState.setAllowCommands(false);
				})
				.create()) {
			context.waitFor(client -> client.player != null && client.level != null, 200);
			context.waitTicks(3);
			testWheatReplantAndSlotRestore(context, singleplayer);
			testSeedPreferenceOrder(context, singleplayer);
			testFortuneToolPriority(context, singleplayer);
			testRightClickHarvestBlocks(context, singleplayer);
			testGuardsAndToggle(context, singleplayer);
			testConfigOptions(context);
			testConfigFileEdgeCases(context);
			testRapidClicksQueue(context, singleplayer);
			testPendingClickSwallowAndSlotChoice(context, singleplayer);
			testSeedAndToolOptions(context, singleplayer);
			testDesyncImmediateAndPaced(context, singleplayer);
			testDesyncSlowBreakAndDoublePlant(context, singleplayer);
			testDesyncRollbackRejectedBreak(context, singleplayer);
			testDesyncRollbackRejectedReplant(context, singleplayer);
			testSyncedRejections(context, singleplayer);
			testConfiguredProvider(context);
			testCocoa(context, singleplayer);
			testHeldRightClickCocoa(context, singleplayer);
			testNetherWart(context, singleplayer);
			testPitcherCrop(context, singleplayer);
			testPitcherAndBushRequireCarriedSeed(context, singleplayer);
			testTorchflower(context, singleplayer);
			testDropFallback(context, singleplayer);
			testDropReplantDisabled(context, singleplayer);
			testModdedCrops(context, singleplayer);
			testFarmersDelightCrops(context, singleplayer);
			testCroptopiaCrops(context, singleplayer);
			testServerRightClickHarvestDeferral(context, singleplayer);
			testServerHarvestWarningDetection(context, singleplayer);
		}
		// The standalone client gametest API 2.0.0 defers the return-to-title
		// disconnect until after PauseScreen has already set the title screen,
		// which leaves the saving-level message screen up after the world closes.
		// Restore the title screen before the runner's final-state check.
		context.runOnClient(client -> {
			if (client.level == null && !(client.screen instanceof TitleScreen)) {
				client.setScreen(new TitleScreen());
			}
		});
		context.waitForScreen(TitleScreen.class);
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

		context.getInput().pressMouse(1);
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

		List<ActionRecord> actions = context.computeOnClient(client -> HarvestController.actionHistory());
		check(!actions.isEmpty() && actions.get(0).action().equals("probe"),
				"First click on wheat should be a compatibility probe, actions were " + actions);
		ActionRecord breakAction = firstAction(actions, "break");
		ActionRecord useAction = firstAction(actions, "use_seed");
		ActionRecord restoreAction = firstAction(actions, "restore_slot");
		check(breakAction != null && useAction != null && restoreAction != null,
				"Expected break, use_seed and restore_slot actions, actions were " + actions);
		check(breakAction.tick() - actions.get(0).tick() >= 3,
				"Probe fallback should wait for the probe timeout, actions were " + actions);
		check(actions.get(0).tick() <= breakAction.tick()
				&& breakAction.tick() < useAction.tick()
				&& useAction.tick() < restoreAction.tick(),
				"Harvest actions should be ordered break -> use_seed -> restore_slot, actions were " + actions);

		BlockHitResult probeHit = context.computeOnClient(client -> HarvestController.lastProbeHit());
		check(probeHit != null, "Probe should have recorded its hit result");
		check(probeHit.getBlockPos().equals(CROP), "Probe should target the crop, was " + probeHit.getBlockPos());
		check(probeHit.getDirection() == Direction.DOWN,
				"Probe should use the safe face pointing into the support block, was " + probeHit.getDirection());
		check(approx(probeHit.getLocation().x, CROP.getX() + 0.5)
				&& approx(probeHit.getLocation().y, CROP.getY())
				&& approx(probeHit.getLocation().z, CROP.getZ() + 0.5),
				"Probe hit should lie on the bottom face plane of the crop, was " + probeHit.getLocation());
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
		context.getInput().pressMouse(1);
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
		context.getInput().pressMouse(1);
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
		context.getInput().pressMouse(1);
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
		context.getInput().pressMouse(1);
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
		context.getInput().pressMouse(1);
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
		context.getInput().pressMouse(1);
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
		context.getInput().pressMouse(1);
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
		context.getInput().pressMouse(1);
		context.waitTicks(5);
		context.getInput().releaseShift();
		context.waitTick();
		settle(context, sp);

		assertBlockAge(sp, CROP, Blocks.WHEAT, CropBlock.AGE, 7, "Sneak-right-click should not harvest");
		checkItem(serverItem(sp, HOTBAR_SEED), Items.WHEAT_SEEDS, 5, "Sneak bypass should not consume seeds");
		assertNoPending(context);

		// The toggle key is unbound by default and can be bound in Controls.
		check(context.computeOnClient(client -> RcHarvestClient.toggleKey().isUnbound()),
				"Toggle key should be unbound by default");
		context.runOnClient(client -> {
			RcHarvestClient.toggleKey().setKey(InputConstants.Type.KEYSYM.getOrCreate(GLFW.GLFW_KEY_G));
			net.minecraft.client.KeyMapping.resetMapping();
		});
		context.waitTick();

		// The bound toggle key disables and re-enables the mod.
		context.getInput().pressKey(GLFW.GLFW_KEY_G);
		context.waitTick();
		check(!configEnabled(context), "Pressing the bound toggle key should disable harvesting");

		aimAt(context, sp, CROP, 5.5, -60.0, 8.5);
		context.getInput().pressMouse(1);
		context.waitTicks(5);
		settle(context, sp);
		assertBlockAge(sp, CROP, Blocks.WHEAT, CropBlock.AGE, 7, "Disabled mod should not harvest");
		checkItem(serverItem(sp, HOTBAR_SEED), Items.WHEAT_SEEDS, 5, "Disabled mod should not consume seeds");

		context.getInput().pressKey(GLFW.GLFW_KEY_G);
		context.waitTick();
		check(configEnabled(context), "Pressing the bound toggle key again should re-enable harvesting");

		// Spectators cannot harvest.
		server.runCommand("gamemode spectator @a");
		context.waitTicks(3);
		context.getInput().pressMouse(1);
		context.waitTicks(5);
		settle(context, sp);
		assertBlockAge(sp, CROP, Blocks.WHEAT, CropBlock.AGE, 7, "Spectator should not harvest");
		checkItem(serverItem(sp, HOTBAR_SEED), Items.WHEAT_SEEDS, 5, "Spectator should not consume seeds");

		// Adventure mode with an empty hand cannot break the crop, so the mod must not either.
		server.runCommand("gamemode adventure @a");
		context.waitTicks(3);
		aimAt(context, sp, CROP, 5.5, -60.0, 8.5);
		context.getInput().pressMouse(1);
		context.waitTicks(5);
		settle(context, sp);
		assertBlockAge(sp, CROP, Blocks.WHEAT, CropBlock.AGE, 7, "Adventure restriction should prevent harvesting");
		checkItem(serverItem(sp, HOTBAR_SEED), Items.WHEAT_SEEDS, 5, "Adventure restriction should not consume seeds");

		// Back to normal survival: harvesting works again.
		server.runCommand("gamemode survival @a");
		context.waitTicks(3);
		aimAt(context, sp, CROP, 5.5, -60.0, 8.5);
		context.getInput().pressMouse(1);
		context.waitFor(client -> {
			BlockState state = client.level.getBlockState(CROP);
			return state.is(Blocks.WHEAT) && state.getValue(CropBlock.AGE) == 0;
		}, 100);
		settle(context, sp);
		assertBlockAge(sp, CROP, Blocks.WHEAT, CropBlock.AGE, 0, "Harvesting should work after returning to survival");
		checkItem(serverItem(sp, HOTBAR_SEED), Items.WHEAT_SEEDS, 4, "Survival harvest should consume one seed");
		assertNoPending(context);
		context.runOnClient(client -> {
			RcHarvestClient.toggleKey().setKey(InputConstants.Type.KEYSYM.getOrCreate(GLFW.GLFW_KEY_UNKNOWN));
			net.minecraft.client.KeyMapping.resetMapping();
		});
	}

	private static void testConfigOptions(ClientGameTestContext context) {
		log("config options, validation and persistence");
		context.runOnClient(client -> {
			RcHarvestConfig.resetToDefaults();
			RcHarvestConfig config = RcHarvestConfig.get();
			check(config.enabled && config.sneakToBypass && config.replantFromDrops && config.preferFortuneTool
					&& config.protectNearlyBrokenTools && config.useOffhandSeeds && config.deferToServerHarvestMods
					&& config.showActionBarMessages, "Default boolean settings should all be true");
			check(config.mode == Mode.SYNCED, "Default mode should be synced");
			check(config.actionIntervalTicks == 1 && config.timingJitterTicks == 1 && config.dropWaitTicks == 60,
					"Default timing settings should match");
			check(Mode.parse("DESYNC") == Mode.DESYNC && Mode.parse("bogus") == Mode.SYNCED,
					"Mode parsing should accept valid names and fall back to synced");

			config.mode = Mode.DESYNC;
			config.actionIntervalTicks = 99;
			config.timingJitterTicks = -4;
			config.dropWaitTicks = 9999;
			config.normalize();
			check(config.actionIntervalTicks == 10 && config.timingJitterTicks == 0 && config.dropWaitTicks == 200,
					"Out-of-range values should be clamped");
			RcHarvestConfig.save();

			RcHarvestConfig.load();
			RcHarvestConfig loaded = RcHarvestConfig.get();
			check(loaded.mode == Mode.DESYNC && loaded.actionIntervalTicks == 10
					&& loaded.timingJitterTicks == 0 && loaded.dropWaitTicks == 200,
					"Config values should survive a save/load roundtrip");

			List<RcHarvestConfig.Setting<?>> settings = RcHarvestConfig.settings();
			check(settings.size() == 12, "Expected 12 config settings, was " + settings.size());
			RcHarvestConfig.Setting<?> interval = settingNamed(settings, "actionIntervalTicks");
			check(interval != null && !interval.isValidObject(0) && !interval.isValidObject(11)
					&& interval.isValidObject(10), "Integer setting should validate its range");
			RcHarvestConfig.Setting<?> mode = settingNamed(settings, "mode");
			check(mode != null && mode.allowedValues().contains(Mode.SYNCED)
					&& mode.allowedValues().contains(Mode.DESYNC), "Mode setting should expose both modes");

			RcHarvestConfig.resetToDefaults();
			check(RcHarvestConfig.get().mode == Mode.SYNCED && RcHarvestConfig.get().actionIntervalTicks == 1,
					"resetToDefaults should restore every option");
		});
	}

	private static void testConfigFileEdgeCases(ClientGameTestContext context) {
		log("config file upgrade, fallback and malformed handling");
		context.runOnClient(client -> {
			RcHarvestConfig.resetToDefaults();
			Path path = FabricLoader.getInstance().getConfigDir().resolve(RcHarvestConfig.FILE_NAME);
			try {
				Files.createDirectories(path.getParent());
				Files.writeString(path,
						"{\"enabled\":false,\"mode\":\"desync\",\"actionIntervalTicks\":99,"
								+ "\"timingJitterTicks\":-3,\"unknownKey\":true}");
				RcHarvestConfig.load();
				RcHarvestConfig partial = RcHarvestConfig.get();
				check(!partial.enabled && partial.mode == Mode.DESYNC,
						"Existing fields should load from a partial config");
				check(partial.actionIntervalTicks == 10 && partial.timingJitterTicks == 0
								&& partial.dropWaitTicks == 60,
						"Out-of-range values should be clamped and missing fields default");
				check(partial.sneakToBypass && partial.replantFromDrops && partial.preferFortuneTool
								&& partial.protectNearlyBrokenTools && partial.useOffhandSeeds
								&& partial.deferToServerHarvestMods && partial.showActionBarMessages,
						"Missing boolean fields should default to true");

				RcHarvestConfig.resetToDefaults();
				Files.writeString(path,
						"{\"enabled\":\"yes\",\"mode\":\"bogus\",\"actionIntervalTicks\":\"fast\","
								+ "\"timingJitterTicks\":null}");
				RcHarvestConfig.load();
				RcHarvestConfig fallback = RcHarvestConfig.get();
				check(fallback.enabled && fallback.mode == Mode.SYNCED && fallback.actionIntervalTicks == 1
								&& fallback.timingJitterTicks == 1,
						"Wrongly typed fields should fall back to defaults");

				RcHarvestConfig.resetToDefaults();
				Files.writeString(path, "{not valid json");
				RcHarvestConfig.load();
				RcHarvestConfig malformed = RcHarvestConfig.get();
				check(malformed.enabled && malformed.mode == Mode.SYNCED && malformed.actionIntervalTicks == 1,
						"Malformed JSON should not break the config");
			} catch (IOException exception) {
				throw new RuntimeException(exception);
			}
			RcHarvestConfig.resetToDefaults();
		});
	}

	private static void testPendingClickSwallowAndSlotChoice(ClientGameTestContext context, TestSingleplayerContext sp) {
		log("pending crop click swallow and player slot choice");
		prepare(context, sp);
		context.runOnClient(client -> {
			RcHarvestConfig config = RcHarvestConfig.get();
			config.deferToServerHarvestMods = false;
			config.actionIntervalTicks = 12;
			config.timingJitterTicks = 0;
		});

		TestServerContext server = sp.getServer();
		server.runCommand("item replace entity @a hotbar.0 with minecraft:stone 1");
		server.runCommand("item replace entity @a hotbar.2 with minecraft:wheat_seeds 10");
		server.runCommand("item replace entity @a hotbar.5 with minecraft:stone 1");
		server.runCommand("setblock 5 -61 5 minecraft:farmland[moisture=7]");
		server.runCommand("setblock 5 -60 5 minecraft:wheat[age=7]");
		selectSlot(context, sp, HOTBAR_STONE);
		aimAt(context, sp, CROP, 5.5, -60.0, 8.5);
		context.runOnClient(client -> HarvestController.clearActionHistory());

		context.getInput().pressMouse(1);
		// A second click on the same crop while the first harvest is pending must be
		// swallowed instead of queuing another harvest or leaking a block placement.
		context.getInput().pressMouse(1);
		context.waitTicks(2);
		check(context.computeOnClient(client -> HarvestController.hasPendingWork()),
				"Harvest should still be pending after the rapid double click");
		check(serverState(sp, new BlockPos(5, -59, 5)).isAir(),
				"Repeated pending click must not place the selected stone");

		// Picking another hotbar slot while the harvest is in progress should be kept.
		selectSlot(context, sp, 5);
		check(context.computeOnClient(client -> HarvestController.hasPendingWork()),
				"Harvest should still be pending while the player changes slots");
		context.waitFor(client -> {
			BlockState state = client.level.getBlockState(CROP);
			return state.is(Blocks.WHEAT) && state.getValue(CropBlock.AGE) == 0
					&& !HarvestController.hasPendingWork();
		}, 200);
		settle(context, sp);

		assertBlockAge(sp, CROP, Blocks.WHEAT, CropBlock.AGE, 0, "Wheat should still be replanted once");
		check(serverSelected(sp) == 5, "Player's newly chosen server slot should be kept");
		check(clientSelected(context) == 5, "Player's newly chosen client slot should be kept");
		checkItem(serverItem(sp, HOTBAR_STONE), Items.STONE, 1, "Original stone stack should be unchanged");
		checkItem(serverItem(sp, HOTBAR_SEED), Items.WHEAT_SEEDS, 9, "Only one seed should be consumed");
		List<ActionRecord> actions = context.computeOnClient(client -> HarvestController.actionHistory());
		int breaks = 0;
		for (ActionRecord action : actions) {
			if (action.action().equals("break")) {
				breaks++;
			}
		}
		check(breaks == 1, "Pending double click should only break once, actions were " + actions);
		assertNoPending(context);
	}

	private static void testRapidClicksQueue(ClientGameTestContext context, TestSingleplayerContext sp) {
		log("rapid clicks queue with paced actions");
		prepare(context, sp);
		context.runOnClient(client -> {
			RcHarvestConfig config = RcHarvestConfig.get();
			config.deferToServerHarvestMods = false;
			config.actionIntervalTicks = 5;
			config.timingJitterTicks = 0;
		});

		TestServerContext server = sp.getServer();
		server.runCommand("item replace entity @a hotbar.0 with minecraft:stone 1");
		server.runCommand("item replace entity @a hotbar.2 with minecraft:wheat_seeds 10");
		BlockPos[] crops = {
				new BlockPos(4, -60, 5),
				new BlockPos(6, -60, 5),
				new BlockPos(8, -60, 5)
		};
		for (BlockPos pos : crops) {
			server.runCommand("setblock " + pos.getX() + " -61 5 minecraft:farmland[moisture=7]");
			server.runCommand("setblock " + pos.getX() + " -60 5 minecraft:wheat[age=7]");
		}
		selectSlot(context, sp, HOTBAR_STONE);
		assertNoPending(context);

		for (BlockPos pos : crops) {
			aimAt(context, sp, pos, 6.5, -60.0, 7.0);
			context.getInput().pressMouse(1);
			context.waitTick();
		}
		check(context.computeOnClient(client -> HarvestController.hasPendingWork()),
				"Harvest work should still be pending after the rapid clicks");

		context.waitFor(client -> {
			for (BlockPos pos : crops) {
				BlockState state = client.level.getBlockState(pos);
				if (!state.is(Blocks.WHEAT) || state.getValue(CropBlock.AGE) != 0) {
					return false;
				}
			}
			return !HarvestController.hasPendingWork();
		}, 300);
		settle(context, sp);

		for (BlockPos pos : crops) {
			assertBlockAge(sp, pos, Blocks.WHEAT, CropBlock.AGE, 0,
					"Queued wheat at " + pos.toShortString() + " should be replanted");
		}
		check(serverSelected(sp) == HOTBAR_STONE, "Selected slot should be restored after queued harvests");
		checkItem(serverItem(sp, HOTBAR_SEED), Items.WHEAT_SEEDS, 7, "Three seeds should be consumed");
		assertNoPending(context);

		List<ActionRecord> actions = context.computeOnClient(client -> HarvestController.actionHistory());
		List<ActionRecord> named = new ArrayList<>();
		for (ActionRecord action : actions) {
			if (!action.action().equals("optimistic")) {
				named.add(action);
			}
		}
		int breaks = 0;
		int uses = 0;
		int restores = 0;
		for (int i = 0; i < named.size(); i++) {
			ActionRecord action = named.get(i);
			switch (action.action()) {
				case "break" -> breaks++;
				case "use_seed" -> uses++;
				case "restore_slot" -> restores++;
				default -> {
				}
			}
			if (i > 0) {
				long gap = action.tick() - named.get(i - 1).tick();
				check(gap >= 5, "Paced actions should be at least 5 ticks apart, actions were " + actions);
			}
		}
		check(breaks == 3 && uses == 3 && restores == 3,
				"Expected three complete harvests, actions were " + actions);
	}

	private static void testSeedAndToolOptions(ClientGameTestContext context, TestSingleplayerContext sp) {
		log("seed and tool option toggles");
		prepare(context, sp);
		context.runOnClient(client -> {
			RcHarvestConfig config = RcHarvestConfig.get();
			config.deferToServerHarvestMods = false;
			config.actionIntervalTicks = 1;
			config.timingJitterTicks = 0;
		});

		TestServerContext server = sp.getServer();
		server.runCommand("item replace entity @a hotbar.0 with minecraft:stone 1");
		server.runCommand("item replace entity @a hotbar.2 with minecraft:wheat_seeds 5");
		server.runCommand("item replace entity @a weapon.offhand with minecraft:wheat_seeds 7");
		server.runCommand("setblock 5 -61 5 minecraft:farmland[moisture=7]");
		server.runCommand("setblock 5 -60 5 minecraft:wheat[age=7]");

		context.runOnClient(client -> RcHarvestConfig.get().useOffhandSeeds = false);
		selectSlot(context, sp, HOTBAR_STONE);
		aimAt(context, sp, CROP, 5.5, -60.0, 8.5);
		context.getInput().pressMouse(1);
		context.waitFor(client -> {
			BlockState state = client.level.getBlockState(CROP);
			return state.is(Blocks.WHEAT) && state.getValue(CropBlock.AGE) == 0;
		}, 100);
		settle(context, sp);
		checkItem(serverItem(sp, HOTBAR_SEED), Items.WHEAT_SEEDS, 4,
				"Hotbar seeds should be used when offhand seeds are disabled");
		checkItem(serverOffhand(sp), Items.WHEAT_SEEDS, 7,
				"Offhand seeds should stay untouched when disabled");
		check(serverSelected(sp) == HOTBAR_STONE, "Selected slot should be restored");
		assertNoPending(context);

		// Tool protection: a nearly broken Fortune III hoe is skipped in favour of a
		// healthy Fortune I pickaxe; disabling protection sacrifices the nearly broken tool.
		server.runCommand("item replace entity @a hotbar.0 with minecraft:stone 1");
		server.runCommand("item replace entity @a hotbar.2 with minecraft:cocoa_beans 5");
		server.runCommand("item replace entity @a weapon.offhand with minecraft:air");
		server.runCommand("setblock 5 -60 5 minecraft:jungle_log");
		server.runCommand("setblock 5 -60 6 minecraft:cocoa[facing=north,age=2]");
		server.runOnServer(s -> {
			ServerPlayer player = serverPlayer(s);
			RcHarvestGameTestMod.giveEnchantedTool(player, 5, Items.DIAMOND_HOE, Enchantments.FORTUNE, 3);
			ItemStack hoe = player.getInventory().getItem(5);
			hoe.setDamageValue(hoe.getMaxDamage() - 1);
			RcHarvestGameTestMod.giveEnchantedTool(player, 4, Items.DIAMOND_PICKAXE, Enchantments.FORTUNE, 1);
		});
		context.waitTicks(3);
		selectSlot(context, sp, HOTBAR_STONE);
		aimAt(context, sp, COCOA_POS, 5.5, -60.0, 8.5);
		context.getInput().pressMouse(1);
		context.waitFor(client -> {
			BlockState state = client.level.getBlockState(COCOA_POS);
			return state.is(Blocks.COCOA) && state.getValue(CocoaBlock.AGE) == 0;
		}, 100);
		settle(context, sp);
		check(serverItem(sp, 4).getDamageValue() == 1,
				"Healthy Fortune I tool should be used when the better tool is nearly broken");
		check(serverItem(sp, 5).getDamageValue() == serverItem(sp, 5).getMaxDamage() - 1,
				"Nearly broken Fortune III tool should be protected");
		check(serverSelected(sp) == HOTBAR_STONE, "Selected slot should be restored");
		assertNoPending(context);

		server.runCommand("setblock 5 -60 6 minecraft:cocoa[facing=north,age=2]");
		server.runCommand("item replace entity @a hotbar.2 with minecraft:cocoa_beans 5");
		server.runOnServer(s -> {
			ServerPlayer player = serverPlayer(s);
			RcHarvestGameTestMod.giveEnchantedTool(player, 5, Items.DIAMOND_HOE, Enchantments.FORTUNE, 3);
			ItemStack hoe = player.getInventory().getItem(5);
			hoe.setDamageValue(hoe.getMaxDamage() - 1);
		});
		context.runOnClient(client -> RcHarvestConfig.get().protectNearlyBrokenTools = false);
		context.waitTicks(3);
		selectSlot(context, sp, HOTBAR_STONE);
		aimAt(context, sp, COCOA_POS, 5.5, -60.0, 8.5);
		context.getInput().pressMouse(1);
		context.waitFor(client -> {
			BlockState state = client.level.getBlockState(COCOA_POS);
			return state.is(Blocks.COCOA) && state.getValue(CocoaBlock.AGE) == 0;
		}, 100);
		settle(context, sp);
		check(serverItem(sp, 5).isEmpty(),
				"Nearly broken tool should be used and break when protection is disabled");
		check(serverItem(sp, 4).getDamageValue() == 1,
				"Healthy tool should not be used when protection is disabled");
		check(serverSelected(sp) == HOTBAR_STONE, "Selected slot should be restored after tool break");
		assertNoPending(context);
	}

	private static void testDesyncImmediateAndPaced(ClientGameTestContext context, TestSingleplayerContext sp) {
		log("desync mode: immediate client state, paced server actions, no flicker");
		prepare(context, sp);
		context.runOnClient(client -> {
			RcHarvestConfig config = RcHarvestConfig.get();
			config.deferToServerHarvestMods = false;
			config.mode = Mode.DESYNC;
			config.actionIntervalTicks = 8;
			config.timingJitterTicks = 0;
		});

		TestServerContext server = sp.getServer();
		server.runCommand("item replace entity @a hotbar.0 with minecraft:stone 1");
		server.runCommand("item replace entity @a hotbar.2 with minecraft:wheat_seeds 5");
		server.runCommand("setblock 5 -61 5 minecraft:farmland[moisture=7]");
		server.runCommand("setblock 5 -60 5 minecraft:wheat[age=7]");
		selectSlot(context, sp, HOTBAR_STONE);
		aimAt(context, sp, CROP, 5.5, -60.0, 8.5);
		assertNoPending(context);

		context.getInput().pressMouse(1);
		context.waitFor(client -> {
			BlockState state = client.level.getBlockState(CROP);
			return state.is(Blocks.WHEAT) && state.getValue(CropBlock.AGE) == 0;
		}, 3);
		BlockState serverAfterClick = serverState(sp, CROP);
		check(!(serverAfterClick.is(Blocks.WHEAT) && serverAfterClick.getValue(CropBlock.AGE) == 0),
				"Server should not have replanted yet when the client shows the optimistic state, was "
						+ serverAfterClick);

		for (int i = 0; i < 5; i++) {
			context.waitTick();
			BlockState clientState = context.computeOnClient(client -> client.level.getBlockState(CROP));
			check(clientState.is(Blocks.WHEAT) && clientState.getValue(CropBlock.AGE) == 0,
					"Client desync state should stay replanted without flicker, was " + clientState);
		}

		context.waitFor(client -> {
			BlockState state = client.level.getBlockState(CROP);
			return state.is(Blocks.WHEAT) && state.getValue(CropBlock.AGE) == 0
					&& !HarvestController.hasPendingWork();
		}, 200);
		settle(context, sp);

		assertBlockAge(sp, CROP, Blocks.WHEAT, CropBlock.AGE, 0,
				"Server should be replanted after paced actions finish");
		check(clientSelected(context) == HOTBAR_STONE, "Client selected slot should be restored");
		check(serverSelected(sp) == HOTBAR_STONE, "Server selected slot should be restored");
		checkItem(serverItem(sp, HOTBAR_SEED), Items.WHEAT_SEEDS, 4, "Seed should be consumed exactly once");
		check(context.computeOnClient(client -> HarvestController.rollbackCount() == 0),
				"Successful desync harvest should not roll back");
		assertNoPending(context);

		List<ActionRecord> actions = context.computeOnClient(client -> HarvestController.actionHistory());
		ActionRecord optimistic = firstAction(actions, "optimistic");
		ActionRecord breakAction = firstAction(actions, "break");
		ActionRecord useAction = firstAction(actions, "use_seed");
		check(optimistic != null && breakAction != null && useAction != null,
				"Expected optimistic, break and use_seed actions, actions were " + actions);
		check(optimistic.tick() <= breakAction.tick(),
				"Optimistic state should be applied with the click, actions were " + actions);
		check(useAction.tick() - breakAction.tick() >= 8,
				"Seed use should be paced at least 8 ticks after the break, actions were " + actions);
	}

	private static void testDesyncSlowBreakAndDoublePlant(ClientGameTestContext context, TestSingleplayerContext sp) {
		log("desync mode: slow break and double-high pitcher crop");
		prepare(context, sp);
		context.runOnClient(client -> {
			RcHarvestConfig config = RcHarvestConfig.get();
			config.deferToServerHarvestMods = false;
			config.mode = Mode.DESYNC;
			config.actionIntervalTicks = 5;
			config.timingJitterTicks = 0;
		});

		TestServerContext server = sp.getServer();
		server.runCommand("item replace entity @a hotbar.0 with minecraft:stone 1");
		server.runCommand("item replace entity @a hotbar.2 with minecraft:cocoa_beans 5");
		server.runCommand("setblock 5 -60 5 minecraft:jungle_log");
		server.runCommand("setblock 5 -60 6 minecraft:cocoa[facing=north,age=2]");
		selectSlot(context, sp, HOTBAR_STONE);
		aimAt(context, sp, COCOA_POS, 5.5, -60.0, 8.5);
		context.runOnClient(client -> HarvestController.clearActionHistory());

		context.getInput().pressMouse(1);
		context.waitFor(client -> {
			BlockState state = client.level.getBlockState(COCOA_POS);
			return state.is(Blocks.COCOA) && state.getValue(CocoaBlock.AGE) == 0;
		}, 5);
		BlockState serverCocoaMid = serverState(sp, COCOA_POS);
		check(!(serverCocoaMid.is(Blocks.COCOA) && serverCocoaMid.getValue(CocoaBlock.AGE) == 0),
				"Server cocoa should not be replanted yet, was " + serverCocoaMid);
		for (int i = 0; i < 5; i++) {
			context.waitTick();
			BlockState clientState = context.computeOnClient(client -> client.level.getBlockState(COCOA_POS));
			check(clientState.is(Blocks.COCOA) && clientState.getValue(CocoaBlock.AGE) == 0,
					"Client cocoa desync state should not flicker, was " + clientState);
		}

		context.waitFor(client -> {
			BlockState state = client.level.getBlockState(COCOA_POS);
			return state.is(Blocks.COCOA) && state.getValue(CocoaBlock.AGE) == 0
					&& !HarvestController.hasPendingWork();
		}, 250);
		settle(context, sp);

		BlockState cocoa = serverState(sp, COCOA_POS);
		check(cocoa.is(Blocks.COCOA) && cocoa.getValue(CocoaBlock.AGE) == 0,
				"Slow cocoa break should finish and replant, was " + cocoa);
		check(serverSelected(sp) == HOTBAR_STONE, "Selected slot should be restored after desync cocoa");
		checkItem(serverItem(sp, HOTBAR_SEED), Items.COCOA_BEANS, 4, "Cocoa beans should be consumed once");
		check(context.computeOnClient(client -> HarvestController.rollbackCount() == 0),
				"Successful desync cocoa harvest should not roll back");
		List<ActionRecord> actions = context.computeOnClient(client -> HarvestController.actionHistory());
		ActionRecord breakAction = firstAction(actions, "break");
		ActionRecord useAction = firstAction(actions, "use_seed");
		check(firstAction(actions, "optimistic") != null && breakAction != null && useAction != null,
				"Expected optimistic, break and use_seed actions, actions were " + actions);
		check(useAction.tick() - breakAction.tick() >= 5,
				"Desync cocoa actions should be paced, actions were " + actions);
		assertNoPending(context);

		// Double-high pitcher crop: optimistic update removes the upper half and resets the
		// lower half; the server catches up with the same final state. Clear the old test
		// block and let each half settle first; /setblock otherwise re-checks the freshly
		// placed lower half against an old neighbour state.
		server.runCommand("setblock 5 -60 6 minecraft:air");
		server.runCommand("item replace entity @a hotbar.0 with minecraft:stone 1");
		server.runCommand("item replace entity @a hotbar.2 with minecraft:pitcher_pod 5");
		server.runCommand("setblock 5 -60 5 minecraft:air");
		context.waitTicks(2);
		server.runCommand("setblock 5 -61 5 minecraft:farmland[moisture=7]");
		server.runCommand("setblock 5 -60 5 minecraft:pitcher_crop[half=lower,age=4]");
		context.waitTicks(2);
		server.runCommand("setblock 5 -59 5 minecraft:pitcher_crop[half=upper,age=4]");
		selectSlot(context, sp, HOTBAR_STONE);
		aimAt(context, sp, PITCHER_UPPER, 5.5, -60.0, 8.5);
		context.runOnClient(client -> HarvestController.clearActionHistory());

		context.getInput().pressMouse(1);
		context.waitFor(client -> {
			BlockState lower = client.level.getBlockState(CROP);
			return lower.is(Blocks.PITCHER_CROP)
					&& lower.getValue(PitcherCropBlock.HALF) == DoubleBlockHalf.LOWER
					&& lower.getValue(PitcherCropBlock.AGE) == 0
					&& client.level.getBlockState(PITCHER_UPPER).isAir();
		}, 5);
		BlockState serverPitcherMid = serverState(sp, CROP);
		check(!(serverPitcherMid.is(Blocks.PITCHER_CROP) && serverPitcherMid.getValue(PitcherCropBlock.AGE) == 0),
				"Server pitcher crop should not be replanted yet, was " + serverPitcherMid);
		for (int i = 0; i < 3; i++) {
			context.waitTick();
			BlockState clientLower = context.computeOnClient(client -> client.level.getBlockState(CROP));
			BlockState clientUpper = context.computeOnClient(client -> client.level.getBlockState(PITCHER_UPPER));
			check(clientLower.is(Blocks.PITCHER_CROP)
							&& clientLower.getValue(PitcherCropBlock.AGE) == 0 && clientUpper.isAir(),
					"Client pitcher desync state should not flicker, was " + clientLower + " / " + clientUpper);
		}

		context.waitFor(client -> {
			BlockState lower = client.level.getBlockState(CROP);
			return lower.is(Blocks.PITCHER_CROP)
					&& lower.getValue(PitcherCropBlock.HALF) == DoubleBlockHalf.LOWER
					&& lower.getValue(PitcherCropBlock.AGE) == 0
					&& client.level.getBlockState(PITCHER_UPPER).isAir()
					&& !HarvestController.hasPendingWork();
		}, 250);
		settle(context, sp);

		BlockState pitcherLower = serverState(sp, CROP);
		check(pitcherLower.is(Blocks.PITCHER_CROP)
						&& pitcherLower.getValue(PitcherCropBlock.HALF) == DoubleBlockHalf.LOWER
						&& pitcherLower.getValue(PitcherCropBlock.AGE) == 0,
				"Pitcher crop should be replanted at age 0, was " + pitcherLower);
		check(serverState(sp, PITCHER_UPPER).isAir(), "Pitcher crop upper half should be gone");
		check(serverSelected(sp) == HOTBAR_STONE, "Selected slot should be restored after desync pitcher");
		checkItem(serverItem(sp, HOTBAR_SEED), Items.PITCHER_POD, 4, "Pitcher pod should be consumed once");
		check(context.computeOnClient(client -> HarvestController.rollbackCount() == 0),
				"Successful desync pitcher harvest should not roll back");
		assertNoPending(context);
	}

	private static void testDesyncRollbackRejectedBreak(ClientGameTestContext context, TestSingleplayerContext sp) {
		log("desync rollback when the server rejects the break");
		prepare(context, sp);
		context.runOnClient(client -> {
			RcHarvestConfig config = RcHarvestConfig.get();
			config.deferToServerHarvestMods = false;
			config.mode = Mode.DESYNC;
			config.actionIntervalTicks = 1;
			config.timingJitterTicks = 0;
		});

		TestServerContext server = sp.getServer();
		server.runCommand("item replace entity @a hotbar.0 with minecraft:stone 1");
		server.runCommand("item replace entity @a hotbar.2 with minecraft:wheat_seeds 5");
		server.runCommand("setblock 5 -61 5 minecraft:farmland[moisture=7]");
		server.runCommand("setblock 5 -60 5 minecraft:wheat[age=7]");
		setRejectHarvests(sp, true);
		selectSlot(context, sp, HOTBAR_STONE);
		aimAt(context, sp, CROP, 5.5, -60.0, 8.5);
		assertNoPending(context);

		context.getInput().pressMouse(1);
		context.waitFor(client -> HarvestController.rollbackCount() >= 1
				&& !HarvestController.hasPendingWork(), 100);
		settle(context, sp);
		setRejectHarvests(sp, false);

		BlockState serverNow = serverState(sp, CROP);
		BlockState clientNow = context.computeOnClient(client -> client.level.getBlockState(CROP));
		check(serverNow.is(Blocks.WHEAT) && serverNow.getValue(CropBlock.AGE) == 7,
				"Server crop should stay mature, was " + serverNow);
		check(clientNow.is(Blocks.WHEAT) && clientNow.getValue(CropBlock.AGE) == 7,
				"Client should roll back to the mature crop, was " + clientNow);
		check(context.computeOnClient(client -> HarvestController.rollbackCount() == 1),
				"One rollback should be counted");
		checkItem(serverItem(sp, HOTBAR_SEED), Items.WHEAT_SEEDS, 5,
				"Rejected break should not consume seeds");
		check(serverSelected(sp) == HOTBAR_STONE, "Selected slot should be unchanged after rejected break");
		assertNoPending(context);
	}

	private static void testDesyncRollbackRejectedReplant(ClientGameTestContext context, TestSingleplayerContext sp) {
		log("desync rollback when the server rejects the replant");
		prepare(context, sp);
		context.runOnClient(client -> {
			RcHarvestConfig config = RcHarvestConfig.get();
			config.deferToServerHarvestMods = false;
			config.mode = Mode.DESYNC;
			config.actionIntervalTicks = 1;
			config.timingJitterTicks = 0;
		});

		TestServerContext server = sp.getServer();
		server.runCommand("item replace entity @a hotbar.0 with minecraft:stone 1");
		server.runCommand("item replace entity @a hotbar.2 with minecraft:wheat_seeds 5");
		server.runCommand("setblock 5 -61 5 minecraft:farmland[moisture=7]");
		server.runCommand("setblock 5 -60 5 minecraft:wheat[age=7]");
		setRejectSeedUse(sp, true);
		selectSlot(context, sp, HOTBAR_STONE);
		aimAt(context, sp, CROP, 5.5, -60.0, 8.5);
		assertNoPending(context);

		context.getInput().pressMouse(1);
		context.waitFor(client -> HarvestController.rollbackCount() >= 1
				&& !HarvestController.hasPendingWork(), 100);
		settle(context, sp);
		setRejectSeedUse(sp, false);

		check(serverState(sp, CROP).isAir(), "Server crop should be gone after the rejected replant");
		check(context.computeOnClient(client -> client.level.getBlockState(CROP).isAir()),
				"Client should reconcile to air after the rejected replant");
		check(context.computeOnClient(client -> HarvestController.rollbackCount() == 1),
				"One replant rollback should be counted");
		checkItem(serverItem(sp, HOTBAR_SEED), Items.WHEAT_SEEDS, 5,
				"Rejected replant should not consume seeds");
		check(serverSelected(sp) == HOTBAR_STONE, "Selected slot should be restored after rejected replant");
		assertNoPending(context);
	}

	private static void testSyncedRejections(ClientGameTestContext context, TestSingleplayerContext sp) {
		log("synced mode rejection handling");
		prepare(context, sp);
		context.runOnClient(client -> {
			RcHarvestConfig config = RcHarvestConfig.get();
			config.deferToServerHarvestMods = false;
			config.actionIntervalTicks = 1;
			config.timingJitterTicks = 0;
		});

		TestServerContext server = sp.getServer();
		server.runCommand("item replace entity @a hotbar.0 with minecraft:stone 1");
		server.runCommand("item replace entity @a hotbar.2 with minecraft:wheat_seeds 5");
		server.runCommand("setblock 5 -61 5 minecraft:farmland[moisture=7]");
		server.runCommand("setblock 5 -60 5 minecraft:wheat[age=7]");
		setRejectHarvests(sp, true);
		selectSlot(context, sp, HOTBAR_STONE);
		aimAt(context, sp, CROP, 5.5, -60.0, 8.5);
		assertNoPending(context);

		context.getInput().pressMouse(1);
		context.waitTicks(2);
		context.waitFor(client -> !HarvestController.hasPendingWork(), 120);
		settle(context, sp);
		setRejectHarvests(sp, false);

		assertBlockAge(sp, CROP, Blocks.WHEAT, CropBlock.AGE, 7,
				"Rejected synced break should leave the server crop mature");
		BlockState clientAfterBreakReject = context.computeOnClient(client -> client.level.getBlockState(CROP));
		check(clientAfterBreakReject.is(Blocks.WHEAT) && clientAfterBreakReject.getValue(CropBlock.AGE) == 7,
				"Rejected synced break should leave the client crop mature, was " + clientAfterBreakReject);
		checkItem(serverItem(sp, HOTBAR_SEED), Items.WHEAT_SEEDS, 5,
				"Rejected synced break should not consume seeds");
		check(serverSelected(sp) == HOTBAR_STONE, "Selected slot should be restored after rejected break");
		check(context.computeOnClient(client -> HarvestController.rollbackCount() == 0),
				"Synced failure should not count as a desync rollback");
		assertNoPending(context);

		// Now let the break succeed but reject the seed placement.
		server.runCommand("setblock 5 -60 5 minecraft:wheat[age=7]");
		server.runCommand("item replace entity @a hotbar.2 with minecraft:wheat_seeds 5");
		setRejectSeedUse(sp, true);
		context.waitTicks(3);
		selectSlot(context, sp, HOTBAR_STONE);
		aimAt(context, sp, CROP, 5.5, -60.0, 8.5);

		context.getInput().pressMouse(1);
		context.waitTicks(2);
		context.waitFor(client -> !HarvestController.hasPendingWork(), 120);
		settle(context, sp);
		setRejectSeedUse(sp, false);

		check(serverState(sp, CROP).isAir(), "Rejected synced replant should leave server crop air");
		check(context.computeOnClient(client -> client.level.getBlockState(CROP).isAir()),
				"Rejected synced replant should reconcile client crop to air");
		checkItem(serverItem(sp, HOTBAR_SEED), Items.WHEAT_SEEDS, 5,
				"Rejected synced replant should not consume seeds");
		check(serverSelected(sp) == HOTBAR_STONE, "Selected slot should be restored after rejected replant");
		check(context.computeOnClient(client -> HarvestController.rollbackCount() == 0),
				"Synced failure should not count as a desync rollback");
		assertNoPending(context);
	}

	private static void testConfiguredProvider(ClientGameTestContext context) {
		log("configured provider");
		context.runOnClient(client -> {
			RcHarvestConfig.resetToDefaults();
			RcHarvestConfiguredProvider provider = new RcHarvestConfiguredProvider();
			Set<IModConfig> configs = provider.getConfigurationsForMod(new ModContext("rcharvest"));
			check(configs.size() == 1, "Configured provider should expose one config");
			check(provider.getConfigurationsForMod(new ModContext("other")).isEmpty(),
					"Configured provider should ignore other mods");
			IModConfig config = configs.iterator().next();
			check(config.getType() == ConfigType.CLIENT, "Config should be client type");
			check(config.getModId().equals("rcharvest") && config.getFileName().equals("rcharvest.json"),
					"Config metadata should match");
			check(config.canPlayerEdit(null).asBoolean(), "Local config should be editable");

			IConfigEntry root = config.createRootEntry();
			check(root.isRoot() && !root.isLeaf() && root.getChildren().size() == 3,
					"Expected three config sections");
			int leaves = 0;
			IConfigValue<?> modeValue = null;
			for (IConfigEntry section : root.getChildren()) {
				check(!section.isRoot() && !section.isLeaf(), "Sections should be branch entries");
				for (IConfigEntry child : section.getChildren()) {
					check(child.isLeaf() && child.getValue() != null, "Section children should be value leaves");
					leaves++;
					if ("mode".equals(child.getValue().getName())) {
						modeValue = child.getValue();
					}
				}
			}
			check(leaves == 12, "Expected 12 config leaves, was " + leaves);
			check(modeValue != null && modeValue.get() == Mode.SYNCED, "Mode leaf should read synced default");

			@SuppressWarnings({"rawtypes", "unchecked"})
			IConfigValue<Object> rawMode = (IConfigValue<Object>) modeValue;
			rawMode.set(Mode.DESYNC);
			ActionResult updated = config.update(root);
			check(updated.asBoolean(), "Config update should succeed");
			check(RcHarvestConfig.get().mode == Mode.DESYNC, "Config update should apply the changed mode");
			check(RcHarvestConfig.get().actionIntervalTicks == 1, "Unchanged settings should stay default");

			java.util.Optional<Runnable> restore = config.restoreDefaultsTask();
			check(restore.isPresent(), "Restore defaults task should be available");
			restore.get().run();
			check(RcHarvestConfig.get().mode == Mode.SYNCED, "Restore defaults should reset the mode");
		});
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

		context.getInput().pressMouse(1);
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

		context.getInput().holdMouse(1);
		context.waitFor(client -> {
			BlockState state = client.level.getBlockState(COCOA_POS);
			return state.is(Blocks.COCOA) && state.getValue(CocoaBlock.AGE) == 0;
		}, 100);
		context.waitTicks(2);
		context.getInput().releaseMouse(1);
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

		context.getInput().pressMouse(1);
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

		context.getInput().pressMouse(1);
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

	private static void testPitcherAndBushRequireCarriedSeed(ClientGameTestContext context, TestSingleplayerContext sp) {
		log("pitcher and auto-detected bush require carried seeds");
		prepare(context, sp);

		TestServerContext server = sp.getServer();
		server.runCommand("item replace entity @a hotbar.0 with minecraft:stone 1");
		server.runCommand("item replace entity @a hotbar.2 with minecraft:air");
		server.runCommand("setblock 5 -61 5 minecraft:farmland[moisture=7]");
		server.runCommand("setblock 5 -60 5 minecraft:pitcher_crop[half=lower,age=4]");
		server.runCommand("setblock 5 -59 5 minecraft:pitcher_crop[half=upper,age=4]");
		context.waitTicks(3);
		selectSlot(context, sp, HOTBAR_STONE);
		aimAt(context, sp, PITCHER_UPPER, 5.5, -60.0, 8.5);
		context.runOnClient(client -> HarvestController.clearActionHistory());

		context.getInput().pressMouse(1);
		context.waitTicks(6);
		settle(context, sp);

		BlockState lower = serverState(sp, CROP);
		BlockState upper = serverState(sp, PITCHER_UPPER);
		check(lower.is(Blocks.PITCHER_CROP) && lower.getValue(PitcherCropBlock.HALF) == DoubleBlockHalf.LOWER
						&& lower.getValue(PitcherCropBlock.AGE) == 4,
				"Mature pitcher crop without a pod should be left untouched, was " + lower);
		check(upper.is(Blocks.PITCHER_CROP) && upper.getValue(PitcherCropBlock.HALF) == DoubleBlockHalf.UPPER
						&& upper.getValue(PitcherCropBlock.AGE) == 4,
				"Pitcher upper half should be untouched, was " + upper);
		List<ActionRecord> pitcherActions = context.computeOnClient(client -> HarvestController.actionHistory());
		check(firstAction(pitcherActions, "break") == null && firstAction(pitcherActions, "use_seed") == null,
				"Pitcher without pod should not be broken, actions were " + pitcherActions);
		assertNoPending(context);

		// Unknown age-based plants only harvest when the player carries their seed item.
		server.runCommand("setblock 5 -61 5 minecraft:dirt");
		server.runCommand("setblock 5 -60 5 rcharvest-gametest:test_bush[age=3]");
		context.waitTicks(3);
		context.runOnClient(client -> HarvestController.clearActionHistory());
		aimAt(context, sp, CROP, 5.5, -60.0, 8.5);

		context.getInput().pressMouse(1);
		context.waitTicks(6);
		settle(context, sp);

		assertBlockAge(sp, CROP, RcHarvestGameTestMod.testBush, RcHarvestGameTestMod.TestBushBlock.AGE, 3,
				"Auto-detected bush without its seed should be left untouched");
		List<ActionRecord> bushActions = context.computeOnClient(client -> HarvestController.actionHistory());
		check(firstAction(bushActions, "break") == null && firstAction(bushActions, "use_seed") == null,
				"Auto-detected bush without seed should not be broken, actions were " + bushActions);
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
		context.getInput().pressMouse(1);
		context.waitTicks(5);
		settle(context, sp);
		check(serverState(sp, CROP).is(Blocks.TORCHFLOWER), "Torchflower without seeds should be left untouched");
		assertNoPending(context);

		// With seeds it is harvested and replanted as a fresh crop.
		server.runCommand("item replace entity @a hotbar.2 with minecraft:torchflower_seeds 3");
		context.waitTicks(2);

		aimAt(context, sp, CROP, 5.5, -60.0, 8.5);
		context.getInput().pressMouse(1);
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
		server.runCommand("gamerule doTileDrops true");
		server.runCommand("setblock 5 -61 5 minecraft:farmland[moisture=7]");
		server.runCommand("setblock 5 -60 5 minecraft:carrots[age=7]");

		selectSlot(context, sp, HOTBAR_STONE);
		// Stand close enough that the carrot drops are always inside the item pickup box.
		aimAt(context, sp, CROP, 5.5, -60.0, 6.2);
		assertNoPending(context);

		// No seeds in the inventory: the mod breaks the crop, waits for the carrot drops
		// to be picked up and then replants from the freshly picked up carrots.
		context.getInput().pressMouse(1);
		context.waitFor(client -> {
			BlockState state = client.level.getBlockState(CROP);
			return state.is(Blocks.CARROTS) && state.getValue(CropBlock.AGE) == 0;
		}, 200);
		settle(context, sp);

		assertBlockAge(sp, CROP, Blocks.CARROTS, CropBlock.AGE, 0, "Carrots should be replanted from picked-up drops");
		check(serverSelected(sp) == HOTBAR_STONE, "Selected slot should be restored after drop-replant");
		assertNoPending(context);
	}

	private static void testDropReplantDisabled(ClientGameTestContext context, TestSingleplayerContext sp) {
		log("drop replant fallback disabled");
		prepare(context, sp);
		context.runOnClient(client -> {
			RcHarvestConfig config = RcHarvestConfig.get();
			config.deferToServerHarvestMods = false;
			config.replantFromDrops = false;
		});

		TestServerContext server = sp.getServer();
		server.runCommand("item replace entity @a hotbar.0 with minecraft:stone 1");
		server.runCommand("item replace entity @a hotbar.2 with minecraft:air");
		server.runCommand("item replace entity @a weapon.offhand with minecraft:air");
		server.runCommand("setblock 5 -61 5 minecraft:farmland[moisture=7]");
		server.runCommand("setblock 5 -60 5 minecraft:carrots[age=7]");
		selectSlot(context, sp, HOTBAR_STONE);
		aimAt(context, sp, CROP, 5.5, -60.0, 6.2);
		context.runOnClient(client -> HarvestController.clearActionHistory());

		context.getInput().pressMouse(1);
		context.waitTicks(6);
		settle(context, sp);

		assertBlockAge(sp, CROP, Blocks.CARROTS, CropBlock.AGE, 7,
				"Carrots without carried seeds should be left untouched when drop replanting is disabled");
		List<ActionRecord> actions = context.computeOnClient(client -> HarvestController.actionHistory());
		check(firstAction(actions, "break") == null && firstAction(actions, "use_seed") == null,
				"Disabled drop replanting should not start a harvest, actions were " + actions);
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
		context.getInput().pressMouse(1);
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
		context.getInput().pressMouse(1);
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
		context.getInput().pressMouse(1);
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
		context.getInput().pressMouse(1);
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
		context.getInput().pressMouse(1);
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

	private static void testFarmersDelightCrops(ClientGameTestContext context, TestSingleplayerContext sp) {
		log("Farmer's Delight crops");
		prepare(context, sp);

		TestServerContext server = sp.getServer();
		Block cabbages = modBlock("farmersdelight:cabbages");
		Block onions = modBlock("farmersdelight:onions");
		Block tomatoes = modBlock("farmersdelight:tomatoes");
		Block rice = modBlock("farmersdelight:rice");
		Item cabbageSeeds = modItem("farmersdelight:cabbage_seeds");
		Item onion = modItem("farmersdelight:onion");
		Item tomatoSeeds = modItem("farmersdelight:tomato_seeds");
		Item riceItem = modItem("farmersdelight:rice");

		// Cabbage is an ordinary CropBlock-style crop: it should harvest and replant.
		server.runCommand("item replace entity @a hotbar.0 with minecraft:stone 1");
		server.runCommand("item replace entity @a hotbar.2 with farmersdelight:cabbage_seeds 5");
		server.runCommand("setblock 5 -61 5 minecraft:farmland[moisture=7]");
		server.runCommand("setblock 5 -60 5 farmersdelight:cabbages[age=7]");
		context.waitTicks(3);
		selectSlot(context, sp, HOTBAR_STONE);
		aimAt(context, sp, CROP, 5.5, -60.0, 8.5);
		assertNoPending(context);

		context.getInput().pressMouse(1);
		context.waitFor(client -> {
			BlockState state = client.level.getBlockState(CROP);
			return state.is(cabbages) && ageOf(state) == 0;
		}, 150);
		settle(context, sp);

		BlockState replantedCabbage = serverState(sp, CROP);
		check(replantedCabbage.is(cabbages) && ageOf(replantedCabbage) == 0,
				"Farmer's Delight cabbages should be replanted at age 0, was " + replantedCabbage);
		check(serverSelected(sp) == HOTBAR_STONE, "Selected slot should be restored after cabbage harvest");
		checkItem(serverItem(sp, HOTBAR_SEED), cabbageSeeds, 4, "Cabbage seeds should be consumed once");
		assertNoPending(context);

		// Onions use the onion item itself as their seed.
		server.runCommand("item replace entity @a hotbar.0 with minecraft:stone 1");
		server.runCommand("item replace entity @a hotbar.2 with farmersdelight:onion 5");
		server.runCommand("setblock 5 -61 5 minecraft:farmland[moisture=7]");
		server.runCommand("setblock 5 -60 5 farmersdelight:onions[age=7]");
		context.waitTicks(3);
		selectSlot(context, sp, HOTBAR_STONE);
		aimAt(context, sp, CROP, 5.5, -60.0, 8.5);

		context.getInput().pressMouse(1);
		context.waitFor(client -> {
			BlockState state = client.level.getBlockState(CROP);
			return state.is(onions) && ageOf(state) == 0;
		}, 150);
		settle(context, sp);

		BlockState replantedOnion = serverState(sp, CROP);
		check(replantedOnion.is(onions) && ageOf(replantedOnion) == 0,
				"Farmer's Delight onions should be replanted at age 0, was " + replantedOnion);
		check(serverSelected(sp) == HOTBAR_STONE, "Selected slot should be restored after onion harvest");
		checkItem(serverItem(sp, HOTBAR_SEED), onion, 4, "Onion item should be consumed once");
		assertNoPending(context);

		// Tomato vines override right-click use to pick tomatoes. The mod must leave them
		// to Farmer's Delight instead of breaking/replanting them.
		server.runCommand("item replace entity @a hotbar.0 with minecraft:stone 1");
		server.runCommand("item replace entity @a hotbar.2 with farmersdelight:tomato_seeds 5");
		server.runCommand("setblock 5 -61 5 minecraft:farmland[moisture=7]");
		server.runCommand("setblock 5 -60 5 farmersdelight:tomatoes[age=3,ropelogged=false]");
		context.waitTicks(3);
		context.runOnClient(client -> HarvestController.clearActionHistory());
		selectSlot(context, sp, HOTBAR_STONE);
		aimAt(context, sp, CROP, 5.5, -60.0, 8.5);

		context.getInput().pressMouse(1);
		context.waitFor(client -> {
			BlockState state = client.level.getBlockState(CROP);
			return state.is(tomatoes) && ageOf(state) == 0;
		}, 100);
		settle(context, sp);

		BlockState pickedTomato = serverState(sp, CROP);
		check(pickedTomato.is(tomatoes) && ageOf(pickedTomato) == 0,
				"Tomato vine should be picked by its own right-click handler, was " + pickedTomato);
		check(serverSelected(sp) == HOTBAR_STONE, "Selected slot should not change for a tomato hand-pick");
		checkItem(serverItem(sp, HOTBAR_SEED), tomatoSeeds, 5,
				"Tomato hand-pick must not consume tomato seeds");
		List<ActionRecord> tomatoActions = context.computeOnClient(client -> HarvestController.actionHistory());
		check(firstAction(tomatoActions, "break") == null && firstAction(tomatoActions, "use_seed") == null,
				"Tomato right-click should not be turned into a mod harvest, actions were " + tomatoActions);
		assertNoPending(context);

		// Rice needs water to plant. Even when the player carries rice, the mod must not
		// break a mature rice crop it could not replant on dry farmland.
		server.runCommand("item replace entity @a hotbar.0 with minecraft:stone 1");
		server.runCommand("item replace entity @a hotbar.2 with farmersdelight:rice 5");
		server.runCommand("setblock 5 -61 5 minecraft:farmland[moisture=7]");
		server.runCommand("setblock 5 -60 5 farmersdelight:rice[age=3,supporting=false]");
		context.waitTicks(3);
		context.runOnClient(client -> HarvestController.clearActionHistory());
		selectSlot(context, sp, HOTBAR_STONE);
		aimAt(context, sp, CROP, 5.5, -60.0, 8.5);

		context.getInput().pressMouse(1);
		context.waitTicks(8);
		settle(context, sp);

		BlockState untouchedRice = serverState(sp, CROP);
		check(untouchedRice.is(rice) && ageOf(untouchedRice) == 3,
				"Rice on dry farmland should be left untouched, was " + untouchedRice);
		check(serverSelected(sp) == HOTBAR_STONE, "Selected slot should not change for untouched rice");
		checkItem(serverItem(sp, HOTBAR_SEED), riceItem, 5, "Rice item must not be consumed for untouched rice");
		List<ActionRecord> riceActions = context.computeOnClient(client -> HarvestController.actionHistory());
		check(firstAction(riceActions, "break") == null && firstAction(riceActions, "use_seed") == null,
				"Rice should not be broken by the mod, actions were " + riceActions);
		assertNoPending(context);
	}

	private static void testCroptopiaCrops(ClientGameTestContext context, TestSingleplayerContext sp) {
		log("Croptopia crops");
		prepare(context, sp);

		TestServerContext server = sp.getServer();
		Block cabbageCrop = modBlock("croptopia:cabbage_crop");
		Block garlicCrop = modBlock("croptopia:garlic_crop");
		Block tomatoCrop = modBlock("croptopia:tomato_crop");
		Item cabbageSeeds = modItem("croptopia:cabbage_seed");
		Item garlicSeeds = modItem("croptopia:garlic_seed");
		modItem("croptopia:cabbage");
		modItem("croptopia:garlic");
		modItem("croptopia:tomato");
		modItem("croptopia:tomato_seed");

		// A standard Croptopia CropBlock crop with carried seeds.
		server.runCommand("item replace entity @a hotbar.0 with minecraft:stone 1");
		server.runCommand("item replace entity @a hotbar.2 with croptopia:cabbage_seed 5");
		server.runCommand("setblock 5 -61 5 minecraft:farmland[moisture=7]");
		server.runCommand("setblock 5 -60 5 croptopia:cabbage_crop[age=7]");
		context.waitTicks(3);
		selectSlot(context, sp, HOTBAR_STONE);
		aimAt(context, sp, CROP, 5.5, -60.0, 8.5);
		assertNoPending(context);

		context.getInput().pressMouse(1);
		context.waitFor(client -> {
			BlockState state = client.level.getBlockState(CROP);
			return state.is(cabbageCrop) && ageOf(state) == 0;
		}, 150);
		settle(context, sp);

		BlockState replantedCabbage = serverState(sp, CROP);
		check(replantedCabbage.is(cabbageCrop) && ageOf(replantedCabbage) == 0,
				"Croptopia cabbage should be replanted at age 0, was " + replantedCabbage);
		check(serverSelected(sp) == HOTBAR_STONE, "Selected slot should be restored after Croptopia cabbage harvest");
		checkItem(serverItem(sp, HOTBAR_SEED), cabbageSeeds, 4, "Croptopia cabbage seeds should be consumed once");
		assertNoPending(context);

		// A Fortune tool should be preferred for modded crops too and then restored.
		server.runCommand("item replace entity @a hotbar.0 with minecraft:stone 1");
		server.runCommand("item replace entity @a hotbar.2 with croptopia:garlic_seed 5");
		server.runCommand("setblock 5 -61 5 minecraft:farmland[moisture=7]");
		server.runCommand("setblock 5 -60 5 croptopia:garlic_crop[age=7]");
		sp.getServer().runOnServer(server1 -> {
			ServerPlayer player = serverPlayer(server1);
			RcHarvestGameTestMod.giveEnchantedTool(player, 5, Items.DIAMOND_HOE, Enchantments.FORTUNE, 2);
		});
		context.waitTicks(3);
		selectSlot(context, sp, HOTBAR_STONE);
		aimAt(context, sp, CROP, 5.5, -60.0, 8.5);
		context.runOnClient(client -> HarvestController.clearActionHistory());

		context.getInput().pressMouse(1);
		context.waitFor(client -> {
			BlockState state = client.level.getBlockState(CROP);
			return state.is(garlicCrop) && ageOf(state) == 0;
		}, 150);
		settle(context, sp);

		BlockState replantedGarlic = serverState(sp, CROP);
		check(replantedGarlic.is(garlicCrop) && ageOf(replantedGarlic) == 0,
				"Croptopia garlic should be replanted at age 0, was " + replantedGarlic);
		check(serverSelected(sp) == HOTBAR_STONE, "Selected slot should be restored after Fortune garlic harvest");
		checkItem(serverItem(sp, HOTBAR_SEED), garlicSeeds, 4, "Croptopia garlic seeds should be consumed once");
		List<ActionRecord> garlicActions = context.computeOnClient(client -> HarvestController.actionHistory());
		ActionRecord garlicSwitch = firstAction(garlicActions, "switch_tool");
		ActionRecord garlicBreak = firstAction(garlicActions, "break");
		ActionRecord garlicRestore = firstAction(garlicActions, "restore_slot");
		check(garlicSwitch != null && garlicSwitch.slot() == 5,
				"Fortune hoe in slot 5 should be selected for Croptopia garlic, actions were " + garlicActions);
		check(garlicBreak != null && garlicBreak.slot() == 5,
				"Croptopia garlic should be broken with the Fortune hoe, actions were " + garlicActions);
		check(garlicRestore != null && garlicRestore.slot() == HOTBAR_STONE,
				"Slot 0 should be restored after Croptopia Fortune harvest, actions were " + garlicActions);
		assertNoPending(context);

		// Without carried seeds, Croptopia's produce + seed drops should replant the crop.
		server.runCommand("gamerule doTileDrops true");
		server.runCommand("item replace entity @a hotbar.0 with minecraft:stone 1");
		server.runCommand("item replace entity @a hotbar.2 with minecraft:air");
		server.runCommand("item replace entity @a weapon.offhand with minecraft:air");
		server.runCommand("item replace entity @a hotbar.5 with minecraft:air");
		server.runCommand("setblock 5 -61 5 minecraft:farmland[moisture=7]");
		server.runCommand("setblock 5 -60 5 croptopia:tomato_crop[age=7]");
		context.waitTicks(3);
		selectSlot(context, sp, HOTBAR_STONE);
		aimAt(context, sp, CROP, 5.5, -60.0, 6.2);

		context.getInput().pressMouse(1);
		context.waitFor(client -> {
			BlockState state = client.level.getBlockState(CROP);
			return state.is(tomatoCrop) && ageOf(state) == 0;
		}, 200);
		settle(context, sp);

		BlockState replantedTomato = serverState(sp, CROP);
		check(replantedTomato.is(tomatoCrop) && ageOf(replantedTomato) == 0,
				"Croptopia tomato should be replanted from its seed drops, was " + replantedTomato);
		check(serverSelected(sp) == HOTBAR_STONE, "Selected slot should be restored after Croptopia drop replant");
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
		context.getInput().pressMouse(1);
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

		BlockHitResult probeHit = context.computeOnClient(client -> HarvestController.lastProbeHit());
		check(probeHit != null, "Probe should have recorded its hit result");
		check(probeHit.getBlockPos().equals(CROP) && probeHit.getDirection() == Direction.DOWN,
				"Probe should target the crop with the safe face, was " + probeHit.getBlockPos()
						+ " " + probeHit.getDirection());
		check(approx(probeHit.getLocation().x, CROP.getX() + 0.5)
				&& approx(probeHit.getLocation().y, CROP.getY())
				&& approx(probeHit.getLocation().z, CROP.getZ() + 0.5),
				"Probe hit should lie on the crop's bottom face plane, was " + probeHit.getLocation());
		List<ActionRecord> probeActions = context.computeOnClient(client -> HarvestController.actionHistory());
		check(firstAction(probeActions, "probe") != null && firstAction(probeActions, "break") == null,
				"Server-handled probe should not break the crop client-side, actions were " + probeActions);

		// Later clicks go straight to the server without any client-side break or probe.
		server.runCommand("setblock 5 -60 5 minecraft:wheat[age=7]");
		context.waitTicks(3);
		aimAt(context, sp, CROP, 5.5, -60.0, 8.5);
		context.getInput().pressMouse(1);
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
		context.getInput().pressMouse(1);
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

	private static void setRejectHarvests(TestSingleplayerContext sp, boolean reject) {
		sp.getServer().runOnServer(server -> RcHarvestGameTestMod.configureRejectHarvests(reject));
	}

	private static void setRejectSeedUse(TestSingleplayerContext sp, boolean reject) {
		sp.getServer().runOnServer(server -> RcHarvestGameTestMod.configureRejectSeedUse(reject));
	}

	private static ActionRecord firstAction(List<ActionRecord> actions, String name) {
		for (ActionRecord action : actions) {
			if (action.action().equals(name)) {
				return action;
			}
		}

		return null;
	}

	private static RcHarvestConfig.Setting<?> settingNamed(
			List<RcHarvestConfig.Setting<?>> settings,
			String key
	) {
		for (RcHarvestConfig.Setting<?> setting : settings) {
			if (setting.key().equals(key)) {
				return setting;
			}
		}

		return null;
	}

	private static boolean approx(double a, double b) {
		return Math.abs(a - b) < 1.0E-4;
	}

	private static Block modBlock(String id) {
		Block block = BuiltInRegistries.BLOCK.get(ResourceLocation.parse(id));
		check(block != null && BuiltInRegistries.BLOCK.getKey(block).toString().equals(id),
				"Expected modded block " + id + " to be registered, got " + block);
		return block;
	}

	private static Item modItem(String id) {
		Item item = BuiltInRegistries.ITEM.get(ResourceLocation.parse(id));
		check(item != null && BuiltInRegistries.ITEM.getKey(item).toString().equals(id),
				"Expected modded item " + id + " to be registered, got " + item);
		return item;
	}

	private static int ageOf(BlockState state) {
		for (Property<?> property : state.getProperties()) {
			if (property instanceof IntegerProperty ageProperty && ageProperty.getName().equals("age")) {
				return state.getValue(ageProperty);
			}
		}

		throw new AssertionError("Expected an age property on " + state);
	}

	private static int serverHarvestCount(TestSingleplayerContext sp) {
		return sp.getServer().computeOnServer(server -> RcHarvestGameTestMod.serverHarvests);
	}

	private static void prepare(ClientGameTestContext context, TestSingleplayerContext sp) {
		setServerHarvest(sp, false, 0);
		setRejectHarvests(sp, false);
		setRejectSeedUse(sp, false);
		context.runOnClient(client -> {
			RcHarvestConfig.resetToDefaults();
			RcHarvestClient.toggleKey().setKey(InputConstants.Type.KEYSYM.getOrCreate(GLFW.GLFW_KEY_UNKNOWN));
			net.minecraft.client.KeyMapping.resetMapping();
			HarvestController.clear();
		});

		TestServerContext server = sp.getServer();
		server.runCommand("gamemode survival @a");
		server.runCommand("gamerule doTileDrops false");
		server.runCommand("gamerule doMobSpawning false");
		server.runCommand("gamerule randomTickSpeed 0");
		server.runCommand("time set day");
		server.runCommand("weather clear");
		server.runCommand("kill @e[type=minecraft:item]");
		server.runCommand("clear @a");
		// Clear well above the test plots too: a flat-world village roof over the area
		// would otherwise block sky light and make crops fail their light checks.
		server.runCommand("fill 0 -60 0 12 120 12 minecraft:air");
		server.runCommand("tp @a 5.5 -60 8.5 0 0");
		context.waitFor(client -> client.level != null
				&& client.player != null
				&& client.level.getChunkSource().hasChunk(0, 0), 200);
		context.waitTicks(3);
		awaitTestAreaLight(context, sp);
	}

	/**
	 * Skylight propagation after clearing the plot is handled by the server's light
	 * engine over multiple ticks. Crops placed by command before it catches up get
	 * popped by their neighbour/light checks, so wait until every test cell is lit.
	 */
	private static void awaitTestAreaLight(ClientGameTestContext context, TestSingleplayerContext sp) {
		for (int attempt = 0; attempt < 100; attempt++) {
			boolean lit = sp.getServer().computeOnServer(server -> {
				var level = server.overworld();
				for (int x = 2; x <= 8; x += 3) {
					for (int z = 2; z <= 8; z++) {
						if (level.getRawBrightness(new BlockPos(x, -60, z), 0) < 8) {
							return false;
						}
					}
				}
				return true;
			});
			if (lit) {
				return;
			}
			context.waitTick();
		}
		throw new AssertionError("Test plots did not receive enough light");
	}

	private static void selectSlot(ClientGameTestContext context, TestSingleplayerContext sp, int slot) {
		context.runOnClient(client -> {
			if (client.player != null) {
				client.player.getInventory().selected = slot;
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
		context.waitFor(client -> !HarvestController.hasPendingWork(), 150);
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
		return sp.getServer().computeOnServer(server -> serverPlayer(server).getInventory().selected);
	}

	private static int clientSelected(ClientGameTestContext context) {
		return context.computeOnClient(client -> client.player.getInventory().selected);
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
