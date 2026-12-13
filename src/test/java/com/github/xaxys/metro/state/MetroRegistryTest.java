package com.github.xaxys.metro.state;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.Arrays;
import java.util.Collections;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import java.util.function.Supplier;

import com.github.xaxys.metro.model.BlockPos;
import com.github.xaxys.metro.model.Direction;
import com.github.xaxys.metro.model.ErrorCode;
import com.github.xaxys.metro.model.LineMode;
import com.github.xaxys.metro.model.MetroException;
import com.github.xaxys.metro.model.MetroLine;
import com.github.xaxys.metro.model.MetroPlatform;
import com.github.xaxys.metro.model.MetroRouter;
import com.github.xaxys.metro.model.MetroStation;
import com.github.xaxys.metro.model.PlatformBound;
import com.github.xaxys.metro.model.RouterRule;
import org.junit.jupiter.api.Test;

class MetroRegistryTest {

    private static final UUID WORLD = UUID.fromString("00000000-0000-0000-0000-000000000001");
    private static final UUID CREATOR = UUID.fromString("00000000-0000-0000-0000-0000000000aa");

    private static Supplier<UUID> idSeq() {
        final long[] counter = {1L};
        return new Supplier<UUID>() {
            @Override
            public UUID get() {
                return new UUID(0L, counter[0]++);
            }
        };
    }

    private static BlockPos pos(int x, int y, int z) {
        return new BlockPos(WORLD, x, y, z);
    }

    @Test
    void purePlanDoesNotMutateLiveRegistryUntilCommit() {
        MetroRegistry reg = new MetroRegistry();
        Supplier<UUID> ids = idSeq();

        MutationResult<MetroRegistry.PlatformPlaceOutcome> plan = reg.planCreateOrAttachPlatform(
                "Line1", "Alpha", 5, pos(10, 65, 10), Direction.SOUTH, Direction.EAST,
                PlatformBound.FORWARD, CREATOR, 0.4, 2.0, ids);

        // Live registry untouched before commit
        assertEquals(0, reg.lineCount());
        assertEquals(0, reg.stationCount());
        assertEquals(0, reg.platformCount());
        assertEquals(0, reg.asyncSnapshot().linesCount());

        // Detached nextState has the new entities
        MetroRegistry next = plan.nextState();
        assertEquals(1, next.lineCount());
        assertEquals(1, next.stationCount());
        assertEquals(1, next.platformCount());
        assertTrue(plan.value().lineCreated());
        assertTrue(plan.value().indexClamped());
        assertEquals(0, plan.value().effectiveIndex());
        assertEquals(Integer.valueOf(5), plan.value().requestedIndex());
        assertNull(plan.value().platform().selectedDestStationId()); // single station -> arrival only

        // Commit publishes to live registry and async snapshot
        reg.commit(plan);
        assertEquals(1, reg.lineCount());
        assertEquals(1, reg.stationCount());
        assertEquals(1, reg.platformCount());
        assertNotNull(reg.lineByName("line1")); // case-insensitive
        assertEquals(1, reg.asyncSnapshot().linesCount());
        assertEquals(1, reg.asyncSnapshot().stationCountForLine("LINE1"));
        assertEquals(-1, reg.asyncSnapshot().stationCountForLine("NoSuchLine"));
        assertTrue(reg.asyncSnapshot().isTrackedPosition(WORLD, 10, 65, 10));
        assertTrue(reg.asyncSnapshot().isTrackedPosition(WORLD, 10, 64, 10)); // rail pos
        assertFalse(reg.asyncSnapshot().isTrackedPosition(WORLD, 10, 66, 10));
    }

