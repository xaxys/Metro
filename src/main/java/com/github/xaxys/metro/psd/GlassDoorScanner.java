package com.github.xaxys.metro.psd;

import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.Deque;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.TreeMap;
import java.util.UUID;

import org.bukkit.World;
import org.bukkit.block.Block;
import org.bukkit.block.BlockFace;

import com.github.xaxys.metro.compat.BlockCompat;
import com.github.xaxys.metro.model.BlockPos;

/**
 * Flood-fill scanner for flat, 1-block-thick connected sliding glass screen doors adjacent to a
 * {@code [Metro:gate]} sign (spec 8).
 *
 * <p>Guarantees:
 * <ul>
 *   <li>Never includes the gate sign itself or its wall support block (so opening a door can never
 *       detach the sign).</li>
 *   <li>Strictly stays within a single 1-block-thick vertical plane bounded by non-door framing
 *       blocks.</li>
 *   <li>Enforces {@code maxDoorBlocks} and reports {@link Status#TOO_LARGE} when exceeded.</li>
 *   <li>Groups columns symmetrically from center outward into sliding animation waves (and exact
 *       reverse outer-to-center waves for closing).</li>
 *   <li>Never force-loads unloaded chunks.</li>
 * </ul>
 * </p>
 */
public final class GlassDoorScanner {

    private static final Comparator<BlockPos> Y_ASCENDING = new Comparator<BlockPos>() {
        @Override
        public int compare(BlockPos a, BlockPos b) {
            int cmp = Integer.compare(a.y(), b.y());
            if (cmp != 0) {
                return cmp;
            }
            cmp = Integer.compare(a.x(), b.x());
            if (cmp != 0) {
                return cmp;
            }
            return Integer.compare(a.z(), b.z());
        }
    };

    private GlassDoorScanner() {
    }

    public enum Status {
        FOUND,
        EMPTY,
        TOO_LARGE
    }

    /** Horizontal axis along which a 1-block-thick vertical glass door spans. */
    public enum HorizontalAxis {
        X,
        Z
    }

    /**
     * Scans for a connected flat glass screen door adjacent to {@code gateSignBlock}.
     */
    public static ScanResult scan(
            Block gateSignBlock,
            BlockCompat blockCompat,
            DoorMaterialMatcher matcher,
            int maxDoorBlocks,
            Set<BlockPos> excludedPositions) {
        Objects.requireNonNull(gateSignBlock, "gateSignBlock");
        Objects.requireNonNull(blockCompat, "blockCompat");
        Objects.requireNonNull(matcher, "matcher");
        World world = gateSignBlock.getWorld();
        if (world == null || maxDoorBlocks <= 0) {
            return ScanResult.empty();
        }

        UUID worldId = world.getUID();
        BlockPos signPos = toPos(worldId, gateSignBlock);
        Optional<Block> supportOpt = blockCompat.getWallSignSupportBlock(gateSignBlock);
        if (!supportOpt.isPresent() && blockCompat.isCeilingHangingSign(gateSignBlock)) {
            supportOpt = blockCompat.getRelativeIfLoaded(gateSignBlock, BlockFace.UP);
        }
        BlockPos supportPos = supportOpt.isPresent() ? toPos(worldId, supportOpt.get()) : null;

        Set<BlockPos> forbidden = new HashSet<BlockPos>();
        forbidden.add(signPos);
        if (supportPos != null) {
            forbidden.add(supportPos);
        }
        if (excludedPositions != null && !excludedPositions.isEmpty()) {
            forbidden.addAll(excludedPositions);
        }

        HorizontalAxis preferredAxis = resolvePreferredAxis(gateSignBlock, blockCompat);
        SeedCandidate seed = findSeedBlock(
                gateSignBlock, supportOpt.orElse(null), preferredAxis, blockCompat, matcher, forbidden);
        if (seed == null) {
            return ScanResult.empty();
        }

        HorizontalAxis primaryAxis = seed.preferredAxis;
        HorizontalAxis alternateAxis = primaryAxis == HorizontalAxis.X ? HorizontalAxis.Z : HorizontalAxis.X;

        PlaneFill primary = floodFillPlane(
                world, worldId, seed.block, primaryAxis, blockCompat, matcher, maxDoorBlocks, forbidden);
        if (primary.tooLarge) {
            return ScanResult.tooLarge(maxDoorBlocks);
        }

        // If the sign was mounted on the side reveal facing into the doorway, check the perpendicular
        // plane when the primary plane has only a single horizontal column. Ignore alternate.tooLarge
        // when primary already found valid door blocks (e.g. a 1-column door touching a large wall).
        PlaneFill chosen = primary;
        if (primary.columnCount <= 1) {
            PlaneFill alternate = floodFillPlane(
                    world, worldId, seed.block, alternateAxis, blockCompat, matcher, maxDoorBlocks, forbidden);
            if (!alternate.tooLarge) {
                if (alternate.columnCount > primary.columnCount
                        || (alternate.columnCount == primary.columnCount && alternate.blocks.size() > primary.blocks.size())) {
                    chosen = alternate;
                }
            } else if (primary.blocks.isEmpty()) {
                return ScanResult.tooLarge(maxDoorBlocks);
            }
        }

        if (chosen.blocks.isEmpty()) {
            return ScanResult.empty();
        }
        return buildScanResult(chosen.axis, chosen.blocks);
    }

