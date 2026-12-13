package com.github.xaxys.metro.runtime;

import java.util.List;
import java.util.Optional;
import java.util.UUID;
import java.util.function.BiFunction;

import org.bukkit.Material;
import org.bukkit.World;
import org.bukkit.block.Block;
import org.bukkit.block.data.BlockData;
import org.bukkit.block.data.Rail;
import org.bukkit.block.data.type.RedstoneRail;
import org.bukkit.util.Vector;

import com.github.xaxys.metro.compat.BlockCompat;
import com.github.xaxys.metro.config.CartConfig;
import com.github.xaxys.metro.model.BlockPos;
import com.github.xaxys.metro.model.Direction;
import com.github.xaxys.metro.model.LineMode;
import com.github.xaxys.metro.model.MetroLine;
import com.github.xaxys.metro.model.MetroPlatform;
import com.github.xaxys.metro.model.MetroRouter;
import com.github.xaxys.metro.model.MetroStation;
import com.github.xaxys.metro.model.PlatformBound;
import com.github.xaxys.metro.state.MetroRegistry;

/**
 * Pure physics, router matching, lookahead, and speed calculation helpers for {@link CartService}.
 *
 * <p>Guarantees:
 * <ul>
 *   <li>Never mutates any shared or input {@link Vector}.</li>
 *   <li>Never force-loads chunks ({@link BlockCompat#getBlockIfLoaded}).</li>
 *   <li>Router switching is strictly scoped to {@code trip.lineId()} and incoming facing, and only
 *       occurs within 1-2 blocks ahead (just-in-time).</li>
 *   <li>Acceleration lookahead is 100% read-only and never accelerates on unpowered rails.</li>
 *   <li>Oblique/diagonal rail traversal handles every shape combination with zero NPEs.</li>
 * </ul>
 * </p>
 */
public final class CartPhysics {

    /** Velocity length below which a started cart is treated as stalled and must not be boosted. */
    public static final double STALL_SPEED_THRESHOLD = 0.01;

    private CartPhysics() {
    }

    /**
     * Resolves the cart's travel direction from its velocity and current rail shape.
     * Uses horizontal velocity components so vertical bounce on rails never yields null, and
     * distinguishes ascending vs descending travel from {@link Rail.Shape}.
     */
    public static Direction resolveTravelDirection(Vector velocity, Rail.Shape railShape) {
        if (velocity == null || railShape == null) {
            return null;
        }
        Direction horizontal = Direction.fromHorizontalVector(velocity);
        if (horizontal == null) {
            return null;
        }
        Direction shapeDir = Direction.fromRailShape(railShape);
        if (shapeDir != null && shapeDir.isAscending()) {
            Direction ascFlat = shapeDir.flat();
            int dot = horizontal.dx() * ascFlat.dx() + horizontal.dz() * ascFlat.dz();
            if (dot > 0) {
                return shapeDir;
            }
            if (dot < 0) {
                return shapeDir.opposite();
            }
            return null;
        }
        return horizontal;
    }

    /**
     * Switches any matching line-scoped routers encountered along a swept {@code from -> to}
     * block path so high-speed carts (speed &gt;= 1.0) never skip a 1-block router rail.
     */
    public static void switchSweptRouters(
            World world,
            List<BlockPos> sweptBlocks,
            UUID lineId,
            int destIndex,
            MetroRegistry registry,
            BlockCompat blockCompat) {
        switchSweptRouters(world, sweptBlocks, lineId, destIndex, registry, blockCompat, null);
    }