    @Test
    void insertShiftRoutersAndAutoActivateArrivalOnlyPlatforms() {
        MetroRegistry reg = new MetroRegistry();
        Supplier<UUID> ids = idSeq();

        // Create S0 (FORWARD, initially arrival-only because alone)
        MutationResult<MetroRegistry.PlatformPlaceOutcome> r0 = reg.commit(reg.planCreateOrAttachPlatform(
                "Red", "S0", 0, pos(0, 65, 0), Direction.SOUTH, Direction.EAST,
                PlatformBound.FORWARD, CREATOR, 0.4, 2.0, ids));
        UUID lineId = r0.value().line().id();
        UUID s0Id = r0.value().station().id();
        UUID p0Id = r0.value().platform().id();
        assertNull(reg.platform(p0Id).selectedDestStationId());

        // Append S1 (index omitted -> index 1), BACKWARD
        MutationResult<MetroRegistry.PlatformPlaceOutcome> r1 = reg.commit(reg.planCreateOrAttachPlatform(
                "Red", "S1", null, pos(10, 65, 0), Direction.SOUTH, Direction.WEST,
                PlatformBound.BACKWARD, CREATOR, 0.4, 2.0, ids));
        assertTrue(r1.value().indexOmitted());
        assertEquals(1, r1.value().effectiveIndex());
        UUID s1Id = r1.value().station().id();
        // S0's FORWARD platform automatically became active pointing to S1 and was included in delta
        assertEquals(s1Id, reg.platform(p0Id).selectedDestStationId());
        assertEquals(2, r1.delta().putPlatforms().size()); // new platform + activated p0
        assertEquals(2, r1.delta().signRefreshPlatforms().size());
        // S1's BACKWARD platform points to S0
        assertEquals(s0Id, r1.value().platform().selectedDestStationId());

        // Append S2 at index 2 (FORWARD -> arrival-only at terminus)
        MutationResult<MetroRegistry.PlatformPlaceOutcome> r2 = reg.commit(reg.planCreateOrAttachPlatform(
                "Red", "S2", 2, pos(20, 65, 0), Direction.SOUTH, Direction.EAST,
                PlatformBound.FORWARD, CREATOR, 0.4, 2.0, ids));
        UUID s2Id = r2.value().station().id();
        UUID p2Id = r2.value().platform().id();
        assertNull(reg.platform(p2Id).selectedDestStationId());

        // Add router with exact, closed range and open-ended range: row0="0,1-2E", row1="2-N"
        BlockPos routerSignPos = MetroRouter.signPosForRail(pos(5, 64, 0), Direction.WEST);
        MutationResult<MetroRouter> rr = reg.commit(reg.planCreateRouter(
                ids.get(),
                lineId,
                routerSignPos,
                Direction.WEST,
                Arrays.asList(RouterRule.parse("0,1-2E"), RouterRule.parse("2-N"))));
        UUID routerId = rr.value().id();
        assertEquals("R1", rr.value().tag());
        assertEquals(rr.value(), reg.routerForRail(pos(5, 64, 0), Direction.WEST));
        assertNull(reg.routerForRail(pos(5, 64, 0), Direction.EAST));

        // Insert S_mid at index 1 -> [S0(0), S_mid(1), S1(2), S2(3)]
        MutationResult<MetroRegistry.PlatformPlaceOutcome> rMid = reg.commit(reg.planInsertStation(
                lineId, ids.get(), "S_mid", 1, ids.get(), pos(5, 65, 10),
                Direction.SOUTH, Direction.EAST, PlatformBound.BOTH));

        List<MetroStation> ordered = reg.stations(lineId);
        assertEquals(4, ordered.size());
        assertEquals("S0", ordered.get(0).name());
        assertEquals("S_mid", ordered.get(1).name());
        assertEquals("S1", ordered.get(2).name());
        assertEquals("S2", ordered.get(3).name());
        assertEquals(0, ordered.get(0).index());
        assertEquals(1, ordered.get(1).index());
        assertEquals(2, ordered.get(2).index());
        assertEquals(3, ordered.get(3).index());

        // Delta includes S_mid + shifted S1, S2
        assertEquals(3, rMid.delta().putStations().size());
        // Router shifted: "0,1-2E" insert 1 -> "0,2-3E"; "2-N" insert 1 -> "3-N"
        MetroRouter shiftedRouter = reg.router(routerId);
        assertEquals("0,2-3E", shiftedRouter.rule(0).format());
        assertEquals("3-N", shiftedRouter.rule(1).format());
        assertEquals(Collections.singletonList(shiftedRouter), rMid.delta().putRouters());
        assertEquals(Collections.singletonList(shiftedRouter), rMid.delta().signRefreshRouters());

        // S1 and S2 shifted index so their platforms are in signRefreshPlatforms even if selection unchanged
        assertTrue(rMid.delta().signRefreshPlatforms().contains(reg.platform(p2Id)));
        // S0's p0 still points to S1 (valid candidate) and did not shift index -> not refreshed unnecessarily
        assertEquals(s1Id, reg.platform(p0Id).selectedDestStationId());
        assertFalse(rMid.delta().signRefreshPlatforms().contains(reg.platform(p0Id)));
    }

