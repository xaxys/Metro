package com.github.xaxys.metro.compat.reflect;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import com.github.xaxys.metro.compat.LegacySignAccess;
import com.github.xaxys.metro.compat.SignAccess;
import java.util.Collections;
import java.util.List;
import java.util.Optional;
import java.util.concurrent.atomic.AtomicInteger;
import org.bukkit.plugin.Plugin;
import org.bukkit.plugin.PluginDescriptionFile;
import org.bukkit.plugin.PluginManager;
import org.junit.jupiter.api.Test;

class VersionedDispatcherTest {

    @Test
    void selectsByServerVersionRangeAndCachesResult() {
        AtomicInteger factoryCalls = new AtomicInteger();
        AtomicInteger probeCalls = new AtomicInteger();

        VersionedDispatcher<String> dispatcher = VersionedDispatcher.<String>builder("test-server")
                .candidate("mc-26")
                .serverVersion("[26.0,)")
                .factory(() -> {
                    factoryCalls.incrementAndGet();
                    return "impl-26";
                })
                .add()
                .candidate("mc-1_20")
                .serverVersion("[1.20,26.0)")
                .probe(() -> {
                    probeCalls.incrementAndGet();
                    return true;
                })
                .factory(() -> {
                    factoryCalls.incrementAndGet();
                    return "impl-1_20";
                })
                .add()
                .fallback("mc-legacy", () -> {
                    factoryCalls.incrementAndGet();
                    return "impl-legacy";
                })
                .build();

        assertEquals(VersionedDispatcher.STATUS_UNRESOLVED, dispatcher.bindingStatus());
        assertFalse(dispatcher.isResolved());

        SelectionContext ctx = SelectionContext.of(SemanticVersion.of(1, 20, 4), Collections.emptyMap());
        assertEquals(Optional.of("impl-1_20"), dispatcher.resolve(ctx));
        assertEquals(Optional.of("impl-1_20"), dispatcher.resolve(ctx));
        assertEquals(Optional.of("impl-1_20"), dispatcher.getCached());
        assertEquals(Optional.of("mc-1_20"), dispatcher.activeBindingId());
        assertEquals("mc-1_20", dispatcher.bindingStatus());
        assertEquals(1, factoryCalls.get());
        assertEquals(1, probeCalls.get());
    }

    @Test
    void selectsByThirdPartyPluginVersionViaBukkitSelectionContext() {
        Plugin residence = mock(Plugin.class);
        PluginDescriptionFile desc = mock(PluginDescriptionFile.class);
        when(residence.getDescription()).thenReturn(desc);
        when(desc.getVersion()).thenReturn("5.1.6.2");

        PluginManager pm = mock(PluginManager.class);
        when(pm.getPlugin("Residence")).thenReturn(residence);

        ServerEnvironment env = ServerEnvironment.builder()
                .minecraftVersion(SemanticVersion.of(1, 20, 4))
                .build();
        SelectionContext ctx = new BukkitSelectionContext(env, pm);

        VersionedDispatcher<String> dispatcher = VersionedDispatcher.<String>builder("residence")
                .candidate("residence-v6")
                .pluginVersion("Residence", VersionRange.atLeast(6, 0))
                .factory(() -> "v6")
                .add()
                .candidate("residence-v5")
                .pluginVersion("Residence", "[5.0,6.0)")
                .factory(() -> "v5")
                .add()
                .candidate("residence-v4")
                .pluginVersion("Residence", VersionRange.below(5, 0))
                .factory(() -> "v4")
                .add()
                .build();

        assertEquals("v5", dispatcher.require(ctx));
        assertEquals("residence-v5", dispatcher.bindingStatus());

        // Missing plugin yields no match
        PluginManager emptyPm = mock(PluginManager.class);
        SelectionContext emptyCtx = new BukkitSelectionContext(env, emptyPm);
        VersionedDispatcher<String> missingDispatcher = VersionedDispatcher.<String>builder("residence-missing")
                .candidate("residence-any")
                .requirePlugin("Residence")
                .factory(() -> "any")
                .add()
                .build();
        assertFalse(missingDispatcher.resolve(emptyCtx).isPresent());
        assertEquals(VersionedDispatcher.STATUS_NONE, missingDispatcher.bindingStatus());
        IllegalStateException unresolved = assertThrows(IllegalStateException.class,
                () -> missingDispatcher.require(emptyCtx));
        assertEquals("compat.dispatch.unresolved", unresolved.getMessage());
    }

