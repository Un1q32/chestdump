# ChestUtils

A client-side [Meteor Client](https://meteorclient.com) addon for **Minecraft 26.3 and 26.4.1**.
One jar works with both versions: use the Meteor Client build that matches your game version.

## Modules

All modules are in the **ChestUtils** category in Meteor's GUI.

- **Bed Logger** (`bed-logger`) — logs where players respawn after dying, using nearby players and
  the locator bar. Optionally announces respawns in chat and drops waypoints at their beds.
- **Chest Dropper** (`chest-dropper`) — silently opens every container in reach and throws its
  items on the ground, without opening the screens. Supports an item filter, a filter mode and
  aiming the drops at a nearby fire, lava or cactus block (cactus is preferred and is only aimed
  at its side). Optionally only works while such a target is in range. Can also drop items
  backwards.
- **Chest Stealer** (`chest-stealer`) — silently takes the items you need from every container in
  reach, without opening the screens. Optionally limits how many of each item you carry.
- **Container Preview** (`container-preview`) — shows what is inside the container you are looking
  at without opening its screen. Also hides the lid animation and sound of silent containers
  (Chest Stealer, Chest Dropper and previews) on your side.

## Requirements

- Minecraft 26.3 with **Meteor Client 26.3**, or Minecraft 26.4.1 with **Meteor Client 26.4.1**.
- Fabric Loader 0.20.1+ (0.19.5+ is enough on 26.3).
- Java 25+.

Meteor Client brings its own libraries; this addon only needs Meteor itself in `mods`.

## Install

Put the addon jar and your matching Meteor Client jar in the `mods` folder. The addon declares
`meteor-client: "*"`, so the same `chestutils-1.0.0.jar` loads with either Meteor version.

## Build

```sh
./gradlew build
```

The jar lands in `build/libs/chestutils-1.0.0.jar`. The build is standalone (no Meteor checkout
needed): it pulls the official Meteor snapshot and Orbit from `maven.meteordev.org` and compiles
against the access widener shipped in `access-wideners/`.

By default it compiles against Minecraft 26.3 and Meteor 26.3-SNAPSHOT. To compile against 26.4.1
instead, set in `gradle.properties`:

```
minecraft_version=26.4.1
meteor_version=26.4.1-SNAPSHOT
```

The build picks `access-wideners/meteor-client-26.4.1.classtweaker` automatically. The release
workflow builds with the defaults; its jar is the single jar verified on both 26.3 and 26.4.1.
Its `fabric.mod.json` uses the Fabric X-range `minecraft: "26.x"` so launchers like Lunar do not
misread the lower bound of a compound range as the only supported version.

## Development notes

- It must work on official Meteor. Don't call methods or settings that only exist in a fork:
  a missing one only crashes once that code runs. Optional settings are looked up by name
  (see `ChestDropper.isProtected`).
- New modules are registered in `ChestUtils.onInitialize`; new mixins go in
  `chestutils.mixins.json`.
- The addon relies on Meteor's access widener at runtime; `access-wideners/` is only used at
  compile time.

## License

GPL-3.0. See `LICENSE`.
