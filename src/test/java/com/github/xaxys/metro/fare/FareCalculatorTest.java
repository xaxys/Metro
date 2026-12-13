package com.github.xaxys.metro.fare;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import org.junit.jupiter.api.Test;

import com.github.xaxys.metro.config.FareConfig;
import com.github.xaxys.metro.model.BlockPos;
import com.github.xaxys.metro.model.DestinationPlanner;
import com.github.xaxys.metro.model.Direction;
import com.github.xaxys.metro.model.LineMode;
import com.github.xaxys.metro.model.MetroLine;
import com.github.xaxys.metro.model.MetroPlatform;
import com.github.xaxys.metro.model.MetroStation;
import com.github.xaxys.metro.model.PlatformBound;

class FareCalculatorTest {

    private static final UUID WORLD_ID = UUID.fromString("11111111-1111-1111-1111-111111111111");

    @Test
    void disabledOrZeroPriceIsAlwaysFree() {
        MetroLine line = new MetroLine(UUID.randomUUID(), "Line1", LineMode.NORMAL, 0.4, null);
        List<MetroStation> stations = createStations(line.id(), 4);
        MetroPlatform plat = createPlatform(stations.get(0).id(), PlatformBound.BOTH, 0);

        FareConfig disabled = new FareConfig(
                false, FareConfig.FareMode.FIXED, 10.0, Collections.<String, Double>emptyMap(), true, "EMERALD", 1);
        assertTrue(FareCalculator.calculate(disabled, line, stations, stations.get(0), plat, stations.get(3)).isFree());

        FareConfig zero = new FareConfig(
                true, FareConfig.FareMode.FIXED, 0.0, Collections.<String, Double>emptyMap(), true, "EMERALD", 1);
        assertTrue(FareCalculator.calculate(zero, line, stations, stations.get(0), plat, stations.get(3)).isFree());
    }

    @Test
    void fixedModeAppliesGlobalAndPerLineOverridesIncludingFreeOverride() {
        Map<String, Double> overrides = new LinkedHashMap<String, Double>();
        overrides.put("Express", Double.valueOf(12.5));
        overrides.put("FreeShuttle", Double.valueOf(0.0));
        FareConfig config = new FareConfig(
                true, FareConfig.FareMode.FIXED, 5.0, overrides, true, "EMERALD", 2);

        MetroLine normal = new MetroLine(UUID.randomUUID(), "Local", LineMode.NORMAL, 0.4, null);
        List<MetroStation> normalStations = createStations(normal.id(), 5);
        FareQuote localQuote = FareCalculator.calculate(
                config, normal, normalStations, normalStations.get(0), null, normalStations.get(4));
        assertFalse(localQuote.isFree());
        assertEquals(4, localQuote.stops());
        assertEquals(5.0, localQuote.moneyAmount(), 1e-9);
        assertEquals(10, localQuote.itemAmount());

        // Case-insensitive per-line lookup ("express" matches "Express")
        assertEquals(12.5, config.priceForLine("Express"), 1e-9);
        assertEquals(12.5, config.priceForLine("express"), 1e-9);
        assertEquals(12.5, config.priceForLine("EXPRESS"), 1e-9);
        assertEquals(5.0, config.priceForLine("UnknownLine"), 1e-9);
        MetroLine express = new MetroLine(UUID.randomUUID(), "express", LineMode.NORMAL, 0.8, null);
        List<MetroStation> expressStations = createStations(express.id(), 3);
        FareQuote expressQuote = FareCalculator.calculate(
                config, express, expressStations, expressStations.get(0), null, expressStations.get(2));
        assertEquals(12.5, expressQuote.moneyAmount(), 1e-9);
        assertEquals(25, expressQuote.itemAmount());

        // Per-line override to 0.0 makes that line free even when default-price > 0
        MetroLine shuttle = new MetroLine(UUID.randomUUID(), "FreeShuttle", LineMode.NORMAL, 0.4, null);
        List<MetroStation> shuttleStations = createStations(shuttle.id(), 2);
        FareQuote shuttleQuote = FareCalculator.calculate(
                config, shuttle, shuttleStations, shuttleStations.get(0), null, shuttleStations.get(1));
        assertTrue(shuttleQuote.isFree());
    }

