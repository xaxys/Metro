package com.github.xaxys.metro.integration.papi;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import java.io.File;
import java.io.InputStream;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.Callable;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.function.Function;
import java.util.function.Supplier;
import java.util.logging.Handler;
import java.util.logging.LogRecord;
import java.util.logging.Logger;

import com.github.xaxys.metro.config.IntegrationConfig;
import com.github.xaxys.metro.i18n.CatalogLoader;
import com.github.xaxys.metro.i18n.LocaleCatalog;
import com.github.xaxys.metro.i18n.LocaleResolver;
import com.github.xaxys.metro.i18n.LocalizedMessage;
import com.github.xaxys.metro.i18n.MessageService;
import com.github.xaxys.metro.i18n.MessageTemplate;
import com.github.xaxys.metro.model.BlockPos;
import com.github.xaxys.metro.model.Direction;
import com.github.xaxys.metro.model.LineMode;
import com.github.xaxys.metro.model.PlatformBound;
import com.github.xaxys.metro.model.RouterRule;
import com.github.xaxys.metro.state.MetroRegistry;
import com.github.xaxys.metro.state.RegistrySnapshot;
import com.github.xaxys.metro.state.TripSnapshot;
import org.bukkit.plugin.Plugin;
import org.bukkit.plugin.PluginManager;
import org.junit.jupiter.api.Test;

class PlaceholderIntegrationTest {

    private static final UUID WORLD = UUID.fromString("00000000-0000-0000-0000-000000000010");
    private static final UUID CREATOR = UUID.fromString("00000000-0000-0000-0000-0000000000bb");

    private static Supplier<UUID> idSeq() {
        final long[] counter = {1L};
        return new Supplier<UUID>() {
            @Override
            public UUID get() {
                return new UUID(0L, counter[0]++);
            }
        };
    }

    private static BlockPos pos(int x, int y, int z) {
        return new BlockPos(WORLD, x, y, z);
    }

    private static MessageService createMessages(List<String> logSink) {
        CatalogLoader loader = new CatalogLoader(new File("unused"), new Function<String, InputStream>() {
            @Override
            public InputStream apply(String path) {
                return PlaceholderIntegrationTest.class.getClassLoader().getResourceAsStream(path);
            }
        });
        List<LocalizedMessage> issues = new ArrayList<LocalizedMessage>();
        Map<String, Map<String, MessageTemplate>> defaults = loader.loadJarDefaults(issues);
        Logger logger = Logger.getLogger("metro-papi-test-" + UUID.randomUUID());
        logger.setUseParentHandlers(false);
        logger.addHandler(new Handler() {
            @Override
            public void publish(LogRecord record) {
                logSink.add(record.getLevel().getName() + ":" + record.getMessage());
            }

            @Override
            public void flush() {
            }

            @Override
            public void close() {
            }
        });
        return new MessageService(LocaleCatalog.of(defaults), "en_us", new LocaleResolver(), logger);
    }

    private static IntegrationConfig configWithPapi(boolean enabled) {
        return new IntegrationConfig(
                enabled,
                false,
                false,
                true,
                IntegrationConfig.DEFAULT_RESIDENCE_USE_FLAG,
                IntegrationConfig.DEFAULT_RESIDENCE_BUILD_FLAG,
                true,
                true,
                true,
                true,
                true,
                true,
                true,
                true,
                IntegrationConfig.DEFAULT_COREPROTECT_ACTOR,
                true,
                false);
    }

