package com.github.xaxys.metro.runtime;

import java.util.List;
import java.util.Optional;
import java.util.UUID;
import java.util.function.BiFunction;

import org.bukkit.Material;
import org.bukkit.World;
import org.bukkit.block.Block;
import org.bukkit.block.data.Rail;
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
                        world, curr, stepDir.opposite(), lineId, destIndex, registry, blockCompat, legacyRouterAdopter);
            }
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
        if (world == null || railPos == null || railShape == null || travelDirection == null
                || lineId == null || destIndex < 0) {
            return;
        }
        int maxSteps = computeLinearSwitchLookahead(currentSpeed);
        if (travelDirection.isDiagonal()) {
            switchObliqueRouters(
                    world, railPos, railShape, travelDirection, lineId, destIndex, maxSteps, registry, blockCompat,
                    legacyRouterAdopter);
            return;
        }
        switchLinearRouters(
                world, railPos, railShape, travelDirection, lineId, destIndex, maxSteps, registry, blockCompat,
                legacyRouterAdopter);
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
            BlockPos railPos,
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

        BlockPos cursor = railPos;
        for (int step = 1; step <= maxSteps; step++) {
            cursor = cursor.relative(travelDirection);
            Optional<Block> opt = blockCompat.getBlockIfLoaded(world, cursor.x(), cursor.y(), cursor.z());
            if (!opt.isPresent()) {
                return;
            }
            Block nextRail = opt.get();
            if (!blockCompat.isRail(nextRail)) {
                // When travelling flat into a descending junction, the switch rail sits 1 block lower.
                if (!travelDirection.isSloped()) {
                    trySwitchRouterBlock(
                            world, cursor.down(1), incomingFacing, lineId, destIndex, registry, blockCompat,
                            legacyRouterAdopter);
                }
                return;
            }

            Direction switched = trySwitchRouterBlock(
                    world, cursor, incomingFacing, lineId, destIndex, registry, blockCompat, legacyRouterAdopter);
            if (step == maxSteps) {
                return;
            }
            Rail.Shape effectiveShape = switched != null
                    ? switched.toRailShape()
                    : blockCompat.getRailShape(nextRail).orElse(null);

            // Stop scanning further if this rail redirects or changes slope.
            if (effectiveShape != railShape) {
                return;
            }
        }
    }

    private static void switchObliqueRouters(
            World world,
            BlockPos railPos,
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
                BlockPos nearPos = railPos.relative(nearDir);
                trySwitchRouterBlock(
                        world, nearPos, nearDir.opposite(), lineId, destIndex, registry, blockCompat,
                        legacyRouterAdopter);
            }
            if (otherDir != null) {
                // Hop 2: diagonally next rail entered after turning through nearPos
                BlockPos nextPos = railPos.relative(travelDirection);
                trySwitchRouterBlock(
                        world, nextPos, otherDir.opposite(), lineId, destIndex, registry, blockCompat,
                        legacyRouterAdopter);
            }
            return;
        }

        // Safe fallback when cart velocity still has a diagonal component on a straight rail.
        if (railShape == Rail.Shape.EAST_WEST) {
            switchLinearRouters(
                    world, railPos, railShape, velX, lineId, destIndex, maxSteps, registry, blockCompat,
                    legacyRouterAdopter);
        } else if (railShape == Rail.Shape.NORTH_SOUTH) {
            switchLinearRouters(
                    world, railPos, railShape, velZ, lineId, destIndex, maxSteps, registry, blockCompat,
                    legacyRouterAdopter);
        }
    }

    private static Direction trySwitchRouterBlock(
            World world,
            BlockPos targetRailPos,
            Direction incomingFacing,
            UUID lineId,
            int destIndex,
            MetroRegistry registry,
            BlockCompat blockCompat,
            BiFunction<Block, UUID, Optional<MetroRouter>> legacyRouterAdopter) {
        MetroRouter router = findLineRouter(registry, targetRailPos, incomingFacing, lineId);
        if (router == null && legacyRouterAdopter != null) {
            router = tryAdoptRouterAt(world, targetRailPos, incomingFacing, lineId, blockCompat, legacyRouterAdopter);
        }
        if (router == null) {
            return null;
        }
        Direction matched = router.matchDirection(destIndex);
        if (matched == null) {
            return null;
        }
        Optional<Block> optBlock = blockCompat.getBlockIfLoaded(
                world, targetRailPos.x(), targetRailPos.y(), targetRailPos.z());
        if (!optBlock.isPresent()) {
            return null;
        }
        Block railBlock = optBlock.get();
        if (railBlock.getType() != Material.RAIL) {
            return null;
        }
        blockCompat.setRailShape(railBlock, matched.toRailShape(), false);
        return matched;
    }

    private static MetroRouter tryAdoptRouterAt(
            World world,
            BlockPos targetRailPos,
            Direction incomingFacing,
            UUID lineId,
            BlockCompat blockCompat,
            BiFunction<Block, UUID, Optional<MetroRouter>> legacyRouterAdopter) {
        Direction flat = incomingFacing == null ? null : incomingFacing.flat();
        if (flat == null || !flat.isCardinal()) {
            return null;
        }
        BlockPos signPos = MetroRouter.signPosForRail(targetRailPos, flat);
        Optional<Block> signBlock = blockCompat.getBlockIfLoaded(world, signPos.x(), signPos.y(), signPos.z());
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
        if (world == null || railPos == null || currentShape == null || travelDirection == null
                || lineId == null || maxLookahead <= 0 || travelDirection.isDiagonal()) {
            return 0;
        }
        Direction incomingFacing = travelDirection.flat().opposite();
        if (incomingFacing == null || !incomingFacing.isCardinal()) {
            return 0;
        }

        int flatLength = 0;
        BlockPos cursor = railPos.relative(travelDirection);
        while (flatLength < maxLookahead) {
            // Ease down smoothly before reaching the destination station platform.
            if (destStationId != null) {
                MetroPlatform destPlatform = registry.platformAtRail(cursor);
                if (destPlatform != null && destStationId.equals(destPlatform.stationId())) {
                    break;
                }
            }

            Optional<Block> optBlock = blockCompat.getBlockIfLoaded(world, cursor.x(), cursor.y(), cursor.z());
            if (!optBlock.isPresent()) {
                break;
            }
            Block block = optBlock.get();
            Material type = block.getType();
            if (type == Material.POWERED_RAIL) {
                if (!blockCompat.isActivePoweredRail(block)) {
                    // Never accelerate into an unpowered brake rail.
                    break;
                }
            } else if (type != Material.RAIL) {
                break;
            }

            Optional<Rail.Shape> shapeOpt = blockCompat.getRailShape(block);
            if (!shapeOpt.isPresent()) {
                break;
            }
            Rail.Shape effectiveShape = shapeOpt.get();

            // Read-only router prediction: never mutates the block!
            if (type == Material.RAIL && !travelDirection.isSloped()) {
                MetroRouter router = findLineRouter(registry, cursor, incomingFacing, lineId);
                if (router != null) {
                    Direction matched = router.matchDirection(destIndex);
                    if (matched != null) {
                        effectiveShape = matched.toRailShape();
                    }
                }
            }

            if (effectiveShape != currentShape) {
                break;
            }
            flatLength++;
            cursor = cursor.relative(travelDirection);
        }
        return flatLength;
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
        if (registry == null || railPos == null || incomingFacing == null || lineId == null) {
            return null;
        }
        MetroRouter router = registry.routerForRail(railPos, incomingFacing);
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