    /**
     * Switches any matching line-scoped routers encountered along a swept {@code from -> to}
     * block path, optionally adopting legacy plain-world router signs when configured.
     */
    public static void switchSweptRouters(
            World world,
            List<BlockPos> sweptBlocks,
            UUID lineId,
            int destIndex,
            MetroRegistry registry,
            BlockCompat blockCompat,
            BiFunction<Block, UUID, Optional<MetroRouter>> legacyRouterAdopter) {
        if (world == null || sweptBlocks == null || sweptBlocks.size() < 2
                || lineId == null || destIndex < 0) {
            return;
        }
        if (legacyRouterAdopter == null && registry.routers(lineId).isEmpty()) {
            return;
        }
        UUID worldId = world.getUID();
        // Fallback horizontal direction derived from overall swept displacement in case the very
        // first DDA step on a slope is purely vertical (dx == 0, dz == 0, dy != 0).
        Direction fallbackHorizontal = null;
        BlockPos first = sweptBlocks.get(0);
        BlockPos last = sweptBlocks.get(sweptBlocks.size() - 1);
        int netDx = Integer.compare(last.x(), first.x());
        int netDz = Integer.compare(last.z(), first.z());
        if ((netDx != 0) ^ (netDz != 0)) {
            fallbackHorizontal = Direction.fromDelta(netDx, 0, netDz);
        }

        Direction lastHorizontal = fallbackHorizontal;
        for (int i = 1; i < sweptBlocks.size(); i++) {
            BlockPos prev = sweptBlocks.get(i - 1);
            BlockPos curr = sweptBlocks.get(i);
            int dx = Integer.compare(curr.x(), prev.x());
            int dz = Integer.compare(curr.z(), prev.z());
            if (dx != 0 && dz != 0) {
                continue;
            }
            Direction stepDir;
            if (dx == 0 && dz == 0) {
                // Vertical-only DDA step on an ascending/descending slope: reuse horizontal heading.
                stepDir = lastHorizontal;
            } else {
                stepDir = Direction.fromDelta(dx, 0, dz);
                if (stepDir != null && stepDir.isCardinal()) {
                    lastHorizontal = stepDir;
                }
            }
            if (stepDir != null && stepDir.isCardinal()) {
                trySwitchRouterBlock(
                        world, worldId, curr.x(), curr.y(), curr.z(),
                        stepDir.opposite(), lineId, destIndex, registry, blockCompat, legacyRouterAdopter);
            }
        }
    }

    /** Zero-allocation single cardinal block-step router check used by {@link CartService}. */
    static void switchSingleStepRouter(
            World world,
            UUID worldId,
            int toX,
            int toY,
            int toZ,
            int dx,
            int dz,
            UUID lineId,
            int destIndex,
            MetroRegistry registry,
            BlockCompat blockCompat,
            BiFunction<Block, UUID, Optional<MetroRouter>> legacyRouterAdopter) {
        if (world == null || worldId == null || lineId == null || destIndex < 0) {
            return;
        }
        if (legacyRouterAdopter == null && registry.routers(lineId).isEmpty()) {
            return;
        }
        if ((dx == 0 && dz == 0) || (dx != 0 && dz != 0)) {
            return;
        }
        Direction stepDir = Direction.fromDelta(Integer.compare(dx, 0), 0, Integer.compare(dz, 0));
        if (stepDir != null && stepDir.isCardinal()) {
            trySwitchRouterBlock(
                    world, worldId, toX, toY, toZ,
                    stepDir.opposite(), lineId, destIndex, registry, blockCompat, legacyRouterAdopter);
        }
    }

    /**
     * Just-in-time router switching: switches matching line-scoped routers within 1-2 blocks
     * ahead of {@code railPos} along {@code travelDirection}.
     */
    public static void switchUpcomingRouters(
            World world,
            BlockPos railPos,
            Rail.Shape railShape,
            Direction travelDirection,
            UUID lineId,
            int destIndex,
            MetroRegistry registry,
            BlockCompat blockCompat) {
        switchUpcomingRouters(
                world, railPos, railShape, travelDirection, lineId, destIndex,
                CartConfig.DEFAULT_SPEED, registry, blockCompat, null);
    }

    /**
     * Just-in-time router switching with optional lazy adoption of legacy router signs.
     */
    public static void switchUpcomingRouters(
            World world,
            BlockPos railPos,
            Rail.Shape railShape,
            Direction travelDirection,
            UUID lineId,
            int destIndex,
            MetroRegistry registry,
            BlockCompat blockCompat,
            BiFunction<Block, UUID, Optional<MetroRouter>> legacyRouterAdopter) {
        switchUpcomingRouters(
                world, railPos, railShape, travelDirection, lineId, destIndex,
                CartConfig.DEFAULT_SPEED, registry, blockCompat, legacyRouterAdopter);
    }

