package com.github.xaxys.metro.model;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.Arrays;
import java.util.Collections;
import java.util.UUID;

import org.junit.jupiter.api.Test;

class NameRulesAndEntityTest {

    @Test
    void lineNameValidation() {
        assertNull(NameRules.checkLineName("Line1"));
        assertNull(NameRules.checkLineName("line_1-express"));
        assertNull(NameRules.checkLineName("\u4e00\u53f7\u7ebf")); // CJK letters
        assertNull(NameRules.checkLineName("a1234567890123456789012345678901")); // 32 chars

        assertEquals(ErrorCode.LINE_NAME_EMPTY, NameRules.checkLineName(null));
        assertEquals(ErrorCode.LINE_NAME_EMPTY, NameRules.checkLineName(""));
        assertEquals(ErrorCode.LINE_NAME_TOO_LONG, NameRules.checkLineName("a12345678901234567890123456789012"));
        assertEquals(ErrorCode.LINE_NAME_INVALID_CHAR, NameRules.checkLineName("Line 1"));
        assertEquals(ErrorCode.LINE_NAME_INVALID_CHAR, NameRules.checkLineName("Line\t1"));
        assertEquals(ErrorCode.LINE_NAME_INVALID_CHAR, NameRules.checkLineName("line.admin"));
        assertEquals(ErrorCode.LINE_NAME_INVALID_CHAR, NameRules.checkLineName("line*"));
        assertEquals(ErrorCode.LINE_NAME_INVALID_CHAR, NameRules.checkLineName("*"));
        assertEquals(ErrorCode.LINE_NAME_INVALID_CHAR, NameRules.checkLineName("a/b"));

        assertEquals("line1", NameRules.lineKey("Line1"));
    }

    @Test
    void stationNameValidation() {
        assertNull(NameRules.checkStationName("Central Station"));
        assertEquals("Central Station", NameRules.requireStationName("  Central Station  "));
        assertNull(NameRules.checkStationName("\u4e2d\u592e\u7ad9 1"));
        assertNull(NameRules.checkStationName("St. Mary's (North)"));

        assertEquals(ErrorCode.STATION_NAME_EMPTY, NameRules.checkStationName(null));
        assertEquals(ErrorCode.STATION_NAME_EMPTY, NameRules.checkStationName("   "));
        assertEquals(ErrorCode.STATION_NAME_TOO_LONG, NameRules.checkStationName("123456789012345678901234567890123"));
        assertEquals(ErrorCode.STATION_NAME_INVALID_CHAR, NameRules.checkStationName("Bad\nName"));
        String colorName = "Bad" + ((char) 0x00A7) + "aColor";
        assertEquals(ErrorCode.STATION_NAME_INVALID_CHAR, NameRules.checkStationName(colorName));
    }

