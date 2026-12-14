package com.github.xaxys.metro.runtime;

import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotSame;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyBoolean;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import java.util.Arrays;
import java.util.EnumSet;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import org.bukkit.Material;
import org.bukkit.World;
import org.bukkit.block.Block;
import org.bukkit.block.data.BlockData;
import org.bukkit.block.data.Rail;
import org.bukkit.block.data.type.RedstoneRail;
import org.bukkit.util.Vector;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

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
import com.github.xaxys.metro.model.RailShape;
import com.github.xaxys.metro.model.RouterRule;
import com.github.xaxys.metro.state.MetroRegistry;

class CartPhysicsTest {

    private static final UUID WORLD_ID = UUID.fromString("aaaaaaaa-aaaa-aaaa-aaaa-aaaaaaaaaaaa");

    private World world;
    private Map<BlockPos, Block> blocks;
    private BlockCompat blockCompat;
    private MetroRegistry registry;
    private MetroLine lineA;
    private MetroLine lineB;
    private MetroStation st0;
    private MetroStation st1;
    private MetroStation st2;

    @BeforeEach
    void setUp() {
        world = mock(World.class);
        when(world.getUID()).thenReturn(WORLD_ID);
        when(world.isChunkLoaded(anyInt(), anyInt())).thenReturn(true);

        blocks = new HashMap<BlockPos, Block>();
        when(world.getBlockAt(anyInt(), anyInt(), anyInt())).thenAnswer(invocation -> {
            int x = invocation.getArgument(0);
            int y = invocation.getArgument(1);
            int z = invocation.getArgument(2);
            Block existing = blocks.get(new BlockPos(WORLD_ID, x, y, z));
            if (existing != null) {
                return existing;
            }
            return mockAirBlock(x, y, z);
        });

        blockCompat = BlockCompat.createDefault();
        registry = new MetroRegistry();

        lineA = new MetroLine(UUID.randomUUID(), "LineA", LineMode.NORMAL, 1.6, null);
        lineB = new MetroLine(UUID.randomUUID(), "LineB", LineMode.NORMAL, 1.6, null);
        st0 = new MetroStation(UUID.randomUUID(), lineA.id(), 0, "Alpha");
        st1 = new MetroStation(UUID.randomUUID(), lineA.id(), 1, "Beta");
        st2 = new MetroStation(UUID.randomUUID(), lineA.id(), 2, "Gamma");
        MetroPlatform p0 = new MetroPlatform(
                UUID.randomUUID(), st0.id(), 1, new BlockPos(WORLD_ID, 0, 65, 0),
                Direction.NORTH, Direction.EAST, PlatformBound.BOTH, st2.id());
        MetroPlatform p1 = new MetroPlatform(
                UUID.randomUUID(), st1.id(), 1, new BlockPos(WORLD_ID, 50, 65, 0),
                Direction.NORTH, Direction.EAST, PlatformBound.BOTH, st2.id());
        MetroPlatform p2 = new MetroPlatform(
                UUID.randomUUID(), st2.id(), 1, new BlockPos(WORLD_ID, 100, 65, 0),
                Direction.NORTH, Direction.EAST, PlatformBound.BOTH, st0.id());

        registry.replaceAll(
                Arrays.asList(lineA, lineB),
                Arrays.asList(st0, st1, st2),
                Arrays.asList(p0, p1, p2),
                Arrays.<MetroRouter>asList());
    }