    /**
     * Just-in-time router switching scaled to {@code currentSpeed} (looking ahead
     * {@code max(2, ceil(currentSpeed) + 1)} straight blocks) with optional lazy adoption of
     * legacy router signs.
     */
    public static void switchUpcomingRouters(
            World world,
            BlockPos railPos,
            Rail.Shape railShape,
            Direction travelDirection,
            UUID lineId,
            int destIndex,
            double currentSpeed,
            MetroRegistry registry,
            BlockCompat blockCompat,
            BiFunction<Block, UUID, Optional<MetroRouter>> legacyRouterAdopter) {
        if (railPos == null) {
            return;
        }
        switchUpcomingRouters(
                world, railPos.x(), railPos.y(), railPos.z(), railShape, travelDirection,
                lineId, destIndex, currentSpeed, registry, blockCompat, legacyRouterAdopter);
    }

    /**
     * Zero-allocation primitive-coordinate variant of {@link #switchUpcomingRouters}.
     */
    public static void switchUpcomingRouters(
            World world,
            int railX,
            int railY,
            int railZ,
            Rail.Shape railShape,
            Direction travelDirection,
            UUID lineId,
            int destIndex,
            double currentSpeed,
            MetroRegistry registry,
            BlockCompat blockCompat,
            BiFunction<Block, UUID, Optional<MetroRouter>> legacyRouterAdopter) {
        if (world == null || railShape == null || travelDirection == null
                || lineId == null || destIndex < 0) {
            return;
        }
        if (legacyRouterAdopter == null && registry.routers(lineId).isEmpty()) {
            return;
        }
        UUID worldId = world.getUID();
        int maxSteps = computeLinearSwitchLookahead(currentSpeed);
        if (travelDirection.isDiagonal()) {
            switchObliqueRouters(
                    world, worldId, railX, railY, railZ, railShape, travelDirection, lineId, destIndex, maxSteps,
                    registry, blockCompat, legacyRouterAdopter);
            return;
        }
        switchLinearRouters(
                world, worldId, railX, railY, railZ, railShape, travelDirection, lineId, destIndex, maxSteps,
                registry, blockCompat, legacyRouterAdopter);
    }

    static int computeLinearSwitchLookahead(double currentSpeed) {
        int cap = (int) Math.ceil(CartConfig.MAX_ALLOWED_SPEED) + 2;
        if (!Double.isFinite(currentSpeed) || currentSpeed <= 0.0) {
            return 2;
        }
        int needed = (int) Math.ceil(currentSpeed) + 1;
        return Math.min(cap, Math.max(2, needed));
    }

    private static void switchLinearRouters(
            World world,
            UUID worldId,
            int railX,
            int railY,
            int railZ,
            Rail.Shape railShape,
            Direction travelDirection,
            UUID lineId,
            int destIndex,
            int maxSteps,
            MetroRegistry registry,
            BlockCompat blockCompat,
            BiFunction<Block, UUID, Optional<MetroRouter>> legacyRouterAdopter) {
        Direction incomingFacing = travelDirection.flat().opposite();
        if (incomingFacing == null || !incomingFacing.isCardinal()) {
            return;
        }

        int dx = travelDirection.dx();
        int dy = travelDirection.dy();
        int dz = travelDirection.dz();
        int cx = railX;
        int cy = railY;
        int cz = railZ;
        for (int step = 1; step <= maxSteps; step++) {
            cx += dx;
            cy += dy;
            cz += dz;
            if (!blockCompat.isChunkLoadedAt(world, cx, cz)) {
                return;
            }
            Block nextRail = world.getBlockAt(cx, cy, cz);
            if (!blockCompat.isRail(nextRail)) {
                // When travelling flat into a descending junction, the switch rail sits 1 block lower.
                if (!travelDirection.isSloped()) {
                    trySwitchRouterBlock(
                            world, worldId, cx, cy - 1, cz, incomingFacing, lineId, destIndex, registry, blockCompat,
                            legacyRouterAdopter);
                }
                return;
            }

            Direction switched = trySwitchRouterBlock(
                    world, worldId, cx, cy, cz, incomingFacing, lineId, destIndex, registry, blockCompat,
                    legacyRouterAdopter);
            if (step == maxSteps) {
                return;
            }
            Rail.Shape effectiveShape;
            if (switched != null) {
                effectiveShape = switched.toRailShape();
            } else {
                BlockData nextData = nextRail.getBlockData();
                effectiveShape = nextData instanceof Rail ? ((Rail) nextData).getShape() : null;
            }

            // Stop scanning further if this rail redirects or changes slope.
            if (effectiveShape != railShape) {
                return;
            }
        }
    }

