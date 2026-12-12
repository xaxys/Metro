package com.github.xaxys.metro.migration;

import com.github.xaxys.metro.model.BlockPos;
import com.github.xaxys.metro.model.Direction;
import com.github.xaxys.metro.model.LineMode;
import com.github.xaxys.metro.model.MetroLine;
import com.github.xaxys.metro.model.MetroPlatform;
import com.github.xaxys.metro.model.MetroRouter;
import com.github.xaxys.metro.model.MetroStation;
import com.github.xaxys.metro.model.PlatformBound;
import com.github.xaxys.metro.state.MetroRegistry;
import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.io.InputStream;
import java.util.Collections;
import java.util.List;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

class LegacyConverterTest {

    private static final UUID W1 = UUID.fromString("6a1c1d1e-0000-4000-8000-000000000001");
    private static final UUID W2 = UUID.fromString("6a1c1d1e-0000-4000-8000-000000000002");

    @Test
    void convertsRealV0FixtureWithNormalModeDefaultSpeedAndNonInvertedIncDire() throws Exception {
        LegacyConverter.ConvertedData data = convertFixture("legacy/v0_db.bin");
        assertEquals(2, data.lines().size());
        assertEquals(5, data.stations().size());
        assertEquals(5, data.platforms().size());
        assertEquals(0, data.skippedEntries());

        MetroRegistry registry = loadIntoRegistry(data);
        MetroLine red = registry.lineByName("Red");
        assertNotNull(red);
        assertEquals(LineMode.NORMAL, red.mode());
        assertEquals(0.4D, red.speed(), 1e-9);
        assertNull(red.creatorUuid());

        List<MetroStation> redStations = registry.stations(red.id());
        assertEquals(3, redStations.size());
        assertEquals("Alpha", redStations.get(0).name());
        assertEquals("Beta", redStations.get(1).name());
        assertEquals("Gamma", redStations.get(2).name());

        MetroPlatform pAlpha = registry.platforms(redStations.get(0).id()).get(0);
        MetroPlatform pBeta = registry.platforms(redStations.get(1).id()).get(0);
        MetroPlatform pGamma = registry.platforms(redStations.get(2).id()).get(0);

        // IncDire must map 1:1 (NOT inverted!)
        assertEquals(Direction.NORTH, pAlpha.launchDirection());
        assertEquals(Direction.EAST, pBeta.launchDirection());
        assertEquals(Direction.SOUTH, pGamma.launchDirection());
        assertEquals(PlatformBound.BOTH, pAlpha.bound());
        assertEquals(1, pAlpha.tagNumber());
        assertNull(pAlpha.signFacing());
        assertEquals(new BlockPos(W1, 0, 65, 0), pAlpha.signPos());

        // Default destinations (missing DestIndex): Alpha->Beta, Beta->Gamma, Gamma->Beta
        assertEquals(redStations.get(1).id(), pAlpha.selectedDestStationId());
        assertEquals(redStations.get(2).id(), pBeta.selectedDestStationId());
        assertEquals(redStations.get(1).id(), pGamma.selectedDestStationId());

        MetroLine blue = registry.lineByName("Blue");
        assertNotNull(blue);
        List<MetroStation> blueStations = registry.stations(blue.id());
        MetroPlatform pDelta = registry.platforms(blueStations.get(0).id()).get(0);
        assertEquals(Direction.WEST, pDelta.launchDirection());
        assertEquals(new BlockPos(W2, 0, 70, 100), pDelta.signPos());
    }