    @Test
    void attachPlatformLowestFreeTagReuseAndDuplicateSignRejection() {
        MetroRegistry reg = new MetroRegistry();
        Supplier<UUID> ids = idSeq();

        MutationResult<MetroRegistry.PlatformPlaceOutcome> first = reg.commit(reg.planCreateOrAttachPlatform(
                "Blue", "Central", 0, pos(0, 65, 0), Direction.NORTH, Direction.EAST,
                PlatformBound.FORWARD, CREATOR, 0.4, 2.0, ids));
        UUID stationId = first.value().station().id();
        assertEquals(1, first.value().platform().tagNumber());

        // Attaching to same station name with a different requested index warns (existingIndexKept)
        MutationResult<MetroRegistry.PlatformPlaceOutcome> second = reg.commit(reg.planCreateOrAttachPlatform(
                "Blue", "Central", 3, pos(0, 65, 2), Direction.SOUTH, Direction.WEST,
                PlatformBound.BACKWARD, CREATOR, 0.4, 2.0, ids));
        assertTrue(second.value().attachedToExistingStation());
        assertTrue(second.value().existingIndexKept());
        assertEquals(0, second.value().effectiveIndex());
        assertEquals(2, second.value().platform().tagNumber());
        assertEquals(1, reg.stationCount()); // still one station

        // Attach P3
        MutationResult<MetroPlatform> third = reg.commit(reg.planAttachPlatform(
                stationId, ids.get(), pos(0, 65, 4), Direction.NORTH, Direction.EAST, PlatformBound.BOTH));
        assertEquals(3, third.value().tagNumber());

        // Duplicate sign position rejected
        MetroException dupEx = assertThrows(MetroException.class, () -> reg.planAttachPlatform(
                stationId, ids.get(), pos(0, 65, 2), Direction.NORTH, Direction.EAST, PlatformBound.BOTH));
        assertEquals(ErrorCode.SIGN_POSITION_TAKEN, dupEx.code());

        // Remove P2 -> P1 and P3 remain; next attach reuses P2!
        MutationResult<MetroRegistry.PlatformRemoveOutcome> remP2 = reg.commit(
                reg.planRemovePlatform(second.value().platform().id(), false));
        assertFalse(remP2.value().stationRemoved());
        assertEquals(2, reg.platforms(stationId).size());
        assertNull(reg.platformByTag(stationId, 2));

        MutationResult<MetroPlatform> reused = reg.commit(reg.planAttachPlatform(
                stationId, ids.get(), pos(0, 65, 6), Direction.NORTH, Direction.EAST, PlatformBound.FORWARD));
        assertEquals(2, reused.value().tagNumber());
        assertEquals("P2", reused.value().tag());
        // Platforms list stays ordered by tagNumber: P1, P2, P3
        List<MetroPlatform> ordered = reg.platforms(stationId);
        assertEquals(1, ordered.get(0).tagNumber());
        assertEquals(2, ordered.get(1).tagNumber());
        assertEquals(3, ordered.get(2).tagNumber());

        // Same lowest-free tagNumber reuse for routers
        UUID lineId = first.value().line().id();
        MetroRouter r1 = reg.commit(reg.planCreateRouter(
                ids.get(), lineId, pos(50, 62, 0), Direction.NORTH,
                Arrays.asList(RouterRule.parse("0E"), RouterRule.empty()))).value();
        MetroRouter r2 = reg.commit(reg.planCreateRouter(
                ids.get(), lineId, pos(52, 62, 0), Direction.NORTH,
                Arrays.asList(RouterRule.parse("0W"), RouterRule.empty()))).value();
        assertEquals(1, r1.tagNumber());
        assertEquals(2, r2.tagNumber());
        reg.commit(reg.planRemoveRouter(r1.id()));
        MetroRouter rReused = reg.commit(reg.planCreateRouter(
                ids.get(), lineId, pos(54, 62, 0), Direction.NORTH,
                Arrays.asList(RouterRule.parse("0N"), RouterRule.empty()))).value();
        assertEquals(1, rReused.tagNumber());
    }