    @Test
    void resolveTravelDirectionHandlesFlatSlopedDiagonalAndNoisyYBounce() {
        assertEquals(Direction.EAST, CartPhysics.resolveTravelDirection(new Vector(0.4, 0.05, 0.0), RailShape.EAST_WEST));
        assertEquals(Direction.ASCENDING_EAST, CartPhysics.resolveTravelDirection(new Vector(0.4, 0.0, 0.0), RailShape.ASCENDING_EAST));
        assertEquals(Direction.DESCENDING_WEST, CartPhysics.resolveTravelDirection(new Vector(-0.4, 0.0, 0.0), RailShape.ASCENDING_EAST));
        assertEquals(Direction.SOUTH_EAST, CartPhysics.resolveTravelDirection(new Vector(0.3, -0.02, 0.3), RailShape.NORTH_EAST));
        // Vanilla OldMinecartBehavior resets velocity to cardinal axis when entering a curved rail across a block face.
        assertEquals(Direction.SOUTH_EAST, CartPhysics.resolveTravelDirection(new Vector(0.0, 0.0, 0.4), RailShape.NORTH_EAST));
        assertEquals(Direction.SOUTH_EAST, CartPhysics.resolveTravelDirection(new Vector(0.4, 0.0, 0.0), RailShape.SOUTH_WEST));
        assertEquals(Direction.NORTH_WEST, CartPhysics.resolveTravelDirection(new Vector(-0.4, 0.0, 0.0), RailShape.NORTH_EAST));
        assertEquals(Direction.NORTH_WEST, CartPhysics.resolveTravelDirection(new Vector(0.0, 0.0, -0.4), RailShape.SOUTH_WEST));
        assertEquals(Direction.NORTH_EAST, CartPhysics.resolveTravelDirection(new Vector(0.0, 0.0, -0.4), RailShape.SOUTH_EAST));
        assertEquals(Direction.NORTH_EAST, CartPhysics.resolveTravelDirection(new Vector(0.4, 0.0, 0.0), RailShape.NORTH_WEST));
        assertEquals(Direction.SOUTH_WEST, CartPhysics.resolveTravelDirection(new Vector(-0.4, 0.0, 0.0), RailShape.SOUTH_EAST));
        assertEquals(Direction.SOUTH_WEST, CartPhysics.resolveTravelDirection(new Vector(0.0, 0.0, 0.4), RailShape.NORTH_WEST));
        assertNull(CartPhysics.resolveTravelDirection(new Vector(0.0, 0.0, 0.0), RailShape.EAST_WEST));
    }

    @Test
    void readOnlyLookaheadStopsAtUnpoweredBrakeRailAndNeverMutatesRouters() {
        for (int x = 0; x <= 10; x++) {
            putPoweredRail(x, 64, 0, Rail.Shape.EAST_WEST, x != 6);
        }
        int lookahead = CartPhysics.computeReadOnlyLookahead(
                world, new BlockPos(WORLD_ID, 0, 64, 0), RailShape.EAST_WEST, Direction.EAST,
                lineA.id(), st2.id(), st2.index(), 15, registry, blockCompat);
        assertEquals(5, lookahead, "Lookahead must stop before unpowered brake rail at x=6");

        // Place a router 8 blocks ahead that would curve the rail to SOUTH_WEST.
        putPoweredRail(6, 64, 0, Rail.Shape.EAST_WEST, true);
        Block routerRail = putNormalRail(8, 64, 0, Rail.Shape.EAST_WEST);
        addRouter(lineA.id(), new BlockPos(WORLD_ID, 8, 64, 0), Direction.WEST, RouterRule.parse("2SW"));

        int lookaheadWithRouter = CartPhysics.computeReadOnlyLookahead(
                world, new BlockPos(WORLD_ID, 0, 64, 0), RailShape.EAST_WEST, Direction.EAST,
                lineA.id(), st2.id(), st2.index(), 15, registry, blockCompat);
        assertEquals(7, lookaheadWithRouter, "Lookahead must predict router curve at x=8");
        verify(routerRail, never()).setBlockData(any(BlockData.class), anyBoolean());
    }

    @Test
    void readOnlyLookaheadStopsBeforeDestinationPlatformRail() {
        for (int x = 90; x <= 102; x++) {
            putPoweredRail(x, 64, 0, Rail.Shape.EAST_WEST, true);
        }
        // Destination st2 platform rail is at (100, 64, 0)
        int lookahead = CartPhysics.computeReadOnlyLookahead(
                world, new BlockPos(WORLD_ID, 90, 64, 0), RailShape.EAST_WEST, Direction.EAST,
                lineA.id(), st2.id(), st2.index(), 15, registry, blockCompat);
        assertEquals(9, lookahead, "Lookahead must stop before destination station rail at x=100");
    }