    @Test
    void perStationNormalAndOnewayUseLinearHopCount() {
        FareConfig config = new FareConfig(
                true, FareConfig.FareMode.PER_STATION, 2.5, Collections.<String, Double>emptyMap(), true, "GOLD_NUGGET", 1);

        MetroLine normal = new MetroLine(UUID.randomUUID(), "N1", LineMode.NORMAL, 0.4, null);
        List<MetroStation> stations = createStations(normal.id(), 5);
        MetroPlatform both = createPlatform(stations.get(1).id(), PlatformBound.BOTH, 1);

        FareQuote fwd = FareCalculator.calculate(config, normal, stations, stations.get(1), both, stations.get(4));
        assertEquals(3, fwd.stops());
        assertEquals(7.5, fwd.moneyAmount(), 1e-9);
        assertEquals(8, fwd.itemAmount());

        FareQuote bwd = FareCalculator.calculate(config, normal, stations, stations.get(4), both, stations.get(1));
        assertEquals(3, bwd.stops());
        assertEquals(7.5, bwd.moneyAmount(), 1e-9);

        MetroLine oneway = new MetroLine(UUID.randomUUID(), "O1", LineMode.ONEWAY, 0.4, null);
        List<MetroStation> owStations = createStations(oneway.id(), 4);
        FareQuote ow = FareCalculator.calculate(config, oneway, owStations, owStations.get(0), null, owStations.get(2));
        assertEquals(2, ow.stops());
        assertEquals(5.0, ow.moneyAmount(), 1e-9);
        assertEquals(5, ow.itemAmount());
    }

    @Test
    void perStationLoopMatchesDestinationPlannerForwardAndBackwardOrder() {
        FareConfig config = new FareConfig(
                true, FareConfig.FareMode.PER_STATION, 1.5, Collections.<String, Double>emptyMap(), true, "EMERALD", 1);
        MetroLine loop = new MetroLine(UUID.randomUUID(), "Ring", LineMode.LOOP, 0.4, null);
        List<MetroStation> stations = createStations(loop.id(), 4);

        // Origin = 1 on 4-station loop:
        // FORWARD/BOTH candidates from DestinationPlanner: [2, 3, 0] -> hops 1, 2, 3
        MetroPlatform fwdPlat = createPlatform(stations.get(1).id(), PlatformBound.FORWARD, 1);
        List<Integer> fwdOrder = DestinationPlanner.candidateIndices(LineMode.LOOP, PlatformBound.FORWARD, 1, 4);
        for (int pos = 0; pos < fwdOrder.size(); pos++) {
            int destIdx = fwdOrder.get(pos).intValue();
            int expectedHops = pos + 1;
            FareQuote quote = FareCalculator.calculate(
                    config, loop, stations, stations.get(1), fwdPlat, stations.get(destIdx));
            assertEquals(expectedHops, quote.stops(), "Forward loop hop count mismatch for dest " + destIdx);
            assertEquals(1.5 * expectedHops, quote.moneyAmount(), 1e-9);
        }

        // BACKWARD candidates from DestinationPlanner: [0, 3, 2] -> hops 1, 2, 3
        MetroPlatform bwdPlat = createPlatform(stations.get(1).id(), PlatformBound.BACKWARD, 2);
        List<Integer> bwdOrder = DestinationPlanner.candidateIndices(LineMode.LOOP, PlatformBound.BACKWARD, 1, 4);
        for (int pos = 0; pos < bwdOrder.size(); pos++) {
            int destIdx = bwdOrder.get(pos).intValue();
            int expectedHops = pos + 1;
            FareQuote quote = FareCalculator.calculate(
                    config, loop, stations, stations.get(1), bwdPlat, stations.get(destIdx));
            assertEquals(expectedHops, quote.stops(), "Backward loop hop count mismatch for dest " + destIdx);
            assertEquals(1.5 * expectedHops, quote.moneyAmount(), 1e-9);
        }

        // Direct wrap-around sanity: 3 -> 0 forward = 1 hop, 0 -> 3 backward = 1 hop
        assertEquals(1, FareCalculator.stationDistance(LineMode.LOOP, PlatformBound.FORWARD, 4, 3, 0));
        assertEquals(3, FareCalculator.stationDistance(LineMode.LOOP, PlatformBound.FORWARD, 4, 0, 3));
        assertEquals(1, FareCalculator.stationDistance(LineMode.LOOP, PlatformBound.BACKWARD, 4, 0, 3));
        assertEquals(3, FareCalculator.stationDistance(LineMode.LOOP, PlatformBound.BACKWARD, 4, 3, 0));
    }

