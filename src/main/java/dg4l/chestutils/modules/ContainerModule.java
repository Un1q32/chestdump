/*
 * This file is part of the Meteor Client distribution (https://github.com/MeteorDevelopment/meteor-client).
 * Copyright (c) Meteor Development.
 */

package dg4l.chestutils.modules;

import meteordevelopment.meteorclient.events.world.TickEvent;
import meteordevelopment.meteorclient.settings.*;
import meteordevelopment.meteorclient.systems.modules.Category;
import meteordevelopment.meteorclient.systems.modules.Module;
import meteordevelopment.meteorclient.utils.Utils;
import meteordevelopment.meteorclient.utils.player.Rotations;
import meteordevelopment.orbit.EventHandler;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.core.BlockPos;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.block.entity.BlockEntity;
import net.minecraft.world.level.block.entity.BlockEntityType;
import net.minecraft.world.level.block.entity.EnderChestBlockEntity;
import net.minecraft.world.phys.Vec3;

import java.util.HashMap;
import java.util.List;
import java.util.Map;

/**
 * Base for modules that go through all containers in reach, closest first, without showing their screens.
 * The next container is requested as soon as the previous one is finished.
 */
public abstract class ContainerModule extends Module implements SilentContainers.Handler {
    private static final long RETRY_DELAY = 2000;
    private static final long REFUSED_DELAY = 10_000;
    private static final int ROTATION_TIMEOUT = 20;

    protected final SettingGroup sgGeneral = settings.getDefaultGroup();

    private final Setting<List<BlockEntityType<?>>> containers;
    private final Setting<Integer> rescan;
    private final Setting<Boolean> rotate;

    /** contents is null if the server refused to open it. */
    private record Visit(List<ItemStack> contents, long time) {
    }

    private final Map<BlockPos, Visit> visited = new HashMap<>();
    private ClientLevel level;
    private SilentContainers.Session session;
    private int rotating;

    protected ContainerModule(Category category, String name, String description, int defaultRescan, BlockEntityType<?>... defaultContainers) {
        super(category, name, description);

        containers = sgGeneral.add(new StorageBlockListSetting.Builder()
            .name("containers")
            .description("Which containers to open. Opening a trapped chest triggers its redstone. Ender chests are always ignored.")
            .defaultValue(defaultContainers)
            .build()
        );

        rescan = sgGeneral.add(new IntSetting.Builder()
            .name("rescan")
            .description("Check containers again after this many seconds. 0 checks each one once, until you toggle the module.")
            .defaultValue(defaultRescan)
            .min(0)
            .sliderMax(300)
            .build()
        );

        rotate = sgGeneral.add(new BoolSetting.Builder()
            .name("rotate")
            .description("Looks at each container server side before opening it. Slower, but some anticheats need it.")
            .defaultValue(false)
            .build()
        );
    }

    /** Whether there is anything to do in a container with these contents. */
    protected abstract boolean hasWork(List<ItemStack> contents);

    /** Called when a container with work is open. Has to call {@link #finish} once done, now or later. */
    protected abstract void process(SilentContainers.Session session);

    /** Called every tick until the open container is finished. */
    protected void tickSession(SilentContainers.Session session) {
    }

    @Override
    public void onActivate() {
        reset();
    }

    @Override
    public void onDeactivate() {
        if (session != null) session.close();
        reset();
    }

    private void reset() {
        visited.clear();
        session = null;
        rotating = 0;
    }

    @EventHandler
    private void onTick(TickEvent.Post event) {
        if (!Utils.canUpdate()) return;
        if (level != mc.level) {
            level = mc.level;
            reset();
        }

        if (session != null) {
            if (session.isOpen()) tickSession(session);
            else session = null; // Closed because you did something else, it will be opened again
            if (session != null) return;
        }

        // The rotation may never run if something else clears it
        if (rotating > 0 && --rotating > 0) return;
        next();
    }

    /** Whether the module may look for containers right now. */
    protected boolean canRun() {
        return true;
    }

    private void next() {
        if (!isActive() || session != null || !SilentContainers.canRequest() || !canRun()) return;

        BlockPos pos = findContainer();
        if (pos == null) return;

        if (!rotate.get()) {
            SilentContainers.request(pos, this);
            return;
        }

        rotating = ROTATION_TIMEOUT;
        Rotations.rotate(Rotations.getYaw(pos), Rotations.getPitch(pos), () -> {
            rotating = 0;
            if (isActive() && session == null && SilentContainers.canRequest() && mc.level.getBlockEntity(pos) != null) SilentContainers.request(pos, this);
        });
    }

    private BlockPos findContainer() {
        BlockPos best = null;
        double bestDistance = Double.MAX_VALUE;

        for (BlockEntity be : Utils.blockEntities()) {
            if (!containers.get().contains(be.getType()) || be instanceof EnderChestBlockEntity || !SilentContainers.isOpenable(be)) continue;

            double distance = mc.player.getEyePosition().distanceToSqr(Vec3.atCenterOf(be.getBlockPos()));
            if (distance >= bestDistance || !shouldVisit(SilentContainers.getKey(be.getBlockPos()))) continue;

            best = be.getBlockPos();
            bestDistance = distance;
        }

        return best == null ? null : best.immutable();
    }

    private boolean shouldVisit(BlockPos key) {
        Visit visit = visited.get(key);
        if (visit == null) return true;

        long age = System.currentTimeMillis() - visit.time;
        if (visit.contents == null) return age > REFUSED_DELAY;
        if (rescan.get() > 0 && age > rescan.get() * 1000L) return true;

        // The contents get updated by the server's replies, so this is about what is actually left
        return age > RETRY_DELAY && hasWork(visit.contents);
    }

    @Override
    public final void onOpened(SilentContainers.Session session) {
        if (!isActive()) {
            session.close();
            return;
        }

        this.session = session;
        if (session.isStorage() && hasWork(session.items)) process(session);
        else finish(session);
    }

    @Override
    public final void onRefused(BlockPos key) {
        visited.put(key, new Visit(null, System.currentTimeMillis()));
    }

    /** Closes the container and goes on with the next one. */
    protected final void finish(SilentContainers.Session session) {
        if (this.session != session) return;
        this.session = null;

        if (session.isOpen()) {
            // Never click around in menus that aren't storage, treat them like containers that don't open
            visited.put(session.key, new Visit(session.isStorage() ? session.items : null, System.currentTimeMillis()));
            session.close();
        }
        next();
    }

    @Override
    public String getInfoString() {
        return Integer.toString(visited.size());
    }
}

