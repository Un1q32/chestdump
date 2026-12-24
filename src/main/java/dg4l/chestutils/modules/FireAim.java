/*
 * This file is part of the Meteor Client distribution (https://github.com/MeteorDevelopment/meteor-client).
 * Copyright (c) Meteor Development.
 */

package dg4l.chestutils.modules;

import meteordevelopment.meteorclient.utils.player.Rotations;
import net.minecraft.core.BlockPos;
import net.minecraft.world.level.block.BaseFireBlock;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.Vec3;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;

import static meteordevelopment.meteorclient.MeteorClient.mc;

/** Finds the rotation that throws an item into a nearby fire. */
public class FireAim {
    private static final int MAX_FIRES_TRIED = 12;

    public double yaw, pitch;

    private int range;
    private BlockPos lockedFire;
    private Vec3 lockedFrom;
    private long noFireUntil;

    public void reset() {
        lockedFire = null;
        lockedFrom = null;
        noFireUntil = 0;
    }

    /** Sets yaw and pitch to a throw that lands in a fire. False if no fire in range can be reached. */
    public boolean aim(int range) {
        this.range = range;
        Vec3 here = mc.player.position();

        if (lockedFire != null && isFire(lockedFire) && inRange(lockedFire)) {
            if (here.equals(lockedFrom)) return true;
            if (aimAt(lockedFire)) {
                lockedFrom = here;
                return true;
            }
        }

        // Pick a new fire: the closest one we can reach. If none can be reached, don't search again for every item,
        // but do look again shortly in case the fire spreads somewhere reachable.
        lockedFire = null;
        if (System.currentTimeMillis() < noFireUntil) return false;

        for (BlockPos fire : findFires()) {
            if (aimAt(fire)) {
                lockedFire = fire;
                lockedFrom = here;
                return true;
            }
        }

        noFireUntil = System.currentTimeMillis() + 250;
        return false;
    }

    private boolean aimAt(BlockPos fire) {
        double yaw = Rotations.getYaw(Vec3.atCenterOf(fire));
        double pitch = pitchInto(fire, yaw);
        if (Double.isNaN(pitch)) return false;
        this.yaw = yaw;
        this.pitch = pitch;
        return true;
    }

    private boolean isFire(BlockPos pos) {
        return mc.level.getBlockState(pos).getBlock() instanceof BaseFireBlock;
    }

    private boolean inRange(BlockPos pos) {
        BlockPos center = mc.player.blockPosition();
        int r = range;
        return Math.abs(pos.getX() - center.getX()) <= r && Math.abs(pos.getY() - center.getY()) <= r && Math.abs(pos.getZ() - center.getZ()) <= r;
    }

    /** Fires in range, closest first (at most MAX_FIRES_TRIED of them). */
    private List<BlockPos> findFires() {
        BlockPos center = mc.player.blockPosition();
        Vec3 eyes = mc.player.getEyePosition();
        int r = range;
        List<BlockPos> fires = new ArrayList<>();

        for (BlockPos pos : BlockPos.betweenClosed(center.offset(-r, -r, -r), center.offset(r, r, r))) {
            if (isFire(pos)) fires.add(pos.immutable());
        }

        fires.sort(Comparator.comparingDouble(pos -> eyes.distanceToSqr(Vec3.atCenterOf(pos))));
        return fires.size() > MAX_FIRES_TRIED ? fires.subList(0, MAX_FIRES_TRIED) : fires;
    }

    /**
     * Pitch that makes a dropped item land in the fire block. Simulates the throw the way the server does it
     * (from 0.3 below the eyes, 0.3 speed plus 0.1 up, then 0.04 gravity and 0.98 drag per tick) and picks the
     * pitch whose path passes closest to the middle of the fire. Paths stop at the first block they'd hit.
     * NaN if no path reaches the fire block.
     */
    private double pitchInto(BlockPos fire, double yaw) {
        double fx = fire.getX() + 0.5, fy = fire.getY() + 0.25, fz = fire.getZ() + 0.5;
        double sinYaw = Math.sin(Math.toRadians(yaw)), cosYaw = Math.cos(Math.toRadians(yaw));
        double bestPitch = Double.NaN, bestDist = Double.MAX_VALUE;

        for (int pitch = -90; pitch <= 90; pitch++) {
            double sinPitch = Math.sin(Math.toRadians(pitch)), cosPitch = Math.cos(Math.toRadians(pitch));
            double x = mc.player.getX(), y = mc.player.getEyeY() - 0.3, z = mc.player.getZ();
            double vx = -sinYaw * cosPitch * 0.3, vy = -sinPitch * 0.3 + 0.1, vz = cosYaw * cosPitch * 0.3;

            path:
            for (int tick = 0; tick < 40; tick++) {
                vy -= 0.04;

                // Move in small steps so the item can't skip through a block, and stop where it would hit one.
                for (int step = 0; step < 4; step++) {
                    x += vx / 4; y += vy / 4; z += vz / 4;
                    if (!mc.level.noBlockCollision(null, new AABB(x - 0.125, y, z - 0.125, x + 0.125, y + 0.25, z + 0.125))) break path;

                    double dx = x - fx, dy = y - fy, dz = z - fz;
                    boolean inFire = Math.abs(dx) < 0.5 && Math.abs(dz) < 0.5 && y >= fire.getY() && y < fire.getY() + 1;
                    double dist = dx * dx + dy * dy + dz * dz;
                    if (inFire && dist < bestDist) {
                        bestDist = dist;
                        bestPitch = pitch;
                    }
                }

                vx *= 0.98; vy *= 0.98; vz *= 0.98;
                if (y < fire.getY() - 1) break;
            }
        }

        return bestPitch;
    }
}