    @Test
    void resolvesAllPlaceholdersWhenRidingAndNotRiding() {
        MetroRegistry registry = new MetroRegistry();
        Supplier<UUID> ids = idSeq();

        MetroRegistry.PlatformPlaceOutcome s0 = registry.commit(registry.planCreateOrAttachPlatform(
                "Red_Express", "Central", 0, pos(0, 65, 0), Direction.SOUTH, Direction.EAST,
                PlatformBound.FORWARD, CREATOR, 0.4, 2.0, ids)).value();
        registry.commit(registry.planCreateOrAttachPlatform(
                "Red_Express", "Harbor", 1, pos(20, 65, 0), Direction.SOUTH, Direction.WEST,
                PlatformBound.BACKWARD, CREATOR, 0.4, 2.0, ids));
        registry.commit(registry.planAttachPlatform(
                s0.station().id(), ids.get(), pos(0, 65, 2), Direction.NORTH, Direction.WEST, PlatformBound.BACKWARD));
        registry.commit(registry.planSetLineMode(s0.line().id(), LineMode.LOOP));
        registry.commit(registry.planSetLineSpeed(s0.line().id(), 1.25, 2.0));
        registry.commit(registry.planCreateRouter(
                ids.get(), s0.line().id(), pos(10, 62, 0), Direction.WEST,
                Arrays.asList(RouterRule.parse("1E"), RouterRule.empty())));

        registry.commit(registry.planCreateOrAttachPlatform(
                "Blue", "North", 0, pos(50, 65, 0), Direction.EAST, Direction.SOUTH,
                PlatformBound.BOTH, CREATOR, 0.6, 2.0, ids));

        RegistrySnapshot snapshot = registry.asyncSnapshot();
        UUID rider = UUID.randomUUID();
        UUID bystander = UUID.randomUUID();
        snapshot.putTrip(rider, new TripSnapshot(
                s0.line().id(),
                "Red_Express",
                LineMode.LOOP,
                "Central",
                "Harbor",
                "Central",
                "Harbor",
                Direction.ASCENDING_EAST,
                1.25));
        snapshot.setActiveCartCount(3);

        MetroPlaceholderResolver resolver = new MetroPlaceholderResolver(registry);

        // Riding player
        assertEquals("true", resolver.resolve(rider, "in_metro"));
        assertEquals("Red_Express", resolver.resolve(rider, "line"));
        assertEquals("Central", resolver.resolve(rider, "origin"));
        assertEquals("Harbor", resolver.resolve(rider, "destination"));
        assertEquals("Central", resolver.resolve(rider, "current_station"));
        assertEquals("Harbor", resolver.resolve(rider, "next_station"));
        assertEquals("AE", resolver.resolve(rider, "direction"));
        assertEquals("1.25", resolver.resolve(rider, "speed"));
        assertEquals("loop", resolver.resolve(rider, "line_mode"));

        // Case-insensitive fixed placeholder names
        assertEquals("true", resolver.resolve(rider, "IN_METRO"));
        assertEquals("loop", resolver.resolve(rider, "Line_Mode"));

        // Global counters
        assertEquals("2", resolver.resolve(rider, "lines_count"));
        assertEquals("3", resolver.resolve(rider, "stations_count"));
        assertEquals("4", resolver.resolve(rider, "platforms_count"));
        assertEquals("1", resolver.resolve(rider, "routers_count"));
        assertEquals("3", resolver.resolve(rider, "active_carts"));

        // Per-line dynamic placeholders (including underscores and case-insensitivity)
        assertEquals("2", resolver.resolve(rider, "line_Red_Express_stations"));
        assertEquals("2", resolver.resolve(rider, "line_red_express_stations"));
        assertEquals("1.25", resolver.resolve(rider, "line_red_express_speed"));
        assertEquals("loop", resolver.resolve(rider, "line_RED_EXPRESS_mode"));
        assertEquals("1", resolver.resolve(rider, "line_blue_stations"));
        assertEquals("0.60", resolver.resolve(rider, "line_blue_speed"));
        assertEquals("normal", resolver.resolve(rider, "line_blue_mode"));

        // Not-riding player and null player
        assertEquals("false", resolver.resolve(bystander, "in_metro"));
        assertEquals("", resolver.resolve(bystander, "line"));
        assertEquals("", resolver.resolve(bystander, "origin"));
        assertEquals("", resolver.resolve(bystander, "destination"));
        assertEquals("", resolver.resolve(bystander, "current_station"));
        assertEquals("", resolver.resolve(bystander, "next_station"));
        assertEquals("", resolver.resolve(bystander, "direction"));
        assertEquals("", resolver.resolve(bystander, "speed"));
        assertEquals("", resolver.resolve(bystander, "line_mode"));
        assertEquals("2", resolver.resolve(bystander, "lines_count"));
        assertEquals("false", resolver.resolve(null, "in_metro"));
        assertEquals("", resolver.resolve(null, "line"));
        assertEquals("3", resolver.resolve(null, "active_carts"));

        // Nullable trip fields render as empty string
        UUID stationaryRider = UUID.randomUUID();
        snapshot.putTrip(stationaryRider, new TripSnapshot(
                s0.line().id(), "Red_Express", LineMode.LOOP, "Central", "Harbor", null, null, null, 0.4));
        assertEquals("true", resolver.resolve(stationaryRider, "in_metro"));
        assertEquals("", resolver.resolve(stationaryRider, "current_station"));
        assertEquals("", resolver.resolve(stationaryRider, "next_station"));
        assertEquals("", resolver.resolve(stationaryRider, "direction"));
        assertEquals("0.40", resolver.resolve(stationaryRider, "speed"));

        // Unknown line returns empty string (recognized pattern, not null)
        assertEquals("", resolver.resolve(rider, "line_NoSuchLine_stations"));
        assertEquals("", resolver.resolve(rider, "line_NoSuchLine_speed"));
        assertEquals("", resolver.resolve(rider, "line_NoSuchLine_mode"));

        // Unknown / malformed params return null
        assertNull(resolver.resolve(rider, null));
        assertNull(resolver.resolve(rider, ""));
        assertNull(resolver.resolve(rider, "unknown_param"));
        assertNull(resolver.resolve(rider, "line_"));
        assertNull(resolver.resolve(rider, "line__stations"));
        assertNull(resolver.resolve(rider, "line__speed"));
        assertNull(resolver.resolve(rider, "line__mode"));
        assertNull(resolver.resolve(rider, "line_Red_Express_unknown"));
        assertFalse(MetroPlaceholderResolver.documentedPlaceholders().isEmpty());
    }