    @Test
    void removeStationShiftsStationsRoutersResetsDestinationsAndCascadeDeletesEmptyLine() {
        MetroRegistry reg = new MetroRegistry();
        Supplier<UUID> ids = idSeq();

        // Build 3-station NORMAL line: S0(0), S1(1), S2(2)
        MetroRegistry.PlatformPlaceOutcome o0 = reg.commit(reg.planCreateOrAttachPlatform(
                "Green", "S0", 0, pos(0, 65, 0), Direction.SOUTH, Direction.EAST,
                PlatformBound.FORWARD, CREATOR, 0.4, 2.0, ids)).value();
        MetroRegistry.PlatformPlaceOutcome o1 = reg.commit(reg.planCreateOrAttachPlatform(
                "Green", "S1", 1, pos(16, 65, 0), Direction.SOUTH, Direction.EAST,
                PlatformBound.BOTH, CREATOR, 0.4, 2.0, ids)).value();
        MetroRegistry.PlatformPlaceOutcome o2 = reg.commit(reg.planCreateOrAttachPlatform(
                "Green", "S2", 2, pos(32, 65, 0), Direction.SOUTH, Direction.WEST,
                PlatformBound.BACKWARD, CREATOR, 0.4, 2.0, ids)).value();

        UUID lineId = o0.line().id();
        UUID s0Id = o0.station().id();
        UUID s1Id = o1.station().id();
        UUID s2Id = o2.station().id();
        UUID p0Id = o0.platform().id();
        UUID p1Id = o1.platform().id();
        UUID p2Id = o2.platform().id();

        // Point S0.P1 at S1, and S2.P1 at S1
        reg.commit(reg.planSelectDestination(p0Id, s1Id));
        reg.commit(reg.planSelectDestination(p2Id, s1Id));

        // Add router R1: row0 = "1E" (will vanish -> EMPTY, never match-all!), row1 = "1-2N" (collapses to "1N")
        MetroRouter r1 = reg.commit(reg.planCreateRouter(
                ids.get(), lineId, pos(8, 62, 0), Direction.WEST,
                Arrays.asList(RouterRule.parse("1E"), RouterRule.parse("1-2N")))).value();

        // Removing S1's only platform via command (allowRemoveLastPlatform=false) is refused
        MetroException lastEx = assertThrows(MetroException.class, () -> reg.planRemovePlatform(p1Id, false));
        assertEquals(ErrorCode.PLATFORM_IS_LAST, lastEx.code());

        // Physically breaking S1's only platform (allowRemoveLastPlatform=true) removes S1
        MutationResult<MetroRegistry.PlatformRemoveOutcome> rem1 = reg.commit(reg.planRemovePlatform(p1Id, true));
        assertTrue(rem1.value().stationRemoved());
        assertFalse(rem1.value().lineAutoDeleted());
        assertEquals(s1Id, rem1.value().removedStation().id());

        // Remaining stations: S0(0), S2(1)
        assertEquals(2, reg.stations(lineId).size());
        assertEquals(0, reg.station(s0Id).index());
        assertEquals(1, reg.station(s2Id).index());

        // S0.P1 and S2.P1 had S1 selected -> reset to valid defaults (S2 and S0)
        assertEquals(s2Id, reg.platform(p0Id).selectedDestStationId());
        assertEquals(s0Id, reg.platform(p2Id).selectedDestStationId());
        assertTrue(rem1.delta().putPlatforms().contains(reg.platform(p0Id)));
        assertTrue(rem1.delta().putPlatforms().contains(reg.platform(p2Id)));

        // Router R1 row0 became EMPTY (not match-all), row1 collapsed to "1N"
        MetroRouter updatedR1 = reg.router(r1.id());
        assertTrue(updatedR1.rule(0).isEmpty());
        assertFalse(updatedR1.rule(0).isMatchAll());
        assertEquals("1N", updatedR1.rule(1).format());
        assertEquals(Collections.singletonList(updatedR1), rem1.delta().putRouters());

        // Remove S2 -> only S0 remains; S0.P1 becomes arrival-only (selectedDestStationId = null)
        MutationResult<MetroRegistry.StationRemoveOutcome> rem2 = reg.commit(reg.planRemoveStation(s2Id));
        assertFalse(rem2.value().lineAutoDeleted());
        assertNull(reg.platform(p0Id).selectedDestStationId());
        assertTrue(rem2.delta().putPlatforms().contains(reg.platform(p0Id)));
        assertTrue(reg.router(r1.id()).rule(1).isEmpty()); // "1N" vanished -> empty

        // Remove S0 (the LAST station on the line!) -> line is auto-deleted AND R1 is cascade-deleted!
        MutationResult<MetroRegistry.StationRemoveOutcome> remLast = reg.commit(reg.planRemoveStation(s0Id));
        assertTrue(remLast.value().lineAutoDeleted());
        assertEquals(1, remLast.value().cascadeRemovedRouters().size());
        assertEquals(r1.id(), remLast.value().cascadeRemovedRouters().get(0).id());

        // Delta carries removed line, station, platform, AND cascade-removed router
        assertEquals(1, remLast.delta().removedLines().size());
        assertEquals(lineId, remLast.delta().removedLines().get(0).id());
        assertEquals(1, remLast.delta().removedStations().size());
        assertEquals(1, remLast.delta().removedPlatforms().size());
        assertEquals(1, remLast.delta().removedRouters().size());
        assertTrue(remLast.delta().putLines().isEmpty());
        assertTrue(remLast.delta().putRouters().isEmpty());

        // All indexes and async snapshot are completely clean
        assertEquals(0, reg.lineCount());
        assertEquals(0, reg.stationCount());
        assertEquals(0, reg.platformCount());
        assertEquals(0, reg.routerCount());
        assertNull(reg.line(lineId));
        assertNull(reg.lineByName("Green"));
        assertNull(reg.router(r1.id()));
        assertNull(reg.routerAtSign(r1.signPos()));
        assertFalse(reg.hasPositionsInChunk(WORLD, 0, 0));
        assertEquals(0, reg.asyncSnapshot().linesCount());
        assertEquals(0, reg.asyncSnapshot().routersCount());
        assertFalse(reg.asyncSnapshot().isTrackedPosition(WORLD, 8, 62, 0));
    }

