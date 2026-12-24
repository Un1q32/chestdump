/*
 * This file is part of the Meteor Client distribution (https://github.com/MeteorDevelopment/meteor-client).
 * Copyright (c) Meteor Development.
 */

package dg4l.chestutils.modules;

import dg4l.chestutils.ChestUtils;
import dg4l.chestutils.mixin.ChunkWaypointAccessor;
import dg4l.chestutils.mixin.Vec3iWaypointAccessor;
import meteordevelopment.meteorclient.events.entity.EntityAddedEvent;
import meteordevelopment.meteorclient.events.game.GameLeftEvent;
import meteordevelopment.meteorclient.events.packets.PacketEvent;
import meteordevelopment.meteorclient.events.world.TickEvent;
import meteordevelopment.meteorclient.gui.GuiTheme;
import meteordevelopment.meteorclient.gui.widgets.WWidget;
import meteordevelopment.meteorclient.gui.widgets.containers.WHorizontalList;
import meteordevelopment.meteorclient.gui.widgets.pressable.WButton;
import meteordevelopment.meteorclient.settings.BoolSetting;
import meteordevelopment.meteorclient.settings.IntSetting;
import meteordevelopment.meteorclient.settings.Setting;
import meteordevelopment.meteorclient.settings.SettingGroup;
import meteordevelopment.meteorclient.systems.modules.Module;
import meteordevelopment.meteorclient.systems.waypoints.Waypoint;
import meteordevelopment.meteorclient.systems.waypoints.Waypoints;
import meteordevelopment.meteorclient.utils.Utils;
import meteordevelopment.meteorclient.utils.player.PlayerUtils;
import meteordevelopment.orbit.EventHandler;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.client.multiplayer.PlayerInfo;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Vec3i;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.ListTag;
import net.minecraft.nbt.Tag;
import net.minecraft.network.chat.Component;
import net.minecraft.network.chat.contents.TranslatableContents;
import net.minecraft.network.protocol.game.ClientboundRespawnPacket;
import net.minecraft.network.protocol.game.ClientboundSystemChatPacket;
import net.minecraft.network.protocol.game.ClientboundTrackedWaypointPacket;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.level.block.BedBlock;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.RespawnAnchorBlock;
import net.minecraft.world.waypoints.TrackedWaypoint;
import net.minecraft.world.waypoints.TrackedWaypointManager;

import java.util.*;

/**
 * Logs where players respawn. The server never sends anyone's bed, but a respawning player is removed and added again at
 * their respawn point, so the first place they show up after dying is it. That's seen as the player itself or as their
 * locator bar waypoint, which works further away but is only exact inside your view distance.
 */
public class BedLogger extends Module {
    private static final int MAX_LOGS = 500;
    /** Players and waypoints arrive separately, so wait a moment for the more precise one. */
    private static final int SETTLE_TICKS = 5;
    /** The body is removed 20 ticks after dying. Until then a new waypoint may just be the body. */
    private static final int BODY_TICKS = 25;

    private final SettingGroup sgGeneral = settings.getDefaultGroup();

    private final Setting<Boolean> chat = sgGeneral.add(new BoolSetting.Builder()
        .name("chat")
        .description("Tells you in chat when someone respawns.")
        .defaultValue(true)
        .build()
    );

    private final Setting<Boolean> waypoints = sgGeneral.add(new BoolSetting.Builder()
        .name("save-waypoints")
        .description("Keeps a waypoint at each player's last respawn point.")
        .defaultValue(false)
        .build()
    );

    private final Setting<Boolean> ignoreSpawn = sgGeneral.add(new BoolSetting.Builder()
        .name("ignore-world-spawn")
        .description("Doesn't log players without a bed that respawn near the world spawn.")
        .defaultValue(true)
        .build()
    );

    private final Setting<Integer> spawnRadius = sgGeneral.add(new IntSetting.Builder()
        .name("spawn-radius")
        .description("How far from the world spawn still counts as it.")
        .defaultValue(32)
        .min(0)
        .sliderMax(128)
        .visible(ignoreSpawn::get)
        .build()
    );

