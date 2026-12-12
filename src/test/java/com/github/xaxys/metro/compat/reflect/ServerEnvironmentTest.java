package com.github.xaxys.metro.compat.reflect;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import java.util.Arrays;
import java.util.Collections;
import java.util.HashSet;
import java.util.Optional;
import java.util.Set;
import org.bukkit.Server;
import org.junit.jupiter.api.Test;

class ServerEnvironmentTest {

    @Test
    void detectsSpigotPaperPurpurAndFoliaByClassPresence() {
        ServerEnvironment spigot = ServerEnvironment.detect(
                "1.13.2-R0.1-SNAPSHOT", "git-Spigot-abc (MC: 1.13.2)", "CraftBukkit",
                cls -> false, "1.8");
        assertEquals(Optional.of(SemanticVersion.of(1, 13, 2)), spigot.minecraftVersion());
        assertFalse(spigot.isPaper());
        assertFalse(spigot.isPurpur());
        assertFalse(spigot.isFolia());
        assertEquals("spigot", spigot.flavour());
        assertEquals(8, spigot.javaVersion());

        Set<String> paperClasses = Collections.singleton("io.papermc.paper.configuration.Configuration");
        ServerEnvironment paper = ServerEnvironment.detect(
                "1.20.4-R0.1-SNAPSHOT", "git-Paper-452 (MC: 1.20.4)", "CraftBukkit",
                paperClasses::contains, "17");
        assertTrue(paper.isPaper());
        assertFalse(paper.isPurpur());
        assertFalse(paper.isFolia());
        assertEquals("paper", paper.flavour());
        assertEquals(17, paper.javaVersion());

        Set<String> purpurClasses = Collections.singleton("org.purpurmc.purpur.PurpurConfig");
        ServerEnvironment purpur = ServerEnvironment.detect(
                "26.4-R0.1-SNAPSHOT", "git-Purpur-99 (MC: 26.4)", "Purpur",
                purpurClasses::contains, "25");
        assertTrue(purpur.isPaper());
        assertTrue(purpur.isPurpur());
        assertFalse(purpur.isFolia());
        assertEquals("purpur", purpur.flavour());
        assertEquals(25, purpur.javaVersion());
        assertEquals(Optional.of(SemanticVersion.of(26, 4)), purpur.minecraftVersion());

        Set<String> foliaClasses = new HashSet<>(Arrays.asList(
                "io.papermc.paper.configuration.Configuration",
                "io.papermc.paper.threadedregions.RegionizedServer"));
        ServerEnvironment folia = ServerEnvironment.detect(
                "1.21.4-R0.1-SNAPSHOT", "git-Folia-12 (MC: 1.21.4)", "Folia",
                foliaClasses::contains, "21");
        assertTrue(folia.isPaper());
        assertTrue(folia.isFolia());
        assertEquals("folia", folia.flavour());
    }

    @Test
    void detectsFromMockedBukkitServer() {
        Server server = mock(Server.class);
        when(server.getBukkitVersion()).thenReturn("git-Paper-452");
        when(server.getVersion()).thenReturn("git-Paper-452 (MC: 1.20.4)");
        when(server.getName()).thenReturn("Paper");

        ServerEnvironment env = ServerEnvironment.detect(server);
        assertEquals(Optional.of(SemanticVersion.of(1, 20, 4)), env.minecraftVersion());
        assertTrue(env.isMinecraft(VersionRange.atLeast(1, 20)));
        assertTrue(env.javaVersion() >= 8);
    }

    @Test
    void parsesJavaSpecificationVersions() {
        assertEquals(8, ServerEnvironment.parseJavaVersion("1.8"));
        assertEquals(11, ServerEnvironment.parseJavaVersion("11"));
        assertEquals(17, ServerEnvironment.parseJavaVersion("17.0.2"));
        assertEquals(21, ServerEnvironment.parseJavaVersion("21"));
        assertEquals(25, ServerEnvironment.parseJavaVersion("25"));
        assertEquals(0, ServerEnvironment.parseJavaVersion("unknown"));
        assertEquals(0, ServerEnvironment.parseJavaVersion(null));
    }
}