    @Test
    void convertsRealV117AndV120FixturesWithLoopAndDefaultSpeed() throws Exception {
        LegacyConverter.ConvertedData v117 = convertFixture("legacy/v1_1_7_db.bin");
        MetroRegistry reg117 = loadIntoRegistry(v117);
        MetroLine ring = reg117.lineByName("Ring");
        assertNotNull(ring);
        assertEquals(LineMode.LOOP, ring.mode());
        assertEquals(0.4D, ring.speed(), 1e-9);
        List<MetroStation> ringStations = reg117.stations(ring.id());
        // LOOP default destinations wrap around: 0->1, 1->2, 2->0
        assertEquals(ringStations.get(1).id(), reg117.platforms(ringStations.get(0).id()).get(0).selectedDestStationId());
        assertEquals(ringStations.get(2).id(), reg117.platforms(ringStations.get(1).id()).get(0).selectedDestStationId());
        assertEquals(ringStations.get(0).id(), reg117.platforms(ringStations.get(2).id()).get(0).selectedDestStationId());

        LegacyConverter.ConvertedData v120 = convertFixture("legacy/v1_2_0_db.bin");
        MetroRegistry reg120 = loadIntoRegistry(v120);
        MetroLine green = reg120.lineByName("Green");
        assertNotNull(green);
        assertEquals(LineMode.NORMAL, green.mode());
        assertEquals(0.4D, green.speed(), 1e-9);
        List<MetroStation> greenStations = reg120.stations(green.id());
        assertEquals("\u4eba\u6c11\u5e7f\u573a", greenStations.get(0).name());
        assertEquals("\u897f\u7ad9", greenStations.get(1).name());
        assertEquals(Direction.EAST, reg120.platforms(greenStations.get(0).id()).get(0).launchDirection());
        assertEquals(Direction.WEST, reg120.platforms(greenStations.get(1).id()).get(0).launchDirection());
    }

    @Test
    void convertsRealV144FixturePreservingValidDestinationsAndNormalizingBadSpeedsAndDestinations() throws Exception {
        LegacyConverter.ConvertedData data = convertFixture("legacy/v1_4_4_db.bin");
        assertEquals(3, data.lines().size());
        assertEquals(8, data.stations().size());
        assertEquals(8, data.platforms().size());
        assertEquals(0, data.skippedEntries());
        assertEquals(2, data.speedAdjustments().size());

        MetroRegistry registry = loadIntoRegistry(data);

        // Red: speed=0.8 preserved, DestIndex=[2, 1(self), 0]
        MetroLine red = registry.lineByName("Red");
        assertEquals(0.8D, red.speed(), 1e-9);
        List<MetroStation> redStations = registry.stations(red.id());
        assertEquals(redStations.get(2).id(), registry.platforms(redStations.get(0).id()).get(0).selectedDestStationId());
        // Beta had DestIndex=1 (self) -> falls back to default candidate Gamma (index 2)
        assertEquals(redStations.get(2).id(), registry.platforms(redStations.get(1).id()).get(0).selectedDestStationId());
        assertEquals(redStations.get(0).id(), registry.platforms(redStations.get(2).id()).get(0).selectedDestStationId());

        // Ring: speed=0.0 -> 0.4; DestIndex=[99(oob), 0, -1(oob)]
        MetroLine ring = registry.lineByName("Ring");
        assertEquals(LineMode.LOOP, ring.mode());
        assertEquals(0.4D, ring.speed(), 1e-9);
        List<MetroStation> ringStations = registry.stations(ring.id());
        assertEquals(ringStations.get(1).id(), registry.platforms(ringStations.get(0).id()).get(0).selectedDestStationId());
        assertEquals(ringStations.get(0).id(), registry.platforms(ringStations.get(1).id()).get(0).selectedDestStationId());
        assertEquals(ringStations.get(0).id(), registry.platforms(ringStations.get(2).id()).get(0).selectedDestStationId());

        // Slow: speed=-1.0 -> 0.4
        MetroLine slow = registry.lineByName("Slow");
        assertEquals(0.4D, slow.speed(), 1e-9);
    }