    private final Setting<Integer> maxWait = sgGeneral.add(new IntSetting.Builder()
        .name("max-wait")
        .description("How long after a death to watch for the respawn, in seconds. Too long may log players that just walked up to you.")
        .defaultValue(60)
        .min(5)
        .sliderRange(5, 300)
        .build()
    );

    private enum Kind {
        Bed("bed"), Anchor("respawn anchor"), Exact("respawn point"), Chunk("chunk");

        final String title;

        Kind(String title) {
            this.title = title;
        }
    }

    /** exact is false if only the chunk is known, pos is its center then. */
    private record Spot(BlockPos pos, boolean exact) {
    }

    private static class Death {
        final String name;
        final int tick;
        final BlockPos pos; // null if we didn't see it
        Spot spot;
        int foundTick;

        Death(String name, int tick, BlockPos pos) {
            this.name = name;
            this.tick = tick;
            this.pos = pos;
        }
    }

    private record Log(UUID uuid, String name, Kind kind, BlockPos pos, String dimension, long time) {
    }

    /** Only new waypoints matter, the existing ones just move around. */
    private final TrackedWaypointManager waypointListener = new TrackedWaypointManager() {
        @Override
        public void trackWaypoint(TrackedWaypoint waypoint) {
            onWaypoint(waypoint);
        }

        @Override
        public void updateWaypoint(TrackedWaypoint waypoint) {
        }

        @Override
        public void untrackWaypoint(TrackedWaypoint waypoint) {
        }
    };

    private final Map<UUID, Death> deaths = new HashMap<>();
    private final List<Player> added = new ArrayList<>();
    private final Map<String, List<Log>> logs = new HashMap<>(); // by server
    private ClientLevel level;
    private int ticks;

    public BedLogger() {
        super(ChestUtils.CATEGORY, "bed-logger", "Logs where players respawn after dying, using the players around you and the locator bar.");
    }

    @Override
    public void onActivate() {
        reset();
    }

    @Override
    public void onDeactivate() {
        reset();
    }

    @EventHandler
    private void onGameLeft(GameLeftEvent event) {
        reset();
    }

    private void reset() {
        deaths.clear();
        added.clear();
    }

    // Deaths

    @EventHandler
    private void onReceivePacket(PacketEvent.Receive event) {
        switch (event.packet) {
            case ClientboundSystemChatPacket packet when !packet.overlay() -> mc.execute(() -> onMessage(packet.content()));
            case ClientboundTrackedWaypointPacket packet -> mc.execute(() -> packet.apply(waypointListener));
            // You respawned or changed dimension, so every waypoint is sent again and doesn't mean anything
            case ClientboundRespawnPacket _ -> mc.execute(this::reset);
            default -> {
            }
        }
    }

    private void onMessage(Component message) {
        if (!isActive() || mc.getConnection() == null) return;
        if (!(message.getContents() instanceof TranslatableContents contents) || !contents.getKey().startsWith("death.")) return;
        if (contents.getArgs().length == 0 || !(contents.getArgs()[0] instanceof Component victim)) return;

        // Shift clicking a name inserts the real one, without team prefixes. For pets it's their UUID.
        String name = victim.getStyle().getInsertion();
        if (name == null) name = victim.getString();

        PlayerInfo info = mc.getConnection().getPlayerInfo(name);
        if (info != null) onDeath(info.getProfile().id(), name, null);
    }

    private void onDeath(UUID uuid, String name, BlockPos pos) {
        if (mc.player == null || uuid.equals(mc.player.getUUID())) return;
        Death death = deaths.get(uuid);

        // The message and the body are the same death
        if (death != null && death.spot == null && ticks - death.tick < BODY_TICKS) {
            if (death.pos == null && pos != null) deaths.put(uuid, new Death(name, death.tick, pos));
            return;
        }
        if (death == null || death.spot == null) deaths.put(uuid, new Death(name, ticks, pos));
    }

    // Respawns

    @EventHandler
    private void onEntityAdded(EntityAddedEvent event) {
        if (event.entity instanceof Player player) added.add(player);
    }