    @Test
    void breakingLastPlatformOfLastStationAlsoAutoDeletesLineAndRouters() {
        MetroRegistry reg = new MetroRegistry();
        Supplier<UUID> ids = idSeq();

        MetroRegistry.PlatformPlaceOutcome o = reg.commit(reg.planCreateOrAttachPlatform(
                "Solo", "Only", 0, pos(0, 65, 0), Direction.NORTH, Direction.EAST,
                PlatformBound.BOTH, CREATOR, 0.4, 2.0, ids)).value();
        MetroRouter r = reg.commit(reg.planCreateRouter(
                ids.get(), o.line().id(), pos(4, 62, 0), Direction.EAST,
                Arrays.asList(RouterRule.parse("E"), RouterRule.empty()))).value();

        MutationResult<MetroRegistry.PlatformRemoveOutcome> res = reg.commit(
                reg.planRemovePlatform(o.platform().id(), true));
        assertTrue(res.value().stationRemoved());
        assertTrue(res.value().lineAutoDeleted());
        assertEquals(1, res.value().cascadeRemovedRouters().size());
        assertEquals(r.id(), res.value().cascadeRemovedRouters().get(0).id());
        assertEquals(0, reg.lineCount());
        assertEquals(0, reg.routerCount());
    }

    @Test
    void modeSwitchDestinationReconciliationAndCyclingAndChunkIndex() {
        MetroRegistry reg = new MetroRegistry();
        Supplier<UUID> ids = idSeq();

        MetroRegistry.PlatformPlaceOutcome o0 = reg.commit(reg.planCreateOrAttachPlatform(
                "LoopLine", "A", 0, pos(-17, 65, -1), Direction.SOUTH, Direction.EAST,
                PlatformBound.BACKWARD, CREATOR, 0.4, 2.0, ids)).value();
        MetroRegistry.PlatformPlaceOutcome o1 = reg.commit(reg.planCreateOrAttachPlatform(
                "LoopLine", "B", 1, pos(20, 65, 35), Direction.SOUTH, Direction.EAST,
                PlatformBound.FORWARD, CREATOR, 0.4, 2.0, ids)).value();
        UUID lineId = o0.line().id();
        UUID pA = o0.platform().id();
        UUID pB = o1.platform().id();

        // Under NORMAL: A(0, BACKWARD) and B(1, FORWARD) are BOTH arrival-only
        assertNull(reg.platform(pA).selectedDestStationId());
        assertNull(reg.platform(pB).selectedDestStationId());
        MetroException arrivalEx = assertThrows(MetroException.class, () -> reg.planCycleDestination(pA, true));
        assertEquals(ErrorCode.ARRIVAL_ONLY, arrivalEx.code());

        // Switch mode to LOOP: BOTH platforms immediately become active with defaults!
        MutationResult<MetroLine> toLoop = reg.commit(reg.planSetLineMode(lineId, LineMode.LOOP));
        assertEquals(LineMode.LOOP, reg.line(lineId).mode());
        assertEquals(o1.station().id(), reg.platform(pA).selectedDestStationId());
        assertEquals(o0.station().id(), reg.platform(pB).selectedDestStationId());
        assertEquals(2, toLoop.delta().putPlatforms().size());
        assertEquals(2, toLoop.delta().signRefreshPlatforms().size());

        // Switch mode to ONEWAY: A(BACKWARD) and B(at terminus, FORWARD) both become arrival-only again
        MutationResult<MetroLine> toOneway = reg.commit(reg.planSetLineMode(lineId, LineMode.ONEWAY));
        assertNull(reg.platform(pA).selectedDestStationId());
        assertNull(reg.platform(pB).selectedDestStationId());
        assertEquals(2, toOneway.delta().putPlatforms().size());

        // Verify chunk index for negative and positive coordinates
        Set<BlockPos> chunkA = reg.positionsInChunk(WORLD, -2, -1);
        assertEquals(2, chunkA.size());
        assertTrue(chunkA.contains(pos(-17, 65, -1)));
        assertTrue(chunkA.contains(pos(-17, 64, -1))); // rail
        assertEquals(reg.platform(pA), reg.platformAtSign(pos(-17, 65, -1)));
        assertEquals(reg.platform(pA), reg.platformAtRail(pos(-17, 64, -1)));

        Set<BlockPos> chunkB = reg.positionsInChunk(WORLD, 1, 2);
        assertEquals(2, chunkB.size());
        assertTrue(chunkB.contains(pos(20, 65, 35)));
        assertTrue(chunkB.contains(pos(20, 64, 35)));

        // Lazy facing update does not trigger sign refresh
        MutationResult<MetroPlatform> facingRes = reg.commit(reg.planSetPlatformFacing(pA, Direction.WEST));
        assertEquals(Direction.WEST, reg.platform(pA).signFacing());
        assertEquals(1, facingRes.delta().putPlatforms().size());
        assertTrue(facingRes.delta().signRefreshPlatforms().isEmpty());

        // Remove whole line clears all chunks and indexes
        MutationResult<MetroLine> remLine = reg.commit(reg.planRemoveLine(lineId));
        assertEquals(1, remLine.delta().removedLines().size());
        assertEquals(2, remLine.delta().removedStations().size());
        assertEquals(2, remLine.delta().removedPlatforms().size());
        assertFalse(reg.hasPositionsInChunk(WORLD, -2, -1));
        assertFalse(reg.hasPositionsInChunk(WORLD, 1, 2));
    }