    @Test
    void skipsDuplicatesAndInvalidEntriesInDirtyV144FixtureAndResolvesDestByLegacyIndex() throws Exception {
        LegacyConverter.ConvertedData data = convertFixture("legacy/v1_4_4_dirty_db.bin");
        MetroRegistry registry = loadIntoRegistry(data);

        // Kept lines: Dup (2 valid stations: S1, S5) and Fast (2 valid stations: F1, F2)
        // Skipped lines: "Bad Name.x" (invalid name), "Empty" (empty)
        // Skipped stations in Dup: dup S1, S2(null dir), S3(null pos), S4(dup pos), null, blank name => 6
        assertEquals(2, data.lines().size());
        assertEquals(4, data.stations().size());
        assertEquals(4, data.platforms().size());
        assertEquals(8, data.skippedEntries());
        assertEquals(8, data.notes().size());

        MetroLine dup = registry.lineByName("Dup");
        assertNotNull(dup);
        assertEquals(0.6D, dup.speed(), 1e-9);
        List<MetroStation> dupStations = registry.stations(dup.id());
        assertEquals(2, dupStations.size());
        assertEquals("S1", dupStations.get(0).name());
        assertEquals("S5", dupStations.get(1).name());
        // S1 had legacy DestIndex=6 (which was S5 before skipping 5 invalid entries!)
        assertEquals(dupStations.get(1).id(), registry.platforms(dupStations.get(0).id()).get(0).selectedDestStationId());
        assertEquals(dupStations.get(0).id(), registry.platforms(dupStations.get(1).id()).get(0).selectedDestStationId());

        // Fast had speed=3.5 -> clamped to maxSpeed=2.0
        MetroLine fast = registry.lineByName("Fast");
        assertNotNull(fast);
        assertEquals(2.0D, fast.speed(), 1e-9);
        assertEquals(1, data.speedAdjustments().size());
        assertEquals("Fast", data.speedAdjustments().get(0).lineName());

        assertNull(registry.lineByName("Empty"));
    }

    @Test
    void skipsCaseInsensitiveDuplicateLineAndSingleStationPlatformBecomesArrivalOnly() {
        LegacyDatabase.LegacyStation s1 = LegacyDatabase.LegacyStation.of(
                0,
                "Main",
                "Solo",
                LegacyDatabase.LegacyDirection.EAST,
                new LegacyDatabase.LegacyPosition(W1, 10, 64, 10),
                false,
                -1
        );
        LegacyDatabase.LegacyStation s2 = LegacyDatabase.LegacyStation.of(
                0,
                "main",
                "Other",
                LegacyDatabase.LegacyDirection.WEST,
                new LegacyDatabase.LegacyPosition(W1, 20, 64, 20),
                false,
                -1
        );
        LegacyDatabase.LegacyLine l1 = new LegacyDatabase.LegacyLine(
                "Main",
                "Main",
                true,
                false,
                true,
                0.05D,
                Collections.singletonList(s1)
        );
        LegacyDatabase.LegacyLine l2 = new LegacyDatabase.LegacyLine(
                "main",
                "main",
                true,
                false,
                true,
                0.5D,
                Collections.singletonList(s2)
        );
        LegacyDatabase legacy = new LegacyDatabase(java.util.Arrays.asList(l1, l2), 1, 2);

        LegacyConverter converter = new LegacyConverter(MetroLine.MIN_SPEED, MetroLine.DEFAULT_MAX_SPEED, UUID::randomUUID);
        LegacyConverter.ConvertedData data = converter.convert(legacy);
        MetroRegistry registry = loadIntoRegistry(data);

        assertEquals(1, data.lines().size());
        assertEquals(1, data.stations().size());
        assertEquals(2, data.skippedEntries()); // 1 invalid map entry + 1 duplicate line name
        assertEquals(2, data.orphanedPositionEntries());

        MetroLine main = registry.lineByName("Main");
        assertNotNull(main);
        // 0.05 clamped up to MIN_SPEED (0.1)
        assertEquals(0.1D, main.speed(), 1e-9);
        MetroStation solo = registry.stations(main.id()).get(0);
        MetroPlatform p1 = registry.platforms(solo.id()).get(0);
        assertNull(p1.selectedDestStationId());
        assertTrue(data.notes().stream().anyMatch(n -> LegacyConverter.REASON_DUPLICATE_LINE_NAME.equals(n.reasonKey())));
    }

    private static LegacyConverter.ConvertedData convertFixture(String resourcePath) throws IOException {
        try (InputStream in = LegacyConverterTest.class.getClassLoader().getResourceAsStream(resourcePath)) {
            assertNotNull(in, "Missing fixture: " + resourcePath);
            LegacyDatabase legacy = LegacyDbReader.read(in);
            LegacyConverter converter = new LegacyConverter(
                    MetroLine.MIN_SPEED,
                    MetroLine.DEFAULT_MAX_SPEED,
                    UUID::randomUUID
            );
            return converter.convert(legacy);
        }
    }

    private static MetroRegistry loadIntoRegistry(LegacyConverter.ConvertedData data) {
        return MetroRegistry.fromSnapshot(
                data.lines(),
                data.stations(),
                data.platforms(),
                Collections.<MetroRouter>emptyList()
        );
    }
}