    @Test
    void routerSwitchingIsLineScopedAndJustInTimeOnlyWithinTwoBlocks() {
        putPoweredRail(10, 64, 0, Rail.Shape.EAST_WEST, true);
        Block rail11 = putNormalRail(11, 64, 0, Rail.Shape.EAST_WEST);
        Block rail12 = putNormalRail(12, 64, 0, Rail.Shape.EAST_WEST);
        Block rail13 = putNormalRail(13, 64, 0, Rail.Shape.EAST_WEST);
        Block rail15 = putNormalRail(15, 64, 0, Rail.Shape.EAST_WEST);

        // Router at x=11 belongs to Line B -> must NOT switch for Line A!
        addRouter(lineB.id(), new BlockPos(WORLD_ID, 11, 64, 0), Direction.WEST, RouterRule.parse("2SW"));
        // Router at x=12 belongs to Line A, facing WEST -> distance 2 -> MUST switch!
        addRouter(lineA.id(), new BlockPos(WORLD_ID, 12, 64, 0), Direction.WEST, RouterRule.parse("2NW"));
        // Router at x=13 and x=15 belong to Line A -> distance 3 and 5 -> MUST NOT switch!
        addRouter(lineA.id(), new BlockPos(WORLD_ID, 13, 64, 0), Direction.WEST, RouterRule.parse("2SW"));
        addRouter(lineA.id(), new BlockPos(WORLD_ID, 15, 64, 0), Direction.WEST, RouterRule.parse("2SW"));

        CartPhysics.switchUpcomingRouters(
                world, new BlockPos(WORLD_ID, 10, 64, 0), RailShape.EAST_WEST, Direction.EAST,
                lineA.id(), st2.index(), registry, blockCompat);

        assertEquals(Rail.Shape.EAST_WEST, ((Rail) rail11.getBlockData()).getShape(),
                "Router from another line must be ignored");
        assertEquals(Rail.Shape.NORTH_WEST, ((Rail) rail12.getBlockData()).getShape(),
                "Matching line router at distance 2 must switch just-in-time");
        assertEquals(Rail.Shape.EAST_WEST, ((Rail) rail13.getBlockData()).getShape(),
                "Router at distance 3 must not switch early");
        assertEquals(Rail.Shape.EAST_WEST, ((Rail) rail15.getBlockData()).getShape(),
                "Router at distance 5 must not switch early");
    }

    @Test
    void routerWrongIncomingFacingIsIgnored() {
        putPoweredRail(10, 64, 0, Rail.Shape.EAST_WEST, true);
        Block rail11 = putNormalRail(11, 64, 0, Rail.Shape.EAST_WEST);
        // Cart travels EAST (incoming from WEST), but router faces EAST.
        addRouter(lineA.id(), new BlockPos(WORLD_ID, 11, 64, 0), Direction.EAST, RouterRule.parse("2SW"));

        CartPhysics.switchUpcomingRouters(
                world, new BlockPos(WORLD_ID, 10, 64, 0), RailShape.EAST_WEST, Direction.EAST,
                lineA.id(), st2.index(), registry, blockCompat);

        assertEquals(Rail.Shape.EAST_WEST, ((Rail) rail11.getBlockData()).getShape());
    }

    @Test
    void sweptRouterSwitchingCatchesSkippedRouterAtHighSpeed() {
        Block routerRail = putNormalRail(10, 64, 0, Rail.Shape.EAST_WEST);
        addRouter(lineA.id(), new BlockPos(WORLD_ID, 10, 64, 0), Direction.WEST, RouterRule.parse("2SW"));

        List<BlockPos> swept = SweptBlockIterator.sweep(WORLD_ID, 8.2, 64.0, 0.5, 11.8, 64.0, 0.5);
        CartPhysics.switchSweptRouters(world, swept, lineA.id(), st2.index(), registry, blockCompat);

        assertEquals(Rail.Shape.SOUTH_WEST, ((Rail) routerRail.getBlockData()).getShape(),
                "High-speed sweep must switch 1-block router encountered along segment");
    }

