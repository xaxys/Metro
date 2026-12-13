package com.github.xaxys.metro.integration.worldedit;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Queue;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.Callable;
import java.util.concurrent.ConcurrentLinkedQueue;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.function.BooleanSupplier;
import java.util.function.Consumer;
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
import com.github.xaxys.metro.model.PlatformBound;
import com.github.xaxys.metro.model.RouterRule;
import com.github.xaxys.metro.state.MetroRegistry;
import com.github.xaxys.metro.state.RegistrySnapshot;
import org.bukkit.plugin.Plugin;
import org.bukkit.plugin.PluginManager;
import org.junit.jupiter.api.Test;

class WorldEditHookTest {

    private static final UUID WORLD = UUID.fromString("00000000-0000-0000-0000-000000000099");
    private static final UUID CREATOR = UUID.fromString("00000000-0000-0000-0000-0000000000cc");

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
                return WorldEditHookTest.class.getClassLoader().getResourceAsStream(path);
            }
        });
        List<LocalizedMessage> issues = new ArrayList<LocalizedMessage>();
        Map<String, Map<String, MessageTemplate>> defaults = loader.loadJarDefaults(issues);
        Logger logger = Logger.getLogger("metro-we-test-" + UUID.randomUUID());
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

    private static IntegrationConfig weConfig(boolean enabled, boolean protect) {
        return new IntegrationConfig(
                true, false, false, true,
                IntegrationConfig.DEFAULT_RESIDENCE_USE_FLAG,
                IntegrationConfig.DEFAULT_RESIDENCE_BUILD_FLAG,
                true, true, true, true, true, true, true, true,
                IntegrationConfig.DEFAULT_COREPROTECT_ACTOR,
                enabled, protect);
    }

    private static MetroRegistry sampleRegistry() {
        MetroRegistry registry = new MetroRegistry();
        Supplier<UUID> ids = idSeq();
        MetroRegistry.PlatformPlaceOutcome p = registry.commit(registry.planCreateOrAttachPlatform(
                "Line1", "Alpha", 0, pos(10, 65, 20), Direction.SOUTH, Direction.EAST,
                PlatformBound.BOTH, CREATOR, 0.4, 2.0, ids)).value();
        registry.commit(registry.planCreateRouter(
                ids.get(), p.line().id(), pos(15, 62, 20), Direction.WEST,
                Arrays.asList(RouterRule.parse("0E"), RouterRule.empty())));
        return registry;
    }

    @Test
    void nonMetroBlocksPassThroughInO1WithZeroScheduledCallbacks() {
        MetroRegistry registry = sampleRegistry();
        RegistrySnapshot snapshot = registry.asyncSnapshot();
        assertTrue(snapshot.isTrackedSignPosition(WORLD, 10, 65, 20));
        assertFalse(snapshot.isTrackedSignPosition(WORLD, 10, 64, 20)); // rail, not sign
        assertTrue(snapshot.isTrackedPosition(WORLD, 10, 64, 20));
        assertTrue(snapshot.isTrackedSignPosition(WORLD, 15, 62, 20));

        final AtomicInteger scheduled = new AtomicInteger();
        final List<Set<BlockPos>> callbacks = new ArrayList<Set<BlockPos>>();
        WorldEditSessionTracker tracker = new WorldEditSessionTracker(
                WORLD,
                false,
                false,
                snapshot,
                task -> {
                    scheduled.incrementAndGet();
                    task.run();
                },
                callbacks::add,
                null);

        for (int x = 100; x < 300; x++) {
            assertTrue(tracker.onSetBlock(x, 65, 20));
        }
        tracker.onCommit();
        assertEquals(0, scheduled.get());
        assertTrue(callbacks.isEmpty());
    }

    @Test
    void touchedMetroBlocksBatchIntoSingleDeferredMainThreadCallback() {
        MetroRegistry registry = sampleRegistry();
        final Queue<Runnable> mainThreadQueue = new ConcurrentLinkedQueue<Runnable>();
        final List<Set<BlockPos>> receivedBatches = new ArrayList<Set<BlockPos>>();

        WorldEditSessionTracker tracker = new WorldEditSessionTracker(
                WORLD,
                false,
                false,
                registry.asyncSnapshot(),
                mainThreadQueue::add,
                receivedBatches::add,
                null);

        // Touch platform sign, platform rail, router sign, and unrelated blocks
        assertTrue(tracker.onSetBlock(10, 65, 20));
        assertTrue(tracker.onSetBlock(10, 64, 20));
        assertTrue(tracker.onSetBlock(15, 62, 20));
        assertTrue(tracker.onSetBlock(50, 65, 50));
        tracker.onCommit();

        // Only ONE deferred main-thread task scheduled for the entire edit
        assertEquals(1, mainThreadQueue.size());
        assertTrue(receivedBatches.isEmpty());

        // Execute main-thread tick
        while (!mainThreadQueue.isEmpty()) {
            mainThreadQueue.poll().run();
        }
        assertEquals(1, receivedBatches.size());
        Set<BlockPos> expected = new HashSet<BlockPos>(Arrays.asList(
                pos(10, 65, 20), pos(10, 64, 20), pos(15, 62, 20)));
        assertEquals(expected, receivedBatches.get(0));

        // Subsequent late edit re-schedules cleanly
        assertTrue(tracker.onSetBlock(10, 65, 20));
        assertEquals(1, mainThreadQueue.size());
        mainThreadQueue.poll().run();
        assertEquals(2, receivedBatches.size());
        assertEquals(new HashSet<BlockPos>(Arrays.asList(pos(10, 65, 20))), receivedBatches.get(1));
    }

    @Test
    void multiTickOrAsyncFaweEditReceivesGuaranteedPostCommitReconcilePass() {
        MetroRegistry registry = sampleRegistry();
        final Queue<Runnable> mainThreadQueue = new ConcurrentLinkedQueue<Runnable>();
        final List<Set<BlockPos>> receivedBatches = new ArrayList<Set<BlockPos>>();

        WorldEditSessionTracker tracker = new WorldEditSessionTracker(
                WORLD,
                false,
                true,
                registry.asyncSnapshot(),
                mainThreadQueue::add,
                receivedBatches::add,
                null);

        // Touch Metro sign and router during buffered/async edit
        assertTrue(tracker.onSetBlock(10, 65, 20));
        assertTrue(tracker.onSetBlock(15, 62, 20));
        assertEquals(1, mainThreadQueue.size());

        // Simulate an early main-thread tick running BEFORE chunk writes finish and onCommit() fires
        mainThreadQueue.poll().run();
        assertEquals(1, receivedBatches.size());
        assertEquals(
                new HashSet<BlockPos>(Arrays.asList(pos(10, 65, 20), pos(15, 62, 20))),
                receivedBatches.get(0));

        // Now FAWE finishes flushing chunks and calls onCommit(): must schedule a post-commit reconcile pass!
        tracker.onCommit();
        assertEquals(1, mainThreadQueue.size());
        mainThreadQueue.poll().run();
        assertEquals(2, receivedBatches.size());
        assertEquals(
                new HashSet<BlockPos>(Arrays.asList(pos(10, 65, 20), pos(15, 62, 20))),
                receivedBatches.get(1));

        // Second onCommit() with no further writes is a no-op
        tracker.onCommit();
        assertTrue(mainThreadQueue.isEmpty());
    }

    @Test
    void failingProtectedNotifierDoesNotAbortWorldEditSession() {
        MetroRegistry registry = sampleRegistry();
        WorldEditSessionTracker tracker = new WorldEditSessionTracker(
                WORLD,
                true,
                false,
                registry.asyncSnapshot(),
                Runnable::run,
                positions -> { },
                () -> {
                    throw new IllegalStateException("plugin.disabled");
                });

        assertFalse(tracker.onSetBlock(10, 65, 20));
        assertFalse(tracker.onSetBlock(15, 62, 20));
    }

    @Test
    void protectModeBlocksMetroSignsWithoutDestroyPermissionAndAllowsWithPermission() {
        MetroRegistry registry = sampleRegistry();
        final Queue<Runnable> mainThreadQueue = new ConcurrentLinkedQueue<Runnable>();
        final List<Set<BlockPos>> receivedBatches = new ArrayList<Set<BlockPos>>();
        final AtomicInteger notifications = new AtomicInteger();

        // Unauthorized actor in protect mode
        WorldEditSessionTracker unauthorized = new WorldEditSessionTracker(
                WORLD,
                true,
                false,
                registry.asyncSnapshot(),
                mainThreadQueue::add,
                receivedBatches::add,
                notifications::incrementAndGet);

        // Platform sign and router sign are BLOCKED; notification fires ONCE (no spam)
        assertFalse(unauthorized.onSetBlock(10, 65, 20));
        assertFalse(unauthorized.onSetBlock(15, 62, 20));
        assertEquals(1, notifications.get());
        assertTrue(mainThreadQueue.isEmpty());

        // Platform rail (not a sign) is allowed and queued for reconciliation
        assertTrue(unauthorized.onSetBlock(10, 64, 20));
        assertEquals(1, mainThreadQueue.size());
        mainThreadQueue.poll().run();
        assertEquals(new HashSet<BlockPos>(Arrays.asList(pos(10, 64, 20))), receivedBatches.get(0));

        // Authorized actor (has metro.destroy) in protect mode can modify signs and triggers reconcile
        receivedBatches.clear();
        notifications.set(0);
        WorldEditSessionTracker authorized = new WorldEditSessionTracker(
                WORLD,
                true,
                true,
                registry.asyncSnapshot(),
                mainThreadQueue::add,
                receivedBatches::add,
                notifications::incrementAndGet);

        assertTrue(authorized.onSetBlock(10, 65, 20));
        assertTrue(authorized.onSetBlock(15, 62, 20));
        assertEquals(0, notifications.get());
        assertEquals(1, mainThreadQueue.size());
        mainThreadQueue.poll().run();
        assertEquals(
                new HashSet<BlockPos>(Arrays.asList(pos(10, 65, 20), pos(15, 62, 20))),
                receivedBatches.get(0));
    }

    @Test
    void sessionTrackerIsThreadSafeUnderConcurrentAsyncFaweWrites() throws Exception {
        MetroRegistry registry = sampleRegistry();
        final Queue<Runnable> mainThreadQueue = new ConcurrentLinkedQueue<Runnable>();
        final Set<BlockPos> allCollected = new HashSet<BlockPos>();

        final WorldEditSessionTracker tracker = new WorldEditSessionTracker(
                WORLD,
                false,
                true,
                registry.asyncSnapshot(),
                mainThreadQueue::add,
                batch -> {
                    synchronized (allCollected) {
                        allCollected.addAll(batch);
                    }
                },
                null);

        ExecutorService pool = Executors.newFixedThreadPool(4);
        try {
            List<Future<Void>> futures = new ArrayList<Future<Void>>();
            for (int t = 0; t < 4; t++) {
                final int worker = t;
                futures.add(pool.submit(new Callable<Void>() {
                    @Override
                    public Void call() {
                        for (int i = 0; i < 200; i++) {
                            tracker.onSetBlock(100 + worker * 100 + i, 65, 20);
                        }
                        if (worker % 2 == 0) {
                            tracker.onSetBlock(10, 65, 20);
                        } else {
                            tracker.onSetBlock(15, 62, 20);
                        }
                        return null;
                    }
                }));
            }
            for (Future<Void> f : futures) {
                f.get();
            }
            tracker.onCommit();
            while (!mainThreadQueue.isEmpty()) {
                mainThreadQueue.poll().run();
            }
            assertEquals(
                    new HashSet<BlockPos>(Arrays.asList(pos(10, 65, 20), pos(15, 62, 20))),
                    allCollected);
        } finally {
            pool.shutdownNow();
        }
    }

    @Test
    void worldEditHookIsolatesMissingPluginLinkageErrorsAndUnregistersCleanly() throws Throwable {
        Plugin plugin = mock(Plugin.class);
        PluginManager pm = mock(PluginManager.class);
        MetroRegistry registry = sampleRegistry();
        List<String> logs = new ArrayList<String>();
        MessageService messages = createMessages(logs);

        // Absent WorldEdit / FAWE -> inactive, zero logs
        WorldEditHook realHook = new WorldEditHook(
                plugin, pm, registry.asyncSnapshot(), messages, Runnable::run, null);
        assertFalse(realHook.sync(weConfig(true, false)));
        assertFalse(realHook.isActive());
        assertTrue(logs.isEmpty());

        // Plugin enabled, but WorldEdit jar absent on test classpath -> catches NoClassDefFoundError cleanly
        when(pm.isPluginEnabled(WorldEditHook.PLUGIN_WORLDEDIT)).thenReturn(true);
        assertFalse(realHook.sync(weConfig(true, false)));
        assertFalse(realHook.isActive());
        assertEquals(1, logs.size());

        // Mock registration lifecycle + live protect toggle + unregister on disable
        final WorldEditHook.Registration registration = mock(WorldEditHook.Registration.class);
        final BooleanSupplier[] capturedProtect = {null};
        WorldEditHook.RegistrationFactory factory = new WorldEditHook.RegistrationFactory() {
            @Override
            public WorldEditHook.Registration create(
                    Plugin p,
                    RegistrySnapshot s,
                    MessageService m,
                    MainThreadScheduler sch,
                    BooleanSupplier protectSupplier,
                    Supplier<Consumer<Set<BlockPos>>> callbackSupplier) {
                capturedProtect[0] = protectSupplier;
                return registration;
            }
        };

        WorldEditHook hook = new WorldEditHook(
                plugin, pm, registry.asyncSnapshot(), messages, Runnable::run, null, factory);
        assertTrue(hook.sync(weConfig(true, false)));
        assertTrue(hook.isActive());
        assertEquals(WorldEditHook.PLUGIN_WORLDEDIT, hook.activePluginName());
        assertFalse(capturedProtect[0].getAsBoolean());
        verify(registration, times(1)).register();

        // Reload toggling protect=true updates live without double-registering
        assertTrue(hook.sync(weConfig(true, true)));
        assertTrue(hook.isProtectMode());
        assertTrue(capturedProtect[0].getAsBoolean());
        verify(registration, times(1)).register();

        // PluginDisableEvent unregisters cleanly
        hook.onPluginDisable(WorldEditHook.PLUGIN_WORLDEDIT);
        assertFalse(hook.isActive());
        assertEquals(null, hook.activePluginName());
        verify(registration, times(1)).unregister();

        // FAWE enable re-registers and reports FastAsyncWorldEdit, disable unregisters
        when(pm.isPluginEnabled(WorldEditHook.PLUGIN_WORLDEDIT)).thenReturn(false);
        when(pm.isPluginEnabled(WorldEditHook.PLUGIN_FAWE)).thenReturn(true);
        hook.onPluginEnable(WorldEditHook.PLUGIN_FAWE, weConfig(true, true));
        assertTrue(hook.isActive());
        assertEquals(WorldEditHook.PLUGIN_FAWE, hook.activePluginName());
        hook.unregister();
        assertFalse(hook.isActive());
        assertEquals(null, hook.activePluginName());
        verify(registration, times(2)).unregister();
    }

    @Test
    void snapshotTracksAndProtectsSignSupportBlocksAndExternalPsdSignsAndFaweOverloadExists() throws Exception {
        MetroRegistry registry = sampleRegistry();
        RegistrySnapshot snapshot = registry.asyncSnapshot();

        // Platform sign at (10, 65, 20) faces SOUTH -> support block at (10, 65, 19)
        // Router sign at (15, 62, 20) faces WEST -> support block at (16, 62, 20)
        assertTrue(snapshot.isTrackedPosition(WORLD, 10, 65, 19));
        assertTrue(snapshot.isTrackedSupportPosition(WORLD, 10, 65, 19));
        assertTrue(snapshot.isTrackedProtectedPosition(WORLD, 10, 65, 19));
        assertTrue(snapshot.isTrackedSupportPosition(WORLD, 16, 62, 20));

        // Publish PSD gate sign at (30, 65, 20) and its support pillar at (30, 65, 19)
        Map<UUID, Set<Long>> psdSigns = new HashMap<UUID, Set<Long>>();
        psdSigns.put(WORLD, Collections.singleton(Long.valueOf(BlockPos.pack(30, 65, 20))));
        Map<UUID, Set<Long>> psdSupports = new HashMap<UUID, Set<Long>>();
        psdSupports.put(WORLD, Collections.singleton(Long.valueOf(BlockPos.pack(30, 65, 19))));
        snapshot.publishExternalPositions(psdSigns, psdSupports);

        assertTrue(snapshot.isTrackedSignPosition(WORLD, 30, 65, 20));
        assertTrue(snapshot.isTrackedSupportPosition(WORLD, 30, 65, 19));

        // Protect mode without metro.destroy blocks BOTH Metro sign supports AND PSD sign + support!
        Queue<Runnable> queue = new ConcurrentLinkedQueue<Runnable>();
        List<Set<BlockPos>> batches = new ArrayList<Set<BlockPos>>();
        WorldEditSessionTracker protectedTracker = new WorldEditSessionTracker(
                WORLD, true, false, snapshot, queue::add, batches::add, null);
        assertFalse(protectedTracker.onSetBlock(10, 65, 19), "Metro sign support must be blocked in protect mode");
        assertFalse(protectedTracker.onSetBlock(16, 62, 20), "Router sign support must be blocked in protect mode");
        assertFalse(protectedTracker.onSetBlock(30, 65, 20), "PSD sign must be blocked in protect mode");
        assertFalse(protectedTracker.onSetBlock(30, 65, 19), "PSD sign support must be blocked in protect mode");
        assertTrue(queue.isEmpty());

        // Authorized actor (metro.destroy) can edit and queues all 4 positions for reconciliation!
        WorldEditSessionTracker authorizedTracker = new WorldEditSessionTracker(
                WORLD, true, true, snapshot, queue::add, batches::add, null);
        assertTrue(authorizedTracker.onSetBlock(10, 65, 19));
        assertTrue(authorizedTracker.onSetBlock(30, 65, 20));
        assertTrue(authorizedTracker.onSetBlock(30, 65, 19));
        authorizedTracker.onCommit();
        while (!queue.isEmpty()) {
            queue.poll().run();
        }
        assertEquals(1, batches.size());
        assertEquals(
                new HashSet<BlockPos>(Arrays.asList(pos(10, 65, 19), pos(30, 65, 20), pos(30, 65, 19))),
                batches.get(0));

        // Verify MetroWorldEditExtent.class bytecode exposes FAWE 2.x 3-int setBlock(int, int, int, BlockStateHolder)
        String resource = "com/github/xaxys/metro/integration/worldedit/MetroWorldEditExtent.class";
        byte[] bytes;
        try (InputStream in = WorldEditHookTest.class.getClassLoader().getResourceAsStream(resource)) {
            assertTrue(in != null, "MetroWorldEditExtent.class must exist");
            ByteArrayOutputStream out = new ByteArrayOutputStream();
            byte[] buf = new byte[4096];
            int n;
            while ((n = in.read(buf)) >= 0) {
                out.write(buf, 0, n);
            }
            bytes = out.toByteArray();
        }
        String ascii = new String(bytes, StandardCharsets.ISO_8859_1);
        assertTrue(ascii.contains("(IIILcom/sk89q/worldedit/world/block/BlockStateHolder;)Z"),
                "MetroWorldEditExtent must declare FAWE 2.x 3-int setBlock(int, int, int, T)");
    }
}