    private static void switchObliqueRouters(
            World world,
            UUID worldId,
            int railX,
            int railY,
            int railZ,
            Rail.Shape railShape,
            Direction travelDirection,
            UUID lineId,
            int destIndex,
            int maxSteps,
            MetroRegistry registry,
            BlockCompat blockCompat,
            BiFunction<Block, UUID, Optional<MetroRouter>> legacyRouterAdopter) {
        Direction velX = travelDirection.xComponent();
        Direction velZ = travelDirection.zComponent();
        if (velX == null || velZ == null) {
            return;
        }
        Direction shapeDir = Direction.fromRailShape(railShape);
        if (shapeDir == null) {
            return;
        }
        if (shapeDir.isDiagonal()) {
            Direction sX = shapeDir.xComponent();
            Direction sZ = shapeDir.zComponent();
            Direction nearDir = null;
            Direction otherDir = null;
            if (velX == sX) {
                nearDir = velX;
                otherDir = velZ;
            } else if (velZ == sZ) {
                nearDir = velZ;
                otherDir = velX;
            }
            if (nearDir != null) {
                // Hop 1: adjacent rail exited from the current curve
                trySwitchRouterBlock(
                        world, worldId,
                        railX + nearDir.dx(), railY + nearDir.dy(), railZ + nearDir.dz(),
                        nearDir.opposite(), lineId, destIndex, registry, blockCompat,
                        legacyRouterAdopter);
            }
            if (otherDir != null) {
                // Hop 2: diagonally next rail entered after turning through nearPos
                trySwitchRouterBlock(
                        world, worldId,
                        railX + travelDirection.dx(), railY + travelDirection.dy(), railZ + travelDirection.dz(),
                        otherDir.opposite(), lineId, destIndex, registry, blockCompat,
                        legacyRouterAdopter);
            }
            return;
        }

        // Safe fallback when cart velocity still has a diagonal component on a straight rail.
        if (railShape == Rail.Shape.EAST_WEST) {
            switchLinearRouters(
                    world, worldId, railX, railY, railZ, railShape, velX, lineId, destIndex, maxSteps,
                    registry, blockCompat, legacyRouterAdopter);
        } else if (railShape == Rail.Shape.NORTH_SOUTH) {
            switchLinearRouters(
                    world, worldId, railX, railY, railZ, railShape, velZ, lineId, destIndex, maxSteps,
                    registry, blockCompat, legacyRouterAdopter);
        }
    }

    private static Direction trySwitchRouterBlock(
            World world,
            UUID worldId,
            int railX,
            int railY,
            int railZ,
            Direction incomingFacing,
            UUID lineId,
            int destIndex,
            MetroRegistry registry,
            BlockCompat blockCompat,
            BiFunction<Block, UUID, Optional<MetroRouter>> legacyRouterAdopter) {
        MetroRouter router = findLineRouter(registry, worldId, railX, railY, railZ, incomingFacing, lineId);
        if (router == null && legacyRouterAdopter != null) {
            router = tryAdoptRouterAt(world, railX, railY, railZ, incomingFacing, lineId, blockCompat,
                    legacyRouterAdopter);
        }
        if (router == null) {
            return null;
        }
        Direction matched = router.matchDirection(destIndex);
        if (matched == null) {
            return null;
        }
        if (!blockCompat.isChunkLoadedAt(world, railX, railZ)) {
            return null;
        }
        Block railBlock = world.getBlockAt(railX, railY, railZ);
        if (railBlock.getType() != Material.RAIL) {
            return null;
        }
        blockCompat.setRailShape(railBlock, matched.toRailShape(), false);
        return matched;
    }

    private static MetroRouter tryAdoptRouterAt(
            World world,
            int targetRailX,
            int targetRailY,
            int targetRailZ,
            Direction incomingFacing,
            UUID lineId,
            BlockCompat blockCompat,
            BiFunction<Block, UUID, Optional<MetroRouter>> legacyRouterAdopter) {
        Direction flat = incomingFacing == null ? null : incomingFacing.flat();
        if (flat == null || !flat.isCardinal()) {
            return null;
        }
        int signX = targetRailX + flat.dx();
        int signY = targetRailY - 2;
        int signZ = targetRailZ + flat.dz();
        Optional<Block> signBlock = blockCompat.getBlockIfLoaded(world, signX, signY, signZ);
        if (!signBlock.isPresent() || !blockCompat.isWallSign(signBlock.get())) {
            return null;
        }
        Optional<MetroRouter> adopted = legacyRouterAdopter.apply(signBlock.get(), lineId);
        if (!adopted.isPresent()) {
            return null;
        }
        MetroRouter router = adopted.get();
        if (!lineId.equals(router.lineId()) || router.facing() != flat) {
            return null;
        }
        return router;
    }

