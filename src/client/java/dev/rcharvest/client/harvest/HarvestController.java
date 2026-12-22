package dev.rcharvest.client.harvest;

import dev.rcharvest.client.RcHarvestConfig;
import dev.rcharvest.client.RcHarvestConfig.Mode;
import dev.rcharvest.client.mixin.MinecraftAccessor;
import dev.rcharvest.client.mixin.MultiPlayerGameModeAccessor;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.IdentityHashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Random;
import java.util.Set;
import net.minecraft.ChatFormatting;
import net.minecraft.client.Minecraft;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.client.multiplayer.ClientPacketListener;
import net.minecraft.client.multiplayer.MultiPlayerGameMode;
import net.minecraft.client.multiplayer.PlayerInfo;
import net.minecraft.client.player.LocalPlayer;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.network.chat.Component;
import net.minecraft.network.chat.TranslatableComponent;
import net.minecraft.network.protocol.game.ServerboundPlayerActionPacket;
import net.minecraft.network.protocol.game.ServerboundUseItemOnPacket;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.tags.Tag;
import net.minecraft.tags.TagCollection;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.InteractionResult;
import net.minecraft.world.entity.player.Inventory;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.item.BlockItem;
import net.minecraft.world.item.Item;
import net.minecraft.world.level.GameType;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.block.state.properties.DoubleBlockHalf;
import net.minecraft.world.level.block.state.properties.EnumProperty;
import net.minecraft.world.level.block.state.properties.IntegerProperty;
import net.minecraft.world.level.block.state.properties.Property;
import net.minecraft.world.phys.BlockHitResult;
import net.minecraft.world.phys.Vec3;

/**
 * Drives crop harvesting from ordinary right-click presses.
 *
 * <p>Harvests are queued and driven by a tick-paced state machine. Each packet-producing
 * step (selecting a tool, breaking, selecting a seed, using the seed, restoring the hotbar)
 * is separated by at least one tick plus optional jitter, and a slot change always happens
 * on its own tick before the action that needs it. This keeps rapid clicks orderly and
 * makes the packet sequence look like ordinary player input.</p>
 *
 * <p>Two modes are available:</p>
 * <ul>
 *     <li>{@code synced}: normal vanilla break prediction and server acknowledgement,
 *         followed by a predicted seed placement verified against the server update. The
 *         client only changes a block when the server accepts it.</li>
 *     <li>{@code desync}: the client immediately shows the crop as replanted, masks the
 *         intermediate server block updates while the paced vanilla packets are sent, and
 *         reconciles with the server state (or rolls back and tells the player) if the
 *         server rejects the action.</li>
 * </ul>
 *
 * <p>Minecraft 1.16 has no prediction-sequence acknowledgement; break confirmations arrive
 * through {@code ClientboundBlockBreakAckPacket} (handled by
 * {@code MultiPlayerGameMode.handleBlockBreakAck}) and block updates go through
 * {@code ClientLevel.setKnownState}.</p>
 *
 * <p>Server-side right-click-harvest compatibility is preserved: while it is unknown
 * whether the server already harvests crops on a normal use packet, the first click on a
 * crop those mods handle becomes a safe probe. Tag detection, probe timeout fallback and
 * chat-warning detection work exactly as before.</p>
 */
public final class HarvestController {
	private static final String RCH_HOE_HINT_KEY = "text.rightclickharvest.use_a_hoe_warning";
	private static final ResourceLocation RCH_BLACKLIST_ID = new ResourceLocation("rightclickharvest", "blacklist");
	private static final int MAX_QUEUED = 32;
	private static final int MAX_ACTION_HISTORY = 512;
	private static final Random RANDOM = new Random();

	private static final List<HarvestJob> QUEUE = new ArrayList<HarvestJob>();
	private static final List<Probe> PROBES = new ArrayList<Probe>();
	private static final Set<Block> SERVER_HARVEST_ABSENT =
			Collections.newSetFromMap(new IdentityHashMap<Block, Boolean>());
	private static final List<ActionRecord> ACTION_HISTORY = new ArrayList<ActionRecord>();

	private static HarvestJob active;
	private static boolean internalUse;
	private static ClientLevel trackedLevel;
	private static boolean serverHarvestPresent;
	private static long tickCounter;
	private static long nextJobStartTick;
	private static int rollbackCount;
	private static BlockHitResult lastProbeHit;

	private HarvestController() {
	}

	public static final class ActionRecord {
		private final long tick;
		private final String action;
		private final BlockPos pos;
		private final int slot;

		ActionRecord(long tick, String action, BlockPos pos, int slot) {
			this.tick = tick;
			this.action = action;
			this.pos = pos;
			this.slot = slot;
		}

		public long tick() {
			return tick;
		}

		public String action() {
			return action;
		}

		public BlockPos pos() {
			return pos;
		}

		public int slot() {
			return slot;
		}
	}

	private enum Step {
		START,
		BREAK,
		MINING,
		WAIT_BREAK,
		CHOOSE_SEED,
		WAIT_DROPS,
		WAIT_REPLANT,
		RESTORE_SLOT
	}

	private static final class HarvestJob {
		final HarvestTarget target;
		final BlockState matureState;
		final Direction breakFace;
		int originalSlot;
		int modSelectedSlot;
		final boolean desync;
		final LinkedHashMap<BlockPos, BlockState> originalStates = new LinkedHashMap<BlockPos, BlockState>();
		final LinkedHashMap<BlockPos, BlockState> expectedStates = new LinkedHashMap<BlockPos, BlockState>();
		final Map<BlockPos, BlockState> serverStates = new HashMap<BlockPos, BlockState>();
		final Map<BlockPos, Integer> serverUpdateCounts = new HashMap<BlockPos, Integer>();

		Step step = Step.START;
		long nextActionTick;
		long deadlineTick;
		int toolSlot = -1;
		boolean toolSwitched;
		boolean slowBreak;
		boolean breakAccepted;
		boolean delayedBreakWait;
		int breakStartCropUpdates;
		int useStartCropUpdates;
		int serverUpdates;
		float miningProgress;
		int miningTicks;
		boolean startAckReceived;
		boolean startAckOk;
		boolean breakAckReceived;
		boolean breakAckOk;
		BlockState breakAckState;
		ServerboundPlayerActionPacket.Action breakAckAction;
		boolean masking;
		boolean failed;
		boolean finished;

		HarvestJob(
				HarvestTarget target,
				BlockState matureState,
				Direction breakFace,
				int originalSlot,
				boolean desync
		) {
			this.target = target;
			this.matureState = matureState;
			this.breakFace = breakFace;
			this.originalSlot = originalSlot;
			this.modSelectedSlot = originalSlot;
			this.desync = desync;
		}

		boolean tracks(BlockPos pos) {
			return expectedStates.containsKey(pos);
		}
	}

	/**
	 * A use click that was forwarded to the server instead of being handled on the client,
	 * waiting briefly to see whether a server-side right-click-harvest mod acts on it.
	 */
	private static final class Probe {
		final HarvestTarget target;
		final BlockState matureState;
		final InteractionHand hand;
		final Direction hitFace;
		final long deadlineTick;

		Probe(HarvestTarget target, BlockState matureState, InteractionHand hand, Direction hitFace, long deadlineTick) {
			this.target = target;
			this.matureState = matureState;
			this.hand = hand;
			this.hitFace = hitFace;
			this.deadlineTick = deadlineTick;
		}
	}

	/**
	 * Called from {@code Minecraft.startUseItem} before vanilla decides whether it is
	 * allowed to run (for example while a slow break is in progress).
	 */
	public static boolean tryHarvestFromClick(Minecraft minecraft, BlockHitResult hitResult) {
		if (minecraft.player == null || minecraft.gameMode == null || minecraft.level == null) {
			return false;
		}

		if (minecraft.player.isHandsBusy()) {
			return false;
		}

		return tryHarvest(minecraft.gameMode, minecraft.player, InteractionHand.MAIN_HAND, hitResult);
	}