    @Test
    void metroLineCreatorAndSpeedChecks() {
        UUID lineId = UUID.randomUUID();
        UUID creator = UUID.randomUUID();
        MetroLine line = new MetroLine(lineId, "RedLine", LineMode.NORMAL, MetroLine.DEFAULT_SPEED, creator);
        assertEquals(creator, line.creatorUuid());
        assertTrue(line.isCreator(creator));
        assertFalse(line.isCreator(UUID.randomUUID()));

        MetroLine legacy = line.withCreator(null);
        assertNull(legacy.creatorUuid());
        assertFalse(legacy.isCreator(creator));

        assertNull(MetroLine.checkSpeed(0.1, 2.0));
        assertNull(MetroLine.checkSpeed(2.0, 2.0));
        assertEquals(ErrorCode.SPEED_NOT_FINITE, MetroLine.checkSpeed(Double.NaN, 2.0));
        assertEquals(ErrorCode.SPEED_NOT_FINITE, MetroLine.checkSpeed(Double.POSITIVE_INFINITY, 2.0));
        assertEquals(ErrorCode.SPEED_TOO_LOW, MetroLine.checkSpeed(0.09, 2.0));
        assertEquals(ErrorCode.SPEED_TOO_HIGH, MetroLine.checkSpeed(2.1, 2.0));

        assertEquals(0.4, MetroLine.requireSpeed(0.4, 2.0));
        MetroException nanEx = assertThrows(MetroException.class, () -> MetroLine.requireSpeed(Double.NaN, 2.0));
        assertEquals(ErrorCode.SPEED_NOT_FINITE, nanEx.code());
        assertEquals(1, nanEx.args().length);
        assertTrue(Double.isNaN(((Double) nanEx.args()[0]).doubleValue()));

        MetroException lowEx = assertThrows(MetroException.class, () -> MetroLine.requireSpeed(0.05, 2.0));
        assertEquals(ErrorCode.SPEED_TOO_LOW, lowEx.code());
        assertEquals(2, lowEx.args().length);
        assertEquals(Double.valueOf(0.05), lowEx.args()[0]);
        assertEquals(Double.valueOf(MetroLine.MIN_SPEED), lowEx.args()[1]);

        MetroException highEx = assertThrows(MetroException.class, () -> MetroLine.requireSpeed(2.5, 2.0));
        assertEquals(ErrorCode.SPEED_TOO_HIGH, highEx.code());
        assertEquals(2, highEx.args().length);
        assertEquals(Double.valueOf(2.5), highEx.args()[0]);
        assertEquals(Double.valueOf(2.0), highEx.args()[1]);
    }

    @Test
    void platformSignCodeAndTags() {
        MetroPlatform.SignCode c1 = MetroPlatform.parseSignCode("1E");
        assertEquals(Integer.valueOf(1), c1.index());
        assertEquals(Direction.EAST, c1.launchDirection());
        assertEquals(PlatformBound.BOTH, c1.bound());

        MetroPlatform.SignCode c2 = MetroPlatform.parseSignCode("0n+");
        assertEquals(Integer.valueOf(0), c2.index());
        assertEquals(Direction.NORTH, c2.launchDirection());
        assertEquals(PlatformBound.FORWARD, c2.bound());

        MetroPlatform.SignCode c3 = MetroPlatform.parseSignCode("12W-");
        assertEquals(Integer.valueOf(12), c3.index());
        assertEquals(Direction.WEST, c3.launchDirection());
        assertEquals(PlatformBound.BACKWARD, c3.bound());

        MetroPlatform.SignCode c4 = MetroPlatform.parseSignCode("w-");
        assertNull(c4.index());
        assertEquals(Direction.WEST, c4.launchDirection());
        assertEquals(PlatformBound.BACKWARD, c4.bound());

        MetroPlatform.SignCode c5 = MetroPlatform.parseSignCode("S");
        assertNull(c5.index());
        assertEquals(Direction.SOUTH, c5.launchDirection());
        assertEquals(PlatformBound.BOTH, c5.bound());

        String[] invalid = {"", "  ", "+", "-", "-1E", "+1E", "1NE", "1E++", "1 E", "999999999999E", "1X"};
        for (String bad : invalid) {
            MetroException ex = assertThrows(MetroException.class, () -> MetroPlatform.parseSignCode(bad));
            assertEquals(ErrorCode.PLATFORM_CODE_INVALID, ex.code(), "Input: " + bad);
        }

        assertEquals(1, MetroPlatform.parseTagNumber("P1"));
        assertEquals(14, MetroPlatform.parseTagNumber("p14"));
        assertEquals(-1, MetroPlatform.parseTagNumber("P0"));
        assertEquals(-1, MetroPlatform.parseTagNumber("R1"));
        assertEquals(-1, MetroPlatform.parseTagNumber("P-1"));

        UUID world = UUID.randomUUID();
        BlockPos signPos = new BlockPos(world, 10, 65, 20);
        MetroPlatform migrated = new MetroPlatform(
                UUID.randomUUID(), UUID.randomUUID(), 1, signPos, null, Direction.NORTH, PlatformBound.BOTH, null);
        assertNull(migrated.signFacing());
        assertEquals(new BlockPos(world, 10, 64, 20), migrated.railPos());
        assertEquals("P1", migrated.tag());

        MetroException nonCardinal = assertThrows(MetroException.class, () -> new MetroPlatform(
                UUID.randomUUID(), UUID.randomUUID(), 1, signPos, Direction.NORTH, Direction.NORTH_EAST,
                PlatformBound.BOTH, null));
        assertEquals(ErrorCode.PLATFORM_LAUNCH_NOT_CARDINAL, nonCardinal.code());
    }

