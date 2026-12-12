package com.github.xaxys.metro.compat.reflect;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.Optional;
import org.junit.jupiter.api.Test;

class SemanticVersionTest {

    @Test
    void parsesBukkitVersionStringsAcross1_13Through26x() {
        assertEquals(Optional.of(SemanticVersion.of(1, 13, 2)),
                SemanticVersion.parseBukkitVersion("1.13.2-R0.1-SNAPSHOT"));
        assertEquals(Optional.of(SemanticVersion.of(1, 20, 4)),
                SemanticVersion.parseBukkitVersion("1.20.4-R0.1-SNAPSHOT"));
        assertEquals(Optional.of(SemanticVersion.of(1, 21, 11)),
                SemanticVersion.parseBukkitVersion("1.21.11-R0.2-SNAPSHOT"));
        assertEquals(Optional.of(SemanticVersion.of(26, 1, 2)),
                SemanticVersion.parseBukkitVersion("26.1.2-R0.1-SNAPSHOT"));
        assertEquals(Optional.of(SemanticVersion.of(26, 4)),
                SemanticVersion.parseBukkitVersion("26.4-R0.1-SNAPSHOT"));
    }

    @Test
    void rejectsNonDottedOrBuildNumberBukkitVersion() {
        assertFalse(SemanticVersion.parseBukkitVersion("git-Paper-452").isPresent());
        assertFalse(SemanticVersion.parseBukkitVersion("452-SNAPSHOT").isPresent());
        assertFalse(SemanticVersion.parseBukkitVersion("invalid").isPresent());
        assertFalse(SemanticVersion.parseBukkitVersion("").isPresent());
        assertFalse(SemanticVersion.parseBukkitVersion(null).isPresent());
    }

    @Test
    void extractsMinecraftMarkerWithoutMisparsingBuildNumber() {
        assertEquals(Optional.of(SemanticVersion.of(1, 20, 4)),
                SemanticVersion.parseMinecraftMarker("git-Paper-452 (MC: 1.20.4)"));
        assertEquals(Optional.of(SemanticVersion.of(26, 4)),
                SemanticVersion.parseMinecraftMarker("git-Purpur-2145 (MC: 26.4)"));
        assertEquals(Optional.of(SemanticVersion.of(1, 21, 4)),
                SemanticVersion.parseMinecraftMarker("git-Spigot-abc123 (MC: 1.21.4-rc1)"));
        assertFalse(SemanticVersion.parseMinecraftMarker("git-Paper-452").isPresent());
        assertFalse(SemanticVersion.parseMinecraftMarker(null).isPresent());
    }

    @Test
    void detectMinecraftPrefersBukkitVersionAndFallsBackToMarker() {
        assertEquals(Optional.of(SemanticVersion.of(1, 20, 4)),
                SemanticVersion.detectMinecraft("1.20.4-R0.1-SNAPSHOT", "git-Paper-452 (MC: 1.20.4)"));
        assertEquals(Optional.of(SemanticVersion.of(1, 20, 4)),
                SemanticVersion.detectMinecraft("git-Paper-452", "git-Paper-452 (MC: 1.20.4)"));
        assertEquals(Optional.of(SemanticVersion.of(1, 20, 4)),
                SemanticVersion.detectMinecraft(null, "git-Paper-452 (MC: 1.20.4)"));
        assertFalse(SemanticVersion.detectMinecraft("git-Paper-452", "git-Paper-452").isPresent());
    }

    @Test
    void parsesLenientThirdPartyPluginVersions() {
        assertEquals(Optional.of(SemanticVersion.of(5, 1, 6, 2)), SemanticVersion.parseLenient("5.1.6.2"));
        assertEquals(Optional.of(SemanticVersion.of(6, 0)), SemanticVersion.parseLenient("v6.0.0-SNAPSHOT"));
        assertEquals(Optional.of(SemanticVersion.of(7, 0, 9)), SemanticVersion.parseLenient("7.0.9+5934e49"));
        assertEquals(Optional.of(SemanticVersion.of(22, 4)), SemanticVersion.parseLenient("22.4"));
        assertFalse(SemanticVersion.parseLenient("git-Paper-452").isPresent());
        assertFalse(SemanticVersion.parseLenient("DEV").isPresent());
    }

    @Test
    void normalizesTrailingZerosAndOrdersProperly() {
        SemanticVersion v120 = SemanticVersion.of(1, 20);
        SemanticVersion v1200 = SemanticVersion.of(1, 20, 0);
        assertEquals(v120, v1200);
        assertEquals(v120.hashCode(), v1200.hashCode());
        assertEquals("1.20", v1200.toString());
        assertEquals("1.20.4", SemanticVersion.of(1, 20, 4).toString());
        assertEquals("26.4", SemanticVersion.of(26, 4).toString());

        assertTrue(SemanticVersion.of(1, 13, 2).isBelow(SemanticVersion.of(1, 20)));
        assertTrue(SemanticVersion.of(1, 21, 11).isBelow(SemanticVersion.of(26, 1)));
        assertTrue(SemanticVersion.of(26, 4).isAtLeast(SemanticVersion.of(26, 1, 2)));
        assertEquals(0, SemanticVersion.of(1, 20).compareTo(SemanticVersion.of(1, 20, 0)));
    }

    @Test
    void rejectsInvalidComponents() {
        assertThrows(IllegalArgumentException.class, () -> SemanticVersion.of());
        assertThrows(IllegalArgumentException.class, () -> SemanticVersion.of(1, -1));
        assertThrows(IndexOutOfBoundsException.class, () -> SemanticVersion.of(1, 20).component(-1));
        assertFalse(SemanticVersion.parse("999999999999999.0").isPresent());
    }
}
