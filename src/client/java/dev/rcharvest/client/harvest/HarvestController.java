package dev.rcharvest.client.harvest;

import dev.rcharvest.client.RcHarvestConfig;
import dev.rcharvest.client.mixin.ClientLevelAccessor;
import dev.rcharvest.client.mixin.MinecraftAccessor;
import dev.rcharvest.client.mixin.MultiPlayerGameModeAccessor;
import java.util.ArrayList;
import java.util.Collections;
import java.util.IdentityHashMap;
import java.util.List;
import java.util.Set;
import net.minecraft.client.Minecraft;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.client.multiplayer.MultiPlayerGameMode;
import net.minecraft.client.multiplayer.PlayerInfo;
import net.minecraft.client.multiplayer.prediction.BlockStatePredictionHandler;
import net.minecraft.client.player.LocalPlayer;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.core.registries.Registries;
import net.minecraft.network.chat.Component;
import net.minecraft.network.chat.contents.TranslatableContents;
import net.minecraft.network.protocol.game.ServerboundUseItemOnPacket;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.tags.TagKey;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.InteractionResult;
import net.minecraft.world.entity.player.Inventory;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.item.Item;
import net.minecraft.world.level.GameType;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.phys.BlockHitResult;
import net.minecraft.world.phys.Vec3;
import org.jetbrains.annotations.Nullable;

/**
 * Drives the whole harvest from one use press:
 *
 * <ol>
 *     <li>Break the mature crop using the normal destroy-block path (instant for most crops,
 *         a short vanilla mining sequence for blocks such as cocoa).</li>
 *     <li>Wait until the server acknowledges the prediction sequence that removed the crop.
 *         If the server rejected the break, the crop is still there and nothing is replanted.
 *         A slow server may finish a delayed destroy shortly after the acknowledgement, so
 *         the controller briefly waits for that block update before giving up.</li>
 *     <li>Use the seed on the crop's support block with a normal use-item-on packet while
 *         temporarily selecting the seed's hotbar slot, then restore the player's slot.</li>
 * </ol>
 *
 * <p>Server-side right-click-harvest compatibility: while it is unknown whether the server
 * already runs a mod that harvests crops from a normal use packet (such as Right Click
 * Harvest), the first click on a crop those mods handle turns into a safe probe use packet
 * aimed at the crop. If the server turns the crop into its replanted state, the server mod
 * is marked present and every compatible crop is left to it from then on. If nothing
 * happens, the block is remembered as not handled by the server and the client harvest is
 * carried out instead.</p>
 *
 * <p>All actions run on the client thread and only produce vanilla packets.</p>
 */
public final class HarvestController {
	private static final String RCH_HOE_HINT_KEY = "text.rightclickharvest.use_a_hoe_warning";
	private static final TagKey<Block> RCH_BLACKLIST = TagKey.create(
			Registries.BLOCK, new ResourceLocation("rightclickharvest", "blacklist"));

	private static final List<PendingHarvest> PENDING = new ArrayList<>();
	private static final List<Probe> PROBES = new ArrayList<>();
	private static final Set<Block> SERVER_HARVEST_ABSENT = Collections.newSetFromMap(new IdentityHashMap<>());

	private static boolean internalUse;
	private static boolean capturingBreakSequence;
	private static int capturedSequence = -1;
	private static @Nullable ClientLevel trackedLevel;
	private static boolean serverHarvestPresent;
	private static long tickCounter;

	private HarvestController() {
	}

	private enum State {
		MINING,
		AWAITING_ACK,
		AWAITING_SERVER_BREAK,
		READY,
		WAITING_DROPS
	}

	private static final class PendingHarvest {
		final HarvestTarget target;
		final BlockState brokenState;
		State state;
		Direction breakFace = Direction.UP;
		int breakSequence = -1;
		boolean trackReplant;
		int toolSlot = -1;
		int previousSlot = -1;
		long startTick;
		long deadlineTick;