    /**
     * Read-only lookahead distance along {@code travelDirection} for speed easing.
     *
     * <p>NEVER modifies any block. Stops at unloaded chunks, non-rails, unpowered
     * {@link Material#POWERED_RAIL} brake rails, shape/slope changes, predicted router turns,
     * and platforms belonging to {@code destStationId}.</p>
     */
    public static int computeReadOnlyLookahead(
            World world,
            BlockPos railPos,
            Rail.Shape currentShape,
            Direction travelDirection,
            UUID lineId,
            UUID destStationId,
            int destIndex,
            int maxLookahead,
            MetroRegistry registry,
            BlockCompat blockCompat) {
        if (railPos == null) {
            return 0;
        }
        return computeReadOnlyLookahead(
                world, railPos.x(), railPos.y(), railPos.z(), currentShape, travelDirection,
                lineId, destStationId, destIndex, maxLookahead, registry, blockCompat);
    }

    /**
     * Zero-allocation primitive-coordinate read-only lookahead along {@code travelDirection}.
     */
    public static int computeReadOnlyLookahead(
            World world,
            int railX,
            int railY,
            int railZ,
            Rail.Shape currentShape,
            Direction travelDirection,
            UUID lineId,
            UUID destStationId,
            int destIndex,
            int maxLookahead,
            MetroRegistry registry,
            BlockCompat blockCompat) {
        if (world == null || currentShape == null || travelDirection == null
                || lineId == null || maxLookahead <= 0 || travelDirection.isDiagonal()) {
            return 0;
        }
        Direction incomingFacing = travelDirection.flat().opposite();
        if (incomingFacing == null || !incomingFacing.isCardinal()) {
            return 0;
        }
        UUID worldId = world.getUID();
        int dx = travelDirection.dx();
        int dy = travelDirection.dy();
        int dz = travelDirection.dz();
        int cx = railX + dx;
        int cy = railY + dy;
        int cz = railZ + dz;
        int flatLength = 0;
        while (flatLength < maxLookahead) {
            if (!isLookaheadBlockValid(
                    world, worldId, cx, cy, cz, currentShape, travelDirection, incomingFacing,
                    lineId, destStationId, destIndex, registry, blockCompat)) {
                break;
            }
            flatLength++;
            cx += dx;
            cy += dy;
            cz += dz;
        }
        return flatLength;
    }

