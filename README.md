# Right Click Harvest

**Status: Beta (`1.1.0-beta.1`)** · [Download the latest beta release](https://github.com/tiwc/rcharvest/releases)

> [!WARNING]
> **Beta software — you can be kicked or banned for using it.**
> This is an early beta of a client-side automation mod. It only sends ordinary vanilla packets, but it still automates breaking and replanting crops and switching hotbar slots. Many servers treat auto-harvest, auto-replant, macros, or client-side automation as cheating even when only vanilla packets are sent, and server rules or anti-cheat plugins may punish it whether or not the server has a harvest mod installed. Using this mod on a server that does not explicitly allow it can get you kicked or banned. Check the server's rules first, and only use it in singleplayer or on servers that permit it. **Use at your own risk.**

A client-side Fabric mod that harvests and replants a mature crop with a single right-click. The same source is ported to Minecraft **26.4.1, 1.21.11, 1.21.1, 1.20.1, 1.16.5, and 1.16.1** (one git branch `mc/<version>` per game version). Prebuilt jars for every version are attached to [Releases](https://github.com/tiwc/rcharvest/releases).

## What it does

Right-click a fully grown crop and the mod will, in one motion:

1. Temporarily select the best Fortune tool in your hotbar if it is better than the item you are holding (see [Fortune tool priority](#fortune-tool-priority)).
2. Break the crop using the normal vanilla break action.
3. Pick the matching seed from your selected hotbar slot, your offhand, or another hotbar slot.
4. Use that seed on the crop's support block, then restore your previously selected slot.

Nothing needs to be installed on the server. The mod only sends ordinary vanilla packets (block breaking, held-slot changes, item use, and hand swings); it does not register custom payload channels or spoof your rotation.

### Fortune tool priority

The server decides crop drops from the item held when the block is destroyed, so the tool only needs to be selected for the break itself. When `preferFortuneTool` is enabled (the default):

- If the item in your selected slot has no Fortune (or a lower level) and another hotbar slot holds a tool with a higher Fortune level, the mod briefly switches to the highest-Fortune tool for the break and restores your original slot before replanting. Ties keep the item you already selected.
- Tools that would break on the next use (remaining durability of 1) are skipped so a nearly broken tool is not sacrificed for one harvest.
- For instant crops (wheat, carrots, potatoes, beetroots, nether wart, modded crops) the slot is restored immediately after the break. For slow crops (cocoa and other blocks that need a short mining sequence) the tool stays selected until mining finishes, then the slot is restored; if you deliberately pick another slot in the meantime, your choice is kept.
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

If you have no matching seed in your inventory, standard crops (including modded `CropBlock` crops), cocoa, and nether wart can optionally wait for their drops to be picked up and replant from those. Pitcher crops, torchflowers, and auto-detected plants are only replanted from seeds already in your inventory.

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
- **G** — toggle harvesting on or off (rebindable in Controls → Right Click Harvest).

The config file is created at `config/rcharvest.json`:

```json
{
  "enabled": true,
  "sneakToBypass": true,
  "replantFromDrops": true,
  "preferFortuneTool": true,
  "deferToServerHarvestMods": true,
  "dropWaitTicks": 60
}
```

`dropWaitTicks` is clamped between 10 and 200 ticks. Missing fields in an older config file fall back to their defaults.

## Supported versions

Each version is built from its own git branch and worktree, and every branch produces a remapped jar in `dist/` (also attached to the GitHub pre-release):

| Minecraft | Java | Fabric API | Notes |
|---|---|---|---|
| 26.4.1 | 25 | 0.170.0+26.4.1 | Unobfuscated Loom plugin (`net.fabricmc.fabric-loom`), no remapping |
| 1.21.11 | 21 | 0.141.7+1.21.11 | Reference branch with end-to-end client gametests |
| 1.21.1 | 21 | 0.116.19+1.21.1 | Prediction-sequence break acknowledgement |
| 1.20.1 | 17 | 0.92.13+1.20.1 | `BlockBehaviour.use` right-click detection, no pitcher/torchflower |
| 1.16.5 | 8 | 0.42.0+1.16 | Single source set; break confirmation via `ClientboundBlockBreakAckPacket`; depends on Fabric API's legacy `fabric` mod id |
| 1.16.1 | 8 | 0.18.0+build.387-1.16.1 | As 1.16.5, without `ClientPlayConnectionEvents` (older Fabric API); no SLF4J dependency (uses `java.util.logging`) |

Notes for older versions:

- Minecraft 1.16.x has no block-change prediction sequence. The mod instead tracks the vanilla `ClientboundBlockBreakAckPacket` acknowledgement and delayed-destroy block updates: a rejected break restores the crop and nothing is replanted, and a slow server destroy waits for the block update that removes the crop.
- Pitcher crops and torchflowers were added after 1.16, so they are only handled on 1.20.1 and newer.
- 1.21.11 and 26.4.1 include Fabric's client gametest suite. Older versions have no Fabric client gametest API; their builds were verified by compilation against official mappings, intermediary mixin-target inspection, and jar inspection.

## Building

Use the JDK listed for the branch (Java 25 for 26.4.1, 21 for 1.21.x, 17 for 1.20.1; the 1.16.x branches compile with `--release 8` and can be built with a modern JDK). This project uses Gradle's Loom plugin.

```powershell
.\gradlew.bat build
```

The built mod is placed in `build/libs/` and copied to `dist/`. Copy the non-`sources` jar (for example **`rcharvest-1.1.0-beta.1+1.21.11.jar`**) into your `mods` folder — do not use the `-sources.jar`, which contains source files and only the mixin configuration, so the game will crash with a "mixin was not found" error if it is loaded as a mod.

On 1.16.5 and 1.16.1 the mod depends on the legacy Fabric API mod id `fabric` (used by Fabric API 0.42.0+1.16 and 0.18.0+build.387-1.16.1), so it loads with the unmodified Fabric API jar and does not need a `fabric-api` compatibility shim.

## Client gametests

The 1.21.11 branch includes end-to-end Fabric client gametests that join a real singleplayer world, use simulated mouse and keyboard input, and verify the resulting server-side block states and inventories.

```powershell
.\gradlew.bat runClientGameTest
```

The tests cover wheat harvesting and slot restoration, seed preference order, Fortune tool priority, right-click harvest blocks, sneak bypass, the toggle key, spectator and adventure guards, cocoa (including holding right-click through a slow break), nether wart, pitcher crops, torchflowers, drop-based replanting, modded plants (`CropBlock`, age-based bushes, sweet berry bushes, double-high crops, and an unreplantable plant), server-side right-click-harvest deferral, and chat-warning detection.

## A note on stealth

The mod is designed to look like normal player actions: it uses vanilla packets, natural timing, normal reach checks, and at most one replant per tick. That said, no client-side automation can be guaranteed undetectable on every server. Servers with anti-cheat or gameplay rules that forbid auto-harvest, auto-replant, macros, or client-side automation may kick or ban you for using this mod. This beta is provided as-is with no guarantee of acceptance on any server: respect server rules and use it at your own risk.