		PendingHarvest(HarvestTarget target, BlockState brokenState, State state) {
			this.target = target;
			this.brokenState = brokenState;
			this.state = state;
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
		refreshServerHarvestDetection(minecraft.level);

		RcHarvestConfig config = RcHarvestConfig.get();
		if (!config.enabled || gameMode.isDestroying()) {
			return false;
		}

		if (config.sneakToBypass && player.isSecondaryUseActive()) {
			return false;
		}

		if (player.isSpectator() || gameMode.getPlayerMode() == GameType.SPECTATOR) {
			return false;
		}

		BlockPos clickedPos = hitResult.getBlockPos();
		BlockState clickedState = minecraft.level.getBlockState(clickedPos);
		if (clickedState.is(RCH_BLACKLIST)) {
			// Right Click Harvest's blacklist tag is synced from servers running it (or
			// providing the tag); respect it and leave those blocks to vanilla.
			return false;
		}

		HarvestTarget target = CropRules.findTarget(minecraft.level, player, clickedPos, clickedState);
		if (target == null) {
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
					return beginHarvest(
							minecraft,
							gameMode,
							player,
							hand,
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

		return beginHarvest(
				minecraft,
				gameMode,
				player,
				hand,
				target,
				minecraft.level.getBlockState(target.cropPos()),
				hitResult.getDirection()
		);
	}

	/**
	 * Starts the client-side harvest (break, prediction tracking and later replant) for a
	 * validated crop and click.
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
		ClientLevel level = minecraft.level;
		if (level == null) {
			return false;
		}

		RcHarvestConfig config = RcHarvestConfig.get();
		if (!config.enabled || gameMode.isDestroying()) {
			return false;
		}

		if (config.sneakToBypass && player.isSecondaryUseActive()) {
			return false;
		}

		if (player.isSpectator() || gameMode.getPlayerMode() == GameType.SPECTATOR) {
			return false;
		}

		if (!level.getBlockState(target.cropPos()).equals(brokenState)) {
			return false;
		}

		if (!withinReach(player, target.cropPos())
				|| !withinReach(player, target.supportPos())
				|| !level.getWorldBorder().isWithinBounds(target.cropPos())) {
			return false;
		}

		SeedSource seed = SeedSource.find(player, target.seed());
		boolean canDropReplant = config.replantFromDrops && target.allowDropReplant();
		if (seed == null && target.seedRequired()) {
			return false;
		}

		boolean trackReplant = seed != null || canDropReplant;
		Inventory inventory = player.getInventory();
		int previousSlot = inventory.selected;
		int toolSlot = config.preferFortuneTool
				? FortuneTools.findBetterSlot(player, previousSlot)
				: -1;
		if (toolSlot >= 0) {
			inventory.selected = toolSlot;
			((MultiPlayerGameModeAccessor) gameMode).rcharvest$ensureHasSentCarriedItem();
		}

		int sequence = Integer.MIN_VALUE;
		boolean instant = false;
		try {
			sequence = destroy(gameMode, target.cropPos(), breakFace);
			instant = sequence != Integer.MIN_VALUE && level.getBlockState(target.cropPos()).isAir();
		} finally {
			if (sequence == Integer.MIN_VALUE || level.getBlockState(target.cropPos()).isAir()) {
				// Instant breaks (and refused attempts) restore the slot right away. Slow
				// breaks keep the tool selected until the mining loop finishes so vanilla's
				// same-target check keeps matching the item that started the break.
				restoreSwitchedSlot(gameMode, inventory, toolSlot, previousSlot);
			}
		}

		if (sequence == Integer.MIN_VALUE) {
			// The destroy attempt was refused (for example by adventure-mode rules),
			// so leave the click to vanilla.
			return false;
		}

		player.swing(hand);

		if (instant) {
			if (trackReplant && sequence >= 0) {
				PendingHarvest pending = new PendingHarvest(target, brokenState, State.AWAITING_ACK);
				pending.breakSequence = sequence;
				pending.startTick = tickCounter;
				pending.deadlineTick = tickCounter + Math.max(100L, config.dropWaitTicks * 2L);
				PENDING.add(pending);
			}
		} else {
			// Non-instant block such as cocoa: keep using the vanilla mining loop.
			PendingHarvest pending = new PendingHarvest(target, brokenState, State.MINING);
			pending.breakFace = breakFace;
			pending.trackReplant = trackReplant;
			pending.toolSlot = toolSlot;
			pending.previousSlot = previousSlot;
			pending.startTick = tickCounter;
			pending.deadlineTick = tickCounter + 1200L;
			PENDING.add(pending);
		}

		return true;
	}

	private static void restoreSwitchedSlot(
			MultiPlayerGameMode gameMode,
			Inventory inventory,
			int toolSlot,
			int previousSlot
	) {
		if (toolSlot >= 0) {
			inventory.selected = previousSlot;
			((MultiPlayerGameModeAccessor) gameMode).rcharvest$ensureHasSentCarriedItem();
		}
	}

	/**
	 * Restores the slot selected before a slow break if the tool is still the active
	 * slot. If the player deliberately picked another slot in the meantime, their choice
	 * is left alone.
	 */
	private static void restoreMiningSlot(MultiPlayerGameMode gameMode, Inventory inventory, PendingHarvest pending) {
		if (pending.toolSlot >= 0) {
			if (inventory.selected == pending.toolSlot) {
				inventory.selected = pending.previousSlot;
				((MultiPlayerGameModeAccessor) gameMode).rcharvest$ensureHasSentCarriedItem();
			}

			pending.toolSlot = -1;
		}
	}

	private static void restoreMiningSlots(Minecraft minecraft) {
		if (minecraft.player == null || minecraft.gameMode == null) {
			return;
		}

		Inventory inventory = minecraft.player.getInventory();
		for (PendingHarvest pending : PENDING) {
			restoreMiningSlot(minecraft.gameMode, inventory, pending);
		}
	}

	/**
	 * Called from the client tick. Drives pending mining, resolves server-compatibility
	 * probes and performs at most one replant per tick so rapid harvesting stays orderly
	 * and packet-friendly.
	 */
	public static void tick(Minecraft minecraft) {
		tickCounter++;

		if (minecraft.level == null || minecraft.player == null || minecraft.gameMode == null) {
			clearState();
			trackedLevel = null;
			return;
		}

		if (trackedLevel != minecraft.level) {
			restoreMiningSlots(minecraft);
			clearState();
			trackedLevel = minecraft.level;
			refreshServerHarvestDetection(minecraft.level);
			return;
		}

		if (PENDING.isEmpty() && PROBES.isEmpty()) {
			return;
		}

		if (minecraft.player.isSpectator() || minecraft.gameMode.getPlayerMode() == GameType.SPECTATOR) {
			restoreMiningSlots(minecraft);
			PENDING.clear();
			PROBES.clear();
			return;
		}

		RcHarvestConfig config = RcHarvestConfig.get();
		MultiPlayerGameMode gameMode = minecraft.gameMode;
		MultiPlayerGameModeAccessor accessor = (MultiPlayerGameModeAccessor) gameMode;
		Inventory inventory = minecraft.player.getInventory();
		long now = tickCounter;

		if (!PROBES.isEmpty()) {
			processProbes(minecraft, config, now);
		}

		for (int i = 0; i < PENDING.size(); i++) {
			PendingHarvest pending = PENDING.get(i);
			HarvestTarget target = pending.target;

			if (now > pending.deadlineTick) {
				if (pending.state == State.MINING) {
					if (gameMode.isDestroying()
							&& target.cropPos().equals(accessor.rcharvest$getDestroyBlockPos())) {
						gameMode.stopDestroyBlock();
					}

					restoreMiningSlot(gameMode, inventory, pending);
				}

				PENDING.remove(i--);
				continue;
			}

			if (pending.state == State.MINING) {
				if (minecraft.level.getBlockState(target.cropPos()).isAir()
						|| !gameMode.isDestroying()
						|| !target.cropPos().equals(accessor.rcharvest$getDestroyBlockPos())) {
					restoreMiningSlot(gameMode, inventory, pending);
					PENDING.remove(i--);
					continue;
				}

				if (!withinReach(minecraft.player, target.cropPos())) {
					gameMode.stopDestroyBlock();
					restoreMiningSlot(gameMode, inventory, pending);
					PENDING.remove(i--);
					continue;
				}

				int sequence = continueDestroy(gameMode, target.cropPos(), pending.breakFace);
				if (minecraft.level.getBlockState(target.cropPos()).isAir()) {
					restoreMiningSlot(gameMode, inventory, pending);
					if (pending.trackReplant && sequence >= 0) {
						pending.state = State.AWAITING_ACK;
						pending.breakSequence = sequence;
						pending.deadlineTick = now + Math.max(100L, config.dropWaitTicks * 2L);
					} else {
						PENDING.remove(i--);
					}
				}

				continue;
			}

			if (pending.state == State.AWAITING_ACK) {
				continue;
			}

			if (pending.state == State.AWAITING_SERVER_BREAK) {
				// A slow server can acknowledge STOP_DESTROY_BLOCK before it has
				// finished its own delayed destroy. Wait for the block update that
				// removes the crop, then replant as usual.
				BlockState currentState = minecraft.level.getBlockState(target.cropPos());
				if (currentState.isAir()) {
					pending.state = State.READY;
					pending.deadlineTick = now + Math.max(40L, config.dropWaitTicks);
				} else if (!currentState.is(pending.brokenState.getBlock())) {
					PENDING.remove(i--);
				}

				continue;
			}

			if (!minecraft.level.getBlockState(target.cropPos()).isAir()) {
				PENDING.remove(i--);
				continue;
			}

			SeedSource seed = SeedSource.find(minecraft.player, target.seed());

			if (pending.state == State.WAITING_DROPS) {
				if (seed == null) {
					continue;
				}

				if (!withinReach(minecraft.player, target.supportPos())) {
					continue;
				}

				if (replant(minecraft, target, seed)) {
					PENDING.remove(i--);
					break;
				}

				PENDING.remove(i--);
				continue;
			}

			if (seed == null) {
				if (config.replantFromDrops && target.allowDropReplant()) {
					pending.state = State.WAITING_DROPS;
					pending.deadlineTick = now + config.dropWaitTicks;
				} else {
					PENDING.remove(i--);
				}

				continue;
			}

			if (!withinReach(minecraft.player, target.supportPos())) {
				continue;
			}

			if (replant(minecraft, target, seed)) {
				PENDING.remove(i--);
				break;
			}

			PENDING.remove(i--);
		}

		if (hasTransientPending()) {
			// A non-instant harvest (cocoa) can finish mining after the right-click
			// delay has elapsed. Hold the vanilla auto-repeat delay until the replant
			// has been sent so holding the button does not trigger a stray use.
			MinecraftAccessor minecraftAccessor = (MinecraftAccessor) minecraft;
			minecraftAccessor.rcharvest$setRightClickDelay(Math.max(minecraftAccessor.rcharvest$getRightClickDelay(), 4));
		}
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
			// carry out the harvest on the client after all.
			SERVER_HARVEST_ABSENT.add(block);
			PROBES.remove(i--);
			if (fallbacks == null) {
				fallbacks = new ArrayList<>();
			}
			fallbacks.add(probe);
		}

		if (fallbacks != null) {
			for (Probe probe : fallbacks) {
				if (player.isSpectator() || gameMode.getPlayerMode() == GameType.SPECTATOR) {
					break;
				}

				beginHarvest(minecraft, gameMode, player, probe.hand, probe.target, probe.matureState, probe.hitFace);
			}
		}
	}

	/**
	 * Right Click Harvest's block tags are part of its server-side data pack, so they are
	 * synced to every client even when the client does not have the mod installed. Seeing
	 * those tags lets us defer to a server running it from the very first click, without
	 * spending a probe click or depending on the held item passing its config checks.
	 */
	private static void refreshServerHarvestDetection(ClientLevel level) {
		if (serverHarvestPresent || !RcHarvestConfig.get().deferToServerHarvestMods) {
			return;
		}

		boolean detected = level.registryAccess()
				.registryOrThrow(Registries.BLOCK)
				.getTags()
				.map(com.mojang.datafixers.util.Pair::getFirst)
				.anyMatch(tag -> {
					ResourceLocation id = tag.location();
					if (!"rightclickharvest".equals(id.getNamespace())) {
						return false;
					}

					String path = id.getPath();
					return path.equals("blacklist")
							|| path.equals("hoe_never_required")
							|| path.equals("radius_harvest_blacklist");
				});

		if (detected) {
			serverHarvestPresent = true;
			PROBES.clear();
		}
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
	 * into the crop's support block. Server-side right-click-harvest mods only look at
	 * the target position, while a vanilla server cannot place the held item against a
	 * face whose neighbouring cell is already occupied by the support block.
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
				Vec3.atCenterOf(target.cropPos()),
				safeFace,
				target.cropPos(),
				false
		);

		// Use the normal prediction sequence counter even though the probe does not
		// predict any block changes, so the packet matches what a vanilla client sends.
		int sequence = 1;
		if (minecraft.level != null) {
			BlockStatePredictionHandler predictionHandler = ((ClientLevelAccessor) minecraft.level)
					.rcharvest$getBlockStatePredictionHandler();
			try (BlockStatePredictionHandler predicting = predictionHandler.startPredicting()) {
				sequence = predicting.currentSequence();
			}
		}

		((MultiPlayerGameModeAccessor) gameMode).rcharvest$ensureHasSentCarriedItem();
		if (minecraft.getConnection() != null) {
			minecraft.getConnection().send(new ServerboundUseItemOnPacket(hand, probeHit, sequence));
		}

		player.swing(hand);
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

	/**
	 * Called for system chat messages. Right Click Harvest's optional "hoe required" hint
	 * reveals a server-side instance even when it refused the probe harvest.
	 */
	public static void onSystemMessage(Component message) {
		if (serverHarvestPresent || !RcHarvestConfig.get().deferToServerHarvestMods) {
			return;
		}

		if (containsTranslationKey(message, RCH_HOE_HINT_KEY)) {
			serverHarvestPresent = true;
			PROBES.clear();
		}
	}

	private static boolean containsTranslationKey(Component component, String key) {
		if (component.getContents() instanceof TranslatableContents translatable && key.equals(translatable.getKey())) {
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
		// normally. Once a probe falls back to a harvest, the resulting pending states
		// below hold the right-click delay so an auto-repeat cannot fire a stray use.
		for (PendingHarvest pending : PENDING) {
			if (pending.state == State.AWAITING_ACK
					|| pending.state == State.AWAITING_SERVER_BREAK
					|| pending.state == State.READY) {
				return true;
			}
		}

		return false;
	}

	/**
	 * Called at the tail of {@code ClientLevel.handleBlockChangedAck}. Predictions up to
	 * {@code sequence} have already been resolved, so the block state now reflects what
	 * the server actually accepted.
	 */
	public static void onBlockChangedAck(ClientLevel level, int sequence) {
		if (level != trackedLevel || PENDING.isEmpty()) {
			return;
		}

		RcHarvestConfig config = RcHarvestConfig.get();

		for (int i = 0; i < PENDING.size(); i++) {
			PendingHarvest pending = PENDING.get(i);
			if (pending.state != State.AWAITING_ACK
					|| pending.breakSequence < 0
					|| pending.breakSequence > sequence) {
				continue;
			}

			if (level.getBlockState(pending.target.cropPos()).isAir()) {
				pending.state = State.READY;
				pending.deadlineTick = tickCounter + Math.max(40L, config.dropWaitTicks);
			} else if (level.getBlockState(pending.target.cropPos()).is(pending.brokenState.getBlock())) {
				// The crop is still there. This is either a rejected break or a slow
				// server that will finish destroying the block on a later tick. Give
				// the server a short window to send the delayed block update.
				long miningTicks = Math.max(1L, tickCounter - pending.startTick);
				pending.state = State.AWAITING_SERVER_BREAK;
				pending.deadlineTick = tickCounter + Math.min(600L, Math.max(40L, miningTicks * 2L + 20L));
			} else {
				// Something else is in the crop position now; never plant on top of it.
				PENDING.remove(i--);
			}
		}
	}

	/**
	 * Called from the prediction handler whenever a new prediction sequence starts.
	 */
	public static void onPredictionStarted(int sequence) {
		if (capturingBreakSequence) {
			capturedSequence = sequence;
		}
	}

	public static boolean hasPendingWork() {
		return !PENDING.isEmpty() || !PROBES.isEmpty();
	}

	/**
	 * Whether the controller is currently driving a slow block break (cocoa and other
	 * non-instant crops) through the vanilla destroy loop.
	 */
	public static boolean isMining() {
		for (PendingHarvest pending : PENDING) {
			if (pending.state == State.MINING) {
				return true;
			}
		}

		return false;
	}

	/**
	 * Whether a server-side right-click-harvest mod has been detected in this session.
	 */
	public static boolean hasDetectedServerHarvest() {
		return serverHarvestPresent;
	}

	public static void clear() {
		restoreMiningSlots(Minecraft.getInstance());
		clearState();
		trackedLevel = null;
	}

	private static void syncLevel(ClientLevel level) {
		if (trackedLevel != level) {
			restoreMiningSlots(Minecraft.getInstance());
			clearState();
			trackedLevel = level;
		}
	}

	private static void clearState() {
		PENDING.clear();
		PROBES.clear();
		SERVER_HARVEST_ABSENT.clear();
		serverHarvestPresent = false;
	}

	private static int destroy(MultiPlayerGameMode gameMode, BlockPos pos, Direction face) {
		capturedSequence = -1;
		capturingBreakSequence = true;

		boolean started;
		try {
			started = gameMode.startDestroyBlock(pos, face);
		} finally {
			capturingBreakSequence = false;
		}

		return started ? capturedSequence : Integer.MIN_VALUE;
	}

	private static int continueDestroy(MultiPlayerGameMode gameMode, BlockPos pos, Direction face) {
		capturedSequence = -1;
		capturingBreakSequence = true;

		try {
			gameMode.continueDestroyBlock(pos, face);
		} finally {
			capturingBreakSequence = false;
		}

		return capturedSequence;
	}

	private static boolean replant(Minecraft minecraft, HarvestTarget target, SeedSource source) {
		LocalPlayer player = minecraft.player;
		MultiPlayerGameMode gameMode = minecraft.gameMode;
		ClientLevel level = minecraft.level;
		if (player == null || gameMode == null || level == null) {
			return false;
		}

		if (player.isSpectator() || gameMode.getPlayerMode() == GameType.SPECTATOR) {
			return false;
		}

		if (!level.getBlockState(target.cropPos()).isAir()
				|| !withinReach(player, target.supportPos())) {
			return false;
		}

		InteractionHand hand = source.hand();
		Inventory inventory = player.getInventory();
		int previousSlot = inventory.selected;

		if (hand == InteractionHand.MAIN_HAND) {
			if (!inventory.getItem(source.hotbarSlot()).is(target.seed())) {
				return false;
			}
		} else if (!player.getOffhandItem().is(target.seed())) {
			return false;
		}

		boolean switched = false;
		boolean planted = false;
		InteractionResult result;

		try {
			if (hand == InteractionHand.MAIN_HAND && source.hotbarSlot() != previousSlot) {
				inventory.selected = source.hotbarSlot();
				switched = true;
			}

			BlockHitResult hitResult = new BlockHitResult(
					faceCenter(target.supportPos(), target.face()),
					target.face(),
					target.supportPos(),
					false
			);

			internalUse = true;
			result = gameMode.useItemOn(player, hand, hitResult);
			if (result.consumesAction()) {
				// Swing before restoring the hotbar slot, matching the packet order of
				// a vanilla right-click followed by a quick slot switch back.
				player.swing(hand);
				planted = true;
			}
		} finally {
			internalUse = false;

			if (switched) {
				inventory.selected = previousSlot;
				((MultiPlayerGameModeAccessor) gameMode).rcharvest$ensureHasSentCarriedItem();
			}
		}

		return planted && !level.getBlockState(target.cropPos()).isAir();
	}

	/**
	 * Matches the server's maximum interaction distance: the eye must be within six
	 * blocks of the block centre. Older Minecraft versions have no reusable client
	 * reach helper, so the same distance check is done directly.
	 */
	private static boolean withinReach(Player player, BlockPos pos) {
		return player.getEyePosition().distanceToSqr(Vec3.atCenterOf(pos)) <= 36.0;
	}

	private static Vec3 faceCenter(BlockPos supportPos, Direction face) {
		return new Vec3(
				supportPos.getX() + 0.5 + face.getStepX() * 0.5,
				supportPos.getY() + 0.5 + face.getStepY() * 0.5,
				supportPos.getZ() + 0.5 + face.getStepZ() * 0.5
		);
	}
}