    @Test
    void routerGeometryAndRuleCount() {
        UUID world = UUID.randomUUID();
        BlockPos rail = new BlockPos(world, 100, 70, -50);
        for (Direction incomingFacing : new Direction[] {
                Direction.NORTH, Direction.SOUTH, Direction.EAST, Direction.WEST}) {
            BlockPos signPos = MetroRouter.signPosForRail(rail, incomingFacing);
            MetroRouter router = new MetroRouter(
                    UUID.randomUUID(),
                    UUID.randomUUID(),
                    1,
                    signPos,
                    incomingFacing,
                    RouterRule.parse("0-2E"),
                    RouterRule.parse("N"));
            assertEquals(rail, router.targetRailPos());
            assertEquals(Direction.EAST, router.matchDirection(1));
            assertEquals(Direction.NORTH, router.matchDirection(5));
            assertEquals("R1", router.tag());
        }

        assertEquals(2, MetroRouter.parseTagNumber("R2"));
        assertEquals(7, MetroRouter.parseTagNumber("r7"));
        assertEquals(-1, MetroRouter.parseTagNumber("R0"));
        assertEquals(-1, MetroRouter.parseTagNumber("P1"));

        MetroException badCount = assertThrows(MetroException.class, () -> new MetroRouter(
                UUID.randomUUID(),
                UUID.randomUUID(),
                1,
                rail,
                Direction.NORTH,
                Collections.singletonList(RouterRule.empty())));
        assertEquals(ErrorCode.ROUTER_RULE_COUNT, badCount.code());

        MetroException badFacing = assertThrows(MetroException.class, () -> new MetroRouter(
                UUID.randomUUID(),
                UUID.randomUUID(),
                1,
                rail,
                Direction.NORTH_EAST,
                Arrays.asList(RouterRule.empty(), RouterRule.empty())));
        assertEquals(ErrorCode.ROUTER_FACING_INVALID, badFacing.code());
    }

    @Test
    void errorCodesAreAsciiKeys() {
        for (ErrorCode code : ErrorCode.values()) {
            String key = code.key();
            assertTrue(key.startsWith("error."));
            for (int i = 0; i < key.length(); i++) {
                char c = key.charAt(i);
                assertTrue((c >= 'a' && c <= 'z') || c == '.' || c == '-', "Bad key char in " + key);
            }
        }
    }