    private static HorizontalAxis resolvePreferredAxis(Block gateSignBlock, BlockCompat blockCompat) {
        Optional<BlockFace> facingOpt = blockCompat.getDirectionalFacing(gateSignBlock);
        if (facingOpt.isPresent()) {
            BlockFace face = facingOpt.get();
            if (face == BlockFace.EAST || face == BlockFace.WEST) {
                return HorizontalAxis.Z;
            }
            if (face == BlockFace.NORTH || face == BlockFace.SOUTH) {
                return HorizontalAxis.X;
            }
        }
        return HorizontalAxis.X;
    }

    private static SeedCandidate findSeedBlock(
            Block signBlock,
            Block supportBlock,
            HorizontalAxis preferredAxis,
            BlockCompat blockCompat,
            DoorMaterialMatcher matcher,
            Set<BlockPos> forbidden) {
        BlockFace[] perpFaces = preferredAxis == HorizontalAxis.X
                ? new BlockFace[] {BlockFace.EAST, BlockFace.WEST}
                : new BlockFace[] {BlockFace.NORTH, BlockFace.SOUTH};
        BlockFace[] verticalFaces = new BlockFace[] {BlockFace.DOWN, BlockFace.UP};
        BlockFace[] parallelFaces = preferredAxis == HorizontalAxis.X
                ? new BlockFace[] {BlockFace.NORTH, BlockFace.SOUTH}
                : new BlockFace[] {BlockFace.EAST, BlockFace.WEST};
        HorizontalAxis alternateAxis = preferredAxis == HorizontalAxis.X ? HorizontalAxis.Z : HorizontalAxis.X;

        if (supportBlock != null) {
            Block hit = firstMatchingNeighbor(supportBlock, perpFaces, blockCompat, matcher, forbidden);
            if (hit != null) {
                return new SeedCandidate(hit, preferredAxis);
            }
            hit = firstMatchingNeighbor(supportBlock, verticalFaces, blockCompat, matcher, forbidden);
            if (hit != null) {
                return new SeedCandidate(hit, preferredAxis);
            }
            hit = firstMatchingNeighbor(supportBlock, parallelFaces, blockCompat, matcher, forbidden);
            if (hit != null) {
                return new SeedCandidate(hit, alternateAxis);
            }
            // Fallback for signs mounted on the doorframe pillar 1 block above a shorter door.
            Optional<Block> belowSupport = blockCompat.getRelativeIfLoaded(supportBlock, BlockFace.DOWN);
            if (belowSupport.isPresent()) {
                hit = firstMatchingNeighbor(belowSupport.get(), perpFaces, blockCompat, matcher, forbidden);
                if (hit != null) {
                    return new SeedCandidate(hit, preferredAxis);
                }
            }
        }

        Block hit = firstMatchingNeighbor(signBlock, perpFaces, blockCompat, matcher, forbidden);
        if (hit != null) {
            return new SeedCandidate(hit, preferredAxis);
        }
        hit = firstMatchingNeighbor(signBlock, verticalFaces, blockCompat, matcher, forbidden);
        if (hit != null) {
            return new SeedCandidate(hit, preferredAxis);
        }
        hit = firstMatchingNeighbor(signBlock, parallelFaces, blockCompat, matcher, forbidden);
        if (hit != null) {
            return new SeedCandidate(hit, alternateAxis);
        }
        return null;
    }