    @Test
    void highSpeedLinearRouterSwitchingScalesLookaheadForSpeed3Point5AndHandlesSlopeDda() {
        // Place straight track x=10..17; router at x=15 (distance 5) currently curved SOUTH_WEST
        // should flip straight to EAST_WEST when cart travels at speed 3.5 (ceil(3.5)+1 = 5),
        // while router at x=16 (distance 6) stays untouched!
        putPoweredRail(10, 64, 0, Rail.Shape.EAST_WEST, true);
        putPoweredRail(11, 64, 0, Rail.Shape.EAST_WEST, true);
        putPoweredRail(12, 64, 0, Rail.Shape.EAST_WEST, true);
        putPoweredRail(13, 64, 0, Rail.Shape.EAST_WEST, true);
        putPoweredRail(14, 64, 0, Rail.Shape.EAST_WEST, true);
        Block routerAt5 = putNormalRail(15, 64, 0, Rail.Shape.SOUTH_WEST);
        Block routerAt6 = putNormalRail(16, 64, 0, Rail.Shape.SOUTH_WEST);

        addRouter(lineA.id(), new BlockPos(WORLD_ID, 15, 64, 0), Direction.WEST, RouterRule.parse("2E"));
        addRouter(lineA.id(), new BlockPos(WORLD_ID, 16, 64, 0), Direction.WEST, RouterRule.parse("2E"));

        CartPhysics.switchUpcomingRouters(
                world, new BlockPos(WORLD_ID, 10, 64, 0), RailShape.EAST_WEST, Direction.EAST,
                lineA.id(), st2.index(), 3.5, registry, blockCompat, null);

        assertEquals(Rail.Shape.EAST_WEST, ((Rail) routerAt5.getBlockData()).getShape(),
                "Router at distance 5 must switch ahead of a speed=3.5 cart");
        assertEquals(Rail.Shape.SOUTH_WEST, ((Rail) routerAt6.getBlockData()).getShape(),
                "Router beyond ceil(3.5)+1=5 must not switch early");

        // Swept slope with vertical-only DDA step (1,64,0) -> (1,63,0) must still switch router at (1,63,0)
        Block slopeRouterRail = putNormalRail(1, 63, 0, Rail.Shape.EAST_WEST);
        addRouter(lineA.id(), new BlockPos(WORLD_ID, 1, 63, 0), Direction.WEST, RouterRule.parse("2SW"));
        List<BlockPos> slopeSwept = Arrays.asList(
                new BlockPos(WORLD_ID, 0, 64, 0),
                new BlockPos(WORLD_ID, 1, 64, 0),
                new BlockPos(WORLD_ID, 1, 63, 0),
                new BlockPos(WORLD_ID, 2, 63, 0));
        CartPhysics.switchSweptRouters(world, slopeSwept, lineA.id(), st2.index(), registry, blockCompat);
        assertEquals(Rail.Shape.SOUTH_WEST, ((Rail) slopeRouterRail.getBlockData()).getShape(),
                "Vertical-only DDA step on a slope must still switch matching router");
    }

    @Test
    void obliqueRailRouterSwitchingHasZeroNpesAcrossAllShapeCombinations() {
        Block cur = putNormalRail(20, 64, 20, Rail.Shape.NORTH_EAST);
        Block nearEast = putNormalRail(21, 64, 20, Rail.Shape.SOUTH_WEST);
        Block diagSE = putNormalRail(21, 64, 21, Rail.Shape.NORTH_EAST);

        addRouter(lineA.id(), new BlockPos(WORLD_ID, 21, 64, 20), Direction.WEST, RouterRule.parse("2E"));
        addRouter(lineA.id(), new BlockPos(WORLD_ID, 21, 64, 21), Direction.NORTH, RouterRule.parse("2S"));

        CartPhysics.switchUpcomingRouters(
                world, new BlockPos(WORLD_ID, 20, 64, 20), RailShape.NORTH_EAST, Direction.SOUTH_EAST,
                lineA.id(), st2.index(), registry, blockCompat);

        assertEquals(Rail.Shape.EAST_WEST, ((Rail) nearEast.getBlockData()).getShape());
        assertEquals(Rail.Shape.NORTH_SOUTH, ((Rail) diagSE.getBlockData()).getShape());

        // Straight rail or mismatched curve with diagonal velocity must NEVER throw NPE!
        assertDoesNotThrow(() -> CartPhysics.switchUpcomingRouters(
                world, new BlockPos(WORLD_ID, 20, 64, 20), RailShape.EAST_WEST, Direction.SOUTH_EAST,
                lineA.id(), st2.index(), registry, blockCompat));
        assertDoesNotThrow(() -> CartPhysics.switchUpcomingRouters(
                world, new BlockPos(WORLD_ID, 20, 64, 20), RailShape.NORTH_WEST, Direction.SOUTH_EAST,
                lineA.id(), st2.index(), registry, blockCompat));
        assertEquals(Rail.Shape.NORTH_EAST, ((Rail) cur.getBlockData()).getShape());
    }

