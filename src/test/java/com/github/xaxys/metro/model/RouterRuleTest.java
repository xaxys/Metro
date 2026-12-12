package com.github.xaxys.metro.model;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import org.junit.jupiter.api.Test;

class RouterRuleTest {

    @Test
    void parseEmptyAndMatchAll() {
        RouterRule empty1 = RouterRule.parse("");
        RouterRule empty2 = RouterRule.parse("   ");
        RouterRule empty3 = RouterRule.parse(null);
        assertTrue(empty1.isEmpty());
        assertFalse(empty1.isMatchAll());
        assertNull(empty1.direction());
        assertEquals("", empty1.format());
        assertEquals("", empty1.toSyntaxString());
        assertEquals(empty1, empty2);
        assertEquals(empty1, empty3);
        assertFalse(empty1.matches(0));
        assertFalse(empty1.matches(5));

        RouterRule allE = RouterRule.parse("e");
        assertFalse(allE.isEmpty());
        assertTrue(allE.isMatchAll());
        assertEquals(Direction.EAST, allE.direction());
        assertTrue(allE.targets().isEmpty());
        assertEquals("[*]", allE.formatTargets());
        assertEquals("[*]E", allE.format());
        assertEquals("E", allE.toSyntaxString());
        assertTrue(allE.matches(0));
        assertTrue(allE.matches(999));
        assertFalse(allE.matches(-1));

        // Round-trips both rendered form [*]E and syntax form E
        assertEquals(allE, RouterRule.parse(allE.format()));
        assertEquals(allE, RouterRule.parse(allE.toSyntaxString()));

        RouterRule allMixed = RouterRule.parse("aS");
        assertEquals(Direction.ASCENDING_SOUTH, allMixed.direction());
        assertEquals("[*]AS", allMixed.format());
        assertEquals(allMixed, RouterRule.parse("[*]AS"));
    }

    @Test
    void parseExactClosedAndOpenRanges() {
        RouterRule r = RouterRule.parse("0,2-4,7,9-Se");
        assertFalse(r.isEmpty());
        assertFalse(r.isMatchAll());
        assertEquals(Direction.SOUTH_EAST, r.direction());
        assertEquals(4, r.targets().size());
        assertEquals(RuleTarget.exact(0), r.targets().get(0));
        assertEquals(RuleTarget.range(2, 4), r.targets().get(1));
        assertEquals(RuleTarget.exact(7), r.targets().get(2));
        assertEquals(RuleTarget.openRange(9), r.targets().get(3));

        assertEquals("0,2-4,7,9-SE", r.format());
        assertEquals("0,2-4,7,9-SE", r.toSyntaxString());
        assertEquals(r, RouterRule.parse(r.format()));

        assertTrue(r.matches(0));
        assertFalse(r.matches(1));
        assertTrue(r.matches(2));
        assertTrue(r.matches(3));
        assertTrue(r.matches(4));
        assertFalse(r.matches(5));
        assertFalse(r.matches(6));
        assertTrue(r.matches(7));
        assertFalse(r.matches(8));
        assertTrue(r.matches(9));
        assertTrue(r.matches(10));
        assertTrue(r.matches(1000));
        assertFalse(r.matches(-1));

        RouterRule openOnly = RouterRule.parse("0-dW");
        assertEquals(Direction.DESCENDING_WEST, openOnly.direction());
        assertEquals("0-DW", openOnly.format());
        assertTrue(openOnly.matches(0));
        assertTrue(openOnly.matches(50));
    }

    @Test
    void parseRejectsInvalidSyntaxWithErrorCodes() {
        assertError("123", ErrorCode.RULE_MISSING_DIRECTION);
        assertError("1-3", ErrorCode.RULE_MISSING_DIRECTION);
        assertError("1X", ErrorCode.RULE_INVALID_DIRECTION);
        assertError("1NORTH", ErrorCode.RULE_INVALID_DIRECTION);
        assertError("1E2", ErrorCode.RULE_INVALID_DIRECTION);
        assertError("1-3A", ErrorCode.RULE_INVALID_DIRECTION);
        assertError("-1E", ErrorCode.RULE_INVALID_TARGET);
        assertError("+1E", ErrorCode.RULE_INVALID_TARGET);
        assertError("1,,2E", ErrorCode.RULE_INVALID_TARGET);
        assertError(",1E", ErrorCode.RULE_INVALID_TARGET);
        assertError("1,E", ErrorCode.RULE_INVALID_TARGET);
        assertError("1-2-3E", ErrorCode.RULE_INVALID_TARGET);
        assertError("1--3E", ErrorCode.RULE_INVALID_TARGET);
        assertError("1 E", ErrorCode.RULE_INVALID_TARGET);
        assertError("[*],1E", ErrorCode.RULE_INVALID_TARGET);
        assertError("1,[*]E", ErrorCode.RULE_INVALID_TARGET);
        assertError("*E", ErrorCode.RULE_INVALID_TARGET);
        assertError("5-5E", ErrorCode.RULE_INVALID_RANGE);
        assertError("6-3E", ErrorCode.RULE_INVALID_RANGE);
        assertError("3-,5E", ErrorCode.RULE_OPEN_RANGE_NOT_LAST);
        assertError("1-,2-E", ErrorCode.RULE_OPEN_RANGE_NOT_LAST);
        assertError("999999999999E", ErrorCode.RULE_NUMBER_TOO_LARGE);
    }