    private static Block firstMatchingNeighbor(
            Block origin,
            BlockFace[] faces,
            BlockCompat blockCompat,
            DoorMaterialMatcher matcher,
            Set<BlockPos> forbidden) {
        UUID worldId = origin.getWorld().getUID();
        for (int i = 0; i < faces.length; i++) {
            Optional<Block> neighborOpt = blockCompat.getRelativeIfLoaded(origin, faces[i]);
            if (!neighborOpt.isPresent()) {
                continue;
            }
            Block candidate = neighborOpt.get();
            BlockPos pos = toPos(worldId, candidate);
            if (forbidden.contains(pos)) {
                continue;
            }
            if (matcher.matches(candidate.getType()) && !hasAttachedSign(candidate, blockCompat)) {
                return candidate;
            }
        }
        return null;
    }

    private static boolean hasAttachedSign(Block block, BlockCompat blockCompat) {
        if (!blockCompat.getAttachedWallSigns(block).isEmpty()) {
            return true;
        }
        Optional<Block> below = blockCompat.getRelativeIfLoaded(block, BlockFace.DOWN);
        return below.isPresent() && blockCompat.isCeilingHangingSign(below.get());
    }

    private static PlaneFill floodFillPlane(
            World world,
            UUID worldId,
            Block seed,
            HorizontalAxis axis,
            BlockCompat blockCompat,
            DoorMaterialMatcher matcher,
            int maxDoorBlocks,
            Set<BlockPos> forbidden) {
        int[][] deltas = axis == HorizontalAxis.X
                ? new int[][] {{1, 0, 0}, {-1, 0, 0}, {0, 1, 0}, {0, -1, 0}}
                : new int[][] {{0, 0, 1}, {0, 0, -1}, {0, 1, 0}, {0, -1, 0}};

        Set<BlockPos> visited = new HashSet<BlockPos>();
        Set<Integer> columns = new HashSet<Integer>();
        List<BlockPos> discovered = new ArrayList<BlockPos>();
        Deque<BlockPos> queue = new ArrayDeque<BlockPos>();

        BlockPos seedPos = toPos(worldId, seed);
        visited.add(seedPos);
        queue.add(seedPos);

        while (!queue.isEmpty()) {
            BlockPos current = queue.poll();
            discovered.add(current);
            columns.add(Integer.valueOf(axis == HorizontalAxis.X ? current.x() : current.z()));
            if (discovered.size() > maxDoorBlocks) {
                return PlaneFill.tooLarge(axis);
            }

            for (int i = 0; i < deltas.length; i++) {
                int nx = current.x() + deltas[i][0];
                int ny = current.y() + deltas[i][1];
                int nz = current.z() + deltas[i][2];
                BlockPos nextPos = new BlockPos(worldId, nx, ny, nz);
                if (visited.contains(nextPos) || forbidden.contains(nextPos)) {
                    continue;
                }
                Optional<Block> nextBlockOpt = blockCompat.getBlockIfLoaded(world, nx, ny, nz);
                if (!nextBlockOpt.isPresent()) {
                    continue;
                }
                Block nextBlock = nextBlockOpt.get();
                if (!matcher.matches(nextBlock.getType()) || hasAttachedSign(nextBlock, blockCompat)) {
                    continue;
                }
                visited.add(nextPos);
                queue.add(nextPos);
            }
        }

        return new PlaneFill(axis, discovered, columns.size(), false);
    }