    @Test
    void diagonalLookaheadAndHighSpeedObliqueRouterSwitchingWorkAcrossZigzagTrack() {
        // Verify zigzag shape classification across all 4 diagonal headings.
        assertEquals(true, CartPhysics.isDiagonalZigzagRail(RailShape.NORTH_EAST, Direction.SOUTH_EAST));
        assertEquals(true, CartPhysics.isDiagonalZigzagRail(RailShape.SOUTH_WEST, Direction.SOUTH_EAST));
        assertEquals(false, CartPhysics.isDiagonalZigzagRail(RailShape.SOUTH_EAST, Direction.SOUTH_EAST));
        assertEquals(false, CartPhysics.isDiagonalZigzagRail(RailShape.NORTH_WEST, Direction.SOUTH_EAST));
        assertEquals(true, CartPhysics.isDiagonalZigzagRail(RailShape.SOUTH_EAST, Direction.NORTH_EAST));
        assertEquals(true, CartPhysics.isDiagonalZigzagRail(RailShape.NORTH_WEST, Direction.NORTH_EAST));
        assertEquals(true, CartPhysics.isDiagonalZigzagRail(RailShape.SOUTH_WEST, Direction.NORTH_WEST));
        assertEquals(true, CartPhysics.isDiagonalZigzagRail(RailShape.NORTH_EAST, Direction.NORTH_WEST));
        assertEquals(true, CartPhysics.isDiagonalZigzagRail(RailShape.NORTH_WEST, Direction.SOUTH_WEST));
        assertEquals(true, CartPhysics.isDiagonalZigzagRail(RailShape.SOUTH_EAST, Direction.SOUTH_WEST));
        assertEquals(false, CartPhysics.isDiagonalZigzagRail(RailShape.EAST_WEST, Direction.SOUTH_EAST));

        // Build a 18-step SE diagonal zigzag track starting at (20, 64, 20):
        // (20+k, 64, 20+k) = NORTH_EAST, (20+k+1, 64, 20+k) = SOUTH_WEST
        for (int k = 0; k <= 18; k++) {
            putNormalRail(20 + k, 64, 20 + k, Rail.Shape.NORTH_EAST);
            putNormalRail(21 + k, 64, 20 + k, Rail.Shape.SOUTH_WEST);
        }

        int fullLookahead = CartPhysics.computeReadOnlyLookahead(
                world, new BlockPos(WORLD_ID, 20, 64, 20), RailShape.NORTH_EAST, Direction.SOUTH_EAST,
                lineA.id(), st2.id(), st2.index(), 15, registry, blockCompat);
        assertEquals(15, fullLookahead, "Continuous 18-step diagonal zigzag must saturate maxLookahead=15");

        int lookaheadFromComplement = CartPhysics.computeReadOnlyLookahead(
                world, new BlockPos(WORLD_ID, 21, 64, 20), RailShape.SOUTH_WEST, Direction.SOUTH_EAST,
                lineA.id(), st2.id(), st2.index(), 15, registry, blockCompat);
        assertEquals(15, lookaheadFromComplement, "Lookahead from complementary SOUTH_WEST block must also saturate 15");

        // Break the diagonal at step 7 by turning (27, 64, 27) straight -> lookahead must stop at 6.
        putNormalRail(27, 64, 27, Rail.Shape.EAST_WEST);
        int boundedLookahead = CartPhysics.computeReadOnlyLookahead(
                world, new BlockPos(WORLD_ID, 20, 64, 20), RailShape.NORTH_EAST, Direction.SOUTH_EAST,
                lineA.id(), st2.id(), st2.index(), 15, registry, blockCompat);
        assertEquals(6, boundedLookahead, "Diagonal lookahead must stop before straight exit rail at step 7");

        // Restore step 7 and place a router on step 5 intermediate rail (25, 64, 24) turning it straight EAST_WEST.
        putNormalRail(27, 64, 27, Rail.Shape.NORTH_EAST);
        Block routerNear = putNormalRail(25, 64, 24, Rail.Shape.SOUTH_WEST);
        addRouter(lineA.id(), new BlockPos(WORLD_ID, 25, 64, 24), Direction.WEST, RouterRule.parse("2E"));
        int routerLookahead = CartPhysics.computeReadOnlyLookahead(
                world, new BlockPos(WORLD_ID, 20, 64, 20), RailShape.NORTH_EAST, Direction.SOUTH_EAST,
                lineA.id(), st2.id(), st2.index(), 15, registry, blockCompat);
        assertEquals(4, routerLookahead, "Diagonal lookahead must predict router exit without mutating block");
        verify(routerNear, never()).setBlockData(any(BlockData.class), anyBoolean());

        // High-speed oblique router switching (speed=2.0 -> maxSteps=3) switches router 2 diagonal hops ahead.
        Block farRouterRail = putNormalRail(22, 64, 22, Rail.Shape.NORTH_EAST);
        addRouter(lineA.id(), new BlockPos(WORLD_ID, 22, 64, 22), Direction.NORTH, RouterRule.parse("2S"));
        CartPhysics.switchUpcomingRouters(
                world, new BlockPos(WORLD_ID, 20, 64, 20), RailShape.NORTH_EAST, Direction.SOUTH_EAST,
                lineA.id(), st2.index(), 2.0, registry, blockCompat, null);
        assertEquals(Rail.Shape.NORTH_SOUTH, ((Rail) farRouterRail.getBlockData()).getShape(),
                "High-speed diagonal cart must switch router 2 diagonal hops ahead");
    }

