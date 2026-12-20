# Chest Dump

A client-side Fabric mod for **Minecraft 26.3 and 26.4**. Open a chest, press **Dump**, and the
player turns toward the nearest fire or lava block and every stack in the chest is thrown that way
in a single tick.

The dump uses ordinary container click packets, so it works on servers as well as in singleplayer.

## Usage

1. Open a chest (single or double).
2. Click the **Dump** button in the top-right corner of the chest screen.
3. The player turns to face the nearest fire or lava block within range, and every stack in the
   chest is thrown out at once in that direction. The screen stays open.
4. If there is no fire or lava within range, the items are thrown in the direction you are looking.

The button only touches the chest's own slots, never the player inventory.

## Config

`config/chestdump.json` is created on first launch:

| Key | Default | Meaning |
| --- | --- | --- |
| `burnSearchRadius` | `32` | How far, in blocks, to look for a fire or lava block to aim the dump at (1-64). |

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