    @Test
    void fromSnapshotSortsUnsortedInputAndAsyncTripSnapshotWorks() {
        UUID lineId = UUID.randomUUID();
        UUID s0Id = UUID.randomUUID();
        UUID s1Id = UUID.randomUUID();
        MetroLine line = new MetroLine(lineId, "Express", LineMode.LOOP, 0.8, null);
        MetroStation s1 = new MetroStation(s1Id, lineId, 1, "Second");
        MetroStation s0 = new MetroStation(s0Id, lineId, 0, "First");
        MetroPlatform p2 = new MetroPlatform(
                UUID.randomUUID(), s0Id, 2, pos(2, 65, 0), null, Direction.EAST, PlatformBound.FORWARD, s1Id);
        MetroPlatform p1 = new MetroPlatform(
                UUID.randomUUID(), s0Id, 1, pos(0, 65, 0), null, Direction.WEST, PlatformBound.BACKWARD, s1Id);

        // Pass intentionally unsorted stations & platforms
        MetroRegistry reg = MetroRegistry.fromSnapshot(
                Collections.singletonList(line),
                Arrays.asList(s1, s0),
                Arrays.asList(p2, p1),
                Collections.<MetroRouter>emptyList());

        assertEquals(s0, reg.stationAt(lineId, 0));
        assertEquals(s1, reg.stationAt(lineId, 1));
        assertEquals(1, reg.platforms(s0Id).get(0).tagNumber());
        assertEquals(2, reg.platforms(s0Id).get(1).tagNumber());

        // Async trip snapshot operations
        RegistrySnapshot snap = reg.asyncSnapshot();
        UUID player = UUID.randomUUID();
        assertFalse(snap.isInMetro(player));
        TripSnapshot trip = new TripSnapshot(lineId, "Express", LineMode.LOOP, "First", "Second", "First", "Second",
                Direction.EAST, 0.8);
        snap.putTrip(player, trip);
        assertTrue(snap.isInMetro(player));
        assertEquals(trip, snap.trip(player));
        assertEquals(1, snap.activeTripCount());
        assertEquals(1, snap.incrementActiveCarts());
        assertEquals(0, snap.decrementActiveCarts());
        assertEquals(0, snap.decrementActiveCarts()); // never goes negative
        snap.removeTrip(player);
        assertFalse(snap.isInMetro(player));
    }

