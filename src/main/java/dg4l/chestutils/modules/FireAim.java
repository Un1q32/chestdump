/*
 * This file is part of the Meteor Client distribution (https://github.com/MeteorDevelopment/meteor-client).
 * Copyright (c) Meteor Development.
 */

package dg4l.chestutils.modules;

import meteordevelopment.meteorclient.utils.player.Rotations;
import net.minecraft.core.BlockPos;
import net.minecraft.world.level.block.BaseFireBlock;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.Vec3;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;

import static meteordevelopment.meteorclient.MeteorClient.mc;

/** Finds the rotation that throws an item into a nearby fire or lava block, or against the side of a cactus. */
public class FireAim {
    private static final int MAX_TARGETS_TRIED = 12;

    // Matches CactusBlock: collision box is 14/16 wide and 15/16 tall. Items are only destroyed touching its sides.
    private static final double CACTUS_INSET = 1.0 / 16.0;
    private static final double CACTUS_TOP = 15.0 / 16.0;
    // Matches ItemEntity: 0.25 x 0.25, position is the bottom center.
    private static final double ITEM_HALF_WIDTH = 0.125;
    private static final double ITEM_HEIGHT = 0.25;

    public double yaw, pitch;

    private int range;
    private BlockPos lockedTarget;
    private Vec3 lockedFrom;
    private long noTargetUntil;

    public void reset() {
        lockedTarget = null;
        lockedFrom = null;
        noTargetUntil = 0;
    }

    /**
     * Sets yaw and pitch to a throw that lands in a fire/lava block or hits the side of a cactus.
     * Cactus blocks are preferred over fire and lava because they also destroy items that can't burn (like netherite).
     * False if no target in range can be reached.
     */
    public boolean aim(int range) {
        this.range = range;
        Vec3 here = mc.player.position();

        if (lockedTarget != null && isTarget(lockedTarget) && inRange(lockedTarget)) {
            if (here.equals(lockedFrom)) return true;

            // Stay on a locked cactus when the player moves, but search again after moving away from a fire or
            // lava block because a cactus may now be reachable and cacti are preferred.
            if (isCactus(lockedTarget) && aimAt(lockedTarget)) {
                lockedFrom = here;
                return true;
            }
        }

        lockedTarget = null;
        if (System.currentTimeMillis() < noTargetUntil) return false;

        for (BlockPos target : findTargets()) {
            if (aimAt(target)) {
                lockedTarget = target;
                lockedFrom = here;
                return true;
            }
        }

        noTargetUntil = System.currentTimeMillis() + 250;
        return false;
    }

    private boolean aimAt(BlockPos target) {
        double yaw = Rotations.getYaw(Vec3.atCenterOf(target));
        double pitch = isCactus(target) ? pitchIntoCactus(target, yaw) : pitchIntoFire(target, yaw);
        if (Double.isNaN(pitch)) return false;
        this.yaw = yaw;
        this.pitch = pitch;
        return true;
    }

    private boolean isTarget(BlockPos pos) {
        return isCactus(pos) || isFireOrLava(pos);
    }

    private boolean isCactus(BlockPos pos) {
        return mc.level.getBlockState(pos).is(Blocks.CACTUS);
    }

    private boolean isFireOrLava(BlockPos pos) {
        BlockState state = mc.level.getBlockState(pos);
        return state.getBlock() instanceof BaseFireBlock || state.is(Blocks.LAVA);
    }

    private boolean inRange(BlockPos pos) {
        BlockPos center = mc.player.blockPosition();
        int r = range;
        return Math.abs(pos.getX() - center.getX()) <= r && Math.abs(pos.getY() - center.getY()) <= r && Math.abs(pos.getZ() - center.getZ()) <= r;
    }

    /** Cactus blocks first, then fire and lava blocks; closest first within each kind. */
    private List<BlockPos> findTargets() {
        BlockPos center = mc.player.blockPosition();
        Vec3 eyes = mc.player.getEyePosition();
        int r = range;
        List<BlockPos> cacti = new ArrayList<>();
        List<BlockPos> fires = new ArrayList<>();

        for (BlockPos pos : BlockPos.betweenClosed(center.offset(-r, -r, -r), center.offset(r, r, r))) {
            if (isCactus(pos)) cacti.add(pos.immutable());
            else if (isFireOrLava(pos)) fires.add(pos.immutable());
        }

        Comparator<BlockPos> byDistance = Comparator.comparingDouble(pos -> eyes.distanceToSqr(Vec3.atCenterOf(pos)));
        cacti.sort(byDistance);
        fires.sort(byDistance);

        List<BlockPos> targets = new ArrayList<>();
        addClosest(targets, cacti);
        addClosest(targets, fires);
        return targets;
    }