	/**
	 * Called at the head of {@code MultiPlayerGameMode.useItemOn}. Returns true when the
	 * interaction was fully handled (or forwarded as a probe) and vanilla should not send
	 * its own use packet.
	 */
	public static boolean tryHarvest(
			MultiPlayerGameMode gameMode,
			LocalPlayer player,
			InteractionHand hand,
			BlockHitResult hitResult
	) {
		if (internalUse) {
			return false;
		}

		Minecraft minecraft = Minecraft.getInstance();
		if (minecraft.player != player || minecraft.gameMode != gameMode || minecraft.level == null) {
			return false;
		}

		syncLevel(minecraft.level);
		refreshServerHarvestDetection();

		RcHarvestConfig config = RcHarvestConfig.get();
		if (player.isHandsBusy()) {
			return false;
		}

		if (gameMode.isDestroying() && !isMining()) {
			return false;
		}

		if (player.isSpectator() || gameMode.getPlayerMode() == GameType.SPECTATOR) {
			return false;
		}

		BlockPos clickedPos = hitResult.getBlockPos();
		BlockState clickedState = minecraft.level.getBlockState(clickedPos);
		if (isBlacklisted(clickedState.getBlock())) {
			// Right Click Harvest's blacklist tag is synced from servers running it (or
			// providing the tag); respect it and leave those blocks to vanilla.
			return false;
		}

		if (isPendingInteractionPos(clickedPos)) {
			// Never let a click while a harvest is pending place a block on the crop or its
			// support, or trigger a second use on the same crop.
			return true;
		}

		if (!config.enabled) {
			return false;
		}

		if (config.sneakToBypass && player.isSecondaryUseActive()) {
			return false;
		}

		HarvestTarget target = CropRules.findTarget(minecraft.level, player, clickedPos, clickedState);
		if (target == null) {
			if (shouldSwallowPlacementIntoPending(minecraft.level, clickedPos, hitResult.getDirection(), player)) {
				return true;
			}

			return false;
		}

		if (!withinReach(player, target.cropPos())
				|| !withinReach(player, target.supportPos())
				|| !minecraft.level.getWorldBorder().isWithinBounds(target.cropPos())) {
			return false;
		}

		if (config.deferToServerHarvestMods && target.serverHarvestable()) {
			if (serverHarvestPresent) {
				// A server-side right-click-harvest mod is known to handle this kind of crop:
				// let the normal use packet reach it untouched.
				return false;
			}

			if (!SERVER_HARVEST_ABSENT.contains(target.plantedBlock())) {
				if (hand != InteractionHand.MAIN_HAND) {
					// Right Click Harvest only acts on main-hand use.
					return enqueueHarvest(
							minecraft,
							gameMode,
							player,
							target,
							minecraft.level.getBlockState(target.cropPos()),
							hitResult.getDirection()
					);
				}

				// Compatibility with a server-side harvest mod is still unknown for this crop.
				// Send one harmless use packet at the crop so a server-side harvest mod can
				// answer it, then watch whether the crop turns into its replanted state.
				if (!hasProbeAt(target.cropPos())) {
					BlockState matureState = minecraft.level.getBlockState(target.cropPos());
					PROBES.add(new Probe(
							target,
							matureState,
							hand,
							hitResult.getDirection(),
							tickCounter + probeTimeoutTicks(minecraft)
					));
					sendProbe(minecraft, gameMode, player, hand, target);
				}

				return true;
			}
		}

		return enqueueHarvest(
				minecraft,
				gameMode,
				player,
				target,
				minecraft.level.getBlockState(target.cropPos()),
				hitResult.getDirection()
		);
	}

	private static boolean enqueueHarvest(
			Minecraft minecraft,
			MultiPlayerGameMode gameMode,
			LocalPlayer player,
			HarvestTarget target,
			BlockState matureState,
			Direction breakFace
	) {
		ClientLevel level = minecraft.level;
		if (level == null) {
			return false;
		}

		RcHarvestConfig config = RcHarvestConfig.get();
		if (!config.enabled) {
			return false;
		}

		if (gameMode.isDestroying() && !isMining()) {
			return false;
		}

		if (config.sneakToBypass && player.isSecondaryUseActive()) {
			return false;
		}

		if (player.isSpectator() || gameMode.getPlayerMode() == GameType.SPECTATOR) {
			return false;
		}

		if (!level.getBlockState(target.cropPos()).equals(matureState)) {
			return false;
		}

		if (!withinReach(player, target.cropPos())
				|| !withinReach(player, target.supportPos())
				|| !level.getWorldBorder().isWithinBounds(target.cropPos())) {
			return false;
		}

		if (player.blockActionRestricted(level, target.cropPos(), gameMode.getPlayerMode())) {
			return false;
		}

		SeedSource seed = SeedSource.find(player, target.seed(), config.useOffhandSeeds);
		if (seed == null && (target.seedRequired()
				|| !config.replantFromDrops
				|| !target.allowDropReplant())) {
			// Never break a crop we already know we cannot put back.
			return false;
		}

		if (isPendingCropPos(target.cropPos())) {
			return true;
		}

		if (QUEUE.size() + (active == null ? 0 : 1) >= MAX_QUEUED) {
			return true;
		}

		int baseOriginalSlot = player.inventory.selected;
		if (active != null) {
			baseOriginalSlot = active.originalSlot;
		} else if (!QUEUE.isEmpty()) {
			baseOriginalSlot = QUEUE.get(0).originalSlot;
		}

		HarvestJob job = new HarvestJob(
				target,
				matureState,
				breakFace,
				baseOriginalSlot,
				config.mode == Mode.DESYNC
		);
		computeStates(level, job);

		if (job.desync) {
			applyOptimisticState(minecraft, level, job);
			job.masking = true;
			recordAction("optimistic", target.cropPos(), job.originalSlot);
		}

		boolean wasIdle = active == null && QUEUE.isEmpty();
		QUEUE.add(job);
		if (wasIdle) {
			nextJobStartTick = tickCounter;
		}

		// Keep the carried item in sync if the player clicked with a newly selected slot.
		// MultiPlayerGameMode.tick normally sends this; the action itself is paced later.
		return true;
	}

	private static void computeStates(ClientLevel level, HarvestJob job) {
		HarvestTarget target = job.target;
		BlockState mature = job.matureState;
		BlockPos cropPos = target.cropPos();
		Block planted = target.plantedBlock();
		IntegerProperty matureAge = findAgeProperty(mature);
		boolean sameBlock = mature.getBlock() == planted;
		BlockState plantedBase = planted.defaultBlockState();

		job.originalStates.put(cropPos, mature);
		BlockState lower;
		if (sameBlock) {
			lower = mature;
			if (matureAge != null) {
				lower = lower.setValue(matureAge, Collections.min(matureAge.getPossibleValues()));
			}
		} else {
			lower = plantedBase;
			IntegerProperty plantedAge = findAgeProperty(plantedBase);
			if (plantedAge != null) {
				lower = lower.setValue(plantedAge, Collections.min(plantedAge.getPossibleValues()));
			}
		}

		job.expectedStates.put(cropPos, lower);

		EnumProperty<DoubleBlockHalf> halfProperty = findHalfProperty(lower);
		if (halfProperty != null && lower.getValue(halfProperty) == DoubleBlockHalf.LOWER) {
			BlockPos upperPos = cropPos.above();
			BlockState upperMature = level.getBlockState(upperPos);
			if (sameBlock) {
				EnumProperty<DoubleBlockHalf> upperHalf = findHalfProperty(upperMature);
				if (upperMature.getBlock() == planted
						&& upperHalf != null
						&& upperMature.getValue(upperHalf) == DoubleBlockHalf.UPPER) {
					BlockState upper = upperMature;
					IntegerProperty upperAge = findAgeProperty(upper);
					if (upperAge != null) {
						upper = upper.setValue(upperAge, Collections.min(upperAge.getPossibleValues()));
					}
					job.originalStates.put(upperPos, upperMature);
					job.expectedStates.put(upperPos, upper);
				}
			} else {
				// A different block item that places a double plant (uncommon, but handled).
				BlockState upper = plantedBase;
				if (upper.hasProperty(halfProperty)) {
					upper = upper.setValue(halfProperty, DoubleBlockHalf.UPPER);
				}
				IntegerProperty upperAge = findAgeProperty(upper);
				if (upperAge != null) {
					upper = upper.setValue(upperAge, Collections.min(upperAge.getPossibleValues()));
				}
				job.originalStates.put(upperPos, upperMature);
				job.expectedStates.put(upperPos, upper);
			}
		}
	}