    @Test
    void targetSpeedMathHandlesBufferAdjustZeroAndSlopeCaps() {
        CartConfig cfg = CartConfig.defaults();
        // Below buffer (3) -> default 0.4
        assertEquals(0.4, CartPhysics.computeTargetSpeed(2, 1.6, Direction.EAST, cfg), 1e-6);
        // Full lookahead (3 + 12 = 15) -> line speed 1.6
        assertEquals(1.6, CartPhysics.computeTargetSpeed(15, 1.6, Direction.EAST, cfg), 1e-6);
        // Halfway (3 + 6 = 9) -> 0.4 + 0.5 * 1.2 = 1.0
        assertEquals(1.0, CartPhysics.computeTargetSpeed(9, 1.6, Direction.EAST, cfg), 1e-6);
        // Ascending capped at 0.6
        assertEquals(0.6, CartPhysics.computeTargetSpeed(15, 1.6, Direction.ASCENDING_EAST, cfg), 1e-6);
        // Descending capped at 1.2
        assertEquals(1.2, CartPhysics.computeTargetSpeed(15, 1.6, Direction.DESCENDING_EAST, cfg), 1e-6);

        // adjustLength == 0 must never divide by zero
        CartConfig zeroAdjust = new CartConfig(0.4, 2.0, 0.6, 1.2, 0, 2, 15, 40, false, CartConfig.AnnounceMode.ACTIONBAR);
        assertEquals(1.6, CartPhysics.computeTargetSpeed(2, 1.6, Direction.EAST, zeroAdjust), 1e-6);
    }