    private void onWaypoint(TrackedWaypoint waypoint) {
        if (!isActive()) return;
        UUID uuid = waypoint.id().left().orElse(null);
        Death death = uuid == null ? null : deaths.get(uuid);
        if (death == null) return;

        Spot spot;
        if (waypoint instanceof Vec3iWaypointAccessor exact) {
            Vec3i pos = exact.chestutils$getVector();
            spot = new Spot(new BlockPos(pos.getX(), pos.getY(), pos.getZ()), true);
        } else if (waypoint instanceof ChunkWaypointAccessor chunk) {
            ChunkPos pos = chunk.chestutils$getChunkPos();
            spot = new Spot(new BlockPos(pos.x() * 16 + 8, 0, pos.z() * 16 + 8), false);
        } else {
            // Too far away, only the direction is known. Later positions aren't the respawn point anymore.
            if (death.spot == null) deaths.remove(uuid);
            return;
        }

        boolean maybeBody = ticks - death.tick < BODY_TICKS && death.pos != null && distance(death.pos, spot.pos) < 32;
        if (!maybeBody) found(death, spot);
    }

    private void found(Death death, Spot spot) {
        if (death.spot == null) death.foundTick = ticks;
        else if (death.spot.exact || !spot.exact) return;
        death.spot = spot;
    }

    @EventHandler
    private void onTick(TickEvent.Post event) {
        if (!Utils.canUpdate()) return;
        ticks++;
        if (level != mc.level) {
            level = mc.level;
            reset();
        }

        // Handled a tick later, so their health has arrived and it isn't just the body coming into view
        for (Player player : added) {
            Death death = deaths.get(player.getUUID());
            if (death != null && player.isAlive() && !player.isRemoved()) found(death, new Spot(player.blockPosition(), true));
        }
        added.clear();

        for (Player player : mc.level.players()) {
            if (player.isDeadOrDying()) onDeath(player.getUUID(), player.getGameProfile().name(), player.blockPosition());
        }

        for (Iterator<Map.Entry<UUID, Death>> it = deaths.entrySet().iterator(); it.hasNext(); ) {
            Map.Entry<UUID, Death> entry = it.next();
            Death death = entry.getValue();

            if (death.spot == null) {
                if (ticks - death.tick > maxWait.get() * 20) it.remove();
            } else if (ticks - death.foundTick >= SETTLE_TICKS) {
                it.remove();
                log(entry.getKey(), death);
            }
        }
    }

    private void log(UUID uuid, Death death) {
        BlockPos pos = death.spot.pos;
        Kind kind = death.spot.exact ? Kind.Exact : Kind.Chunk;

        if (kind == Kind.Exact) {
            BlockPos block = findRespawnBlock(pos);
            if (block != null) {
                pos = block;
                kind = mc.level.getBlockState(block).getBlock() instanceof BedBlock ? Kind.Bed : Kind.Anchor;
            }
        }

        boolean hasBlock = kind == Kind.Bed || kind == Kind.Anchor;
        if (ignoreSpawn.get() && !hasBlock && distance(mc.level.getRespawnData().pos(), pos) <= spawnRadius.get()) return;

        Log log = new Log(uuid, death.name, kind, pos, PlayerUtils.getDimension().name(), System.currentTimeMillis());
        List<Log> list = logs();
        list.removeIf(l -> l.uuid.equals(uuid) && l.kind == log.kind && l.pos.equals(log.pos) && l.dimension.equals(log.dimension));
        list.add(log);
        if (list.size() > MAX_LOGS) list.removeFirst();

        if (chat.get()) info("(highlight)%s(default) respawned: %s at (highlight)%s(default).", log.name, kind.title, coords(log));
        if (waypoints.get()) saveWaypoint(log);
    }

    /** Players stand up right next to their bed or anchor. */
    private BlockPos findRespawnBlock(BlockPos center) {
        BlockPos best = null;
        for (BlockPos pos : BlockPos.betweenClosed(center.offset(-2, -2, -2), center.offset(2, 2, 2))) {
            Block block = mc.level.getBlockState(pos).getBlock();
            if (!(block instanceof BedBlock || block instanceof RespawnAnchorBlock)) continue;
            if (best == null || pos.distSqr(center) < best.distSqr(center)) best = pos.immutable();
        }
        return best;
    }

