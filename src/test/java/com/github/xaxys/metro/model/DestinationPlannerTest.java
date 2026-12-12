package com.github.xaxys.metro.model;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.List;
import java.util.UUID;

import org.junit.jupiter.api.Test;

class DestinationPlannerTest {

    @Test
    void exactTableForFiveStationsAtMiddleStartAndEnd() {
        int n = 5;

        // --- Middle station i = 2 ---
        assertEquals(Arrays.asList(3, 4, 1, 0), DestinationPlanner.candidateIndices(LineMode.NORMAL, PlatformBound.BOTH, 2, n));
        assertEquals(Arrays.asList(3, 4), DestinationPlanner.candidateIndices(LineMode.NORMAL, PlatformBound.FORWARD, 2, n));
        assertEquals(Arrays.asList(1, 0), DestinationPlanner.candidateIndices(LineMode.NORMAL, PlatformBound.BACKWARD, 2, n));

        assertEquals(Arrays.asList(3, 4), DestinationPlanner.candidateIndices(LineMode.ONEWAY, PlatformBound.BOTH, 2, n));
        assertEquals(Arrays.asList(3, 4), DestinationPlanner.candidateIndices(LineMode.ONEWAY, PlatformBound.FORWARD, 2, n));
        assertEquals(Collections.emptyList(), DestinationPlanner.candidateIndices(LineMode.ONEWAY, PlatformBound.BACKWARD, 2, n));

        assertEquals(Arrays.asList(3, 4, 0, 1), DestinationPlanner.candidateIndices(LineMode.LOOP, PlatformBound.BOTH, 2, n));
        assertEquals(Arrays.asList(3, 4, 0, 1), DestinationPlanner.candidateIndices(LineMode.LOOP, PlatformBound.FORWARD, 2, n));
        assertEquals(Arrays.asList(1, 0, 4, 3), DestinationPlanner.candidateIndices(LineMode.LOOP, PlatformBound.BACKWARD, 2, n));

        // --- First station i = 0 ---
        assertEquals(Arrays.asList(1, 2, 3, 4), DestinationPlanner.candidateIndices(LineMode.NORMAL, PlatformBound.BOTH, 0, n));
        assertEquals(Arrays.asList(1, 2, 3, 4), DestinationPlanner.candidateIndices(LineMode.NORMAL, PlatformBound.FORWARD, 0, n));
        assertEquals(Collections.emptyList(), DestinationPlanner.candidateIndices(LineMode.NORMAL, PlatformBound.BACKWARD, 0, n));

        assertEquals(Arrays.asList(1, 2, 3, 4), DestinationPlanner.candidateIndices(LineMode.ONEWAY, PlatformBound.BOTH, 0, n));
        assertEquals(Arrays.asList(1, 2, 3, 4), DestinationPlanner.candidateIndices(LineMode.ONEWAY, PlatformBound.FORWARD, 0, n));
        assertEquals(Collections.emptyList(), DestinationPlanner.candidateIndices(LineMode.ONEWAY, PlatformBound.BACKWARD, 0, n));

        assertEquals(Arrays.asList(1, 2, 3, 4), DestinationPlanner.candidateIndices(LineMode.LOOP, PlatformBound.BOTH, 0, n));
        assertEquals(Arrays.asList(1, 2, 3, 4), DestinationPlanner.candidateIndices(LineMode.LOOP, PlatformBound.FORWARD, 0, n));
        assertEquals(Arrays.asList(4, 3, 2, 1), DestinationPlanner.candidateIndices(LineMode.LOOP, PlatformBound.BACKWARD, 0, n));

        // --- Last station i = 4 ---
        assertEquals(Arrays.asList(3, 2, 1, 0), DestinationPlanner.candidateIndices(LineMode.NORMAL, PlatformBound.BOTH, 4, n));
        assertEquals(Collections.emptyList(), DestinationPlanner.candidateIndices(LineMode.NORMAL, PlatformBound.FORWARD, 4, n));
        assertEquals(Arrays.asList(3, 2, 1, 0), DestinationPlanner.candidateIndices(LineMode.NORMAL, PlatformBound.BACKWARD, 4, n));

        assertEquals(Collections.emptyList(), DestinationPlanner.candidateIndices(LineMode.ONEWAY, PlatformBound.BOTH, 4, n));
        assertEquals(Collections.emptyList(), DestinationPlanner.candidateIndices(LineMode.ONEWAY, PlatformBound.FORWARD, 4, n));
        assertEquals(Collections.emptyList(), DestinationPlanner.candidateIndices(LineMode.ONEWAY, PlatformBound.BACKWARD, 4, n));

        assertEquals(Arrays.asList(0, 1, 2, 3), DestinationPlanner.candidateIndices(LineMode.LOOP, PlatformBound.BOTH, 4, n));
        assertEquals(Arrays.asList(0, 1, 2, 3), DestinationPlanner.candidateIndices(LineMode.LOOP, PlatformBound.FORWARD, 4, n));
        assertEquals(Arrays.asList(3, 2, 1, 0), DestinationPlanner.candidateIndices(LineMode.LOOP, PlatformBound.BACKWARD, 4, n));
    }