	private static void applyOptimisticState(Minecraft minecraft, ClientLevel level, HarvestJob job) {
		for (Map.Entry<BlockPos, BlockState> entry : job.originalStates.entrySet()) {
			BlockState expected = job.expectedStates.get(entry.getKey());
			if (expected != null && !entry.getValue().isAir() && !entry.getValue().equals(expected)) {
				minecraft.particleEngine.destroy(entry.getKey(), entry.getValue());
			}
		}

		for (Map.Entry<BlockPos, BlockState> entry : job.expectedStates.entrySet()) {
			level.setBlock(entry.getKey(), entry.getValue(), 19);
		}
	}

	private static IntegerProperty findAgeProperty(BlockState state) {
		IntegerProperty single = null;
		int candidates = 0;
		for (Property<?> property : state.getProperties()) {
			if (!(property instanceof IntegerProperty)) {
				continue;
			}

			IntegerProperty integerProperty = (IntegerProperty) property;
			if (integerProperty.getPossibleValues().isEmpty()
					|| Collections.max(integerProperty.getPossibleValues()).intValue() <= 0) {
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

	private static boolean isPendingCropPos(BlockPos pos) {
		if (active != null && active.tracks(pos)) {
			return true;
		}

		for (HarvestJob job : QUEUE) {
			if (job.tracks(pos)) {
				return true;
			}
		}

		return false;
	}

	private static boolean isPendingInteractionPos(BlockPos pos) {
		if (active != null
				&& (active.tracks(pos) || active.target.supportPos().equals(pos))) {
			return true;
		}

		for (HarvestJob job : QUEUE) {
			if (job.tracks(pos) || job.target.supportPos().equals(pos)) {
				return true;
			}
		}

		return false;
	}

	private static boolean shouldSwallowPlacementIntoPending(
			ClientLevel level,
			BlockPos clickedPos,
			Direction direction,
			LocalPlayer player
	) {
		BlockPos relative = clickedPos.relative(direction);
		if (!isPendingCropPos(relative)) {
			return false;
		}

		return player.getMainHandItem().getItem() instanceof BlockItem
				|| player.getOffhandItem().getItem() instanceof BlockItem;
	}

	/**
	 * Starts the client-side harvest for a validated crop and click.
	 */
	private static boolean beginHarvest(
			Minecraft minecraft,
			MultiPlayerGameMode gameMode,
			LocalPlayer player,
			InteractionHand hand,
			HarvestTarget target,
			BlockState brokenState,
			Direction breakFace
	) {
		return enqueueHarvest(minecraft, gameMode, player, target, brokenState, breakFace);
	}

	private static boolean prepareJob(Minecraft minecraft, HarvestJob job, RcHarvestConfig config) {
		ClientLevel level = minecraft.level;
		LocalPlayer player = minecraft.player;
		if (level == null || player == null || minecraft.gameMode == null) {
			return false;
		}

		if (player.isSpectator() || minecraft.gameMode.getPlayerMode() == GameType.SPECTATOR) {
			return false;
		}

		if (!job.desync && !level.getBlockState(job.target.cropPos()).equals(job.matureState)) {
			return false;
		}

		if (job.desync) {
			// A queued desync job has not sent anything to the server yet. If the server
			// already reported a different state for one of its positions while it was
			// waiting (for example another player harvested the crop), do not run the job.
			for (Map.Entry<BlockPos, BlockState> entry : job.originalStates.entrySet()) {
				BlockState serverState = job.serverStates.get(entry.getKey());
				if (serverState != null && !serverState.equals(entry.getValue())) {
					return false;
				}
			}
		}

		return true;
	}

	/**
	 * Called from the client tick. Drives the active job, resolves server-compatibility
	 * probes and enforces the per-action pacing.
	 */
	public static void tick(Minecraft minecraft) {
		tickCounter++;

		if (minecraft.level == null || minecraft.player == null || minecraft.gameMode == null) {
			clearState();
			trackedLevel = null;
			return;
		}

		if (trackedLevel != minecraft.level) {
			abortAll(minecraft, false);
			clearState();
			trackedLevel = minecraft.level;
			refreshServerHarvestDetection();
			return;
		}

		if (minecraft.player.isSpectator() || minecraft.gameMode.getPlayerMode() == GameType.SPECTATOR) {
			abortAll(minecraft, true);
			return;
		}

		RcHarvestConfig config = RcHarvestConfig.get();
		long now = tickCounter;

		if (!PROBES.isEmpty()) {
			processProbes(minecraft, config, now);
		}

		if (active == null && !QUEUE.isEmpty() && now >= nextJobStartTick) {
			while (active == null && !QUEUE.isEmpty() && now >= nextJobStartTick) {
				HarvestJob job = QUEUE.remove(0);
				if (prepareJob(minecraft, job, config)) {
					active = job;
					job.step = Step.START;
					job.nextActionTick = now;
				} else {
					job.finished = true;
					if (job.desync && job.masking) {
						reconcileDesyncToServer(job, job.breakAccepted);
					}
					nextJobStartTick = now;
				}
			}
		}

		if (active != null) {
			tickJob(minecraft, active, config, now);
		}

		if (hasTransientPending()) {
			// Hold the vanilla auto-repeat delay while work is pending so holding right click
			// cannot leak a stray vanilla use/placement. Explicit rapid clicks still reach the
			// early click handler and are queued or swallowed.
			MinecraftAccessor minecraftAccessor = (MinecraftAccessor) minecraft;
			minecraftAccessor.rcharvest$setRightClickDelay(
					Math.max(minecraftAccessor.rcharvest$getRightClickDelay(), 4));
		}
	}

	private static void tickJob(Minecraft minecraft, HarvestJob job, RcHarvestConfig config, long now) {
		if (minecraft.player != null) {
			syncPlayerSlotChoice(minecraft.player, job);
		}
		if (job.step == Step.MINING) {
			tickMining(minecraft, job, config, now);
			return;
		}
		if (job.step == Step.WAIT_BREAK) {
			tickWaitBreak(minecraft, job, config, now);
			return;
		}
		if (job.step == Step.WAIT_DROPS) {
			tickWaitDrops(minecraft, job, config, now);
			return;
		}
		if (job.step == Step.WAIT_REPLANT) {
			tickWaitReplant(minecraft, job, config, now);
			return;
		}

		if (now < job.nextActionTick) {
			return;
		}

		if (job.step == Step.START) {
			runStart(minecraft, job, config, now);
		} else if (job.step == Step.BREAK) {
			runBreak(minecraft, job, config, now);
		} else if (job.step == Step.CHOOSE_SEED) {
			runChooseSeed(minecraft, job, config, now);
		} else if (job.step == Step.RESTORE_SLOT) {
			runRestoreSlot(minecraft, job, config, now);
		}
	}

	private static void runStart(Minecraft minecraft, HarvestJob job, RcHarvestConfig config, long now) {
		LocalPlayer player = minecraft.player;
		MultiPlayerGameMode gameMode = minecraft.gameMode;
		ClientLevel level = minecraft.level;
		if (player == null || gameMode == null || level == null) {
			finishJob(minecraft, job, config, now);
			return;
		}

		Inventory inventory = player.inventory;
		int selectedSlot = inventory.selected;
		if (selectedSlot != job.originalSlot && selectedSlot != job.modSelectedSlot) {
			// The player picked a different slot after queuing this harvest; keep their
			// choice as the slot to return to instead of restoring a stale one later.
			job.originalSlot = selectedSlot;
			job.modSelectedSlot = selectedSlot;
		}

		int toolSlot = config.preferFortuneTool
				? FortuneTools.findBetterSlot(player, selectedSlot, config.protectNearlyBrokenTools)
				: -1;
		job.toolSlot = toolSlot;

		if (toolSlot >= 0 && toolSlot != selectedSlot) {
			inventory.selected = toolSlot;
			job.toolSwitched = true;
			job.modSelectedSlot = toolSlot;
			ensureCarried(gameMode);
			recordAction("switch_tool", job.target.cropPos(), toolSlot);
			job.step = Step.BREAK;
			job.nextActionTick = nextDelay(config);
			return;
		}

		// If the player picked a different hotbar slot just before clicking, let the
		// carried-slot packet go out on its own tick before the break starts.
		MultiPlayerGameModeAccessor accessor = (MultiPlayerGameModeAccessor) gameMode;
		if (selectedSlot != accessor.rcharvest$getCarriedIndex()) {
			ensureCarried(gameMode);
			recordAction("sync_slot", job.target.cropPos(), selectedSlot);
			job.step = Step.BREAK;
			job.nextActionTick = nextDelay(config);
			return;
		}

		job.step = Step.BREAK;
		runBreak(minecraft, job, config, now);
	}

	private static void runBreak(Minecraft minecraft, HarvestJob job, RcHarvestConfig config, long now) {
		LocalPlayer player = minecraft.player;
		MultiPlayerGameMode gameMode = minecraft.gameMode;
		ClientLevel level = minecraft.level;
		if (player == null || gameMode == null || level == null) {
			finishJob(minecraft, job, config, now);
			return;
		}

		BlockPos cropPos = job.target.cropPos();

		// Never send a break packet on the same tick as a slot change: if the player
		// scrolled while this job was waiting, sync the carried slot first.
		MultiPlayerGameModeAccessor accessor = (MultiPlayerGameModeAccessor) gameMode;
		int selectedSlot = player.inventory.selected;
		if (selectedSlot != accessor.rcharvest$getCarriedIndex()) {
			ensureCarried(gameMode);
			recordAction("sync_slot", cropPos, selectedSlot);
			job.nextActionTick = nextDelay(config);
			return;
		}

		if (job.desync) {
			if (player.blockActionRestricted(level, cropPos, gameMode.getPlayerMode())
					|| !withinReach(player, cropPos)
					|| !level.getWorldBorder().isWithinBounds(cropPos)) {
				rollbackDesync(minecraft, job, config, now, "rcharvest.message.break_failed");
				return;
			}

			if (!sendPlayerAction(minecraft, ServerboundPlayerActionPacket.Action.START_DESTROY_BLOCK,
					cropPos, job.breakFace)) {
				rollbackDesync(minecraft, job, config, now, "rcharvest.message.break_failed");
				return;
			}

			job.breakStartCropUpdates = updateCount(job, cropPos);
			player.swing(InteractionHand.MAIN_HAND);
			recordAction("break", cropPos, selectedSlot);

			boolean instant = player.abilities.instabuild
					|| job.matureState.getDestroyProgress(player, level, cropPos) >= 1.0F;
			if (instant) {
				job.slowBreak = false;
				job.step = Step.WAIT_BREAK;
				job.deadlineTick = now + timeoutTicks(minecraft);
				job.nextActionTick = nextDelay(config);
			} else {
				job.slowBreak = true;
				job.miningProgress = 0.0F;
				job.miningTicks = 0;
				job.step = Step.MINING;
				job.deadlineTick = now + 1200L;
			}

			return;
		}

		// Synced mode: let vanilla predict the break and send the normal packet.
		boolean started = gameMode.startDestroyBlock(cropPos, job.breakFace);
		if (!started) {
			// The destroy attempt was refused (for example by adventure-mode rules).
			job.failed = true;
			goRestoreOrFinish(minecraft, job, config, now);
			return;
		}

		player.swing(InteractionHand.MAIN_HAND);
		recordAction("break", cropPos, player.inventory.selected);
		job.breakStartCropUpdates = updateCount(job, cropPos);

		if (level.getBlockState(cropPos).isAir()) {
			job.slowBreak = false;
			job.step = Step.WAIT_BREAK;
			job.deadlineTick = now + 400L;
			job.nextActionTick = nextDelay(config);
		} else {
			job.slowBreak = true;
			job.miningProgress = 0.0F;
			job.miningTicks = 0;
			job.step = Step.MINING;
			job.deadlineTick = now + 1200L;
		}
	}

	private static void tickMining(Minecraft minecraft, HarvestJob job, RcHarvestConfig config, long now) {
		LocalPlayer player = minecraft.player;
		MultiPlayerGameMode gameMode = minecraft.gameMode;
		ClientLevel level = minecraft.level;
		if (player == null || gameMode == null || level == null) {
			finishJob(minecraft, job, config, now);
			return;
		}

		BlockPos cropPos = job.target.cropPos();

		if (now > job.deadlineTick) {
			if (job.desync) {
				sendPlayerAction(minecraft, ServerboundPlayerActionPacket.Action.ABORT_DESTROY_BLOCK,
						cropPos, Direction.DOWN);
				rollbackDesync(minecraft, job, config, now, "rcharvest.message.break_failed");
			} else {
				MultiPlayerGameModeAccessor accessor = (MultiPlayerGameModeAccessor) gameMode;
				if (gameMode.isDestroying() && cropPos.equals(accessor.rcharvest$getDestroyBlockPos())) {
					gameMode.stopDestroyBlock();
				}
				job.failed = true;
				goRestoreOrFinish(minecraft, job, config, now);
			}
			return;
		}

		if (job.desync) {
			if (job.startAckReceived && !job.startAckOk) {
				rollbackDesync(minecraft, job, config, now, "rcharvest.message.break_failed");
				return;
			}
			if (!withinReach(player, cropPos)
					|| !level.getWorldBorder().isWithinBounds(cropPos)) {
				sendPlayerAction(minecraft, ServerboundPlayerActionPacket.Action.ABORT_DESTROY_BLOCK,
						cropPos, Direction.DOWN);
				rollbackDesync(minecraft, job, config, now, "rcharvest.message.break_failed");
				return;
			}

			job.miningProgress += job.matureState.getDestroyProgress(player, level, cropPos);
			job.miningTicks++;
			if (job.miningProgress >= 1.0F) {
				if (!sendPlayerAction(minecraft, ServerboundPlayerActionPacket.Action.STOP_DESTROY_BLOCK,
						cropPos, job.breakFace)) {
					rollbackDesync(minecraft, job, config, now, "rcharvest.message.break_failed");
					return;
				}

				player.swing(InteractionHand.MAIN_HAND);
				job.slowBreak = true;
				job.step = Step.WAIT_BREAK;
				job.deadlineTick = now + timeoutTicks(minecraft);
				job.nextActionTick = nextDelay(config);
				recordAction("break_finish", cropPos, player.inventory.selected);
			} else {
				// Vanilla's continueAttack swings on every continuing mining tick.
				player.swing(InteractionHand.MAIN_HAND);
			}

			return;
		}

		MultiPlayerGameModeAccessor accessor = (MultiPlayerGameModeAccessor) gameMode;
		if (!gameMode.isDestroying() || !cropPos.equals(accessor.rcharvest$getDestroyBlockPos())) {
			if (level.getBlockState(cropPos).isAir()) {
				job.slowBreak = true;
				job.step = Step.WAIT_BREAK;
				job.deadlineTick = now + 400L;
				job.nextActionTick = nextDelay(config);
			} else {
				job.failed = true;
				goRestoreOrFinish(minecraft, job, config, now);
			}
			return;
		}

		if (!withinReach(player, cropPos)) {
			gameMode.stopDestroyBlock();
			job.failed = true;
			goRestoreOrFinish(minecraft, job, config, now);
			return;
		}

		boolean continuing = gameMode.continueDestroyBlock(cropPos, job.breakFace);
		if (continuing) {
			// Matches vanilla continueAttack: a swing is sent for every continuing tick,
			// including the tick that sends STOP_DESTROY_BLOCK.
			player.swing(InteractionHand.MAIN_HAND);
		}

		if (level.getBlockState(cropPos).isAir()) {
			job.slowBreak = true;
			job.step = Step.WAIT_BREAK;
			job.deadlineTick = now + 400L;
			job.nextActionTick = nextDelay(config);
			recordAction("break_finish", cropPos, player.inventory.selected);
		}
	}

	private static void tickWaitBreak(Minecraft minecraft, HarvestJob job, RcHarvestConfig config, long now) {
		LocalPlayer player = minecraft.player;
		ClientLevel level = minecraft.level;
		if (player == null || level == null) {
			finishJob(minecraft, job, config, now);
			return;
		}

		if (now > job.deadlineTick) {
			if (job.desync) {
				rollbackDesync(minecraft, job, config, now, "rcharvest.message.break_failed");
			} else {
				job.failed = true;
				goRestoreOrFinish(minecraft, job, config, now);
			}
			return;
		}

		BlockPos cropPos = job.target.cropPos();

		if (!job.desync) {
			if (!job.breakAckReceived) {
				return;
			}

			BlockState current = level.getBlockState(cropPos);
			if (current.isAir()) {
				if (job.breakAckOk) {
					onBreakAccepted(job, config, now);
				} else {
					job.failed = true;
					goRestoreOrFinish(minecraft, job, config, now);
				}
				return;
			}

			if (!job.breakAckOk) {
				job.failed = true;
				goRestoreOrFinish(minecraft, job, config, now);
				return;
			}

			// A slow server can acknowledge the break before finishing its own delayed
			// destroy. Wait for the block update that removes the crop.
			if (!job.delayedBreakWait) {
				job.delayedBreakWait = true;
				job.deadlineTick = now + Math.max(40L, Math.min(600L, job.miningTicks * 2L + 20L));
			}
			return;
		}

		if (job.startAckReceived && job.slowBreak && !job.startAckOk) {
			rollbackDesync(minecraft, job, config, now, "rcharvest.message.break_failed");
			return;
		}

		if (!job.breakAckReceived) {
			return;
		}

		if (!job.breakAckOk) {
			rollbackDesync(minecraft, job, config, now, "rcharvest.message.break_failed");
			return;
		}

		BlockState serverState = job.serverStates.get(cropPos);
		if (serverState != null && serverState.isAir()) {
			onBreakAccepted(job, config, now);
			return;
		}

		if (job.slowBreak) {
			// STOP was acknowledged with a non-air state: the server is finishing the
			// destroy on a later tick. Wait for the masked block update that removes it.
			if (!job.delayedBreakWait) {
				job.delayedBreakWait = true;
				job.deadlineTick = now + Math.max(40L, Math.min(600L, job.miningTicks * 2L + 20L));
			}
			return;
		}

		// Instant break acknowledged without an air state: the server did not remove the crop.
		rollbackDesync(minecraft, job, config, now, "rcharvest.message.break_failed");
	}

	private static void onBreakAccepted(HarvestJob job, RcHarvestConfig config, long now) {
		job.breakAccepted = true;
		job.delayedBreakWait = false;
		job.deadlineTick = 0;
		if (job.desync) {
			// Breaking a crop also removes the upper half of a tall plant. Make sure the
			// server-state snapshot used for reconciliation reflects that even if no
			// separate update arrived for the upper position.
			for (Map.Entry<BlockPos, BlockState> entry : job.expectedStates.entrySet()) {
				if (entry.getValue().isAir()) {
					job.serverStates.putIfAbsent(entry.getKey(), Blocks.AIR.defaultBlockState());
				}
			}
		}

		job.step = Step.CHOOSE_SEED;
		job.nextActionTick = nextDelay(config);
	}

	private static void runChooseSeed(Minecraft minecraft, HarvestJob job, RcHarvestConfig config, long now) {
		LocalPlayer player = minecraft.player;
		MultiPlayerGameMode gameMode = minecraft.gameMode;
		ClientLevel level = minecraft.level;
		if (player == null || gameMode == null || level == null) {
			finishJob(minecraft, job, config, now);
			return;
		}

		HarvestTarget target = job.target;
		if (!withinReach(player, target.supportPos())) {
			if (job.desync) {
				reconcileDesyncNoReplant(minecraft, job, config, now);
			} else {
				job.failed = true;
				goRestoreOrFinish(minecraft, job, config, now);
			}
			return;
		}

		if (!job.desync && !level.getBlockState(target.cropPos()).isAir()) {
			job.failed = true;
			goRestoreOrFinish(minecraft, job, config, now);
			return;
		}

		SeedSource source = SeedSource.find(player, target.seed(), config.useOffhandSeeds);
		if (source == null) {
			if (config.replantFromDrops && target.allowDropReplant()) {
				job.step = Step.WAIT_DROPS;
				job.deadlineTick = now + config.dropWaitTicks;
				job.nextActionTick = now;
			} else {
				if (job.desync) {
					reconcileDesyncNoReplant(minecraft, job, config, now);
				} else {
					job.failed = true;
					goRestoreOrFinish(minecraft, job, config, now);
				}
			}
			return;
		}

		Inventory inventory = player.inventory;
		if (source.hand() == InteractionHand.MAIN_HAND) {
			if (inventory.getItem(source.hotbarSlot()).getItem() != target.seed()) {
				if (job.desync) {
					reconcileDesyncNoReplant(minecraft, job, config, now);
				} else {
					job.failed = true;
					goRestoreOrFinish(minecraft, job, config, now);
				}
				return;
			}

			if (source.hotbarSlot() != inventory.selected) {
				inventory.selected = source.hotbarSlot();
				job.modSelectedSlot = source.hotbarSlot();
				ensureCarried(gameMode);
				recordAction("switch_seed", target.cropPos(), source.hotbarSlot());
				job.nextActionTick = nextDelay(config);
				return;
			}
		} else if (player.getOffhandItem().getItem() != target.seed()) {
			if (job.desync) {
				reconcileDesyncNoReplant(minecraft, job, config, now);
			} else {
				job.failed = true;
				goRestoreOrFinish(minecraft, job, config, now);
			}
			return;
		}

		// Never send the seed use on the same tick as a carried-slot change.
		MultiPlayerGameModeAccessor accessor = (MultiPlayerGameModeAccessor) gameMode;
		if (inventory.selected != accessor.rcharvest$getCarriedIndex()) {
			ensureCarried(gameMode);
			recordAction("sync_slot", target.cropPos(), inventory.selected);
			job.nextActionTick = nextDelay(config);
			return;
		}

		BlockHitResult hitResult = new BlockHitResult(
				faceCenter(target.supportPos(), target.face()),
				target.face(),
				target.supportPos(),
				false
		);

		if (job.desync) {
			if (minecraft.getConnection() == null) {
				rollbackDesync(minecraft, job, config, now, "rcharvest.message.replant_failed");
				return;
			}

			job.useStartCropUpdates = updateCount(job, target.cropPos());
			minecraft.getConnection().send(new ServerboundUseItemOnPacket(source.hand(), hitResult));
			// Vanilla swings optimistically when the local use succeeds; we do the same for
			// the optimistic placement.
			player.swing(source.hand());
			job.step = Step.WAIT_REPLANT;
			job.deadlineTick = now + timeoutTicks(minecraft);
			job.nextActionTick = nextDelay(config);
			recordAction("use_seed", target.cropPos(), inventory.selected);
			return;
		}

		job.useStartCropUpdates = updateCount(job, target.cropPos());
		if (!useSeedSynced(player, gameMode, level, job, source, hitResult)) {
			job.failed = true;
			goRestoreOrFinish(minecraft, job, config, now);
			return;
		}

		job.step = Step.WAIT_REPLANT;
		job.deadlineTick = now + 400L;
		job.nextActionTick = nextDelay(config);
		recordAction("use_seed", target.cropPos(), inventory.selected);
	}

	/**
	 * Uses the seed through the normal vanilla client use-item-on path so the placement is
	 * predicted locally and the vanilla use packet is sent. Returns false when the local
	 * use failed.
	 */
	private static boolean useSeedSynced(
			LocalPlayer player,
			MultiPlayerGameMode gameMode,
			ClientLevel level,
			HarvestJob job,
			SeedSource source,
			BlockHitResult hitResult
	) {
		internalUse = true;
		InteractionResult result;
		try {
			result = gameMode.useItemOn(player, level, source.hand(), hitResult);
		} finally {
			internalUse = false;
		}

		if (!result.consumesAction()) {
			return false;
		}

		player.swing(source.hand());
		return !level.getBlockState(job.target.cropPos()).isAir();
	}

	private static void tickWaitDrops(Minecraft minecraft, HarvestJob job, RcHarvestConfig config, long now) {
		LocalPlayer player = minecraft.player;
		ClientLevel level = minecraft.level;
		if (player == null || level == null) {
			finishJob(minecraft, job, config, now);
			return;
		}

		if (now > job.deadlineTick) {
			if (job.desync) {
				reconcileDesyncNoReplant(minecraft, job, config, now);
			} else {
				job.failed = true;
				goRestoreOrFinish(minecraft, job, config, now);
			}
			return;
		}

		HarvestTarget target = job.target;
		if (!withinReach(player, target.supportPos())) {
			return;
		}

		if (!job.desync && !level.getBlockState(target.cropPos()).isAir()) {
			job.failed = true;
			goRestoreOrFinish(minecraft, job, config, now);
			return;
		}

		SeedSource source = SeedSource.find(player, target.seed(), config.useOffhandSeeds);
		if (source != null) {
			job.step = Step.CHOOSE_SEED;
			job.nextActionTick = nextDelay(config);
		}
	}

	private static void tickWaitReplant(Minecraft minecraft, HarvestJob job, RcHarvestConfig config, long now) {
		LocalPlayer player = minecraft.player;
		ClientLevel level = minecraft.level;
		if (player == null || level == null) {
			finishJob(minecraft, job, config, now);
			return;
		}

		if (now > job.deadlineTick) {
			if (job.desync) {
				rollbackDesync(minecraft, job, config, now, "rcharvest.message.replant_failed");
			} else {
				job.failed = true;
				goRestoreOrFinish(minecraft, job, config, now);
			}
			return;
		}

		BlockPos cropPos = job.target.cropPos();

		if (job.desync) {
			if (updateCount(job, cropPos) <= job.useStartCropUpdates) {
				return;
			}

			if (matchesServerExpected(job)) {
				finalizeDesync(job);
				afterReplantSuccess(minecraft, job, config, now);
			} else {
				rollbackDesync(minecraft, job, config, now, "rcharvest.message.replant_failed");
			}
			return;
		}

		if (updateCount(job, cropPos) <= job.useStartCropUpdates) {
			return;
		}

		BlockState serverState = job.serverStates.get(cropPos);
		BlockState expected = job.expectedStates.get(cropPos);
		if (serverState != null && serverState.equals(expected) && matchesServerExpected(job)) {
			afterReplantSuccess(minecraft, job, config, now);
		} else {
			job.failed = true;
			goRestoreOrFinish(minecraft, job, config, now);
		}
	}

	private static boolean matchesServerExpected(HarvestJob job) {
		BlockPos cropPos = job.target.cropPos();
		for (Map.Entry<BlockPos, BlockState> entry : job.expectedStates.entrySet()) {
			BlockState serverState = job.serverStates.get(entry.getKey());
			if (serverState == null) {
				// A server update for the crop position always arrives; an update for a
				// secondary position (for example the upper half of a tall plant) may be
				// folded into the lower block update, in which case the expected state is
				// already correct.
				if (entry.getKey().equals(cropPos)) {
					return false;
				}
				continue;
			}

			if (!serverState.equals(entry.getValue())) {
				return false;
			}
		}

		return true;
	}

	private static void finalizeDesync(HarvestJob job) {
		ClientLevel level = trackedLevel;
		if (level != null) {
			for (Map.Entry<BlockPos, BlockState> entry : job.expectedStates.entrySet()) {
				BlockState serverState = job.serverStates.get(entry.getKey());
				if (serverState != null && !level.getBlockState(entry.getKey()).equals(serverState)) {
					level.setBlock(entry.getKey(), serverState, 19);
				}
			}
		}

		job.masking = false;
	}

	/**
	 * Applies the authoritative server state (or the state before the optimistic change)
	 * and stops masking. Used for failures and cleanup.
	 */
	private static void applyAuthoritativeState(HarvestJob job, boolean forceAirFallback) {
		ClientLevel level = trackedLevel;
		if (level != null) {
			for (Map.Entry<BlockPos, BlockState> entry : job.expectedStates.entrySet()) {
				BlockPos pos = entry.getKey();
				BlockState fallback = forceAirFallback
						? Blocks.AIR.defaultBlockState()
						: job.originalStates.containsKey(pos)
								? job.originalStates.get(pos)
								: entry.getValue();
				BlockState targetState = job.serverStates.containsKey(pos)
						? job.serverStates.get(pos)
						: fallback;
				if (!level.getBlockState(pos).equals(targetState)) {
					level.setBlock(pos, targetState, 19);
				}
			}
		}

		job.masking = false;
	}

	private static void reconcileDesyncToServer(HarvestJob job, boolean forceAirFallback) {
		applyAuthoritativeState(job, forceAirFallback || job.breakAccepted);
	}

	private static void reconcileDesyncNoReplant(
			Minecraft minecraft,
			HarvestJob job,
			RcHarvestConfig config,
			long now
	) {
		applyAuthoritativeState(job, job.breakAccepted);
		job.failed = true;
		goRestoreOrFinish(minecraft, job, config, now);
	}

	private static void rollbackDesync(
			Minecraft minecraft,
			HarvestJob job,
			RcHarvestConfig config,
			long now,
			String messageKey
	) {
		applyAuthoritativeState(job, job.breakAccepted);
		rollbackCount++;
		if (config.showActionBarMessages && minecraft.player != null) {
			minecraft.player.displayClientMessage(
					new TranslatableComponent(messageKey).withStyle(ChatFormatting.RED),
					true
			);
		}

		job.failed = true;
		goRestoreOrFinish(minecraft, job, config, now);
	}

	private static void afterReplantSuccess(
			Minecraft minecraft,
			HarvestJob job,
			RcHarvestConfig config,
			long now
	) {
		if (needsSlotRestore(minecraft, job)) {
			job.step = Step.RESTORE_SLOT;
			job.nextActionTick = nextDelay(config);
		} else {
			finishJob(minecraft, job, config, now);
		}
	}

	private static void goRestoreOrFinish(
			Minecraft minecraft,
			HarvestJob job,
			RcHarvestConfig config,
			long now
	) {
		if (needsSlotRestore(minecraft, job)) {
			job.step = Step.RESTORE_SLOT;
			job.nextActionTick = nextDelay(config);
		} else {
			finishJob(minecraft, job, config, now);
		}
	}

	private static void syncPlayerSlotChoice(LocalPlayer player, HarvestJob job) {
		int selected = player.inventory.selected;
		if (selected != job.originalSlot && selected != job.modSelectedSlot) {
			// The player deliberately picked another slot while the harvest was running.
			// Treat that as the slot to return to once the mod is done with temporary
			// tool or seed switches.
			job.originalSlot = selected;
			job.modSelectedSlot = selected;
		}
	}

	private static boolean shouldRestoreSlot(LocalPlayer player, HarvestJob job) {
		int selected = player.inventory.selected;
		// Only restore the slot the mod left selected. If the player deliberately picked
		// another slot in the meantime, their choice wins.
		return selected != job.originalSlot && selected == job.modSelectedSlot;
	}

	private static boolean needsSlotRestore(Minecraft minecraft, HarvestJob job) {
		return minecraft.player != null && shouldRestoreSlot(minecraft.player, job);
	}

	private static void runRestoreSlot(Minecraft minecraft, HarvestJob job, RcHarvestConfig config, long now) {
		LocalPlayer player = minecraft.player;
		MultiPlayerGameMode gameMode = minecraft.gameMode;
		if (player != null && gameMode != null && shouldRestoreSlot(player, job)) {
			player.inventory.selected = job.originalSlot;
			ensureCarried(gameMode);
			recordAction("restore_slot", job.target.cropPos(), job.originalSlot);
		}

		finishJob(minecraft, job, config, now);
	}

	private static void finishJob(Minecraft minecraft, HarvestJob job, RcHarvestConfig config, long now) {
		if (job.desync && job.masking) {
			// Safety net: never leave a masked position behind if a job ends unexpectedly.
			applyAuthoritativeState(job, job.breakAccepted);
		}

		job.finished = true;
		if (active == job) {
			active = null;
		}

		nextJobStartTick = nextDelay(config);
	}

	private static long nextDelay(RcHarvestConfig config) {
		int interval = Math.max(1, Math.min(10, config.actionIntervalTicks));
		int jitter = Math.max(0, Math.min(5, config.timingJitterTicks));
		int extra = jitter > 0 ? RANDOM.nextInt(jitter + 1) : 0;
		return tickCounter + interval + extra;
	}

	private static void ensureCarried(MultiPlayerGameMode gameMode) {
		((MultiPlayerGameModeAccessor) gameMode).rcharvest$ensureHasSentCarriedItem();
	}

	private static boolean sendPlayerAction(
			Minecraft minecraft,
			ServerboundPlayerActionPacket.Action action,
			BlockPos pos,
			Direction direction
	) {
		if (minecraft.getConnection() == null) {
			return false;
		}

		minecraft.getConnection().send(new ServerboundPlayerActionPacket(action, pos, direction));
		return true;
	}

	private static int updateCount(HarvestJob job, BlockPos pos) {
		Integer count = job.serverUpdateCounts.get(pos);
		return count == null ? 0 : count.intValue();
	}

	private static void processProbes(Minecraft minecraft, RcHarvestConfig config, long now) {
		if (!config.deferToServerHarvestMods) {
			PROBES.clear();
			return;
		}

		ClientLevel level = minecraft.level;
		LocalPlayer player = minecraft.player;
		MultiPlayerGameMode gameMode = minecraft.gameMode;
		if (level == null || player == null || gameMode == null) {
			PROBES.clear();
			return;
		}

		List<Probe> fallbacks = null;

		for (int i = 0; i < PROBES.size(); i++) {
			Probe probe = PROBES.get(i);
			BlockState currentState = level.getBlockState(probe.target.cropPos());

			if (!currentState.equals(probe.matureState)) {
				if (currentState.getBlock() == probe.matureState.getBlock()) {
					// The server reset the crop to its replanted state in response to the
					// forwarded use: a server-side right-click-harvest mod handled it.
					serverHarvestPresent = true;
					PROBES.clear();
					return;
				}

				// The crop is gone or was replaced by something unrelated. Nothing to replant.
				PROBES.remove(i--);
				continue;
			}

			if (serverHarvestPresent) {
				PROBES.clear();
				return;
			}

			Block block = probe.matureState.getBlock();
			if (now < probe.deadlineTick && !SERVER_HARVEST_ABSENT.contains(block)) {
				continue;
			}

			// No server-side harvest mod answered: remember that for this crop block and
			// queue the client-side harvest after all.
			SERVER_HARVEST_ABSENT.add(block);
			PROBES.remove(i--);
			if (fallbacks == null) {
				fallbacks = new ArrayList<Probe>();
			}
			fallbacks.add(probe);
		}

		if (fallbacks != null) {
			for (Probe probe : fallbacks) {
				if (player.isSpectator() || gameMode.getPlayerMode() == GameType.SPECTATOR) {
					break;
				}

				BlockState matureState = level.getBlockState(probe.target.cropPos());
				if (!matureState.equals(probe.matureState)) {
					continue;
				}

				beginHarvest(
						minecraft,
						gameMode,
						player,
						probe.hand,
						probe.target,
						probe.matureState,
						probe.hitFace
				);
			}
		}
	}

	/**
	 * Right Click Harvest's block tags are part of its server-side data pack, so they are
	 * synced to every client even when the client does not have the mod installed. Seeing
	 * those tags lets us defer to a server running it from the very first click, without
	 * spending a probe click or depending on the held item passing its config checks.
	 */
	private static void refreshServerHarvestDetection() {
		if (serverHarvestPresent || !RcHarvestConfig.get().deferToServerHarvestMods) {
			return;
		}

		Map<ResourceLocation, Tag<Block>> tags = blockTags();
		if (tags == null) {
			return;
		}

		boolean detected = false;
		for (ResourceLocation id : tags.keySet()) {
			if (!"rightclickharvest".equals(id.getNamespace())) {
				continue;
			}

			String path = id.getPath();
			if (path.equals("blacklist")
					|| path.equals("hoe_never_required")
					|| path.equals("radius_harvest_blacklist")) {
				detected = true;
				break;
			}
		}

		if (detected) {
			serverHarvestPresent = true;
			PROBES.clear();
		}
	}

	private static Map<ResourceLocation, Tag<Block>> blockTags() {
		ClientPacketListener connection = Minecraft.getInstance().getConnection();
		if (connection == null || connection.getTags() == null) {
			return null;
		}

		TagCollection<Block> blocks = connection.getTags().getBlocks();
		return blocks == null ? null : blocks.getAllTags();
	}

	private static boolean isBlacklisted(Block block) {
		ClientPacketListener connection = Minecraft.getInstance().getConnection();
		if (connection == null || connection.getTags() == null) {
			return false;
		}

		TagCollection<Block> blocks = connection.getTags().getBlocks();
		if (blocks == null) {
			return false;
		}

		Tag<Block> blacklist = blocks.getTagOrEmpty(RCH_BLACKLIST_ID);
		return blacklist != null && blacklist.contains(block);
	}

	private static boolean hasProbeAt(BlockPos cropPos) {
		for (Probe probe : PROBES) {
			if (probe.target.cropPos().equals(cropPos)) {
				return true;
			}
		}

		return false;
	}

	/**
	 * Sends an ordinary use-block packet aimed at the crop, but with its face pointing
	 * into the crop's support block and its hit location on that face plane. Server-side
	 * right-click-harvest mods only look at the target position, while a vanilla server
	 * cannot place the held item against a face whose neighbouring cell is occupied by the
	 * support block.
	 */
	private static void sendProbe(
			Minecraft minecraft,
			MultiPlayerGameMode gameMode,
			LocalPlayer player,
			InteractionHand hand,
			HarvestTarget target
	) {
		Direction safeFace = target.face().getOpposite();
		BlockHitResult probeHit = new BlockHitResult(
				faceCenter(target.cropPos(), safeFace),
				safeFace,
				target.cropPos(),
				false
		);

		ensureCarried(gameMode);
		if (minecraft.getConnection() != null) {
			minecraft.getConnection().send(new ServerboundUseItemOnPacket(hand, probeHit));
		}

		// The probe's local use fails (it cannot place against the support block), so a
		// vanilla client would not swing here either.
		lastProbeHit = probeHit;
		recordAction("probe", target.cropPos(), player.inventory.selected);
	}

	private static int probeTimeoutTicks(Minecraft minecraft) {
		int latency = 0;
		if (minecraft.getConnection() != null && minecraft.player != null) {
			PlayerInfo info = minecraft.getConnection().getPlayerInfo(minecraft.player.getUUID());
			if (info != null) {
				latency = Math.max(0, info.getLatency());
			}
		}

		return Math.max(3, Math.min(40, 3 + (latency + 49) / 50));
	}

	private static int timeoutTicks(Minecraft minecraft) {
		int latency = 0;
		if (minecraft.getConnection() != null && minecraft.player != null) {
			PlayerInfo info = minecraft.getConnection().getPlayerInfo(minecraft.player.getUUID());
			if (info != null) {
				latency = Math.max(0, info.getLatency());
			}
		}

		return Math.max(20, Math.min(200, 20 + (latency / 50) * 2));
	}

	/**
	 * Called for chat messages. Right Click Harvest's optional "hoe required" hint
	 * reveals a server-side instance even when it refused the probe harvest.
	 */
	public static void onSystemMessage(Component message) {
		if (message == null || serverHarvestPresent || !RcHarvestConfig.get().deferToServerHarvestMods) {
			return;
		}

		if (containsTranslationKey(message, RCH_HOE_HINT_KEY)) {
			serverHarvestPresent = true;
			PROBES.clear();
		}
	}

	private static boolean containsTranslationKey(Component component, String key) {
		if (component instanceof TranslatableComponent
				&& key.equals(((TranslatableComponent) component).getKey())) {
			return true;
		}

		for (Component sibling : component.getSiblings()) {
			if (containsTranslationKey(sibling, key)) {
				return true;
			}
		}

		return false;
	}

	private static boolean hasTransientPending() {
		// Probes are deliberately not included: another click on the probed crop is
		// swallowed by the existing probe, while clicks elsewhere can still be handled
		// normally. Once a probe falls back to a harvest, the queued job holds the
		// right-click delay so an auto-repeat cannot fire a stray use.
		return active != null || !QUEUE.isEmpty();
	}

	/**
	 * Called at the head of {@code ClientLevel.setKnownState}. While a desync job is
	 * active or queued, server block updates for its positions are recorded and masked so
	 * the optimistic client view does not flicker; other updates are recorded for the
	 * active job so seed placement can be verified.
	 *
	 * @return true when the update was masked and must not be applied to the level
	 */
	public static boolean onServerBlockUpdate(ClientLevel level, BlockPos pos, BlockState state) {
		if (level != trackedLevel) {
			return false;
		}

		boolean masked = false;
		if (active != null) {
			if (active.desync && active.masking && active.tracks(pos)) {
				recordServerUpdate(active, pos, state);
				masked = true;
			} else if (active.tracks(pos)) {
				active.serverStates.put(pos, state);
				active.serverUpdateCounts.merge(pos, 1, Integer::sum);
				active.serverUpdates++;
			}
		}

		for (HarvestJob job : QUEUE) {
			if (job.desync && job.masking && job.tracks(pos)) {
				recordServerUpdate(job, pos, state);
				masked = true;
			} else if (job.tracks(pos)) {
				job.serverStates.put(pos, state);
				job.serverUpdateCounts.merge(pos, 1, Integer::sum);
				job.serverUpdates++;
			}
		}

		return masked;
	}

	private static void recordServerUpdate(HarvestJob job, BlockPos pos, BlockState state) {
		job.serverStates.put(pos, state);
		job.serverUpdateCounts.merge(pos, 1, Integer::sum);
		job.serverUpdates++;
	}

	/**
	 * Whether a server block-destruction progress packet for {@code pos} belongs to a
	 * desync job and should be suppressed so its crack overlay does not appear on the
	 * optimistically updated client block.
	 */
	public static boolean shouldMaskBlockDestruction(BlockPos pos) {
		if (active != null && active.desync && active.masking && active.tracks(pos)) {
			return true;
		}

		for (HarvestJob job : QUEUE) {
			if (job.desync && job.masking && job.tracks(pos)) {
				return true;
			}
		}

		return false;
	}

	/**
	 * Called at the tail of {@code MultiPlayerGameMode.handleBlockBreakAck}. The block
	 * state now reflects what the server actually accepted (or rolled back).
	 */
	public static void onBlockBreakAck(
			ClientLevel level,
			BlockPos pos,
			BlockState ackedState,
			ServerboundPlayerActionPacket.Action action,
			boolean allGood
	) {
		if (level != trackedLevel) {
			return;
		}

		if (active != null && active.target.cropPos().equals(pos)) {
			if (active.desync) {
				if (active.step == Step.MINING || active.step == Step.WAIT_BREAK) {
					if (active.tracks(pos)) {
						active.serverStates.put(pos, ackedState);
					}

					if (action == ServerboundPlayerActionPacket.Action.START_DESTROY_BLOCK) {
						active.startAckReceived = true;
						active.startAckOk = allGood;
						if (!active.slowBreak) {
							active.breakAckReceived = true;
							active.breakAckOk = allGood;
							active.breakAckState = ackedState;
							active.breakAckAction = action;
						}
					} else if (action == ServerboundPlayerActionPacket.Action.STOP_DESTROY_BLOCK) {
						active.breakAckReceived = true;
						active.breakAckOk = allGood;
						active.breakAckState = ackedState;
						active.breakAckAction = action;
					}
				}
			} else if (active.step == Step.WAIT_BREAK) {
				active.breakAckReceived = true;
				active.breakAckOk = allGood;
				active.breakAckState = ackedState;
				active.breakAckAction = action;
			}
		}

		for (HarvestJob job : QUEUE) {
			if (job.desync && job.masking && job.tracks(pos)) {
				job.serverStates.put(pos, ackedState);
			}
		}
	}

	public static boolean hasPendingWork() {
		return active != null || !QUEUE.isEmpty() || !PROBES.isEmpty();
	}

	/**
	 * Whether the controller is currently driving a slow block break (cocoa and other
	 * non-instant crops).
	 */
	public static boolean isMining() {
		return active != null && active.step == Step.MINING;
	}

	/**
	 * Whether a server-side right-click-harvest mod has been detected in this session.
	 */
	public static boolean hasDetectedServerHarvest() {
		return serverHarvestPresent;
	}

	public static List<ActionRecord> actionHistory() {
		return Collections.unmodifiableList(new ArrayList<ActionRecord>(ACTION_HISTORY));
	}

	public static void clearActionHistory() {
		ACTION_HISTORY.clear();
	}

	public static int rollbackCount() {
		return rollbackCount;
	}

	public static BlockHitResult lastProbeHit() {
		return lastProbeHit;
	}

	private static void recordAction(String action, BlockPos pos, int slot) {
		if (ACTION_HISTORY.size() >= MAX_ACTION_HISTORY) {
			ACTION_HISTORY.remove(0);
		}

		ACTION_HISTORY.add(new ActionRecord(tickCounter, action, pos.immutable(), slot));
	}

	public static void clear() {
		Minecraft minecraft = Minecraft.getInstance();
		abortAll(minecraft, true);
		clearState();
		ACTION_HISTORY.clear();
		rollbackCount = 0;
		lastProbeHit = null;
		trackedLevel = null;
	}

	private static void abortAll(Minecraft minecraft, boolean reconcileClient) {
		List<HarvestJob> jobs = new ArrayList<HarvestJob>();
		if (active != null) {
			jobs.add(active);
		}
		jobs.addAll(QUEUE);

		LocalPlayer player = minecraft.player;
		MultiPlayerGameMode gameMode = minecraft.gameMode;
		if (reconcileClient && player != null && gameMode != null) {
			for (HarvestJob job : jobs) {
				if (job.desync && job.masking) {
					applyAuthoritativeState(job, job.breakAccepted);
				}
			}

			if (!jobs.isEmpty()) {
				HarvestJob first = jobs.get(0);
				if (shouldRestoreSlot(player, first)) {
					player.inventory.selected = first.originalSlot;
					if (minecraft.getConnection() != null) {
						ensureCarried(gameMode);
					}
				}
			}
		}

		if (gameMode != null && player != null && gameMode.isDestroying()) {
			MultiPlayerGameModeAccessor accessor = (MultiPlayerGameModeAccessor) gameMode;
			for (HarvestJob job : jobs) {
				if (!job.desync && job.step == Step.MINING
						&& job.target.cropPos().equals(accessor.rcharvest$getDestroyBlockPos())) {
					gameMode.stopDestroyBlock();
					break;
				}
			}
		}

		for (HarvestJob job : jobs) {
			job.masking = false;
			job.finished = true;
		}

		QUEUE.clear();
		active = null;
		PROBES.clear();
	}

	private static void syncLevel(ClientLevel level) {
		if (trackedLevel != level) {
			Minecraft minecraft = Minecraft.getInstance();
			abortAll(minecraft, false);
			clearState();
			trackedLevel = level;
		}
	}

	private static void clearState() {
		QUEUE.clear();
		active = null;
		PROBES.clear();
		SERVER_HARVEST_ABSENT.clear();
		serverHarvestPresent = false;
		nextJobStartTick = 0;
		internalUse = false;
	}

	/**
	 * Matches the server's maximum interaction distance: the eye must be within six
	 * blocks of the block centre. Older Minecraft versions have no reusable client
	 * reach helper, so the same distance check is done directly.
	 */
	private static boolean withinReach(Player player, BlockPos pos) {
		return player.getEyePosition(1.0F).distanceToSqr(Vec3.atCenterOf(pos)) <= 36.0;
	}

	private static Vec3 faceCenter(BlockPos blockPos, Direction face) {
		return new Vec3(
				blockPos.getX() + 0.5 + face.getStepX() * 0.5,
				blockPos.getY() + 0.5 + face.getStepY() * 0.5,
				blockPos.getZ() + 0.5 + face.getStepZ() * 0.5
		);
	}
}