    @Test
    void handlesUnparseablePluginVersionGracefully() {
        SelectionContext ctx = SelectionContext.of(
                SemanticVersion.of(1, 20, 4),
                Collections.singletonMap("CustomPlugin", "DEV-SNAPSHOT"));

        VersionedDispatcher<String> dispatcher = VersionedDispatcher.<String>builder("custom")
                .candidate("bounded")
                .pluginVersion("CustomPlugin", "[2.0,)")
                .factory(() -> "v2")
                .add()
                .candidate("any-installed")
                .requirePlugin("CustomPlugin")
                .factory(() -> "generic")
                .add()
                .build();

        assertEquals("generic", dispatcher.require(ctx));
        assertEquals("any-installed", dispatcher.bindingStatus());
    }

    @Test
    void fallsBackToNextCandidateOnLinkageErrorInProbeFactoryOrRuntime() {
        VersionedDispatcher<String> dispatcher = VersionedDispatcher.<String>builder("linkage-fallback")
                .candidate("broken-probe")
                .probe(() -> {
                    throw new NoClassDefFoundError("missing/ProbeType");
                })
                .factory(() -> "never")
                .add()
                .candidate("broken-factory")
                .factory(() -> {
                    throw new IncompatibleClassChangeError("changed/Api");
                })
                .add()
                .candidate("deferred-fail")
                .factory(() -> "first-live")
                .add()
                .fallback("safe-fallback", () -> "safe")
                .build();

        SelectionContext ctx = SelectionContext.of(SemanticVersion.of(26, 4), Collections.emptyMap());
        String first = dispatcher.require(ctx);
        assertEquals("first-live", first);
        assertEquals("deferred-fail", dispatcher.bindingStatus());

        List<VersionedDispatcher.Attempt> attempts = dispatcher.attempts();
        assertEquals(3, attempts.size());
        assertEquals(VersionedDispatcher.Outcome.FAILED_LINKAGE, attempts.get(0).outcome());
        assertEquals("NoClassDefFoundError", attempts.get(0).detail());
        assertEquals(VersionedDispatcher.Outcome.FAILED_LINKAGE, attempts.get(1).outcome());
        assertEquals("IncompatibleClassChangeError", attempts.get(1).detail());
        assertEquals(VersionedDispatcher.Outcome.SELECTED, attempts.get(2).outcome());

        // Deferred runtime LinkageError advances to safe-fallback
        Optional<String> recovered = dispatcher.fallbackOnLinkageError(
                first, ctx, new NoSuchMethodError("removedMethod"));
        assertEquals(Optional.of("safe"), recovered);
        assertEquals("safe-fallback", dispatcher.bindingStatus());

        // Repeating fallback for the already-replaced instance does not advance again
        Optional<String> idempotent = dispatcher.fallbackOnLinkageError(
                first, ctx, new NoSuchMethodError("removedMethod"));
        assertEquals(Optional.of("safe"), idempotent);
        assertEquals("safe-fallback", dispatcher.bindingStatus());
    }

    @Test
    void signAccessDispatcherFallsBackToLegacyWhenModernApiIsAbsent() {
        VersionedDispatcher<SignAccess> dispatcher = SignAccess.createDispatcher();
        SelectionContext ctx = SelectionContext.of(SemanticVersion.of(1, 13, 2), Collections.emptyMap());

        SignAccess first = dispatcher.require(ctx);
        SignAccess second = dispatcher.require(ctx);
        assertSame(first, second);
        assertTrue(first instanceof LegacySignAccess);
        assertEquals("legacy-v1_13", dispatcher.bindingStatus());
        assertFalse(first.supportsWaxing());
    }

    @Test
    void rejectsDuplicateCandidateIdsAndMissingFactory() {
        VersionedDispatcher.Builder<String> builder = VersionedDispatcher.<String>builder("dup")
                .fallback("a", () -> "x");
        assertThrows(IllegalArgumentException.class, () -> builder.candidate("a"));
        assertThrows(IllegalStateException.class, () -> builder.candidate("b").add());
        assertThrows(IllegalArgumentException.class, () -> VersionedDispatcher.builder(" "));
    }
}
