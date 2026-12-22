# Right Click Harvest

A client-side Fabric mod for **Minecraft 1.21.11** that harvests and replants a mature crop with a single right-click.

## What it does

Right-click a fully grown crop and the mod will, in one motion:

1. Break the crop using the normal vanilla break action.
2. Pick the matching seed from your selected hotbar slot, your offhand, or another hotbar slot.
3. Use that seed on the crop's support block, then restore your previously selected slot.

Nothing needs to be installed on the server. The mod only sends ordinary vanilla packets (block breaking, held-slot changes, item use, and hand swings); it does not register custom payload channels or spoof your rotation.

### Supported crops

- Wheat, carrots, potatoes, and beetroots
- Cocoa (mined with a short vanilla break sequence, then replanted on the same side of the log)
- Nether wart
- Pitcher crop (click either half; it is replanted as a fresh pod)
- Mature torchflower on farmland (only if you have torchflower seeds, since the flower does not drop seeds)
- Other modded `CropBlock` crops, using the block's own clone item as the seed
- Auto-detected modded (and vanilla) plants that expose an integer age property, are mature at its maximum value, and whose own block item replants them — for example sweet berry bushes, chorus flowers, and many modded bushes. These always require their seed/plant item in your inventory.
- Tall auto-detected plants with lower and upper halves (such as double-high modded crops); click either half.

Before an auto-detected plant is broken, the mod simulates placing its seed on the support block. Plants whose seed cannot actually be placed back (for example crops that need water or a special placement context) are left untouched. Stems, saplings, bamboo, cactus, sugar cane, and growing vine/kelp blocks are never auto-detected.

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
  "deferToServerHarvestMods": true,
  "dropWaitTicks": 60
}
```

`dropWaitTicks` is clamped between 10 and 200 ticks. Missing fields in an older config file fall back to their defaults.

## Requirements

- Minecraft 1.21.11
- Fabric Loader 0.20.1 or newer
- Fabric API

## Building

Requires Java 21 for compilation. This project uses Gradle's Loom plugin and targets Java 21.

```powershell
.\gradlew.bat build
```

The built mod is placed in `build/libs/`. Copy **`rcharvest-1.0.0.jar`** into your `mods` folder — do not use `rcharvest-1.0.0-sources.jar`, which contains source files and only the mixin configuration, so the game will crash with a "mixin was not found" error if it is loaded as a mod.

## Client gametests

The project includes end-to-end Fabric client gametests that join a real singleplayer world, use simulated mouse and keyboard input, and verify the resulting server-side block states and inventories.

```powershell
.\gradlew.bat runClientGameTest
```

The tests cover wheat harvesting and slot restoration, seed preference order, sneak bypass, the toggle key, spectator and adventure guards, cocoa (including holding right-click through a slow break), nether wart, pitcher crops, torchflowers, drop-based replanting, modded plants (`CropBlock`, age-based bushes, sweet berry bushes, double-high crops, and an unreplantable plant), server-side right-click-harvest deferral, and chat-warning detection.

## A note on stealth

The mod is designed to look like normal player actions: it uses vanilla packets, natural timing, normal reach checks, and at most one replant per tick. That said, no client-side automation can be guaranteed undetectable on every server. Servers with anti-cheat or gameplay rules that forbid auto-replant should be respected.
