# Overly Complicated Harvest (OCH) 1.2.0-beta.2 — Release Notes

This beta renames the mod to **Overly Complicated Harvest (OCH)**, the successor to Right Click Harvest, and changes the mod id to `och` (package `dev.och`, config `config/och.json`).

## Highlights

- **New name and mod id:** Overly Complicated Harvest (OCH), with mod id `och` and package `dev.och`. Jars are named `och-1.2.0-beta.2+<mc>.jar`.
- **Tick-paced harvest queue:** rapid clicks on several crops queue up and run in order instead of colliding. Every packet-producing step is separated by at least one tick (plus optional random jitter), and slot changes happen on their own tick. Clicking a crop that already has a pending harvest is ignored so it cannot place blocks or start a second harvest.
- **New `desync` mode:** alongside the default `synced` mode, `desync` shows the harvest immediately on your client while the same paced vanilla actions are sent to the server. Intermediate server updates are masked to avoid flicker; if the server rejects the break or replant, the client rolls back and shows a short action bar notice.
- **More config options:** timing control, nearly-broken tool protection, offhand seed preference, action bar messages, and the new mode setting (see the table below).
- **Toggle key is now unbound by default:** bind it in Controls → Overly Complicated Harvest if you want a quick on/off toggle. Toggling shows a short action bar message (when enabled).
- **Optional Configured screen:** on 1.21.11 and 1.21.1, OCH integrates with Configured. Open it from Mod Menu → Overly Complicated Harvest → Configured.

## Keeping the good bits

- One right-click harvests and replants a mature crop, restoring your previously selected hotbar slot.
- Fortune tool priority with optional nearly-broken tool protection.
- Seed preference: selected hotbar slot, then offhand (if `useOffhandSeeds`), then the rest of the hotbar; optional drop-pickup replanting when no seed is carried.
- Right-click crops such as sweet berry bushes are left to vanilla.
- Server-side Right Click Harvest deferral (tags, harmless probe click, and chat-warning detection) still works, and can be disabled with `deferToServerHarvestMods`.

## Configuration

Defaults in `config/och.json`:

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

| Setting | Default | Notes |
|---|---|---|
| `enabled` | `true` | Master switch. |
| `mode` | `"synced"` | `"synced"` or `"desync"`. |
| `sneakToBypass` | `true` | Sneak + right-click uses vanilla behaviour. |
| `replantFromDrops` | `true` | Wait for drops to replant when no seed is carried. |
| `preferFortuneTool` | `true` | Temporarily switch to the best Fortune tool, then restore your slot. |
| `protectNearlyBrokenTools` | `true` | Skip Fortune tools with only 1 durability left. |
| `useOffhandSeeds` | `true` | Use offhand seeds before switching hotbar slots. |
| `deferToServerHarvestMods` | `true` | Let a server-side right-click-harvest mod handle compatible crops. |
| `showActionBarMessages` | `true` | Show short status messages above the hotbar. |
| `actionIntervalTicks` | `1` | Minimum ticks between packet-producing actions (1–10). |
| `timingJitterTicks` | `1` | Random extra delay of 0–5 ticks between actions. |
| `dropWaitTicks` | `60` | Ticks to wait for drops before giving up (10–200). |

Missing fields in an older config fall back to their defaults, and numeric values are clamped to their allowed ranges.

## Supported versions

| Minecraft | Jar | Configured screen |
|---|---|---|
| 26.4.1 | `och-1.2.0-beta.2+26.4.1.jar` | — |
| 1.21.11 | `och-1.2.0-beta.2+1.21.11.jar` | Optional |
| 1.21.1 | `och-1.2.0-beta.2+1.21.1.jar` | Optional |
| 1.20.1 | `och-1.2.0-beta.2+1.20.1.jar` | — |
| 1.16.5 | `och-1.2.0-beta.2+1.16.5.jar` | — |
| 1.16.1 | `och-1.2.0-beta.2+1.16.1.jar` | — |

## Upgrading from an earlier release

1. Remove the old jar from your `mods` folder. OCH now uses mod id `och`, so do not keep an older jar installed alongside the new one.
2. Add the matching `och-1.2.0-beta.2+<mc>.jar` for your Minecraft version (not the `-sources.jar`).
3. Rename your existing config file to `config/och.json` to keep your settings; any settings added in this release take their defaults. Fresh installs create it with the defaults above.

## Notes

- Client-side only: nothing needs to be installed on the server, and the mod sends ordinary vanilla packets.
- OCH automates harvesting and hotbar changes, so please follow the rules of any server you play on and only use it where automation mods are allowed.
- Automated end-to-end client gametests pass on 1.21.11 (28 scenarios), 26.4.1 (27 scenarios; Configured is not available there), and 1.21.1 (29 scenarios), including Farmer's Delight on all three and Croptopia on 1.21.1. 1.20.1 and 1.16.x are verified by compilation against official mappings, mixin-target inspection, and jar inspection.
- This is a beta — please report any issues on the tracker with your Minecraft version, mod list, and steps to reproduce.