    @Test
    void lineCreationSpeedRouterUpdateAndDestinationCycleValidation() {
        MetroRegistry reg = new MetroRegistry();
        Supplier<UUID> ids = idSeq();

        MetroLine created = reg.commit(reg.planCreateLine(
                ids.get(), "MainLine", LineMode.NORMAL, 0.5, 2.0, CREATOR)).value();
        assertEquals(0.5, created.speed());

        // Case-insensitive duplicate line name rejected
        MetroException dupLine = assertThrows(MetroException.class,
                () -> reg.planCreateLine(ids.get(), "mainline", LineMode.NORMAL, 0.4, 2.0, CREATOR));
        assertEquals(ErrorCode.LINE_NAME_TAKEN, dupLine.code());

        // Speed bounds (verify both error codes and exact positional args)
        MetroException lowSpeed = assertThrows(MetroException.class,
                () -> reg.planSetLineSpeed(created.id(), 0.05, 2.0));
        assertEquals(ErrorCode.SPEED_TOO_LOW, lowSpeed.code());
        assertEquals(2, lowSpeed.args().length);
        assertEquals(Double.valueOf(0.05), lowSpeed.args()[0]);
        assertEquals(Double.valueOf(MetroLine.MIN_SPEED), lowSpeed.args()[1]);

        MetroException highSpeed = assertThrows(MetroException.class,
                () -> reg.planSetLineSpeed(created.id(), 2.5, 2.0));
        assertEquals(ErrorCode.SPEED_TOO_HIGH, highSpeed.code());
        assertEquals(2, highSpeed.args().length);
        assertEquals(Double.valueOf(2.5), highSpeed.args()[0]);
        assertEquals(Double.valueOf(2.0), highSpeed.args()[1]);

        MetroException nanSpeed = assertThrows(MetroException.class,
                () -> reg.planCreateLine(ids.get(), "BadLine", LineMode.NORMAL, Double.NaN, 2.0, CREATOR));
        assertEquals(ErrorCode.SPEED_NOT_FINITE, nanSpeed.code());
        assertEquals(1, nanSpeed.args().length);

        MetroException createLowSpeed = assertThrows(MetroException.class,
                () -> reg.planCreateOrAttachPlatform("NewLow", "S0", 0, pos(99, 65, 99),
                        Direction.NORTH, Direction.EAST, PlatformBound.BOTH, CREATOR, 0.05, 2.0, ids));
        assertEquals(ErrorCode.SPEED_TOO_LOW, createLowSpeed.code());
        assertEquals(Double.valueOf(MetroLine.MIN_SPEED), createLowSpeed.args()[1]);

        reg.commit(reg.planSetLineSpeed(created.id(), 1.2, 2.0));
        assertEquals(1.2, reg.line(created.id()).speed());

        // Add 3 stations to test cycling forward & backward
        MetroRegistry.PlatformPlaceOutcome s0 = reg.commit(reg.planInsertStation(
                created.id(), ids.get(), "S0", 0, ids.get(), pos(0, 65, 0),
                Direction.SOUTH, Direction.EAST, PlatformBound.BOTH)).value();
        MetroRegistry.PlatformPlaceOutcome s1 = reg.commit(reg.planInsertStation(
                created.id(), ids.get(), "S1", 1, ids.get(), pos(10, 65, 0),
                Direction.SOUTH, Direction.EAST, PlatformBound.BOTH)).value();
        MetroRegistry.PlatformPlaceOutcome s2 = reg.commit(reg.planInsertStation(
                created.id(), ids.get(), "S2", 2, ids.get(), pos(20, 65, 0),
                Direction.SOUTH, Direction.EAST, PlatformBound.BOTH)).value();

        UUID p0 = s0.platform().id();
        // Default at S0 is S1; forward -> S2 -> S1; backward -> S2 -> S1
        assertEquals(s1.station().id(), reg.platform(p0).selectedDestStationId());
        MutationResult<MetroRegistry.DestinationCycleOutcome> fwd1 = reg.commit(reg.planCycleDestination(p0, true));
        assertTrue(fwd1.value().changed());
        assertEquals(s2.station().id(), fwd1.value().selectedDestination().id());
        MutationResult<MetroRegistry.DestinationCycleOutcome> fwd2 = reg.commit(reg.planCycleDestination(p0, true));
        assertEquals(s1.station().id(), fwd2.value().selectedDestination().id());
        MutationResult<MetroRegistry.DestinationCycleOutcome> bwd1 = reg.commit(reg.planCycleDestination(p0, false));
        assertEquals(s2.station().id(), bwd1.value().selectedDestination().id());

        // Selecting self as destination rejected
        assertEquals(ErrorCode.DESTINATION_NOT_CANDIDATE, assertThrows(MetroException.class,
                () -> reg.planSelectDestination(p0, s0.station().id())).code());

        // Router update and sign position conflict with existing platform
        assertEquals(ErrorCode.SIGN_POSITION_TAKEN, assertThrows(MetroException.class,
                () -> reg.planCreateRouter(ids.get(), created.id(), pos(0, 65, 0), Direction.NORTH,
                        Arrays.asList(RouterRule.empty(), RouterRule.empty()))).code());

        MetroRouter router = reg.commit(reg.planCreateRouter(
                ids.get(), created.id(), pos(5, 62, 0), Direction.WEST,
                Arrays.asList(RouterRule.parse("1-E"), RouterRule.empty()))).value();
        MutationResult<MetroRouter> upd = reg.commit(reg.planUpdateRouterRules(
                router.id(), Arrays.asList(RouterRule.parse("2N"), RouterRule.parse("E"))));
        assertEquals("2N", upd.value().rule(0).format());
        assertEquals("[*]E", upd.value().rule(1).format());
        assertEquals(1, upd.delta().signRefreshRouters().size());
    }

