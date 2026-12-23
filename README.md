# Overly Complicated Harvest (OCH)

**Status: Beta (`1.2.0-beta.2`)** — [Download the latest beta release](https://github.com/tiwc/rcharvest/releases)

Overly Complicated Harvest (OCH) is a client-side Fabric mod that harvests and replants a mature crop with a single right-click. It is the successor to Right Click Harvest. The mod id is `och` and the config file is `config/och.json`; if you are upgrading from an earlier release, remove the old jar and rename your existing config file to `config/och.json` to keep your settings. The same source is ported to Minecraft **26.4.1, 1.21.11, 1.21.1, 1.20.1, 1.16.5, and 1.16.1** (one git branch `mc/<version>` per game version), and prebuilt jars are attached to [Releases](https://github.com/tiwc/rcharvest/releases).

OCH runs entirely on your client and only sends ordinary vanilla actions (block breaking, held-slot changes, item use, and hand swings); nothing needs to be installed on the server. It does automate harvesting, replanting, and hotbar switching, so please follow the rules of any server you play on — some servers do not allow automation mods. If in doubt, use it in singleplayer or on servers that permit it.

## What it does

Right-click a fully grown crop and the mod will, in one motion:

1. Temporarily select the best Fortune tool in your hotbar if it is better than the item you are holding (see [Fortune tool priority](#fortune-tool-priority)).
2. Break the crop using the normal vanilla break action.
3. Pick the matching seed from your selected hotbar slot, your offhand (if enabled), or another hotbar slot.
4. Use that seed on the crop's support block, then restore your previously selected slot.

Clicks are queued and paced by ticks, so rapid clicks stay orderly. Each packet-producing step is separated by at least one tick plus optional random jitter, and a slot change always happens on its own tick before the action that needs it. Clicking another crop while a harvest is running queues it (up to 32 pending harvests). Clicking a crop that already has a pending harvest is ignored, so the click cannot place a block on the crop or trigger a second use.

The mod only sends ordinary vanilla packets; it does not register custom payload channels or spoof your rotation.

### Modes: `synced` and `desync`

`mode` chooses how your screen is updated while the vanilla actions are sent:

- **`synced`** (default) — normal vanilla break prediction and server acknowledgement, followed by a predicted seed placement. The client only changes a block when the server accepts it, so what you see matches what the server has done.
- **`desync`** — your client shows the harvest immediately as replanted while the same paced vanilla actions are sent to the server. Intermediate server block updates for the crop are masked so there is no flicker. When the server's state arrives, the client reconciles to it; if the server rejects the break or the replant, the client rolls back to the server's state and shows a short action bar notice (when `showActionBarMessages` is enabled).

In both modes, `actionIntervalTicks` and `timingJitterTicks` control how quickly actions are sent and how much random delay is added between them.

### Fortune tool priority

The server decides crop drops from the item held when the block is destroyed, so the tool only needs to be selected for the break itself. When `preferFortuneTool` is enabled (the default):

- If the item in your selected slot has no Fortune (or a lower level) and another hotbar slot holds a tool with a higher Fortune level, the mod briefly switches to the highest-Fortune tool for the break and restores your original slot before replanting. Ties keep the item you already selected.
- When `protectNearlyBrokenTools` is enabled (the default), tools with only 1 durability left are skipped so a nearly broken tool is not sacrificed for one harvest.
- For all crops the tool is only needed for the break itself, so the slot you were on is restored after replanting. If you deliberately pick another slot in the meantime, your choice is kept.
- In creative mode no tool switching is done.
- Set `preferFortuneTool` to `false` to always use the item you are holding.

### Crops that are never broken

Blocks that define their own right-click behaviour are left completely to vanilla, because a normal right-click already delivers their harvest or other interaction:

- Sweet berry bushes (right-click harvests berries without removing the bush).
- Modded crops or plants that override the block-use method to hand out produce on right-click.
- Any block in Right Click Harvest's `rightclickharvest:blacklist` tag.

This check runs before any crop family is considered and matches the block-use method by its erased parameter and return types, so it also works for modded blocks after Fabric remaps Minecraft to intermediary names.

### Supported crops

- Wheat, carrots, potatoes, and beetroots
- Cocoa (mined with a short vanilla break sequence, then replanted on the same side of the log)
- Nether wart
- Pitcher crop (1.20.1 and newer; click either half, it is replanted as a fresh pod)
- Mature torchflower on farmland (1.20.1 and newer; only if you have torchflower seeds, since the flower does not drop seeds)
- Other modded `CropBlock` crops, using the block's own clone item as the seed
- Auto-detected modded (and vanilla) plants that expose an integer age property, are mature at its maximum value, and whose own block item replants them — for example chorus flowers and many modded bushes. These always require their seed/plant item in your inventory.
- Tall auto-detected plants with lower and upper halves (such as double-high modded crops); click either half.

Before an auto-detected plant is broken, the mod simulates placing its seed on the support block. Plants whose seed cannot actually be placed back (for example crops that need water or a special placement context) are left untouched. Stems, saplings, bamboo, cactus, sugar cane, growing vine/kelp blocks, and any plant with its own right-click behaviour (including sweet berry bushes) are never auto-detected.

Seeds are taken from your selected hotbar slot first, then your offhand if `useOffhandSeeds` is enabled, then the rest of your hotbar. If you have no matching seed in your inventory, standard crops (including modded `CropBlock` crops), cocoa, and nether wart can optionally wait for their drops to be picked up and replant from those (controlled by `replantFromDrops` and `dropWaitTicks`). Pitcher crops, torchflowers, and auto-detected plants are only replanted from seeds already in your inventory.

### Compatibility with server-side Right Click Harvest

If the server runs [Right Click Harvest](https://modrinth.com/mod/right-click-harvest), its block tags (`rightclickharvest:blacklist`, `rightclickharvest:hoe_never_required`, and `rightclickharvest:radius_harvest_blacklist`) are synced to every client by the vanilla tag packet. The mod watches for those tags, so it recognises a server running Right Click Harvest immediately and hands every crop that mod handles (crops in the `CropBlock` family, cocoa, and nether wart) straight to it. A right-click then behaves like a normal server-side Right Click Harvest click from the very first one: the client does not break the crop, switch slots, consume seeds, or add a probe click. Blocks in Right Click Harvest's `rightclickharvest:blacklist` tag are left to vanilla.

For servers or other right-click-harvest mods that do not send those tags, the mod falls back to behavioural detection. The first main-hand click on a crop the server might handle is used to probe it:

- The mod sends one ordinary, harmless use packet aimed at the crop with its face pointing into the crop's support block, so a server without a harvest mod cannot place the held item.
- If the server turns the crop into its replanted state, the server-side harvest mod is marked present and all compatible crops are left to it from then on.
- If nothing happens within a short latency-based timeout, the crop block is remembered as not handled by the server and the mod carries out its normal client-side harvest.
- Right Click Harvest's optional "hoe required" chat warning is also recognised and enables deferral immediately.

Crops those server mods do not handle (pitcher crops, torchflowers, sweet berry bushes, and other auto-detected plants) always stay client-side, and off-hand clicks are still handled client-side because Right Click Harvest only acts on the main hand. Set `deferToServerHarvestMods` to `false` in the config to disable tag detection, probing, and deferral, and always harvest client-side.

## Controls and configuration

- **Right-click a mature crop** — harvest and replant.
- **Sneak + right-click** — bypass the mod and use vanilla behaviour.
- **Toggle harvesting** — **unbound by default**. Bind a key in Controls → Overly Complicated Harvest if you want a quick on/off toggle. When action bar messages are on, toggling shows a short status line.

### Configured screen (optional)

On 1.21.11 and 1.21.1, OCH works with [Configured](https://modrinth.com/mod/configured). Install Configured alongside OCH and open the settings from Mod Menu → Overly Complicated Harvest → Configured. Every option is also available by editing the config file directly.

The config file lives at `config/och.json`:

```json
{
  "enabled": true,
  "sneakToBypass": true,
  "replantFromDrops": true,
  "preferFortuneTool": true,
  "protectNearlyBrokenTools": true,
  "useOffhandSeeds": true,
  "deferToServerHarvestMods": true,
  "showActionBarMessages": true,
  "mode": "synced",
  "actionIntervalTicks": 1,
  "timingJitterTicks": 1,
  "dropWaitTicks": 60
}
```

| Setting | Default | Description |
|---|---|---|
| `enabled` | `true` | Master switch. When `false`, right-clicks are left to vanilla. |
| `mode` | `"synced"` | `"synced"` waits for the server before changing the crop on your screen. `"desync"` shows the harvest immediately on your client, masks intermediate server updates, and rolls back if the server rejects it. |
| `sneakToBypass` | `true` | Hold sneak while right-clicking to use normal vanilla behaviour instead of harvesting. |
| `replantFromDrops` | `true` | If no seed is in your hotbar or offhand, wait briefly for the crop's drops to be picked up and replant with those. |
| `preferFortuneTool` | `true` | Temporarily switch to the best Fortune tool in the hotbar for the break, then restore your original slot. |
| `protectNearlyBrokenTools` | `true` | Skip Fortune tools that have only 1 durability point left. |
| `useOffhandSeeds` | `true` | Use seeds from the offhand before switching to another hotbar slot. |
| `deferToServerHarvestMods` | `true` | Let a server-side right-click-harvest mod handle compatible crops instead of harvesting client-side (uses its tags, a harmless probe click, and its chat warning for detection). |
| `showActionBarMessages` | `true` | Show short status messages above the hotbar, including toggle and desync rollback notices. |
| `actionIntervalTicks` | `1` | Minimum ticks between packet-producing harvest actions (1–10). Higher values look slower and more deliberate. |
| `timingJitterTicks` | `1` | Adds a random extra delay of 0 to this many ticks between actions (0–5). |
| `dropWaitTicks` | `60` | How many ticks to wait for crop drops to be picked up before giving up on replanting (10–200). |

Numeric values are clamped to their allowed ranges. Missing fields in an older config file fall back to their defaults, so upgrades keep your existing settings.

## Supported versions

Each version is built from its own git branch and worktree, and every branch produces a remapped jar in `dist/` (also attached to the GitHub pre-release). Jars are named `och-1.2.0-beta.2+<mc>.jar`.

| Minecraft | Java | Fabric API | Jar | Notes |
|---|---|---|---|---|
| 26.4.1 | 25 | 0.170.0+26.4.1 | `och-1.2.0-beta.2+26.4.1.jar` | Unobfuscated Loom plugin (`net.fabricmc.fabric-loom`), no remapping; end-to-end client gametests (including Farmer's Delight) |
| 1.21.11 | 21 | 0.141.7+1.21.11 | `och-1.2.0-beta.2+1.21.11.jar` | Reference branch with end-to-end client gametests (including Farmer's Delight); optional Configured screen |
| 1.21.1 | 21 | 0.116.19+1.21.1 | `och-1.2.0-beta.2+1.21.1.jar` | Prediction-sequence break acknowledgement; optional Configured screen; end-to-end client gametests (including Farmer's Delight and Croptopia) |
| 1.20.1 | 17 | 0.92.13+1.20.1 | `och-1.2.0-beta.2+1.20.1.jar` | `BlockBehaviour.use` right-click detection, no pitcher/torchflower |
| 1.16.5 | 8 | 0.42.0+1.16 | `och-1.2.0-beta.2+1.16.5.jar` | Single source set; break confirmation via `ClientboundBlockBreakAckPacket`; depends on Fabric API's legacy `fabric` mod id |
| 1.16.1 | 8 | 0.18.0+build.387-1.16.1 | `och-1.2.0-beta.2+1.16.1.jar` | As 1.16.5, without `ClientPlayConnectionEvents` (older Fabric API); no SLF4J dependency (uses `java.util.logging`) |

Notes for older versions:

- The optional Configured settings screen is available on 1.21.11 and 1.21.1 only.
- Minecraft 1.16.x has no block-change prediction sequence. The mod instead tracks the vanilla `ClientboundBlockBreakAckPacket` acknowledgement and delayed-destroy block updates: a rejected break restores the crop and nothing is replanted, and a slow server destroy waits for the block update that removes the crop.
- Pitcher crops and torchflowers were added after 1.16, so they are only handled on 1.20.1 and newer.
- 1.21.11, 26.4.1, and 1.21.1 include Fabric's client gametest suite (the 1.21.1 branch uses a test-only standalone client gametest API with the unrelated world-export mixin removed, because Fabric API 0.116.x predates that module). 1.20.1 and 1.16.x have no Fabric client gametest API; their builds were verified by compilation against official mappings, mixin-target inspection, and jar inspection.

## Building

Use the JDK listed for the branch (Java 25 for 26.4.1, 21 for 1.21.x, 17 for 1.20.1; the 1.16.x branches compile with `--release 8` and can be built with a modern JDK). This project uses Gradle's Loom plugin.

```powershell
.\gradlew.bat build
```

The built mod is placed in `build/libs/` and copied to `dist/`. Copy the non-`sources` jar (for example **`och-1.2.0-beta.2+1.21.11.jar`**) into your `mods` folder — do not use the `-sources.jar`, which contains source files and only the mixin configuration, so the game will crash with a "mixin was not found" error if it is loaded as a mod. If you are upgrading from an earlier release (including Right Click Harvest 1.1.0), remove the old jar first: OCH now uses mod id `och`, so keeping an older jar alongside the new one would load two copies of the mod.

On 1.16.5 and 1.16.1 the mod depends on the legacy Fabric API mod id `fabric` (used by Fabric API 0.42.0+1.16 and 0.18.0+build.387-1.16.1), so it loads with the unmodified Fabric API jar and does not need a `fabric-api` compatibility shim.

## Client gametests

The 1.21.11, 26.4.1, and 1.21.1 branches include end-to-end Fabric client gametests that join a real singleplayer world, use simulated mouse and keyboard input, and verify the resulting server-side block states and inventories.

```powershell
.\gradlew.bat runClientGameTest
```

Automated client gametests cover the main scenarios: wheat harvesting and slot restoration, seed preference order, Fortune tool priority (including nearly-broken tool protection), right-click harvest blocks, sneak bypass, the unbound default toggle key and toggle-off behaviour, spectator and adventure guards, config validation/persistence, rapid multi-click queuing with paced actions, offhand seed preference, `desync` immediate updates with masked server updates and rollback when the break or replant is rejected, the optional Configured provider, cocoa (including holding right-click through a slow break), nether wart, pitcher crops, torchflowers, drop-based replanting, modded plants, and server-side right-click-harvest deferral and chat-warning detection.

1.21.11 runs 28 scenarios, including Farmer's Delight crops and the optional Configured provider check. 1.21.1 runs the same 28 scenarios plus Croptopia (29 total), covering harvest/replant, Fortune tool selection, and drop-based replanting for those modded crops. 26.4.1 runs 27 scenarios: the same suite except the Configured provider check (Configured is not available for 26.4.1). 1.20.1 and 1.16.x are verified by compilation against official mappings, mixin-target inspection, and jar inspection instead.

## A note on servers

OCH uses ordinary vanilla packets, natural timing, normal reach checks, and at most one harvest action at a time. That said, it is still a client-side automation mod, and no client-side automation can be guaranteed to be allowed or undetected on every server. Servers with anti-cheat or gameplay rules that forbid auto-harvest, auto-replant, macros, or client-side automation may not permit it. Please respect server rules and use OCH only where such mods are allowed. This beta is provided as-is, with no guarantee of acceptance on any server.