    @Test
    void computeScaledVelocityDoesNotMutateInputAndRejectsStalledVectors() {
        Vector input = new Vector(0.4, 0.0, 0.0);
        Vector scaled = CartPhysics.computeScaledVelocity(input, 1.2);
        assertNotSame(input, scaled);
        assertEquals(0.4, input.getX(), 1e-9, "Input vector must never be mutated");
        assertEquals(1.2, scaled.getX(), 1e-9);

        assertNull(CartPhysics.computeScaledVelocity(new Vector(0.0, 0.0, 0.0), 1.2));
        assertNull(CartPhysics.computeScaledVelocity(new Vector(0.005, 0.0, 0.0), 1.2));
        assertNull(CartPhysics.computeScaledVelocity(new Vector(Double.NaN, 0.0, 0.0), 1.2));
    }

    @Test
    void resolveNextStationNameSupportsNormalAndLoopDirections() {
        List<MetroStation> stations = Arrays.asList(st0, st1, st2);
        assertEquals("Beta", CartPhysics.resolveNextStationName(lineA, stations, st0, st2, PlatformBound.BOTH));
        assertEquals("Beta", CartPhysics.resolveNextStationName(lineA, stations, st2, st0, PlatformBound.BOTH));
        assertNull(CartPhysics.resolveNextStationName(lineA, stations, st2, st2, PlatformBound.BOTH));

        MetroLine loop = lineA.withMode(LineMode.LOOP);
        assertEquals("Alpha", CartPhysics.resolveNextStationName(loop, stations, st2, st1, PlatformBound.FORWARD));
        assertEquals("Gamma", CartPhysics.resolveNextStationName(loop, stations, st0, st1, PlatformBound.BACKWARD));
    }

    private void addRouter(UUID lineId, BlockPos railPos, Direction facing, RouterRule rule0) {
        BlockPos signPos = MetroRouter.signPosForRail(railPos, facing);
        registry.commit(registry.planCreateRouter(
                UUID.randomUUID(), lineId, signPos, facing, Arrays.asList(rule0, RouterRule.empty())));
    }

    private Block putPoweredRail(int x, int y, int z, Rail.Shape shape, boolean powered) {
        RedstoneRail data = mock(RedstoneRail.class);
        Rail.Shape[] holder = new Rail.Shape[] { shape };
        when(data.getShape()).thenAnswer(inv -> holder[0]);
        when(data.getShapes()).thenReturn(EnumSet.of(
                Rail.Shape.NORTH_SOUTH, Rail.Shape.EAST_WEST,
                Rail.Shape.ASCENDING_NORTH, Rail.Shape.ASCENDING_SOUTH,
                Rail.Shape.ASCENDING_EAST, Rail.Shape.ASCENDING_WEST));
        when(data.isPowered()).thenReturn(powered);
        Block block = mockBlock(x, y, z, Material.POWERED_RAIL, data);
        blocks.put(new BlockPos(WORLD_ID, x, y, z), block);
        return block;
    }

    private Block putNormalRail(int x, int y, int z, Rail.Shape initialShape) {
        Rail data = mock(Rail.class);
        Rail.Shape[] holder = new Rail.Shape[] { initialShape };
        when(data.getShape()).thenAnswer(inv -> holder[0]);
        when(data.getShapes()).thenReturn(EnumSet.allOf(Rail.Shape.class));
        org.mockito.Mockito.doAnswer(inv -> {
            holder[0] = inv.getArgument(0);
            return null;
        }).when(data).setShape(any(Rail.Shape.class));
        Block block = mockBlock(x, y, z, Material.RAIL, data);
        blocks.put(new BlockPos(WORLD_ID, x, y, z), block);
        return block;
    }

    private Block mockAirBlock(int x, int y, int z) {
        return mockBlock(x, y, z, Material.AIR, mock(BlockData.class));
    }

    private Block mockBlock(int x, int y, int z, Material type, BlockData data) {
        Block block = mock(Block.class);
        when(block.getWorld()).thenReturn(world);
        when(block.getX()).thenReturn(x);
        when(block.getY()).thenReturn(y);
        when(block.getZ()).thenReturn(z);
        when(block.getType()).thenReturn(type);
        when(block.getBlockData()).thenReturn(data);
        return block;
    }
}