    @Test
    void twoStationAndSingleStationEdgeCasesAndArrivalOnlyConsistency() {
        // Two-station loop
        assertEquals(Collections.singletonList(1), DestinationPlanner.candidateIndices(LineMode.LOOP, PlatformBound.BOTH, 0, 2));
        assertEquals(Collections.singletonList(1), DestinationPlanner.candidateIndices(LineMode.LOOP, PlatformBound.FORWARD, 0, 2));
        assertEquals(Collections.singletonList(1), DestinationPlanner.candidateIndices(LineMode.LOOP, PlatformBound.BACKWARD, 0, 2));
        assertEquals(Collections.singletonList(0), DestinationPlanner.candidateIndices(LineMode.LOOP, PlatformBound.BOTH, 1, 2));
        assertEquals(Collections.singletonList(0), DestinationPlanner.candidateIndices(LineMode.LOOP, PlatformBound.FORWARD, 1, 2));
        assertEquals(Collections.singletonList(0), DestinationPlanner.candidateIndices(LineMode.LOOP, PlatformBound.BACKWARD, 1, 2));

        // Exhaustive consistency check: isArrivalOnly == candidateIndices.isEmpty(), never contains self
        for (int n = 0; n <= 6; n++) {
            for (int i = 0; i < Math.max(1, n); i++) {
                for (LineMode mode : LineMode.values()) {
                    for (PlatformBound bound : PlatformBound.values()) {
                        List<Integer> candidates = DestinationPlanner.candidateIndices(mode, bound, i, n);
                        assertEquals(candidates.isEmpty(), DestinationPlanner.isArrivalOnly(mode, bound, i, n),
                                "Mismatch for " + mode + "/" + bound + " i=" + i + " n=" + n);
                        assertFalse(candidates.contains(Integer.valueOf(i)), "Must never offer self");
                        if (n <= 1) {
                            assertTrue(candidates.isEmpty(), "Single/empty line must be arrival-only");
                        }
                    }
                }
            }
        }
    }

    @Test
    void resolveDefaultNextAndPreviousCycling() {
        UUID lineId = UUID.randomUUID();
        List<MetroStation> stations = new ArrayList<MetroStation>();
        for (int i = 0; i < 4; i++) {
            stations.add(new MetroStation(UUID.randomUUID(), lineId, i, "S" + i));
        }

        // NORMAL + BOTH at station 1: candidates are [S2, S3, S0]
        MetroStation def = DestinationPlanner.defaultDestination(LineMode.NORMAL, PlatformBound.BOTH, stations, 1);
        assertEquals(stations.get(2), def);

        // Valid selection preserved
        assertEquals(stations.get(0), DestinationPlanner.resolveDestination(
                LineMode.NORMAL, PlatformBound.BOTH, stations, 1, stations.get(0).id()));
        // Invalid/self/null selection falls back to default (S2)
        assertEquals(stations.get(2), DestinationPlanner.resolveDestination(
                LineMode.NORMAL, PlatformBound.BOTH, stations, 1, stations.get(1).id()));
        assertEquals(stations.get(2), DestinationPlanner.resolveDestination(
                LineMode.NORMAL, PlatformBound.BOTH, stations, 1, UUID.randomUUID()));
        assertEquals(stations.get(2), DestinationPlanner.resolveDestination(
                LineMode.NORMAL, PlatformBound.BOTH, stations, 1, null));

        // Forward cycling: S2 -> S3 -> S0 -> S2
        assertEquals(stations.get(3), DestinationPlanner.nextDestination(
                LineMode.NORMAL, PlatformBound.BOTH, stations, 1, stations.get(2).id()));
        assertEquals(stations.get(0), DestinationPlanner.nextDestination(
                LineMode.NORMAL, PlatformBound.BOTH, stations, 1, stations.get(3).id()));
        assertEquals(stations.get(2), DestinationPlanner.nextDestination(
                LineMode.NORMAL, PlatformBound.BOTH, stations, 1, stations.get(0).id()));
        // Null/stale current advances from default index 0 (S2) -> S3
        assertEquals(stations.get(3), DestinationPlanner.nextDestination(
                LineMode.NORMAL, PlatformBound.BOTH, stations, 1, null));

        // Backward cycling: S2 -> S0 -> S3 -> S2
        assertEquals(stations.get(0), DestinationPlanner.previousDestination(
                LineMode.NORMAL, PlatformBound.BOTH, stations, 1, stations.get(2).id()));
        assertEquals(stations.get(3), DestinationPlanner.previousDestination(
                LineMode.NORMAL, PlatformBound.BOTH, stations, 1, stations.get(0).id()));
        assertEquals(stations.get(2), DestinationPlanner.previousDestination(
                LineMode.NORMAL, PlatformBound.BOTH, stations, 1, stations.get(3).id()));
        // Null/stale current steps back from default index 0 (S2) -> S0
        assertEquals(stations.get(0), DestinationPlanner.previousDestination(
                LineMode.NORMAL, PlatformBound.BOTH, stations, 1, null));

        // Arrival-only returns null for default/resolve/next/previous
        assertNull(DestinationPlanner.defaultDestination(LineMode.ONEWAY, PlatformBound.BACKWARD, stations, 2));
        assertNull(DestinationPlanner.resolveDestination(LineMode.ONEWAY, PlatformBound.BACKWARD, stations, 2, stations.get(0).id()));
        assertNull(DestinationPlanner.nextDestination(LineMode.ONEWAY, PlatformBound.BACKWARD, stations, 2, null));
        assertNull(DestinationPlanner.previousDestination(LineMode.ONEWAY, PlatformBound.BACKWARD, stations, 2, null));
    }