    private static void addClosest(List<BlockPos> targets, List<BlockPos> candidates) {
        int count = Math.min(candidates.size(), MAX_TARGETS_TRIED);
        for (int i = 0; i < count; i++) targets.add(candidates.get(i));
    }

    /**
     * Pitch that makes a dropped item land in a fire or lava block. Simulates the throw the way the server does it
     * (from 0.3 below the eyes, 0.3 speed plus 0.1 up, then 0.04 gravity and 0.98 drag per tick) and picks the
     * pitch whose path passes closest to the middle of the block. Paths stop at the first block they'd hit.
     * NaN if no path reaches the block.
     */
    private double pitchIntoFire(BlockPos fire, double yaw) {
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
                    if (!mc.level.noBlockCollision(null, new AABB(x - ITEM_HALF_WIDTH, y, z - ITEM_HALF_WIDTH, x + ITEM_HALF_WIDTH, y + ITEM_HEIGHT, z + ITEM_HALF_WIDTH))) break path;

                    double dx = x - fx, dy = y - fy, dz = z - fz;
                    boolean inBlock = Math.abs(dx) < 0.5 && Math.abs(dz) < 0.5 && y >= fire.getY() && y < fire.getY() + 1;
                    double dist = dx * dx + dy * dy + dz * dz;
                    if (inBlock && dist < bestDist) {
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

    /**
     * Pitch that makes a dropped item hit a side of a cactus block. Cactus only destroys items that touch its sides,
     * so paths that come down onto its top face are rejected. Simulates the throw the same way as
     * {@link #pitchIntoFire(BlockPos, double)} and picks the side hit closest to the middle of the block.
     * NaN if no path hits a side.
     */
    private double pitchIntoCactus(BlockPos cactus, double yaw) {
        double boxMinX = cactus.getX() + CACTUS_INSET, boxMaxX = cactus.getX() + 1 - CACTUS_INSET;
        double boxMinY = cactus.getY(), boxMaxY = cactus.getY() + CACTUS_TOP;
        double boxMinZ = cactus.getZ() + CACTUS_INSET, boxMaxZ = cactus.getZ() + 1 - CACTUS_INSET;
        double cx = cactus.getX() + 0.5, cy = cactus.getY() + 0.5, cz = cactus.getZ() + 0.5;
        double sinYaw = Math.sin(Math.toRadians(yaw)), cosYaw = Math.cos(Math.toRadians(yaw));
        double bestPitch = Double.NaN, bestDist = Double.MAX_VALUE;

        for (int pitch = -90; pitch <= 90; pitch++) {
            double sinPitch = Math.sin(Math.toRadians(pitch)), cosPitch = Math.cos(Math.toRadians(pitch));
            double x = mc.player.getX(), y = mc.player.getEyeY() - 0.3, z = mc.player.getZ();
            double vx = -sinYaw * cosPitch * 0.3, vy = -sinPitch * 0.3 + 0.1, vz = cosYaw * cosPitch * 0.3;

            path:
            for (int tick = 0; tick < 40; tick++) {
                vy -= 0.04;

                for (int step = 0; step < 4; step++) {
                    double px = x, py = y, pz = z;
                    x += vx / 4; y += vy / 4; z += vz / 4;

                    boolean prevInFootprint = px + ITEM_HALF_WIDTH > boxMinX && px - ITEM_HALF_WIDTH < boxMaxX
                        && pz + ITEM_HALF_WIDTH > boxMinZ && pz - ITEM_HALF_WIDTH < boxMaxZ;
                    boolean inFootprint = x + ITEM_HALF_WIDTH > boxMinX && x - ITEM_HALF_WIDTH < boxMaxX
                        && z + ITEM_HALF_WIDTH > boxMinZ && z - ITEM_HALF_WIDTH < boxMaxZ;
                    boolean inHeight = y + ITEM_HEIGHT > boxMinY && y < boxMaxY;

                    // The item just entered the cactus from the side, below its top face. Entering the footprint from
                    // above means it would land on top (where cactus doesn't hurt it), so only side entries count.
                    if (inFootprint && inHeight && !prevInFootprint && py < boxMaxY - 0.02) {
                        double dx = x - cx, dy = y + ITEM_HEIGHT / 2 - cy, dz = z - cz;
                        double dist = dx * dx + dy * dy + dz * dz;
                        if (dist < bestDist) {
                            bestDist = dist;
                            bestPitch = pitch;
                        }
                        break path;
                    }

                    if (!mc.level.noBlockCollision(null, new AABB(x - ITEM_HALF_WIDTH, y, z - ITEM_HALF_WIDTH, x + ITEM_HALF_WIDTH, y + ITEM_HEIGHT, z + ITEM_HALF_WIDTH))) break path;
                }

                vx *= 0.98; vy *= 0.98; vz *= 0.98;
                if (y < cactus.getY() - 1) break;
            }
        }

        return bestPitch;
    }
}