    @Test
    void metroLineFranchiseFieldsAreImmutableNormalizedAndPreservedAcrossCopyMethods() {
        UUID lineId = UUID.randomUUID();
        UUID owner = UUID.randomUUID();
        UUID mgr1 = UUID.randomUUID();
        UUID mgr2 = UUID.randomUUID();

        // 5-arg constructor: player line -> isServerLine=false, console/server line -> isServerLine=true
        MetroLine playerLine = new MetroLine(lineId, "Red", LineMode.NORMAL, 0.4, owner);
        assertTrue(playerLine.managers().isEmpty());
        assertEquals(null, playerLine.fareOverride());
        assertTrue(!playerLine.isServerLine());

        MetroLine consoleLine = new MetroLine(UUID.randomUUID(), "PublicLoop", LineMode.LOOP, 0.5, null);
        assertTrue(consoleLine.isServerLine());
        assertTrue(consoleLine.managers().isEmpty());
        assertEquals(null, consoleLine.fareOverride());

        // Defensive copy and unmodifiable set
        java.util.Set<UUID> mutable = new java.util.LinkedHashSet<UUID>();
        mutable.add(mgr1);
        MetroLine withMgrs = playerLine.withManagers(mutable);
        mutable.add(mgr2);
        assertTrue(withMgrs.isManager(mgr1));
        assertTrue(!withMgrs.isManager(mgr2));
        assertThrows(UnsupportedOperationException.class, () -> withMgrs.managers().add(mgr2));

        // Add/remove manager helpers
        MetroLine twoMgrs = withMgrs.withAddedManager(mgr2);
        assertEquals(2, twoMgrs.managers().size());
        assertTrue(twoMgrs.isManager(mgr2));
        assertEquals(twoMgrs, twoMgrs.withAddedManager(mgr2));
        MetroLine oneMgr = twoMgrs.withRemovedManager(mgr1);
        assertTrue(!oneMgr.isManager(mgr1));
        assertTrue(oneMgr.isManager(mgr2));

        // Fare override normalization and non-negative invariant
        MetroLine pricedA = oneMgr.withFareOverride(new java.math.BigDecimal("10.00"));
        MetroLine pricedB = oneMgr.withFareOverride(new java.math.BigDecimal("10"));
        assertEquals(pricedA, pricedB);
        assertEquals(pricedA.hashCode(), pricedB.hashCode());
        assertEquals("10", pricedA.fareOverride().toPlainString());
        assertEquals("0", oneMgr.withFareOverride(new java.math.BigDecimal("0.00")).fareOverride().toPlainString());
        assertThrows(IllegalArgumentException.class,
                () -> oneMgr.withFareOverride(new java.math.BigDecimal("-0.01")));

        // Existing copy methods preserve managers and fareOverride; null creator marks server line
        MetroLine mutated = pricedA.withName("Red2").withMode(LineMode.LOOP).withSpeed(1.2).withCreator(mgr1);
        assertEquals(pricedA.managers(), mutated.managers());
        assertEquals(pricedA.fareOverride(), mutated.fareOverride());
        assertTrue(!mutated.isServerLine());
        assertTrue(mutated.withCreator(null).isServerLine());

        // Strict plain-decimal fare parsing and scale/exponent DoS guards
        assertEquals(new java.math.BigDecimal("0.0001"), MetroLine.parseFareOverride("0.0001"));
        assertEquals(new java.math.BigDecimal("5.5"), MetroLine.parseFareOverride("5.50000"));
        assertEquals(java.math.BigDecimal.ZERO, MetroLine.parseFareOverride("0.0000"));
        assertEquals(MetroLine.MAX_FARE_OVERRIDE, MetroLine.parseFareOverride("1000000000"));
        for (String bad : new String[] {
                "", "   ", "1e-100000000", "1E-100000000", "1e5", "1E+9",
                "-1", "+5", "0.00001", "1000000000.0001", "1.2.3", ".",
                "012345678901234567890123456789012"
        }) {
            assertThrows(IllegalArgumentException.class, () -> MetroLine.parseFareOverride(bad),
                    "Should reject malformed/unsafe fare string: " + bad);
        }
        assertTrue(!MetroLine.isValidFareOverride(new java.math.BigDecimal("1e-100000000")));
        assertTrue(!MetroLine.isValidFareOverride(new java.math.BigDecimal("1e100000000")));
        assertTrue(!MetroLine.isValidFareOverride(new java.math.BigDecimal("0.00001")));
        assertThrows(IllegalArgumentException.class,
                () -> oneMgr.withFareOverride(new java.math.BigDecimal("1e-100000000")));
        assertThrows(IllegalArgumentException.class,
                () -> oneMgr.withFareOverride(new java.math.BigDecimal("1e100000000")));
        assertThrows(IllegalArgumentException.class,
                () -> oneMgr.withFareOverride(new java.math.BigDecimal("0.00001")));
    }
}
