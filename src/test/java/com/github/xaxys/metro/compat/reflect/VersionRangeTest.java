package com.github.xaxys.metro.compat.reflect;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import org.junit.jupiter.api.Test;

class VersionRangeTest {

    @Test
    void evaluatesInclusiveAndExclusiveBounds() {
        VersionRange legacy = VersionRange.parse("[1.13,1.20)");
        assertFalse(legacy.contains(SemanticVersion.of(1, 12, 2)));
        assertTrue(legacy.contains(SemanticVersion.of(1, 13)));
        assertTrue(legacy.contains(SemanticVersion.of(1, 19, 4)));
        assertFalse(legacy.contains(SemanticVersion.of(1, 20)));

        VersionRange openLower = VersionRange.parse("(1.13,1.20]");
        assertFalse(openLower.contains(SemanticVersion.of(1, 13)));
        assertTrue(openLower.contains(SemanticVersion.of(1, 13, 1)));
        assertTrue(openLower.contains(SemanticVersion.of(1, 20)));
        assertFalse(openLower.contains(SemanticVersion.of(1, 20, 1)));
    }

    @Test
    void supportsWildcardBareVersionExactAndUnboundedSides() {
        VersionRange any = VersionRange.parse("*");
        assertTrue(any.isAny());
        assertTrue(any.contains(null));
        assertTrue(any.contains(SemanticVersion.of(26, 4)));

        VersionRange bare = VersionRange.parse("1.20");
        assertEquals(VersionRange.atLeast(1, 20), bare);
        assertFalse(bare.contains(SemanticVersion.of(1, 19, 4)));
        assertTrue(bare.contains(SemanticVersion.of(1, 20)));
        assertTrue(bare.contains(SemanticVersion.of(26, 4)));
        assertFalse(bare.contains(null));

        VersionRange belowSix = VersionRange.parse("(,6)");
        assertTrue(belowSix.contains(SemanticVersion.of(5, 9, 9)));
        assertFalse(belowSix.contains(SemanticVersion.of(6, 0)));
        assertFalse(belowSix.contains(null));

        VersionRange exact = VersionRange.parse("[5.1]");
        assertTrue(exact.contains(SemanticVersion.of(5, 1, 0)));
        assertFalse(exact.contains(SemanticVersion.of(5, 1, 1)));

        VersionRange atMost = VersionRange.atMost(2, 0);
        assertTrue(atMost.contains(SemanticVersion.of(2, 0)));
        assertFalse(atMost.contains(SemanticVersion.of(2, 0, 1)));

        VersionRange closed = VersionRange.closed(SemanticVersion.of(5, 0), SemanticVersion.of(5, 9));
        assertTrue(closed.contains(SemanticVersion.of(5, 0)));
        assertTrue(closed.contains(SemanticVersion.of(5, 9)));
        assertFalse(closed.contains(SemanticVersion.of(6, 0)));
    }

    @Test
    void roundTripsCanonicalTextRepresentation() {
        String[] specs = {"*", "[1.13,1.20)", "[1.20,)", "(,6.0)", "(,6.0]", "[5.1]", "(1.13,1.20]"};
        for (String spec : specs) {
            VersionRange range = VersionRange.parse(spec);
            assertEquals(range, VersionRange.parse(range.toString()));
        }
    }

    @Test
    void rejectsMalformedOrEmptyRanges() {
        String[] invalid = {
            null, "", " ", "[1.20,1.13]", "(1.20,1.20)", "[1.20,1.20)", "(1.20,1.20]",
            "[1.20)", "(1.20]", "[,1.20]", "[1.20,]", "[1.13,1.19,1.20]", "abc", "1.20-SNAPSHOT"
        };
        for (String spec : invalid) {
            assertFalse(VersionRange.tryParse(spec).isPresent(), "expected invalid: " + spec);
            assertThrows(IllegalArgumentException.class, () -> VersionRange.parse(spec));
        }
    }
}