    private void saveWaypoint(Log log) {
        String name = log.name + " (bed)";
        BlockPos pos = log.kind == Kind.Chunk ? log.pos.atY(mc.player.getBlockY()) : log.pos;

        for (Waypoint waypoint : Waypoints.get()) {
            if (!waypoint.name.get().equals(name)) continue;
            waypoint.pos.set(pos);
            waypoint.dimension.set(PlayerUtils.getDimension());
            Waypoints.get().save();
            return;
        }
        Waypoints.get().add(new Waypoint.Builder().name(name).pos(pos).dimension(PlayerUtils.getDimension()).build());
    }

    /** Horizontal, because the height isn't always known. */
    private static double distance(BlockPos a, BlockPos b) {
        return Math.hypot(a.getX() - b.getX(), a.getZ() - b.getZ());
    }

    private static String coords(Log log) {
        if (log.kind == Kind.Chunk) return "~%d, ~%d".formatted(log.pos.getX(), log.pos.getZ());
        return "%d, %d, %d".formatted(log.pos.getX(), log.pos.getY(), log.pos.getZ());
    }

    // Log

    private List<Log> logs() {
        return logs.computeIfAbsent(Utils.getWorldName(), _ -> new ArrayList<>());
    }

    @Override
    public WWidget getWidget(GuiTheme theme) {
        WHorizontalList list = theme.horizontalList();
        WButton print = list.add(theme.button("Print")).widget();
        print.action = this::print;
        WButton clear = list.add(theme.button("Clear")).widget();
        clear.action = () -> {
            if (Utils.canUpdate()) logs().clear();
        };
        return list;
    }

    private void print() {
        if (!Utils.canUpdate()) return;
        if (logs().isEmpty()) {
            info("Nobody logged on this server yet.");
            return;
        }

        long now = System.currentTimeMillis();
        for (Log log : logs()) {
            info("(highlight)%s(default): %s at (highlight)%s(default) in %s, %s ago.", log.name, log.kind.title, coords(log), log.dimension, ago(now - log.time));
        }
    }

    private static String ago(long ms) {
        long minutes = ms / 60000;
        if (minutes < 60) return minutes + "m";
        if (minutes < 60 * 24) return minutes / 60 + "h " + minutes % 60 + "m";
        return minutes / (60 * 24) + "d";
    }

    @Override
    public CompoundTag toTag() {
        CompoundTag tag = super.toTag();
        if (tag == null) return null;

        CompoundTag servers = new CompoundTag();
        logs.forEach((server, list) -> {
            if (list.isEmpty()) return;
            ListTag entries = new ListTag();
            for (Log log : list) {
                CompoundTag t = new CompoundTag();
                t.putString("uuid", log.uuid.toString());
                t.putString("name", log.name);
                t.putString("kind", log.kind.name());
                t.putInt("x", log.pos.getX());
                t.putInt("y", log.pos.getY());
                t.putInt("z", log.pos.getZ());
                t.putString("dimension", log.dimension);
                t.putLong("time", log.time);
                entries.add(t);
            }
            servers.put(server, entries);
        });
        tag.put("logs", servers);
        return tag;
    }

    @Override
    public Module fromTag(CompoundTag tag) {
        super.fromTag(tag);

        logs.clear();
        CompoundTag servers = tag.getCompoundOrEmpty("logs");
        for (String server : servers.keySet()) {
            List<Log> list = new ArrayList<>();
            for (Tag entry : servers.getListOrEmpty(server)) {
                if (!(entry instanceof CompoundTag t)) continue;
                try {
                    list.add(new Log(
                        UUID.fromString(t.getStringOr("uuid", "")), t.getStringOr("name", "?"), Kind.valueOf(t.getStringOr("kind", "")),
                        new BlockPos(t.getIntOr("x", 0), t.getIntOr("y", 0), t.getIntOr("z", 0)),
                        t.getStringOr("dimension", "Overworld"), t.getLongOr("time", 0)
                    ));
                } catch (IllegalArgumentException _) {
                    // Broken entry
                }
            }
            if (!list.isEmpty()) logs.put(server, list);
        }
        return this;
    }
}