    /**
     * Incremental O(1)-frontier read-only lookahead cached on {@link ActiveTrip}.
     *
     * <p>When the cart advances along the same straight direction and rail shape with unchanged
     * registry topology, validates the contiguous critical braking band
     * {@code d = 1..min(remaining, max(1, bufferLength) + max(0, steps - 1))} and probes the
     * advancing frontier {@code d = remaining + 1..maxLookahead} instead of re-scanning all
     * {@code maxLookahead} blocks. Falls back immediately to a full {@link #computeReadOnlyLookahead}
     * on any critical-band mismatch or cache miss, guaranteeing zero missed obstacles across the
     * braking buffer at any step size.</p>
     */
    static int computeIncrementalLookahead(
            ActiveTrip trip,
            World world,
            UUID worldId,
            int railX,
            int railY,
            int railZ,
            Rail.Shape currentShape,
            Direction travelDirection,
            UUID lineId,
            UUID destStationId,
            int destIndex,
            int maxLookahead,
            int bufferLength,
            MetroRegistry registry,
            BlockCompat blockCompat) {
        if (world == null || worldId == null || currentShape == null || travelDirection == null
                || lineId == null || maxLookahead <= 0 || travelDirection.isDiagonal()) {
            if (trip != null) {
                trip.invalidateLookaheadCache();
            }
            return 0;
        }
        Direction incomingFacing = travelDirection.flat().opposite();
        if (incomingFacing == null || !incomingFacing.isCardinal()) {
            if (trip != null) {
                trip.invalidateLookaheadCache();
            }
            return 0;
        }

        long topologyVersion = registry.topologyVersion();
        int steps = trip != null
                ? trip.tryComputeCachedLookaheadSteps(
                        worldId, railX, railY, railZ, travelDirection, currentShape,
                        maxLookahead, destIndex, topologyVersion)
                : -1;
        if (steps >= 1) {
            int remaining = trip.cachedLookaheadFlatLength() - steps;
            int dx = travelDirection.dx();
            int dy = travelDirection.dy();
            int dz = travelDirection.dz();

            int criticalEnd = Math.min(remaining, Math.max(1, bufferLength) + Math.max(0, steps - 1));
            boolean sentinelsValid = true;
            for (int d = 1; d <= criticalEnd; d++) {
                if (!isLookaheadBlockValid(
                        world, worldId, railX + d * dx, railY + d * dy, railZ + d * dz,
                        currentShape, travelDirection, incomingFacing,
                        lineId, destStationId, destIndex, registry, blockCompat)) {
                    sentinelsValid = false;
                    break;
                }
            }

            if (sentinelsValid) {
                int extended = remaining;
                for (int d = remaining + 1; d <= maxLookahead; d++) {
                    if (!isLookaheadBlockValid(
                            world, worldId, railX + d * dx, railY + d * dy, railZ + d * dz,
                            currentShape, travelDirection, incomingFacing,
                            lineId, destStationId, destIndex, registry, blockCompat)) {
                        break;
                    }
                    extended = d;
                }
                trip.cacheLookahead(
                        worldId, railX, railY, railZ, travelDirection, currentShape,
                        extended, maxLookahead, destIndex, topologyVersion);
                return extended;
            }
        }

        int full = computeReadOnlyLookahead(
                world, railX, railY, railZ, currentShape, travelDirection,
                lineId, destStationId, destIndex, maxLookahead, registry, blockCompat);
        if (trip != null) {
            trip.cacheLookahead(
                    worldId, railX, railY, railZ, travelDirection, currentShape,
                    full, maxLookahead, destIndex, topologyVersion);
        }
        return full;
    }

    private static boolean isLookaheadBlockValid(
            World world,
            UUID worldId,
            int cx,
            int cy,
            int cz,
            Rail.Shape currentShape,
            Direction travelDirection,
            Direction incomingFacing,
            UUID lineId,
            UUID destStationId,
            int destIndex,
            MetroRegistry registry,
            BlockCompat blockCompat) {
        // Ease down smoothly before reaching the destination station platform.
        if (destStationId != null) {
            MetroPlatform destPlatform = registry.platformAtRail(worldId, cx, cy, cz);
            if (destPlatform != null && destStationId.equals(destPlatform.stationId())) {
                return false;
            }
        }
        if (!blockCompat.isChunkLoadedAt(world, cx, cz)) {
            return false;
        }
        Block block = world.getBlockAt(cx, cy, cz);
        Material type = block.getType();
        if (type != Material.POWERED_RAIL && type != Material.RAIL) {
            return false;
        }
        BlockData data = block.getBlockData();
        if (type == Material.POWERED_RAIL) {
            if (!(data instanceof RedstoneRail) || !((RedstoneRail) data).isPowered()) {
                // Never accelerate into an unpowered brake rail.
                return false;
            }
        }
        if (!(data instanceof Rail)) {
            return false;
        }
        Rail.Shape effectiveShape = ((Rail) data).getShape();

        // Read-only router prediction: never mutates the block!
        if (type == Material.RAIL && !travelDirection.isSloped()) {
            MetroRouter router = findLineRouter(registry, worldId, cx, cy, cz, incomingFacing, lineId);
            if (router != null) {
                Direction matched = router.matchDirection(destIndex);
                if (matched != null) {
                    effectiveShape = matched.toRailShape();
                }
            }
        }
        return effectiveShape == currentShape;
    }