    @Test
    void asyncThreadsSafelyReadPlaceholdersDuringConcurrentRegistryAndTripUpdates() throws Exception {
        final MetroRegistry registry = new MetroRegistry();
        final Supplier<UUID> ids = idSeq();
        MetroRegistry.PlatformPlaceOutcome init = registry.commit(registry.planCreateOrAttachPlatform(
                "Main", "S0", 0, pos(0, 65, 0), Direction.SOUTH, Direction.EAST,
                PlatformBound.BOTH, CREATOR, 0.4, 2.0, ids)).value();
        final UUID lineId = init.line().id();
        final RegistrySnapshot snapshot = registry.asyncSnapshot();
        final MetroPlaceholderResolver resolver = new MetroPlaceholderResolver(snapshot);
        final UUID rider = UUID.randomUUID();
        final AtomicBoolean running = new AtomicBoolean(true);

        ExecutorService pool = Executors.newFixedThreadPool(4);
        try {
            List<Future<Integer>> readers = new ArrayList<Future<Integer>>();
            for (int t = 0; t < 4; t++) {
                readers.add(pool.submit(new Callable<Integer>() {
                    @Override
                    public Integer call() {
                        int reads = 0;
                        while (running.get() || reads < 500) {
                            String inMetro = resolver.resolve(rider, "in_metro");
                            assertTrue("true".equals(inMetro) || "false".equals(inMetro));
                            assertNotNull(resolver.resolve(rider, "line"));
                            assertNotNull(resolver.resolve(rider, "speed"));
                            assertNotNull(resolver.resolve(rider, "lines_count"));
                            assertNotNull(resolver.resolve(rider, "active_carts"));
                            assertNotNull(resolver.resolve(rider, "line_Main_stations"));
                            assertNotNull(resolver.resolve(rider, "line_Main_speed"));
                            assertNotNull(resolver.resolve(rider, "line_Main_mode"));
                            assertNull(resolver.resolve(rider, "bogus"));
                            reads++;
                            if (reads > 3000) {
                                break;
                            }
                        }
                        return Integer.valueOf(reads);
                    }
                }));
            }

            TripSnapshot trip = new TripSnapshot(
                    lineId, "Main", LineMode.NORMAL, "S0", "S1", "S0", "S1", Direction.EAST, 0.8);
            for (int i = 0; i < 100; i++) {
                double speed = 0.4 + (i % 10) * 0.1;
                LineMode mode = (i % 2 == 0) ? LineMode.NORMAL : LineMode.LOOP;
                registry.commit(registry.planSetLineSpeed(lineId, speed, 2.0));
                registry.commit(registry.planSetLineMode(lineId, mode));
                snapshot.putTrip(rider, trip);
                snapshot.incrementActiveCarts();
                snapshot.removeTrip(rider);
                snapshot.decrementActiveCarts();
            }
            running.set(false);
            for (Future<Integer> future : readers) {
                assertTrue(future.get().intValue() >= 500);
            }
        } finally {
            running.set(false);
            pool.shutdownNow();
        }
    }