    @Test
    void destinationCycleFastPathReusesTopologyAndUpdatesAllPlatformAndPackedIndexes() {
        MetroRegistry reg = new MetroRegistry();
        Supplier<UUID> ids = idSeq();

        MetroLine line = reg.commit(reg.planCreateLine(
                ids.get(), "FastLine", LineMode.NORMAL, 1.2, 2.0, CREATOR)).value();
        // Station 0 has platform sign at (0, 1, 0) so its railPos is (0, 0, 0) -> packed key == 0L!
        MetroRegistry.PlatformPlaceOutcome s0 = reg.commit(reg.planInsertStation(
                line.id(), ids.get(), "Origin", 0, ids.get(), pos(0, 1, 0),
                Direction.NORTH, Direction.EAST, PlatformBound.BOTH)).value();
        MetroPlatform p0Second = reg.commit(reg.planAttachPlatform(
                s0.station().id(), ids.get(), pos(2, 65, 0),
                Direction.SOUTH, Direction.EAST, PlatformBound.BOTH)).value();
        MetroRegistry.PlatformPlaceOutcome s1 = reg.commit(reg.planInsertStation(
                line.id(), ids.get(), "Mid", 1, ids.get(), pos(10, 65, 0),
                Direction.NORTH, Direction.EAST, PlatformBound.BOTH)).value();
        MetroRegistry.PlatformPlaceOutcome s2 = reg.commit(reg.planInsertStation(
                line.id(), ids.get(), "End", 2, ids.get(), pos(20, 65, 0),
                Direction.NORTH, Direction.EAST, PlatformBound.BOTH)).value();
        MetroRouter router = reg.commit(reg.planCreateRouter(
                ids.get(), line.id(), pos(5, 62, 0), Direction.WEST,
                Arrays.asList(RouterRule.parse("2N"), RouterRule.empty()))).value();

        long topoBefore = reg.topologyVersion();
        List<MetroLine> linesRefBefore = reg.lines();
        List<MetroStation> stationsRefBefore = reg.stations(line.id());
        List<MetroRouter> routersRefBefore = reg.routers(line.id());

        // Verify zero-allocation primitive lookups at packed key 0L (0,0,0) and normal coords
        MetroPlatform liveP0 = reg.platform(s0.platform().id());
        MetroPlatform liveP0Second = reg.platform(p0Second.id());
        assertEquals(liveP0, reg.platformAtRail(WORLD, 0, 0, 0));
        assertTrue(reg.hasPlatformAtRail(WORLD, 0, 0, 0));
        assertEquals(liveP0Second, reg.platformAtRail(WORLD, 2, 64, 0));
        assertFalse(reg.hasPlatformAtRail(WORLD, 99, 64, 99));
        assertEquals(router, reg.routerForRail(WORLD, 6, 64, 0, Direction.WEST));

        // Cycle destination on platform at rail (0, 0, 0) without committing yet: pure & immutable!
        MutationResult<MetroRegistry.DestinationCycleOutcome> planned =
                reg.planCycleDestination(s0.platform().id(), true);
        assertEquals(s1.station().id(), reg.platformAtRail(WORLD, 0, 0, 0).selectedDestStationId(),
                "Uncommitted planCycleDestination must not mutate live registry");
        assertEquals(s2.station().id(), planned.nextState().platformAtRail(WORLD, 0, 0, 0).selectedDestStationId());

        // Commit destination cycle: topologyVersion and unchanged lists stay identical (fast path!)
        reg.commit(planned);
        assertEquals(topoBefore, reg.topologyVersion(), "Destination cycle must not bump topologyVersion");
        assertTrue(reg.lines() == linesRefBefore, "Fast path must reuse orderedLines list without copying");
        assertTrue(reg.stations(line.id()) == stationsRefBefore, "Fast path must reuse stations list");
        assertTrue(reg.routers(line.id()) == routersRefBefore, "Fast path must reuse routers list");

        // All 5 platform indexes (including packed rail lookup at 0L!) reflect the new destination
        UUID expectedDest = s2.station().id();
        assertEquals(expectedDest, reg.platform(s0.platform().id()).selectedDestStationId());
        assertEquals(expectedDest, reg.platformAtSign(pos(0, 1, 0)).selectedDestStationId());
        assertEquals(expectedDest, reg.platformAtRail(pos(0, 0, 0)).selectedDestStationId());
        assertEquals(expectedDest, reg.platformAtRail(WORLD, 0, 0, 0).selectedDestStationId());
        assertEquals(expectedDest, reg.platforms(s0.station().id()).get(0).selectedDestStationId());
        assertEquals(liveP0Second, reg.platforms(s0.station().id()).get(1));

        // Explicit planSelectDestination on non-zero packed coords also uses fast path
        reg.commit(reg.planSelectDestination(p0Second.id(), s2.station().id()));
        assertEquals(topoBefore, reg.topologyVersion());
        assertEquals(s2.station().id(), reg.platformAtRail(WORLD, 2, 64, 0).selectedDestStationId());

        // Updating router rules DOES bump topologyVersion and updates packed router lookup!
        reg.commit(reg.planUpdateRouterRules(
                router.id(), Arrays.asList(RouterRule.parse("1-E"), RouterRule.empty())));
        assertEquals(topoBefore + 1L, reg.topologyVersion());
        assertEquals("1-E", reg.routerForRail(WORLD, 6, 64, 0, Direction.WEST).rule(0).format());
    }
}
