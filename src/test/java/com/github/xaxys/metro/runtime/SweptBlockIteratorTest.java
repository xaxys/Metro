package com.github.xaxys.metro.runtime;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import java.util.Arrays;
import java.util.List;
import java.util.UUID;

import org.bukkit.Location;
import org.bukkit.World;
import org.junit.jupiter.api.Test;

import com.github.xaxys.metro.model.BlockPos;

class SweptBlockIteratorTest {

    private static final UUID WORLD_A = UUID.fromString("11111111-1111-1111-1111-111111111111");
    private static final UUID WORLD_B = UUID.fromString("22222222-2222-2222-2222-222222222222");

    @Test
    void singleVoxelMoveReturnsSingleBlock() {
        List<BlockPos> swept = SweptBlockIterator.sweep(WORLD_A, 10.2, 64.0, 5.1, 10.8, 64.0, 5.9);
        assertEquals(Arrays.asList(new BlockPos(WORLD_A, 10, 64, 5)), swept);
    }

    @Test
    void highSpeedStraightSegmentVisitsEveryIntermediateBlock() {
        List<BlockPos> swept = SweptBlockIterator.sweep(WORLD_A, 10.2, 64.0, 5.5, 13.7, 64.0, 5.5);
        assertEquals(Arrays.asList(
                new BlockPos(WORLD_A, 10, 64, 5),
                new BlockPos(WORLD_A, 11, 64, 5),
                new BlockPos(WORLD_A, 12, 64, 5),
                new BlockPos(WORLD_A, 13, 64, 5)), swept);
    }

    @Test
    void negativeDirectionAndNegativeCoordinatesFloorCorrectly() {
        List<BlockPos> swept = SweptBlockIterator.sweep(WORLD_A, -0.2, 64.0, -5.5, -3.6, 64.0, -5.5);
        assertEquals(Arrays.asList(
                new BlockPos(WORLD_A, -1, 64, -6),
                new BlockPos(WORLD_A, -2, 64, -6),
                new BlockPos(WORLD_A, -3, 64, -6),
                new BlockPos(WORLD_A, -4, 64, -6)), swept);
    }

    @Test
    void diagonalSegmentVisitsFullStaircaseWithoutSkipping() {
        List<BlockPos> swept = SweptBlockIterator.sweep(WORLD_A, 0.5, 64.0, 0.5, 2.5, 64.0, 2.5);
        assertEquals(5, swept.size());
        assertEquals(new BlockPos(WORLD_A, 0, 64, 0), swept.get(0));
        assertEquals(new BlockPos(WORLD_A, 2, 64, 2), swept.get(swept.size() - 1));
        for (int i = 1; i < swept.size(); i++) {
            BlockPos prev = swept.get(i - 1);
            BlockPos curr = swept.get(i);
            int dist = Math.abs(curr.x() - prev.x()) + Math.abs(curr.y() - prev.y()) + Math.abs(curr.z() - prev.z());
            assertEquals(1, dist, "Each DDA step must advance by exactly 1 voxel");
        }
    }

    @Test
    void ascendingSlopeSegmentVisitsBothHorizontalAndVerticalSteps() {
        List<BlockPos> swept = SweptBlockIterator.sweep(WORLD_A, 0.5, 64.1, 0.5, 2.5, 66.1, 0.5);
        assertEquals(new BlockPos(WORLD_A, 0, 64, 0), swept.get(0));
        assertEquals(new BlockPos(WORLD_A, 2, 66, 0), swept.get(swept.size() - 1));
        assertTrue(swept.contains(new BlockPos(WORLD_A, 1, 65, 0))
                || swept.contains(new BlockPos(WORLD_A, 1, 64, 0)));
    }

    @Test
    void teleportExceedingMaxStepsFallsBackToDestinationBlockOnly() {
        List<BlockPos> swept = SweptBlockIterator.sweep(WORLD_A, 0.5, 64.0, 0.5, 500.5, 64.0, 0.5);
        assertEquals(Arrays.asList(new BlockPos(WORLD_A, 500, 64, 0)), swept);
    }

    @Test
    void crossWorldOrNullLocationsHandledSafely() {
        World worldA = mock(World.class);
        World worldB = mock(World.class);
        when(worldA.getUID()).thenReturn(WORLD_A);
        when(worldB.getUID()).thenReturn(WORLD_B);

        Location from = new Location(worldA, 1.5, 64.0, 1.5);
        Location to = new Location(worldB, 9.5, 70.0, 3.5);
        assertEquals(Arrays.asList(new BlockPos(WORLD_B, 9, 70, 3)), SweptBlockIterator.sweep(from, to));
        assertTrue(SweptBlockIterator.sweep(from, null).isEmpty());
        assertTrue(SweptBlockIterator.sweep(WORLD_A, Double.NaN, 0, 0, 1, 0, 0).isEmpty());
    }
}