    @Test
    void shiftOnInsertAllBranches() {
        // Exact v >= k -> v+1; else unchanged
        assertEquals("4E", RouterRule.parse("3E").shiftOnInsert(0).format());
        assertEquals("4E", RouterRule.parse("3E").shiftOnInsert(3).format());
        assertEquals("3E", RouterRule.parse("3E").shiftOnInsert(4).format());

        // Range [5, 10]: a >= k -> [a+1, b+1]; a < k <= b -> [a, b+1]; else unchanged
        assertEquals("6-11N", RouterRule.parse("5-10N").shiftOnInsert(0).format());
        assertEquals("6-11N", RouterRule.parse("5-10N").shiftOnInsert(5).format());
        assertEquals("5-11N", RouterRule.parse("5-10N").shiftOnInsert(6).format());
        assertEquals("5-11N", RouterRule.parse("5-10N").shiftOnInsert(10).format());
        assertEquals("5-10N", RouterRule.parse("5-10N").shiftOnInsert(11).format());

        // Open [9, ): k <= a -> [a+1, ); else unchanged
        assertEquals("10-W", RouterRule.parse("9-W").shiftOnInsert(0).format());
        assertEquals("10-W", RouterRule.parse("9-W").shiftOnInsert(9).format());
        assertEquals("9-W", RouterRule.parse("9-W").shiftOnInsert(10).format());

        // Combined rule
        RouterRule combo = RouterRule.parse("1,3-5,9-AE");
        assertEquals("2,4-6,10-AE", combo.shiftOnInsert(1).format());
        assertEquals("1,4-6,10-AE", combo.shiftOnInsert(3).format());
        assertEquals("1,3-6,10-AE", combo.shiftOnInsert(4).format());
        assertEquals("1,3-6,10-AE", combo.shiftOnInsert(5).format());
        assertEquals("1,3-5,10-AE", combo.shiftOnInsert(6).format());
        assertEquals("1,3-5,10-AE", combo.shiftOnInsert(9).format());
        assertEquals("1,3-5,9-AE", combo.shiftOnInsert(10).format());

        // Match-all and empty stay unchanged
        assertEquals(RouterRule.matchAll(Direction.SOUTH), RouterRule.matchAll(Direction.SOUTH).shiftOnInsert(0));
        assertEquals(RouterRule.empty(), RouterRule.empty().shiftOnInsert(0));
    }

    @Test
    void shiftOnInsertSaturatesAtIntegerMaxValueWithoutOverflow() {
        String max = Integer.toString(Integer.MAX_VALUE);
        String maxMinus1 = Integer.toString(Integer.MAX_VALUE - 1);

        // Exact at Integer.MAX_VALUE stays saturated
        RouterRule exactMax = RouterRule.parse(max + "E");
        assertEquals(max + "E", exactMax.shiftOnInsert(0).format());
        assertEquals(max + "E", exactMax.shiftOnInsert(Integer.MAX_VALUE).format());

        // Open range at Integer.MAX_VALUE stays saturated
        RouterRule openMax = RouterRule.parse(max + "-W");
        assertEquals(max + "-W", openMax.shiftOnInsert(0).format());
        assertEquals(max + "-W", openMax.shiftOnInsert(Integer.MAX_VALUE).format());

        // Closed range ending at Integer.MAX_VALUE shifts min when k <= min and saturates max
        RouterRule wideMax = RouterRule.parse("0-" + max + "N");
        assertEquals("1-" + max + "N", wideMax.shiftOnInsert(0).format());
        assertEquals("0-" + max + "N", wideMax.shiftOnInsert(5).format());

        // Closed range [MAX_VALUE - 1, MAX_VALUE] collapses to exact(MAX_VALUE) when shifted from <= MAX_VALUE - 1
        RouterRule tightMax = RouterRule.parse(maxMinus1 + "-" + max + "S");
        RouterRule collapsed = tightMax.shiftOnInsert(0);
        assertEquals(max + "S", collapsed.format());
        assertEquals(RuleTarget.Kind.EXACT, collapsed.targets().get(0).kind());
        assertEquals(maxMinus1 + "-" + max + "S", tightMax.shiftOnInsert(Integer.MAX_VALUE).format());
    }