    @Test
    void placeholderHookIsolatesMissingPluginAndLinkageErrors() {
        Plugin plugin = mock(Plugin.class);
        PluginManager pm = mock(PluginManager.class);
        MetroRegistry registry = new MetroRegistry();
        List<String> logs = new ArrayList<String>();
        MessageService messages = createMessages(logs);

        // Absent plugin: never touches PlaceholderAPI classes and logs no errors
        when(pm.isPluginEnabled(PlaceholderHook.PLUGIN_NAME)).thenReturn(false);
        PlaceholderHook realHook = new PlaceholderHook(plugin, pm, registry.asyncSnapshot(), messages);
        assertFalse(realHook.sync(configWithPapi(true)));
        assertFalse(realHook.isActive());
        assertTrue(logs.isEmpty());

        // Plugin reported enabled, but PlaceholderAPI jar is absent on test classpath:
        // reflective load throws NoClassDefFoundError -> caught cleanly, hook stays inactive.
        when(pm.isPluginEnabled(PlaceholderHook.PLUGIN_NAME)).thenReturn(true);
        assertFalse(realHook.sync(configWithPapi(true)));
        assertFalse(realHook.isActive());
        assertEquals(1, logs.size());
        assertTrue(logs.get(0).contains("PlaceholderAPI"));
    }

    @Test
    void placeholderHookManagesLifecycleAndConfigToggleCleanly() throws Throwable {
        Plugin plugin = mock(Plugin.class);
        PluginManager pm = mock(PluginManager.class);
        MetroRegistry registry = new MetroRegistry();
        List<String> logs = new ArrayList<String>();
        MessageService messages = createMessages(logs);
        PlaceholderHook.Registration registration = mock(PlaceholderHook.Registration.class);
        PlaceholderHook.RegistrationFactory factory = mock(PlaceholderHook.RegistrationFactory.class);

        when(pm.isPluginEnabled(PlaceholderHook.PLUGIN_NAME)).thenReturn(true);
        when(factory.create(plugin, null)).thenReturn(null);
        PlaceholderHook hook = new PlaceholderHook(plugin, pm, registry.asyncSnapshot(), messages, factory);
        when(factory.create(plugin, hook.resolver())).thenReturn(registration);
        when(registration.register()).thenReturn(true);

        // Disabled in config -> does not register
        assertFalse(hook.sync(configWithPapi(false)));
        assertFalse(hook.isActive());
        verify(factory, never()).create(plugin, hook.resolver());

        // Enabled -> registers once and stays idempotent on repeated sync
        assertTrue(hook.sync(configWithPapi(true)));
        assertTrue(hook.isActive());
        assertTrue(hook.sync(configWithPapi(true)));
        verify(registration, times(1)).register();

        // PluginDisableEvent for another plugin does not unregister
        hook.onPluginDisable("WorldEdit");
        assertTrue(hook.isActive());
        verify(registration, never()).unregister();

        // PluginDisableEvent for PlaceholderAPI unregisters cleanly
        hook.onPluginDisable(PlaceholderHook.PLUGIN_NAME);
        assertFalse(hook.isActive());
        verify(registration, times(1)).unregister();

        // Rejected register() logs warning and remains inactive
        when(registration.register()).thenReturn(false);
        assertFalse(hook.sync(configWithPapi(true)));
        assertFalse(hook.isActive());
    }
}