    /**
     * Computes target cart speed from lookahead distance and line/config limits.
     */
    public static double computeTargetSpeed(
            int flatLength,
            double lineSpeed,
            Direction direction,
            CartConfig cartConfig) {
        if (!Double.isFinite(lineSpeed) || lineSpeed <= CartConfig.DEFAULT_SPEED) {
            return Double.isFinite(lineSpeed) && lineSpeed > 0.0 ? lineSpeed : CartConfig.DEFAULT_SPEED;
        }
        int bufferLength = Math.max(0, cartConfig.bufferLength());
        double speed;
        if (flatLength < bufferLength) {
            speed = CartConfig.DEFAULT_SPEED;
        } else {
            int adjustLength = Math.max(0, cartConfig.adjustLength());
            double coefficient = adjustLength == 0
                    ? 1.0
                    : Math.min(1.0, (double) (flatLength - bufferLength) / (double) adjustLength);
            speed = CartConfig.DEFAULT_SPEED + (lineSpeed - CartConfig.DEFAULT_SPEED) * coefficient;
        }
        if (direction != null) {
            if (direction.isAscending()) {
                speed = Math.min(speed, cartConfig.ascendingMaxSpeed());
            } else if (direction.isDescending()) {
                speed = Math.min(speed, cartConfig.descendingMaxSpeed());
            }
        }
        if (!Double.isFinite(speed) || speed <= 0.0) {
            return CartConfig.DEFAULT_SPEED;
        }
        return speed;
    }

    /**
     * Returns a fresh velocity vector aligned with {@code currentVelocity} scaled to
     * {@code targetSpeed}, or {@code null} if the cart is stationary/stalled or non-finite.
     */
    public static Vector computeScaledVelocity(Vector currentVelocity, double targetSpeed) {
        if (currentVelocity == null || !Double.isFinite(targetSpeed) || targetSpeed <= 0.0) {
            return null;
        }
        double x = currentVelocity.getX();
        double y = currentVelocity.getY();
        double z = currentVelocity.getZ();
        if (!Double.isFinite(x) || !Double.isFinite(y) || !Double.isFinite(z)) {
            return null;
        }
        double length = Math.sqrt(x * x + y * y + z * z);
        if (!Double.isFinite(length) || length < STALL_SPEED_THRESHOLD) {
            return null;
        }
        double scale = targetSpeed / length;
        double nx = x * scale;
        double ny = y * scale;
        double nz = z * scale;
        if (!Double.isFinite(nx) || !Double.isFinite(ny) || !Double.isFinite(nz)) {
            return null;
        }
        return new Vector(nx, ny, nz);
    }

    /**
     * Finds a router controlling {@code railPos} from {@code incomingFacing} strictly belonging to
     * {@code lineId}.
     */
    public static MetroRouter findLineRouter(
            MetroRegistry registry,
            BlockPos railPos,
            Direction incomingFacing,
            UUID lineId) {
        if (railPos == null) {
            return null;
        }
        return findLineRouter(
                registry, railPos.worldId(), railPos.x(), railPos.y(), railPos.z(), incomingFacing, lineId);
    }

    /** Zero-allocation primitive-coordinate variant of {@link #findLineRouter}. */
    static MetroRouter findLineRouter(
            MetroRegistry registry,
            UUID worldId,
            int railX,
            int railY,
            int railZ,
            Direction incomingFacing,
            UUID lineId) {
        if (registry == null || worldId == null || incomingFacing == null || lineId == null) {
            return null;
        }
        MetroRouter router = registry.routerForRail(worldId, railX, railY, railZ, incomingFacing);
        if (router == null || !lineId.equals(router.lineId())) {
            return null;
        }
        return router;
    }

    /**
     * Resolves the next expected station name along {@code line} from {@code currentStation}
     * heading toward {@code destStation}, or {@code null} when already at destination.
     */
    public static String resolveNextStationName(
            MetroLine line,
            List<MetroStation> lineStations,
            MetroStation currentStation,
            MetroStation destStation,
            PlatformBound originBound) {
        if (line == null || lineStations == null || currentStation == null || destStation == null) {
            return null;
        }
        if (currentStation.id().equals(destStation.id())) {
            return null;
        }
        int n = lineStations.size();
        if (n <= 1) {
            return null;
        }
        int currentIndex = currentStation.index();
        int destIndex = destStation.index();
        if (currentIndex < 0 || currentIndex >= n) {
            return null;
        }
        int nextIndex;
        if (line.mode() == LineMode.LOOP) {
            if (originBound == PlatformBound.BACKWARD) {
                nextIndex = (currentIndex - 1 + n) % n;
            } else {
                nextIndex = (currentIndex + 1) % n;
            }
        } else {
            if (destIndex > currentIndex) {
                nextIndex = currentIndex + 1;
            } else if (destIndex < currentIndex) {
                nextIndex = currentIndex - 1;
            } else {
                return null;
            }
        }
        if (nextIndex < 0 || nextIndex >= n) {
            return null;
        }
        return lineStations.get(nextIndex).name();
    }
}
