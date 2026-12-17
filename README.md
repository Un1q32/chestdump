# Chest Dump

A client-side Fabric mod for **Minecraft 26.3 and 26.4**. Open a chest, press **Dump**, and every stack in
the chest is thrown onto the ground in front of you.

The dump uses ordinary container click packets, so it works on servers as well as in singleplayer.

## Usage

1. Open a chest (single or double).
2. Click the **Dump** button in the top-right corner of the chest screen.
3. Every stack in the chest is thrown out in front of you. The screen stays open.

The button only touches the chest's own slots, never the player inventory.

## Config

`config/chestdump.json` is created on first launch:

| Key | Default | Meaning |
| --- | --- | --- |
| `dropsPerTick` | `3` | Stacks thrown per client tick. Raise it to empty faster; 54 slots take ~0.9 s at the default. |

## Build

```sh
./gradlew build
```

The mod jar lands in `build/libs/chestdump-1.0.0.jar`. The same jar works on Minecraft 26.3 and
26.4; put it in your `mods` folder together with Fabric Loader 0.20.1+ and the Fabric API build
for your game version.

## Notes

- This is a client-side automation mod. Some servers treat automated container interaction as
  cheating, so use it where it is allowed.
- Items are dropped server-side through normal container interactions, so the chest really is
  emptied for everyone.