    @Test
    void shiftOnDeleteAllBranchesIncludingCollapseAndEmptiedRow() {
        // Exact: k < v -> v-1; k == v -> vanishes (empty rule, NEVER match-all); k > v -> unchanged
        assertEquals("2E", RouterRule.parse("3E").shiftOnDelete(0).format());
        assertEquals("3E", RouterRule.parse("3E").shiftOnDelete(4).format());
        RouterRule vanished = RouterRule.parse("3E").shiftOnDelete(3);
        assertTrue(vanished.isEmpty());
        assertFalse(vanished.isMatchAll());
        assertNull(vanished.direction());
        assertFalse(vanished.matches(0));
        assertFalse(vanished.matches(3));
        assertEquals("", vanished.format());

        // Range [5, 10]
        assertEquals("4-9N", RouterRule.parse("5-10N").shiftOnDelete(0).format());
        assertEquals("4-9N", RouterRule.parse("5-10N").shiftOnDelete(4).format());
        assertEquals("5-9N", RouterRule.parse("5-10N").shiftOnDelete(5).format());
        assertEquals("5-9N", RouterRule.parse("5-10N").shiftOnDelete(7).format());
        assertEquals("5-9N", RouterRule.parse("5-10N").shiftOnDelete(10).format());
        assertEquals("5-10N", RouterRule.parse("5-10N").shiftOnDelete(11).format());

        // Range width-1 collapse to Exact
        RouterRule collapsed1 = RouterRule.parse("3-4S").shiftOnDelete(3);
        assertEquals("3S", collapsed1.format());
        assertEquals(RuleTarget.Kind.EXACT, collapsed1.targets().get(0).kind());

        RouterRule collapsed2 = RouterRule.parse("3-4S").shiftOnDelete(4);
        assertEquals("3S", collapsed2.format());
        assertEquals(RuleTarget.Kind.EXACT, collapsed2.targets().get(0).kind());

        RouterRule collapsed3 = RouterRule.parse("0-1S").shiftOnDelete(0);
        assertEquals("0S", collapsed3.format());
        assertEquals(RuleTarget.Kind.EXACT, collapsed3.targets().get(0).kind());

        RouterRule collapsed4 = RouterRule.parse("0-1S").shiftOnDelete(1);
        assertEquals("0S", collapsed4.format());
        assertEquals(RuleTarget.Kind.EXACT, collapsed4.targets().get(0).kind());

        // Deleting that remaining exact empties the row (never match-all)
        RouterRule emptiedAfterCollapse = collapsed1.shiftOnDelete(3);
        assertTrue(emptiedAfterCollapse.isEmpty());
        assertFalse(emptiedAfterCollapse.isMatchAll());

        // Open [9, ): k < a -> [a-1, ); else unchanged
        assertEquals("8-W", RouterRule.parse("9-W").shiftOnDelete(0).format());
        assertEquals("8-W", RouterRule.parse("9-W").shiftOnDelete(8).format());
        assertEquals("9-W", RouterRule.parse("9-W").shiftOnDelete(9).format());
        assertEquals("9-W", RouterRule.parse("9-W").shiftOnDelete(10).format());
        assertEquals("0-W", RouterRule.parse("0-W").shiftOnDelete(0).format());

        // Multi-target sequential deletions
        RouterRule step0 = RouterRule.parse("3,5-6,9-E");
        RouterRule step1 = step0.shiftOnDelete(3);
        assertEquals("4-5,8-E", step1.format());
        RouterRule step2 = step1.shiftOnDelete(4);
        assertEquals("4,7-E", step2.format());
        RouterRule step3 = step2.shiftOnDelete(4);
        assertEquals("6-E", step3.format());

        // Match-all and empty stay unchanged
        assertEquals(RouterRule.matchAll(Direction.NORTH), RouterRule.matchAll(Direction.NORTH).shiftOnDelete(0));
        assertEquals(RouterRule.empty(), RouterRule.empty().shiftOnDelete(0));
    }

    private static void assertError(String raw, ErrorCode expected) {
        MetroException ex = assertThrows(MetroException.class, () -> RouterRule.parse(raw), "Expected failure: " + raw);
        assertEquals(expected, ex.code(), "Wrong error code for input: " + raw);
    }
}
