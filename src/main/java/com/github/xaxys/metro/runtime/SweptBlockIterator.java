package com.github.xaxys.metro.runtime;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.UUID;

import org.bukkit.Location;
import org.bukkit.World;

import com.github.xaxys.metro.model.BlockPos;

/**
 * Exact 3D voxel segment traversal (Amanatides-Woo DDA) between two locations.
 *
 * <p>Visits every block intersected by {@code from -> to} in chronological order so high-speed
 * minecarts (speed &gt;= 1.0 block/tick) never skip a 1-block station platform or router rail.
 * Segments longer than {@value #MAX_MANHATTAN_STEPS} blocks (for example plugin teleports) fall
 * back to only the destination block so a teleport can never stall the main thread.</p>
 */
public final class SweptBlockIterator {

    public static final int MAX_MANHATTAN_STEPS = 64;

    private SweptBlockIterator() {
    }

    /**
     * Sweeps all blocks traversed from {@code from} to {@code to} (inclusive of both endpoints).
     * Returns an empty list if {@code to} or its world is null.
     */
    public static List<BlockPos> sweep(Location from, Location to) {
        if (to == null) {
            return Collections.emptyList();
        }
        World toWorld = to.getWorld();
        if (toWorld == null) {
            return Collections.emptyList();
        }
        UUID worldId = toWorld.getUID();
        if (from == null || from.getWorld() == null || !worldId.equals(from.getWorld().getUID())) {
            return Collections.singletonList(
                    new BlockPos(worldId, to.getBlockX(), to.getBlockY(), to.getBlockZ()));
        }
        return sweep(worldId, from.getX(), from.getY(), from.getZ(), to.getX(), to.getY(), to.getZ());
    }

    /**
     * Sweeps all integer block voxels crossed by the segment {@code (fx, fy, fz) -> (tx, ty, tz)}.
     */
    public static List<BlockPos> sweep(
            UUID worldId,
            double fx,
            double fy,
            double fz,
            double tx,
            double ty,
            double tz) {
        if (worldId == null) {
            return Collections.emptyList();
        }
        if (!Double.isFinite(fx) || !Double.isFinite(fy) || !Double.isFinite(fz)
                || !Double.isFinite(tx) || !Double.isFinite(ty) || !Double.isFinite(tz)) {
            return Collections.emptyList();
        }

        int x = floor(fx);
        int y = floor(fy);
        int z = floor(fz);
        int ex = floor(tx);
        int ey = floor(ty);
        int ez = floor(tz);

        if (x == ex && y == ey && z == ez) {
            return Collections.singletonList(new BlockPos(worldId, x, y, z));
        }

        long manhattan = Math.abs((long) ex - x) + Math.abs((long) ey - y) + Math.abs((long) ez - z);
        if (manhattan > MAX_MANHATTAN_STEPS) {
            return Collections.singletonList(new BlockPos(worldId, ex, ey, ez));
        }

        List<BlockPos> result = new ArrayList<BlockPos>((int) manhattan + 1);
        result.add(new BlockPos(worldId, x, y, z));

        double dx = tx - fx;
        double dy = ty - fy;
        double dz = tz - fz;

        int stepX = Integer.compare(ex, x);
        int stepY = Integer.compare(ey, y);
        int stepZ = Integer.compare(ez, z);

        double tDeltaX = (stepX == 0 || dx == 0.0) ? Double.POSITIVE_INFINITY : Math.abs(1.0 / dx);
        double tDeltaY = (stepY == 0 || dy == 0.0) ? Double.POSITIVE_INFINITY : Math.abs(1.0 / dy);
        double tDeltaZ = (stepZ == 0 || dz == 0.0) ? Double.POSITIVE_INFINITY : Math.abs(1.0 / dz);

        double tMaxX = initialTMax(fx, x, dx, stepX);
        double tMaxY = initialTMax(fy, y, dy, stepY);
        double tMaxZ = initialTMax(fz, z, dz, stepZ);

        while (x != ex || y != ey || z != ez) {
            double best = Double.POSITIVE_INFINITY;
            int axis = -1;

            if (x != ex && tMaxX <= best) {
                best = tMaxX;
                axis = 0;
            }
            if (y != ey && tMaxY < best) {
                best = tMaxY;
                axis = 1;
            }
            if (z != ez && tMaxZ < best) {
                axis = 2;
            }

            if (axis == 0) {
                x += stepX;
                tMaxX += tDeltaX;
            } else if (axis == 1) {
                y += stepY;
                tMaxY += tDeltaY;
            } else if (axis == 2) {
                z += stepZ;
                tMaxZ += tDeltaZ;
            } else {
                // Fallback for degenerate cases where remaining axis has infinite tMax
                if (x != ex) {
                    x += stepX;
                } else if (y != ey) {
                    y += stepY;
                } else if (z != ez) {
                    z += stepZ;
                }
            }
            result.add(new BlockPos(worldId, x, y, z));
        }

        return result;
    }

    private static double initialTMax(double coord, int voxel, double delta, int step) {
        if (step == 0 || delta == 0.0) {
            return Double.POSITIVE_INFINITY;
        }
        if (step > 0) {
            return ((voxel + 1.0) - coord) / delta;
        }
        return (coord - voxel) / (-delta);
    }

    private static int floor(double value) {
        int i = (int) value;
        return value < i ? i - 1 : i;
    }
}