    @Test
    void launchDirectionRulesForEveryModeAndBound() {
        Direction launch = Direction.EAST;
        Direction opp = Direction.WEST;

        // FORWARD and BACKWARD always use launchDirection regardless of mode or index ordering
        for (LineMode mode : LineMode.values()) {
            assertEquals(launch, DestinationPlanner.launchDirection(mode, PlatformBound.FORWARD, launch, 1, 3));
            assertEquals(launch, DestinationPlanner.launchDirection(mode, PlatformBound.FORWARD, launch, 3, 1));
            assertEquals(launch, DestinationPlanner.launchDirection(mode, PlatformBound.BACKWARD, launch, 3, 1));
            assertEquals(launch, DestinationPlanner.launchDirection(mode, PlatformBound.BACKWARD, launch, 1, 3));
        }

        // BOTH + NORMAL: launchDirection if dest > origin else opposite
        assertEquals(launch, DestinationPlanner.launchDirection(LineMode.NORMAL, PlatformBound.BOTH, launch, 1, 3));
        assertEquals(opp, DestinationPlanner.launchDirection(LineMode.NORMAL, PlatformBound.BOTH, launch, 3, 1));

        // BOTH + ONEWAY: launchDirection if dest > origin else opposite
        assertEquals(launch, DestinationPlanner.launchDirection(LineMode.ONEWAY, PlatformBound.BOTH, launch, 1, 3));
        assertEquals(opp, DestinationPlanner.launchDirection(LineMode.ONEWAY, PlatformBound.BOTH, launch, 3, 1));

        // BOTH + LOOP: always launchDirection (even when wrapping dest < origin!)
        assertEquals(launch, DestinationPlanner.launchDirection(LineMode.LOOP, PlatformBound.BOTH, launch, 1, 3));
        assertEquals(launch, DestinationPlanner.launchDirection(LineMode.LOOP, PlatformBound.BOTH, launch, 3, 1));

        // Rejects self destination and non-cardinal launch
        MetroException selfEx = assertThrows(MetroException.class,
                () -> DestinationPlanner.launchDirection(LineMode.NORMAL, PlatformBound.BOTH, launch, 2, 2));
        assertEquals(ErrorCode.DESTINATION_NOT_CANDIDATE, selfEx.code());

        MetroException diagEx = assertThrows(MetroException.class,
                () -> DestinationPlanner.launchDirection(LineMode.NORMAL, PlatformBound.BOTH, Direction.NORTH_EAST, 1, 2));
        assertEquals(ErrorCode.PLATFORM_LAUNCH_NOT_CARDINAL, diagEx.code());

        // Entity overload validates arrival-only and candidate membership
        UUID world = UUID.randomUUID();
        MetroLine line = new MetroLine(UUID.randomUUID(), "L1", LineMode.NORMAL, 0.4, null);
        MetroStation s0 = new MetroStation(UUID.randomUUID(), line.id(), 0, "A");
        MetroStation s1 = new MetroStation(UUID.randomUUID(), line.id(), 1, "B");
        List<MetroStation> list = Arrays.asList(s0, s1);
        MetroPlatform pBackwardAtStart = new MetroPlatform(
                UUID.randomUUID(), s0.id(), 1, new BlockPos(world, 0, 64, 0),
                Direction.SOUTH, Direction.WEST, PlatformBound.BACKWARD, null);
        MetroException arrivalEx = assertThrows(MetroException.class,
                () -> DestinationPlanner.launchDirection(line, list, s0, pBackwardAtStart, s1));
        assertEquals(ErrorCode.ARRIVAL_ONLY, arrivalEx.code());

        MetroPlatform pForwardAtStart = new MetroPlatform(
                UUID.randomUUID(), s0.id(), 2, new BlockPos(world, 2, 64, 0),
                Direction.SOUTH, Direction.EAST, PlatformBound.FORWARD, s1.id());
        assertEquals(Direction.EAST, DestinationPlanner.launchDirection(line, list, s0, pForwardAtStart, s1));
        MetroException nonCandidateEx = assertThrows(MetroException.class,
                () -> DestinationPlanner.launchDirection(line, list, s0, pForwardAtStart, s0));
        assertEquals(ErrorCode.DESTINATION_NOT_CANDIDATE, nonCandidateEx.code());
    }
}