    @Test
    void decimalPrecisionAvoidsFloatingPointRoundingInflation() {
        // 0.1 * 3 in IEEE double is 0.30000000000000004; with itemAmount=10, exact product is 3, NOT 4.
        FareConfig config = new FareConfig(
                true, FareConfig.FareMode.PER_STATION, 0.1, Collections.<String, Double>emptyMap(), false, "EMERALD", 10);
        MetroLine line = new MetroLine(UUID.randomUUID(), "DecimalLine", LineMode.NORMAL, 0.4, null);
        List<MetroStation> stations = createStations(line.id(), 4);

        FareQuote quote = FareCalculator.calculate(config, line, stations, stations.get(0), null, stations.get(3));
        assertEquals(0.3, quote.moneyAmount(), 1e-12);
        assertEquals(3, quote.itemAmount());

        // Fractional positive total still rounds up to at least 1 item.
        FareConfig tiny = new FareConfig(
                true, FareConfig.FareMode.FIXED, 0.25, Collections.<String, Double>emptyMap(), false, "EMERALD", 1);
        FareQuote tinyQuote = FareCalculator.calculate(tiny, line, stations, stations.get(0), null, stations.get(1));
        assertEquals(1, tinyQuote.itemAmount());
    }

    @Test
    void sameOriginAndDestinationIsFree() {
        FareConfig config = new FareConfig(
                true, FareConfig.FareMode.FIXED, 5.0, Collections.<String, Double>emptyMap(), true, "EMERALD", 1);
        MetroLine line = new MetroLine(UUID.randomUUID(), "Line1", LineMode.NORMAL, 0.4, null);
        List<MetroStation> stations = createStations(line.id(), 2);

        assertTrue(FareCalculator.calculate(config, line, stations, stations.get(0), null, stations.get(0)).isFree());
    }

    @Test
    void lineFareOverrideTakesPriorityOverConfigLineAndDefaultPrices() {
        Map<String, Double> configOverrides = new LinkedHashMap<String, Double>();
        configOverrides.put("Express", Double.valueOf(10.0));
        FareConfig config = new FareConfig(
                true, FareConfig.FareMode.PER_STATION, 4.0, configOverrides, true, "EMERALD", 10);

        UUID owner = UUID.randomUUID();
        // 1. Non-null line fareOverride overrides config line-prices
        MetroLine customPriced = new MetroLine(
                UUID.randomUUID(), "Express", LineMode.NORMAL, 0.4, owner,
                Collections.<UUID>emptySet(), new BigDecimal("0.1"), false);
        List<MetroStation> stations = createStations(customPriced.id(), 4);
        assertEquals(0.1, FareCalculator.resolveUnitPrice(config, customPriced), 1e-12);
        FareQuote customQuote = FareCalculator.calculate(
                config, customPriced, stations, stations.get(0), null, stations.get(3));
        assertEquals(0.3, customQuote.moneyAmount(), 1e-12);
        assertEquals(3, customQuote.itemAmount(), "Exact BigDecimal override avoids double rounding inflation");

        // 2. Explicit ZERO fareOverride makes line free even when config price > 0
        MetroLine freeOverride = customPriced.withFareOverride(BigDecimal.ZERO);
        assertEquals(0.0, FareCalculator.resolveUnitPrice(config, freeOverride), 1e-12);
        assertTrue(FareCalculator.calculate(
                config, freeOverride, stations, stations.get(0), null, stations.get(3)).isFree());

        // 3. Null fareOverride falls back to config.linePrices() -> config.defaultPrice()
        MetroLine configBacked = customPriced.withFareOverride(null);
        assertEquals(10.0, FareCalculator.resolveUnitPrice(config, configBacked), 1e-12);

        MetroLine defaultBacked = new MetroLine(UUID.randomUUID(), "Local", LineMode.NORMAL, 0.4, owner);
        assertEquals(4.0, FareCalculator.resolveUnitPrice(config, defaultBacked), 1e-12);
    }

    private static List<MetroStation> createStations(UUID lineId, int count) {
        List<MetroStation> stations = new ArrayList<MetroStation>(count);
        for (int i = 0; i < count; i++) {
            stations.add(new MetroStation(UUID.randomUUID(), lineId, i, "S" + i));
        }
        return stations;
    }

    private static MetroPlatform createPlatform(UUID stationId, PlatformBound bound, int x) {
        return new MetroPlatform(
                UUID.randomUUID(),
                stationId,
                1,
                new BlockPos(WORLD_ID, x, 65, 0),
                Direction.NORTH,
                Direction.EAST,
                bound,
                null);
    }
}