    /**
     * Groups discovered door blocks by column along {@code axis} and computes symmetric center-outward
     * opening waves and outer-to-center closing waves.
     */
    static ScanResult buildScanResult(HorizontalAxis axis, List<BlockPos> discovered) {
        Map<Integer, List<BlockPos>> byColumn = new TreeMap<Integer, List<BlockPos>>();
        long sumX = 0L;
        long sumY = 0L;
        long sumZ = 0L;
        UUID worldId = discovered.get(0).worldId();

        for (BlockPos pos : discovered) {
            int colKey = axis == HorizontalAxis.X ? pos.x() : pos.z();
            List<BlockPos> col = byColumn.get(Integer.valueOf(colKey));
            if (col == null) {
                col = new ArrayList<BlockPos>();
                byColumn.put(Integer.valueOf(colKey), col);
            }
            col.add(pos);
            sumX += pos.x();
            sumY += pos.y();
            sumZ += pos.z();
        }

        List<List<BlockPos>> orderedColumns = new ArrayList<List<BlockPos>>(byColumn.size());
        List<BlockPos> allBlocks = new ArrayList<BlockPos>(discovered.size());
        for (List<BlockPos> col : byColumn.values()) {
            Collections.sort(col, Y_ASCENDING);
            orderedColumns.add(Collections.unmodifiableList(col));
            allBlocks.addAll(col);
        }

        int colCount = orderedColumns.size();
        List<List<BlockPos>> openWaves = new ArrayList<List<BlockPos>>((colCount + 1) / 2);
        int left = (colCount - 1) / 2;
        int right = colCount / 2;
        while (left >= 0 && right < colCount) {
            if (left == right) {
                openWaves.add(orderedColumns.get(left));
            } else {
                List<BlockPos> pair = new ArrayList<BlockPos>(
                        orderedColumns.get(left).size() + orderedColumns.get(right).size());
                pair.addAll(orderedColumns.get(left));
                pair.addAll(orderedColumns.get(right));
                openWaves.add(Collections.unmodifiableList(pair));
            }
            left--;
            right++;
        }

        List<List<BlockPos>> closeWaves = new ArrayList<List<BlockPos>>(openWaves.size());
        for (int i = openWaves.size() - 1; i >= 0; i--) {
            closeWaves.add(openWaves.get(i));
        }

        int count = discovered.size();
        BlockPos centerPos = new BlockPos(
                worldId,
                (int) Math.round((double) sumX / count),
                (int) Math.round((double) sumY / count),
                (int) Math.round((double) sumZ / count));

        return new ScanResult(
                Status.FOUND,
                axis,
                Collections.unmodifiableList(allBlocks),
                Collections.unmodifiableList(openWaves),
                Collections.unmodifiableList(closeWaves),
                centerPos,
                0);
    }

    private static BlockPos toPos(UUID worldId, Block block) {
        return new BlockPos(worldId, block.getX(), block.getY(), block.getZ());
    }

    private static final class SeedCandidate {
        final Block block;
        final HorizontalAxis preferredAxis;

        SeedCandidate(Block block, HorizontalAxis preferredAxis) {
            this.block = block;
            this.preferredAxis = preferredAxis;
        }
    }

    private static final class PlaneFill {
        final HorizontalAxis axis;
        final List<BlockPos> blocks;
        final int columnCount;
        final boolean tooLarge;

        PlaneFill(HorizontalAxis axis, List<BlockPos> blocks, int columnCount, boolean tooLarge) {
            this.axis = axis;
            this.blocks = blocks;
            this.columnCount = columnCount;
            this.tooLarge = tooLarge;
        }

        static PlaneFill tooLarge(HorizontalAxis axis) {
            return new PlaneFill(axis, Collections.<BlockPos>emptyList(), 0, true);
        }
    }

    public static final class ScanResult {
        private static final ScanResult EMPTY = new ScanResult(
                Status.EMPTY,
                null,
                Collections.<BlockPos>emptyList(),
                Collections.<List<BlockPos>>emptyList(),
                Collections.<List<BlockPos>>emptyList(),
                null,
                0);

        private final Status status;
        private final HorizontalAxis axis;
        private final List<BlockPos> blocks;
        private final List<List<BlockPos>> openWaves;
        private final List<List<BlockPos>> closeWaves;
        private final BlockPos centerPos;
        private final int maxLimit;

        private ScanResult(
                Status status,
                HorizontalAxis axis,
                List<BlockPos> blocks,
                List<List<BlockPos>> openWaves,
                List<List<BlockPos>> closeWaves,
                BlockPos centerPos,
                int maxLimit) {
            this.status = status;
            this.axis = axis;
            this.blocks = blocks;
            this.openWaves = openWaves;
            this.closeWaves = closeWaves;
            this.centerPos = centerPos;
            this.maxLimit = maxLimit;
        }

        public static ScanResult empty() {
            return EMPTY;
        }

        public static ScanResult tooLarge(int maxLimit) {
            return new ScanResult(
                    Status.TOO_LARGE,
                    null,
                    Collections.<BlockPos>emptyList(),
                    Collections.<List<BlockPos>>emptyList(),
                    Collections.<List<BlockPos>>emptyList(),
                    null,
                    maxLimit);
        }

        public Status status() {
            return status;
        }

        public HorizontalAxis axis() {
            return axis;
        }

        public List<BlockPos> blocks() {
            return blocks;
        }

        /** Center-outward column waves for opening the sliding screen door. */
        public List<List<BlockPos>> openWaves() {
            return openWaves;
        }

        /** Outer-to-center column waves for closing the sliding screen door. */
        public List<List<BlockPos>> closeWaves() {
            return closeWaves;
        }

        public BlockPos centerPos() {
            return centerPos;
        }

        public int maxLimit() {
            return maxLimit;
        }
    }
}
