package com.github.xaxys.metro.service;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import org.junit.jupiter.api.Test;

import com.github.xaxys.metro.model.Direction;
import com.github.xaxys.metro.model.ErrorCode;
import com.github.xaxys.metro.model.PlatformBound;
import com.github.xaxys.metro.model.RouterRule;

class SignParserTest {

    @Test
    void detectsPlatformAndRouterHeadersCaseInsensitively() {
        assertEquals(SignParser.Kind.PLATFORM, SignParser.detectKind(new String[] {"[Metro]", "L1", "0E", "A"}));
        assertEquals(SignParser.Kind.PLATFORM, SignParser.detectKind(new String[] {"  [mEtRo]  ", "L1", "0E", "A"}));
        assertEquals(SignParser.Kind.ROUTER, SignParser.detectKind(new String[] {"[Metro:router]", "L1", "1E", ""}));
        assertEquals(SignParser.Kind.ROUTER, SignParser.detectKind(new String[] {"[METRO:ROUTER]", "L1", "", ""}));
        assertEquals(SignParser.Kind.NONE, SignParser.detectKind(new String[] {"[Other]", "", "", ""}));
        assertEquals(SignParser.Kind.NONE, SignParser.detectKind(new String[0]));
        assertEquals(SignParser.Kind.NONE, SignParser.detectKind(null));
    }

    @Test
    void parsesValidPlatformSignsWithIndexBoundAndOmittedIndex() {
        SignParser.ParseResult<SignParser.ParsedPlatformSign> both = SignParser.parsePlatformSign(
                new String[] {"[Metro]", "Line1", "1E", "Central Street"});
        assertTrue(both.isSuccess());
        assertEquals("Line1", both.value().lineName());
        assertEquals(Integer.valueOf(1), both.value().index());
        assertEquals(Direction.EAST, both.value().launchDirection());
        assertEquals(PlatformBound.BOTH, both.value().bound());
        assertEquals("Central Street", both.value().stationName());

        SignParser.ParseResult<SignParser.ParsedPlatformSign> forward = SignParser.parsePlatformSign(
                new String[] {"[metro]", "Red_Line", "0n+", "  North Hub  "});
        assertTrue(forward.isSuccess());
        assertEquals(Integer.valueOf(0), forward.value().index());
        assertEquals(Direction.NORTH, forward.value().launchDirection());
        assertEquals(PlatformBound.FORWARD, forward.value().bound());
        assertEquals("North Hub", forward.value().stationName());

        SignParser.ParseResult<SignParser.ParsedPlatformSign> omitted = SignParser.parsePlatformSign(
                new String[] {"[Metro]", "\u4E00\u53F7\u7EBF", "W-", "\u4E2D\u5FC3\u7AD9"});
        assertTrue(omitted.isSuccess());
        assertNull(omitted.value().index());
        assertEquals(Direction.WEST, omitted.value().launchDirection());
        assertEquals(PlatformBound.BACKWARD, omitted.value().bound());
        assertEquals("\u4E00\u53F7\u7EBF", omitted.value().lineName());
        assertEquals("\u4E2D\u5FC3\u7AD9", omitted.value().stationName());
    }

    @Test
    void rejectsInvalidPlatformSignsWithTypedI18nErrors() {
        SignParser.ParseResult<SignParser.ParsedPlatformSign> badHeader = SignParser.parsePlatformSign(
                new String[] {"[Nope]", "Line1", "0E", "Alpha"});
        assertFalse(badHeader.isSuccess());
        assertEquals("service.sign.invalid-format", badHeader.error().key());

        SignParser.ParseResult<SignParser.ParsedPlatformSign> badLineSpace = SignParser.parsePlatformSign(
                new String[] {"[Metro]", "Line 1", "0E", "Alpha"});
        assertFalse(badLineSpace.isSuccess());
        assertEquals("common.invalid-line-name", badLineSpace.error().key());
        assertEquals(ErrorCode.LINE_NAME_INVALID_CHAR, badLineSpace.errorCode());

        SignParser.ParseResult<SignParser.ParsedPlatformSign> badLineDot = SignParser.parsePlatformSign(
                new String[] {"[Metro]", "line.perm", "0E", "Alpha"});
        assertFalse(badLineDot.isSuccess());
        assertEquals("common.invalid-line-name", badLineDot.error().key());

        SignParser.ParseResult<SignParser.ParsedPlatformSign> badCode = SignParser.parsePlatformSign(
                new String[] {"[Metro]", "Line1", "1NE+", "Alpha"});
        assertFalse(badCode.isSuccess());
        assertEquals("service.sign.invalid-platform-code", badCode.error().key());
        assertEquals(ErrorCode.PLATFORM_CODE_INVALID, badCode.errorCode());

        SignParser.ParseResult<SignParser.ParsedPlatformSign> emptyStation = SignParser.parsePlatformSign(
                new String[] {"[Metro]", "Line1", "1E", "   "});
        assertFalse(emptyStation.isSuccess());
        assertEquals("common.invalid-station-name", emptyStation.error().key());
        assertEquals(ErrorCode.STATION_NAME_EMPTY, emptyStation.errorCode());
    }

    @Test
    void parsesValidAndInvalidRouterSigns() {
        SignParser.ParseResult<SignParser.ParsedRouterSign> ok = SignParser.parseRouterSign(
                new String[] {"[Metro:router]", "Line1", "0,2-4,7-E", "NW"});
        assertTrue(ok.isSuccess());
        assertEquals("Line1", ok.value().lineName());
        assertEquals(RouterRule.parse("0,2-4,7-E"), ok.value().rule0());
        assertEquals(RouterRule.matchAll(Direction.NORTH_WEST), ok.value().rule1());

        SignParser.ParseResult<SignParser.ParsedRouterSign> oneEmpty = SignParser.parseRouterSign(
                new String[] {"[Metro:router]", "Line1", "3-AS", ""});
        assertTrue(oneEmpty.isSuccess());
        assertEquals(Direction.ASCENDING_SOUTH, oneEmpty.value().rule0().direction());
        assertTrue(oneEmpty.value().rule1().isEmpty());

        SignParser.ParseResult<SignParser.ParsedRouterSign> badOpenOrder = SignParser.parseRouterSign(
                new String[] {"[Metro:router]", "Line1", "3-,5E", ""});
        assertFalse(badOpenOrder.isSuccess());
        assertEquals("service.sign.invalid-router-rule", badOpenOrder.error().key());
        assertEquals(ErrorCode.RULE_OPEN_RANGE_NOT_LAST, badOpenOrder.errorCode());

        SignParser.ParseResult<SignParser.ParsedRouterSign> badRow2 = SignParser.parseRouterSign(
                new String[] {"[Metro:router]", "Line1", "1E", "5-2W"});
        assertFalse(badRow2.isSuccess());
        assertEquals("service.sign.invalid-router-rule", badRow2.error().key());
        assertEquals(ErrorCode.RULE_INVALID_RANGE, badRow2.errorCode());

        SignParser.ParseResult<SignParser.ParsedRouterSign> badLine = SignParser.parseRouterSign(
                new String[] {"[Metro:router]", "bad*line", "1E", ""});
        assertFalse(badLine.isSuccess());
        assertEquals("common.invalid-line-name", badLine.error().key());
    }
}
