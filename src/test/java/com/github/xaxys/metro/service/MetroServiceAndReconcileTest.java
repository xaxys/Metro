package com.github.xaxys.metro.service;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import java.io.File;
import java.io.InputStream;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.HashMap;
import java.util.HashSet;
import java.util.IdentityHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.function.Consumer;
import java.util.function.Function;
import java.util.function.Supplier;
import java.util.logging.Handler;
import java.util.logging.Level;
import java.util.logging.LogRecord;
import java.util.logging.Logger;

import org.bukkit.ChatColor;
import org.bukkit.Material;
import org.bukkit.World;
import org.bukkit.block.Block;
import org.bukkit.block.BlockFace;
import org.bukkit.block.Sign;
import org.bukkit.block.data.type.WallSign;
import org.bukkit.entity.Player;
import org.bukkit.event.Event;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import com.github.xaxys.metro.compat.BlockCompat;
import com.github.xaxys.metro.compat.SignAccess;
import com.github.xaxys.metro.config.MetroConfig;
import com.github.xaxys.metro.config.MigrationConfig;
import com.github.xaxys.metro.i18n.CatalogLoader;
import com.github.xaxys.metro.i18n.LocaleCatalog;
import com.github.xaxys.metro.i18n.LocaleResolver;
import com.github.xaxys.metro.i18n.LocalizedMessage;
import com.github.xaxys.metro.i18n.MessageService;
import com.github.xaxys.metro.i18n.MessageTemplate;
import com.github.xaxys.metro.model.BlockPos;
import com.github.xaxys.metro.model.Direction;
import com.github.xaxys.metro.model.LineMode;
import com.github.xaxys.metro.model.MetroLine;
import com.github.xaxys.metro.model.MetroPlatform;
import com.github.xaxys.metro.model.MetroRouter;
import com.github.xaxys.metro.model.MetroStation;
import com.github.xaxys.metro.model.PlatformBound;
import com.github.xaxys.metro.model.RouterRule;
import com.github.xaxys.metro.state.MetroRegistry;
import com.github.xaxys.metro.storage.MetroStorage;
import com.github.xaxys.metro.storage.OpenDoorRecord;
import com.github.xaxys.metro.storage.PersistenceExecutor;
import com.github.xaxys.metro.storage.StorageLogger;
import com.github.xaxys.metro.storage.StorageOp;
import com.github.xaxys.metro.storage.StorageSnapshot;

class MetroServiceAndReconcileTest {

    private static final UUID WORLD_ID = UUID.fromString("00000000-0000-0000-0000-000000000202");
    private static final UUID PLAYER_ID = UUID.fromString("00000000-0000-0000-0000-0000000000aa");

    private MetroRegistry registry;
    private InMemoryStorage storage;
    private PersistenceExecutor persistence;
    private FakeWorld world;
    private SignAccess signAccess;
    private BlockCompat blockCompat;
    private List<String> logs;
    private MessageService messages;
    private MetroConfig config;
    private SignRenderer signRenderer;
    private MetroService service;
    private Player player;
    private List<String> playerMessages;
    private AuditGateway audit;
    private List<UUID> cancelledLines;
    private List<UUID> cancelledStations;
    private List<UUID> cancelledPlatforms;

    @BeforeEach
    void setUp() {
        registry = new MetroRegistry();
        storage = new InMemoryStorage();
        persistence = new PersistenceExecutor(storage, StorageLogger.NOOP);
        world = new FakeWorld(WORLD_ID, "world");
        blockCompat = BlockCompat.createDefault();
        signAccess = world.signAccess();
        logs = new ArrayList<String>();
        messages = createMessages("en_us", logs);
        config = MetroConfig.defaults();
        audit = mock(AuditGateway.class);

        WorldLookup lookup = new WorldLookup() {
            @Override
            public World getWorld(UUID worldId) {
                return WORLD_ID.equals(worldId) ? world.bukkitWorld : null;
            }
        };
        Supplier<MetroConfig> cfgSupplier = new Supplier<MetroConfig>() {
            @Override
            public MetroConfig get() {
                return config;
            }
        };
        final long[] seq = {1L};
        Supplier<UUID> idGen = new Supplier<UUID>() {
            @Override
            public UUID get() {
                return new UUID(0L, seq[0]++);
            }
        };

        signRenderer = new SignRenderer(registry, lookup, signAccess, blockCompat, cfgSupplier, audit);
        service = new MetroService(
                registry, persistence, signRenderer, messages, signAccess, blockCompat, lookup, cfgSupplier, idGen);

        cancelledLines = new ArrayList<UUID>();
        cancelledStations = new ArrayList<UUID>();
        cancelledPlatforms = new ArrayList<UUID>();
        service.setTripCancelHook(new TripCancelHook() {
            @Override
            public void cancelTripsForLine(UUID lineId) {
                cancelledLines.add(lineId);
            }

            @Override
            public void cancelTripsForStation(UUID stationId) {
                cancelledStations.add(stationId);
            }

            @Override
            public void cancelTripsForPlatform(UUID platformId) {
                cancelledPlatforms.add(platformId);
            }
        });

        playerMessages = new ArrayList<String>();
        player = mock(Player.class);
        when(player.getUniqueId()).thenReturn(PLAYER_ID);
        when(player.getName()).thenReturn("Alice");
        when(player.getLocale()).thenReturn("en_us");
        org.mockito.Mockito.doAnswer(inv -> {
            playerMessages.add(inv.getArgument(0));
            return null;
        }).when(player).sendMessage(any(String.class));
    }

    @AfterEach
    void tearDown() throws Exception {
        persistence.shutdownAndClose(5000L);
    }

    @Test
    void createAttachShiftRouterAndEmitUserAndLogReports() throws Exception {
        BlockPos pA1 = pos(0, 65, 0);
        BlockPos pA2 = pos(0, 65, 2);
        BlockPos pB1 = pos(10, 65, 0);
        BlockPos pMid = pos(5, 65, 0);
        BlockPos rPos = pos(3, 63, 0);

        world.placeSignWithRail(pA1, BlockFace.SOUTH);
        world.placeSignWithRail(pA2, BlockFace.NORTH);
        world.placeSignWithRail(pB1, BlockFace.SOUTH);
        world.placeSignWithRail(pMid, BlockFace.SOUTH);
        world.placeSignOnly(rPos, BlockFace.WEST);

        // 1. Create first station with clamped index 5 -> 0
        OperationReport r1 = service.createOrAttachPlatform(
                player, pA1, Direction.SOUTH, "Red", Integer.valueOf(5), Direction.EAST, PlatformBound.FORWARD, "Alpha");
        assertTrue(r1.success());
        assertEquals("service.station.created", r1.summaryKey());
        assertEquals(1, r1.notices().size());
        assertEquals("service.station.index-clamped", r1.notices().get(0).key());
        assertEquals(PLAYER_ID, registry.lineByName("Red").creatorUuid());
        assertTrue(world.isWaxed(pA1));
        assertTrue(world.lines(pA1)[2].contains("Arrival Only"));
        // Report emitted both to player and console log
        assertEquals(2, playerMessages.size());
        assertTrue(logs.stream().anyMatch(l -> l.contains("[Alice]") && l.contains("Alpha")));

        // 2. Attach opposite-bound platform P2 to existing Alpha with different index -> existing-index-kept warning
        playerMessages.clear();
        OperationReport r2 = service.createOrAttachPlatform(
                player, pA2, Direction.NORTH, "Red", Integer.valueOf(9), Direction.WEST, PlatformBound.BACKWARD, "Alpha");
        assertTrue(r2.success());
        assertEquals("service.platform.attached", r2.summaryKey());
        assertEquals("service.platform.existing-index-kept", r2.notices().get(0).key());
        assertEquals(1, registry.stationCount());
        assertEquals(2, registry.platformCount());

        // 3. Append station Beta with index omitted -> index 1, activates Alpha P1 automatically!
        OperationReport r3 = service.createOrAttachPlatform(
                player, pB1, Direction.SOUTH, "Red", null, Direction.WEST, PlatformBound.BACKWARD, "Beta");
        assertTrue(r3.success());
        assertEquals("service.station.appended-info", r3.notices().get(0).key());
        assertTrue(world.lines(pA1)[2].contains("Beta"));
        assertTrue(world.lines(pB1)[2].contains("Alpha"));

        // 4. Create router targeting 1E
        OperationReport rRouter = service.createRouter(
                player, rPos, Direction.WEST, "Red", RouterRule.parse("1E"), RouterRule.matchAll(Direction.NORTH));
        assertTrue(rRouter.success());
        assertEquals("service.router.created", rRouter.summaryKey());
        assertTrue(world.lines(rPos)[2].contains("1E"));
        assertTrue(world.lines(rPos)[3].contains("[*]N"));

        // 5. Insert Mid at index 1 -> Beta shifts to #2, router shifts 1E -> 2E, signs re-rendered!
        OperationReport rMid = service.createOrAttachPlatform(
                player, pMid, Direction.SOUTH, "Red", Integer.valueOf(1), Direction.EAST, PlatformBound.BOTH, "Mid");
        assertTrue(rMid.success());
        assertEquals(2, registry.stationByName(registry.lineByName("Red").id(), "Beta").index());
        assertTrue(world.lines(pB1)[1].contains("[2-]"));
        assertTrue(world.lines(rPos)[2].contains("2E"));

        // Verify persistence flushed cleanly and matches registry
        persistence.flush();
        assertEquals(1, storage.lines.size());
        assertEquals(3, storage.stations.size());
        assertEquals(4, storage.platforms.size());
        assertEquals(1, storage.routers.size());
    }

    @Test
    void rejectsMissingRailAndDuplicatePositionWithoutMutatingState() {
        BlockPos noRail = pos(0, 65, 0);
        world.placeSignOnly(noRail, BlockFace.SOUTH);
        OperationReport failRail = service.createOrAttachPlatform(
                player, noRail, Direction.SOUTH, "Blue", Integer.valueOf(0), Direction.EAST, PlatformBound.BOTH, "Start");
        assertFalse(failRail.success());
        assertEquals("service.sign.no-rail-below", failRail.summaryKey());
        assertEquals(0, registry.lineCount());

        world.placeSignWithRail(noRail, BlockFace.SOUTH);
        assertTrue(service.createOrAttachPlatform(
                player, noRail, Direction.SOUTH, "Blue", Integer.valueOf(0), Direction.EAST, PlatformBound.BOTH, "Start").success());

        OperationReport dup = service.createOrAttachPlatform(
                player, noRail, Direction.SOUTH, "Blue", Integer.valueOf(1), Direction.EAST, PlatformBound.BOTH, "Other");
        assertFalse(dup.success());
        assertEquals("service.sign.duplicate-position", dup.summaryKey());
        assertEquals(1, registry.stationCount());
    }

    @Test
    void cyclesPerPlatformDestinationAndRejectsArrivalOnly() throws Exception {
        BlockPos p0 = pos(0, 65, 0);
        BlockPos p1 = pos(10, 65, 0);
        BlockPos p2 = pos(20, 65, 0);
        world.placeSignWithRail(p0, BlockFace.SOUTH);
        world.placeSignWithRail(p1, BlockFace.SOUTH);
        world.placeSignWithRail(p2, BlockFace.SOUTH);

        service.createOrAttachPlatform(player, p0, Direction.SOUTH, "L1", 0, Direction.EAST, PlatformBound.FORWARD, "A");
        service.createOrAttachPlatform(player, p1, Direction.SOUTH, "L1", 1, Direction.EAST, PlatformBound.FORWARD, "B");
        service.createOrAttachPlatform(player, p2, Direction.SOUTH, "L1", 2, Direction.EAST, PlatformBound.FORWARD, "C");

        // p0 starts on B, cycling advances to C and updates sign
        assertTrue(world.lines(p0)[2].contains("B"));
        OperationReport cycle1 = service.cycleDestination(player, p0);
        assertTrue(cycle1.success());
        assertEquals("runtime.platform.destination-selected", cycle1.summaryKey());
        assertTrue(world.lines(p0)[2].contains("C"));

        // p2 is FORWARD terminus -> arrival-only
        persistence.flush();
        int batchesBefore = storage.applyCalls;
        OperationReport arrivalErr = service.cycleDestination(player, p2);
        assertFalse(arrivalErr.success());
        assertEquals("runtime.platform.arrival-only", arrivalErr.summaryKey());
        persistence.flush();
        assertEquals(batchesBefore, storage.applyCalls);
    }

    @Test
    void removePlatformRefusesLastOnCommandButCascadesEmptyLineOnPhysicalBreak() throws Exception {
        BlockPos p0a = pos(0, 65, 0);
        BlockPos p0b = pos(0, 65, 2);
        BlockPos rPos = pos(5, 63, 0);
        world.placeSignWithRail(p0a, BlockFace.SOUTH);
        world.placeSignWithRail(p0b, BlockFace.NORTH);
        world.placeSignOnly(rPos, BlockFace.WEST);

        service.createOrAttachPlatform(player, p0a, Direction.SOUTH, "Solo", 0, Direction.EAST, PlatformBound.FORWARD, "Hub");
        service.createOrAttachPlatform(player, p0b, Direction.NORTH, "Solo", 0, Direction.WEST, PlatformBound.BACKWARD, "Hub");
        service.createRouter(player, rPos, Direction.WEST, "Solo", RouterRule.parse("0E"), RouterRule.empty());

        UUID lineId = registry.lineByName("Solo").id();
        UUID p0bId = registry.platformAtSign(p0b).id();

        // Command removes P2 cleanly, clears and unwaxes sign while keeping block
        OperationReport rmP2 = service.removePlatform(player, "Solo", "Hub", "P2", false, true);
        assertTrue(rmP2.success());
        assertEquals("command.remove.platform-done", rmP2.summaryKey());
        assertEquals(1, rmP2.clearedSigns());
        assertArrayEquals(new String[] {"", "", "", ""}, world.lines(p0b));
        assertFalse(world.isWaxed(p0b));
        assertTrue(cancelledPlatforms.contains(p0bId));

        // Command REFUSES to remove last platform P1
        OperationReport refused = service.removePlatform(player, "Solo", "Hub", "P1", false, false);
        assertFalse(refused.success());
        assertEquals("command.remove.last-platform-refused", refused.summaryKey());
        assertEquals(1, registry.lineCount());

        // Physical break of last platform removes station AND auto-deletes empty line + cascade router!
        OperationReport broken = service.removePlatformByPos(player, p0a);
        assertTrue(broken.success());
        assertEquals("service.destroy.station-removed", broken.summaryKey());
        assertEquals(1, broken.notices().size());
        assertEquals("service.destroy.line-removed", broken.notices().get(0).key());
        assertEquals(0, registry.lineCount());
        assertEquals(0, registry.stationCount());
        assertEquals(0, registry.platformCount());
        assertEquals(0, registry.routerCount());
        assertTrue(cancelledLines.contains(lineId));
        // Cascade-deleted router sign was cleared and unwaxed!
        assertArrayEquals(new String[] {"", "", "", ""}, world.lines(rPos));
        assertFalse(world.isWaxed(rPos));

        persistence.flush();
        assertTrue(storage.lines.isEmpty());
        assertTrue(storage.routers.isEmpty());
    }

    @Test
    void removeStationSupportsHashIndexShiftsRoutersAndDeletesEmptyLine() throws Exception {
        BlockPos p0 = pos(0, 65, 0);
        BlockPos p1 = pos(10, 65, 0);
        BlockPos rPos = pos(4, 63, 0);
        world.placeSignWithRail(p0, BlockFace.SOUTH);
        world.placeSignWithRail(p1, BlockFace.SOUTH);
        world.placeSignOnly(rPos, BlockFace.WEST);

        service.createOrAttachPlatform(player, p0, Direction.SOUTH, "Green", 0, Direction.EAST, PlatformBound.BOTH, "Central Square");
        service.createOrAttachPlatform(player, p1, Direction.SOUTH, "Green", 1, Direction.EAST, PlatformBound.BOTH, "East End");
        service.createRouter(player, rPos, Direction.WEST, "Green", RouterRule.parse("1E"), RouterRule.empty());

        // Remove #0 ("Central Square") -> East End becomes #0, router rule shifts 1E -> 0E, p0 cleared
        OperationReport rm0 = service.removeStation(player, "Green", "#0", true);
        assertTrue(rm0.success());
        assertEquals("command.remove.station-done", rm0.summaryKey());
        assertArrayEquals(new String[] {"", "", "", ""}, world.lines(p0));
        assertTrue(world.lines(p1)[1].contains("[0]"));
        assertTrue(world.lines(p1)[2].contains("Arrival Only"));
        assertTrue(world.lines(rPos)[2].contains("0E"));

        // Remove last station "East End" -> auto-deletes empty line + cascade-deletes router R1
        OperationReport rmLast = service.removeStation(player, "Green", "East End", true);
        assertTrue(rmLast.success());
        assertEquals("command.remove.station-and-line-done", rmLast.summaryKey());
        assertEquals(0, registry.lineCount());
        assertEquals(0, registry.routerCount());
        assertArrayEquals(new String[] {"", "", "", ""}, world.lines(p1));
        assertArrayEquals(new String[] {"", "", "", ""}, world.lines(rPos));
    }

    @Test
    void removeLineClearsLoadedAndCommandLoadedSignsAndInvokesLineCanceller() throws Exception {
        BlockPos p0 = pos(0, 65, 0);
        BlockPos pFar = pos(320, 65, 0);
        world.placeSignWithRail(p0, BlockFace.SOUTH);
        world.placeSignWithRail(pFar, BlockFace.SOUTH);
        service.createOrAttachPlatform(player, p0, Direction.SOUTH, "Yellow", 0, Direction.EAST, PlatformBound.BOTH, "A");
        service.createOrAttachPlatform(player, pFar, Direction.SOUTH, "Yellow", 1, Direction.EAST, PlatformBound.BOTH, "B");

        // Mark far chunk unloaded: command removeLine uses allowChunkLoad=true so it loads and clears it
        world.setChunkLoaded(pFar.chunkX(), pFar.chunkZ(), false);

        final List<UUID> consumerCancelled = new ArrayList<UUID>();
        service.setLineTripCanceller(new Consumer<UUID>() {
            @Override
            public void accept(UUID lineId) {
                consumerCancelled.add(lineId);
            }
        });
        UUID lineId = registry.lineByName("Yellow").id();

        playerMessages.clear();
        OperationReport report = service.removeLine(player, "Yellow", true);
        assertTrue(report.success());
        assertEquals("command.remove.line-done", report.summaryKey());
        assertEquals(2, report.clearedSigns());
        assertEquals(Collections.singletonList(lineId), consumerCancelled);
        assertArrayEquals(new String[] {"", "", "", ""}, world.lines(p0));
        assertArrayEquals(new String[] {"", "", "", ""}, world.lines(pFar));
        // Verbose details sent to player (summary + 2 cleared sign details)
        assertTrue(playerMessages.size() >= 3);
    }

    @Test
    void setLineSpeedAndModeReconcilesDestinationsAndRerendersSigns() throws Exception {
        BlockPos p0 = pos(0, 65, 0);
        BlockPos p1 = pos(10, 65, 0);
        world.placeSignWithRail(p0, BlockFace.SOUTH);
        world.placeSignWithRail(p1, BlockFace.SOUTH);
        service.createOrAttachPlatform(player, p0, Direction.SOUTH, "LoopLine", 0, Direction.EAST, PlatformBound.FORWARD, "A");
        service.createOrAttachPlatform(player, p1, Direction.SOUTH, "LoopLine", 1, Direction.EAST, PlatformBound.FORWARD, "B");

        // Initially NORMAL: p1 (index 1, FORWARD) is arrival-only
        assertTrue(world.lines(p1)[2].contains("Arrival Only"));

        // Reject invalid speeds
        assertFalse(service.setLineSpeed(player, "LoopLine", 0.05).success());
        assertFalse(service.setLineSpeed(player, "LoopLine", 5.0).success());
        assertFalse(service.setLineSpeed(player, "LoopLine", Double.NaN).success());
        assertTrue(service.setLineSpeed(player, "LoopLine", 1.25).success());
        assertEquals(1.25, registry.lineByName("LoopLine").speed(), 0.0001);

        // Switch mode NORMAL -> LOOP: p1 activates pointing back to A and its sign re-renders!
        OperationReport modeRes = service.setLineMode(player, "LoopLine", LineMode.LOOP);
        assertTrue(modeRes.success());
        assertEquals(LineMode.LOOP, registry.lineByName("LoopLine").mode());
        assertTrue(world.lines(p1)[2].contains("A"));

        // Switch mode LOOP -> ONEWAY: p1 becomes arrival-only again
        assertTrue(service.setLineMode(player, "LoopLine", LineMode.ONEWAY).success());
        assertTrue(world.lines(p1)[2].contains("Arrival Only"));
    }

    @Test
    void updateLineNonDestructivelyResolvesNullFacingAndReportsMissingSignsAndRails() throws Exception {
        // Seed registry directly with a legacy migrated platform (signFacing == null) and a broken sign
        UUID lineId = UUID.randomUUID();
        UUID s0Id = UUID.randomUUID();
        UUID s1Id = UUID.randomUUID();
        BlockPos legacyPos = pos(2, 65, 2);
        BlockPos missingPos = pos(6, 65, 2);
        MetroLine line = new MetroLine(lineId, "Legacy", LineMode.NORMAL, 0.4, null);
        MetroStation s0 = new MetroStation(s0Id, lineId, 0, "OldStart");
        MetroStation s1 = new MetroStation(s1Id, lineId, 1, "OldEnd");
        MetroPlatform p0 = new MetroPlatform(
                UUID.randomUUID(), s0Id, 1, legacyPos, null, Direction.EAST, PlatformBound.BOTH, s1Id);
        MetroPlatform p1 = new MetroPlatform(
                UUID.randomUUID(), s1Id, 1, missingPos, Direction.SOUTH, Direction.EAST, PlatformBound.BOTH, s0Id);
        registry.replaceAll(
                Collections.singletonList(line),
                Arrays.asList(s0, s1),
                Arrays.asList(p0, p1),
                Collections.<MetroRouter>emptyList());

        // legacyPos has a wall sign facing EAST, but NO rail underneath!
        world.placeSignOnly(legacyPos, BlockFace.EAST);
        // missingPos has STONE instead of a sign
        world.setBlockType(missingPos, Material.STONE);

        OperationReport report = service.updateLine(player, "Legacy", true);
        assertTrue(report.success());
        assertEquals("command.update.line-done", report.summaryKey());
        assertEquals(1, report.updatedSigns());
        assertEquals(1, report.missingSigns());
        // Facing resolved lazily and persisted!
        assertEquals(Direction.EAST, registry.platform(p0.id()).signFacing());
        assertTrue(world.lines(legacyPos)[2].contains("OldEnd"));
        // NON-DESTRUCTIVE: missingPos record is STILL in registry, and block was NOT replaced!
        assertNotNull(registry.platform(p1.id()));
        verify(world.blockAt(missingPos), never()).setType(any(Material.class));
        // Details include facing resolved, missing rail, and missing sign
        assertTrue(report.details().stream().anyMatch(d -> d.key().equals("service.reconcile.detail-facing-resolved")));
        assertTrue(report.details().stream().anyMatch(d -> d.key().equals("service.reconcile.detail-rail-missing")));
        assertTrue(report.details().stream().anyMatch(d -> d.key().equals("service.reconcile.detail-sign-missing")));
    }

    @Test
    void reconcileDestroyedPositionsRemovesDestroyedSignsAndPreservesIntactOnesWithoutLoadingChunks() {
        BlockPos p0 = pos(0, 65, 0);
        BlockPos p1 = pos(10, 65, 0);
        BlockPos pFar = pos(320, 65, 0);
        BlockPos rPos = pos(4, 63, 0);
        world.placeSignWithRail(p0, BlockFace.SOUTH);
        world.placeSignWithRail(p1, BlockFace.SOUTH);
        world.placeSignWithRail(pFar, BlockFace.SOUTH);
        world.placeSignOnly(rPos, BlockFace.WEST);

        service.createOrAttachPlatform(player, p0, Direction.SOUTH, "WE", 0, Direction.EAST, PlatformBound.BOTH, "S0");
        service.createOrAttachPlatform(player, p1, Direction.SOUTH, "WE", 1, Direction.EAST, PlatformBound.BOTH, "S1");
        service.createOrAttachPlatform(player, pFar, Direction.SOUTH, "WE", 2, Direction.EAST, PlatformBound.BOTH, "S2");
        service.createRouter(player, rPos, Direction.WEST, "WE", RouterRule.parse("1-2E"), RouterRule.empty());

        // Simulate WorldEdit wiping p0 to AIR and blanking p1's sign text (still a sign!) while pFar chunk is unloaded
        world.setBlockType(p0, Material.AIR);
        world.setLines(p1, new String[] {"", "", "", ""});
        world.setChunkLoaded(pFar.chunkX(), pFar.chunkZ(), false);
        org.mockito.Mockito.clearInvocations(world.bukkitWorld);

        Set<BlockPos> touched = new LinkedHashSet<BlockPos>(Arrays.asList(p0, p1, pFar));
        OperationReport report = service.reconcileDestroyedPositions("#worldedit", touched, true);
        assertTrue(report.success());
        assertEquals("service.reconcile.summary", report.summaryKey());
        assertEquals(1, report.missingSigns()); // p0 removed
        assertEquals(1, report.skippedSigns()); // pFar skipped without loading!
        assertNull(registry.platformAtSign(p0));
        assertNotNull(registry.platformAtSign(p1));
        assertNotNull(registry.platformAtSign(pFar));
        // S1 shifted from #1 -> #0 and p1 re-rendered; router shifted 1-2E -> 0-1E!
        assertEquals(0, registry.stationByName(registry.lineByName("WE").id(), "S1").index());
        assertTrue(world.lines(p1)[1].contains("[0]"));
        assertTrue(world.lines(rPos)[2].contains("0-1E"));
        // Unloaded far chunk was NEVER touched
        verify(world.bukkitWorld, never()).getBlockAt(pFar.x(), pFar.y(), pFar.z());
    }

    @Test
    void reconcileDestroyedPositionsAutoDeletesEmptyLineAndClearsSurvivingRouterSigns() throws Exception {
        BlockPos p0 = pos(0, 65, 0);
        BlockPos rPos = pos(6, 63, 0);
        world.placeSignWithRail(p0, BlockFace.SOUTH);
        world.placeSignOnly(rPos, BlockFace.WEST);

        service.createOrAttachPlatform(player, p0, Direction.SOUTH, "Doomed", 0, Direction.EAST, PlatformBound.BOTH, "Only");
        service.createRouter(player, rPos, Direction.WEST, "Doomed", RouterRule.parse("0E"), RouterRule.empty());
        UUID lineId = registry.lineByName("Doomed").id();

        // Simulate WorldEdit wiping the only station sign while router sign remains intact elsewhere
        world.setBlockType(p0, Material.AIR);

        OperationReport report = service.reconcileDestroyedPositions(player, Collections.singleton(p0));
        assertTrue(report.success());
        assertEquals(1, report.missingSigns());
        assertEquals(1, report.clearedRouters());
        assertEquals(0, registry.lineCount());
        assertEquals(0, registry.routerCount());
        assertTrue(cancelledLines.contains(lineId));
        assertArrayEquals(new String[] {"", "", "", ""}, world.lines(rPos));
        assertFalse(world.isWaxed(rPos));
        assertTrue(report.details().stream().anyMatch(d -> d.key().equals("service.reconcile.detail-sign-cleared")));

        persistence.flush();
        assertTrue(storage.lines.isEmpty());
        assertTrue(storage.routers.isEmpty());
    }

    @Test
    void reconcileDestroyedPositionsDoesNotDoubleCountUnloadedCascadeRouterAndRecordsPass3Details() {
        BlockPos p0 = pos(0, 65, 0);
        BlockPos rLoaded = pos(6, 63, 0);
        BlockPos rUnloaded = pos(320, 63, 0);
        world.placeSignWithRail(p0, BlockFace.SOUTH);
        world.placeSignOnly(rLoaded, BlockFace.WEST);
        world.placeSignOnly(rUnloaded, BlockFace.EAST);

        service.createOrAttachPlatform(player, p0, Direction.SOUTH, "CascLine", 0, Direction.EAST, PlatformBound.BOTH, "Solo");
        service.createRouter(player, rLoaded, Direction.WEST, "CascLine", RouterRule.parse("0E"), RouterRule.empty());
        service.createRouter(player, rUnloaded, Direction.EAST, "CascLine", RouterRule.parse("0W"), RouterRule.empty());

        // Destroy the only station and mark rUnloaded chunk unloaded while BOTH p0 and rUnloaded are in positions
        world.setBlockType(p0, Material.AIR);
        world.setChunkLoaded(rUnloaded.chunkX(), rUnloaded.chunkZ(), false);
        org.mockito.Mockito.clearInvocations(world.bukkitWorld);

        Set<BlockPos> touched = new LinkedHashSet<BlockPos>(Arrays.asList(p0, rUnloaded));
        OperationReport report = service.reconcileDestroyedPositions("#worldedit", touched, true);
        assertTrue(report.success());
        assertEquals(1, report.missingSigns());
        assertEquals(1, report.clearedRouters());
        assertEquals(1, report.skippedRouters()); // counted once, NOT double-counted in Pass 3!
        assertEquals(Integer.valueOf(1), report.summaryArgs()[2]); // 1 missing removed
        assertTrue(report.details().stream().anyMatch(d -> d.key().equals("service.reconcile.detail-sign-missing")));
        assertTrue(report.details().stream().anyMatch(d -> d.key().equals("service.reconcile.detail-sign-skipped")));
        assertTrue(report.details().stream().anyMatch(d -> d.key().equals("service.reconcile.detail-sign-cleared")));
        verify(world.bukkitWorld, never()).getBlockAt(rUnloaded.x(), rUnloaded.y(), rUnloaded.z());

        // Also test Pass 3 recording missing surviving shifted sign without inflating summary removed count
        BlockPos s0Pos = pos(10, 65, 10);
        BlockPos s1Pos = pos(20, 65, 10);
        world.placeSignWithRail(s0Pos, BlockFace.SOUTH);
        world.placeSignWithRail(s1Pos, BlockFace.SOUTH);
        service.createOrAttachPlatform(player, s0Pos, Direction.SOUTH, "ShiftLine", 0, Direction.EAST, PlatformBound.BOTH, "A");
        service.createOrAttachPlatform(player, s1Pos, Direction.SOUTH, "ShiftLine", 1, Direction.EAST, PlatformBound.BOTH, "B");
        world.setBlockType(s0Pos, Material.AIR);
        world.setBlockType(s1Pos, Material.STONE); // untouched by positions, but missing when Pass 3 refreshes it

        OperationReport shiftRep = service.reconcileDestroyedPositions("#worldedit", Collections.singleton(s0Pos), true);
        assertTrue(shiftRep.success());
        assertEquals(Integer.valueOf(1), shiftRep.summaryArgs()[2]); // only s0 removed
        assertEquals(2, shiftRep.missingSigns()); // s0 removed + s1 missing on Pass 3 refresh
        assertEquals(2L, shiftRep.details().stream()
                .filter(d -> d.key().equals("service.reconcile.detail-sign-missing")).count());
    }

    @Test
    void reconcileChunkUsesFastIndexFixesLegacyFacingAndNeverLoadsNeighbors() throws Exception {
        UUID lineId = UUID.randomUUID();
        UUID s0Id = UUID.randomUUID();
        UUID s1Id = UUID.randomUUID();
        BlockPos chunk0Pos = pos(4, 65, 4);      // chunk (0, 0)
        BlockPos neighborPos = pos(20, 65, 4);   // chunk (1, 0)
        MetroLine line = new MetroLine(lineId, "ChunkLine", LineMode.NORMAL, 0.4, null);
        MetroStation s0 = new MetroStation(s0Id, lineId, 0, "Home");
        MetroStation s1 = new MetroStation(s1Id, lineId, 1, "Away");
        MetroPlatform p0 = new MetroPlatform(
                UUID.randomUUID(), s0Id, 1, chunk0Pos, null, Direction.EAST, PlatformBound.BOTH, s1Id);
        MetroPlatform p1 = new MetroPlatform(
                UUID.randomUUID(), s1Id, 1, neighborPos, Direction.SOUTH, Direction.EAST, PlatformBound.BOTH, s0Id);
        registry.replaceAll(
                Collections.singletonList(line),
                Arrays.asList(s0, s1),
                Arrays.asList(p0, p1),
                Collections.<MetroRouter>emptyList());

        world.placeSignOnly(chunk0Pos, BlockFace.WEST);
        world.placeSignOnly(neighborPos, BlockFace.SOUTH);
        world.setChunkLoaded(1, 0, false);

        // Empty chunk -> O(1) silent no-op
        logs.clear();
        OperationReport emptyRes = service.reconcileChunk(WORLD_ID, 5, 5);
        assertEquals(OperationReport.empty(), emptyRes);
        assertTrue(logs.isEmpty());

        // Chunk (0, 0) -> resolves legacy facing & renders sign without touching chunk (1, 0)
        OperationReport fixed = service.reconcileChunk(WORLD_ID, 0, 0);
        assertTrue(fixed.success());
        assertEquals("log.service.chunk-reconciled", fixed.summaryKey());
        assertEquals(Direction.WEST, registry.platform(p0.id()).signFacing());
        assertTrue(world.lines(chunk0Pos)[2].contains("Away"));
        verify(world.bukkitWorld, never()).getBlockAt(neighborPos.x(), neighborPos.y(), neighborPos.z());

        // Second chunk load when already clean -> silent no-op (no console spam!)
        logs.clear();
        OperationReport clean = service.reconcileChunk(WORLD_ID, 0, 0);
        assertEquals(OperationReport.empty(), clean);
        assertTrue(logs.isEmpty());
    }

    @Test
    void adoptsLegacyRouterOnlyWhenEnabledAndSupportsDefaultProtectionGatewayProbe() {
        BlockPos p0 = pos(0, 65, 0);
        BlockPos rPos = pos(6, 63, 0);
        world.placeSignWithRail(p0, BlockFace.SOUTH);
        world.placeSignOnly(rPos, BlockFace.NORTH);
        world.setLines(rPos, new String[] {"[Metro:router]", "AdoptLine", "0E", ""});

        service.createOrAttachPlatform(player, p0, Direction.SOUTH, "AdoptLine", 0, Direction.EAST, PlatformBound.BOTH, "A");

        // Disabled by default
        assertFalse(service.tryAdoptLegacyRouter(world.blockAt(rPos)).isPresent());

        // Enable adopt-legacy-routers in config
        config = new MetroConfig(
                config.debug(), config.locale(), config.storage(), config.cart(), config.sign(),
                config.disabledWorlds(), new MigrationConfig(true, true),
                config.integration(), config.fare(), config.psd());
        Optional<MetroRouter> adoptedRaw = service.tryAdoptLegacyRouter(world.blockAt(rPos));
        assertTrue(adoptedRaw.isPresent());
        assertEquals("R1", adoptedRaw.get().tag());

        UUID adoptLineId = registry.lineByName("AdoptLine").id();
        String coloredTitle = ChatColor.translateAlternateColorCodes('&', "&a[&3&lMetro&a]");

        // Rendered v1.5.1 bold router sign
        BlockPos rV15 = pos(8, 63, 0);
        world.placeSignOnly(rV15, BlockFace.EAST);
        world.setLines(rV15, new String[] {
                coloredTitle,
                "AdoptLine",
                ChatColor.translateAlternateColorCodes('&', "&l0-2E"),
                ChatColor.translateAlternateColorCodes('&', "&l[*]N")
        });
        Optional<MetroRouter> adoptedV15 = service.tryAdoptLegacyRouter(world.blockAt(rV15));
        assertTrue(adoptedV15.isPresent());
        assertEquals(RouterRule.parse("0-2E"), adoptedV15.get().rule(0));
        assertEquals(RouterRule.matchAll(Direction.NORTH), adoptedV15.get().rule(1));

        // Rendered v1.4.4 router sign (no line name, 2 rules on L1-L2, L3 empty)
        BlockPos rV14 = pos(10, 63, 0);
        world.placeSignOnly(rV14, BlockFace.SOUTH);
        world.setLines(rV14, new String[] {coloredTitle, "0,2E", "[*]W", ""});
        // Without contextLineId -> cannot infer line
        assertFalse(service.tryAdoptLegacyRouter(world.blockAt(rV14)).isPresent());
        // With contextLineId -> adopted onto AdoptLine!
        Optional<MetroRouter> adoptedV14 = service.tryAdoptLegacyRouter(world.blockAt(rV14), adoptLineId);
        assertTrue(adoptedV14.isPresent());
        assertEquals(adoptLineId, adoptedV14.get().lineId());
        assertEquals(RouterRule.parse("0,2E"), adoptedV14.get().rule(0));
        assertEquals(RouterRule.matchAll(Direction.WEST), adoptedV14.get().rule(1));

        // Rendered v1.4.4 sign with 3 non-empty rules -> rejected rather than dropping rule 3
        BlockPos rV14Three = pos(12, 63, 0);
        world.placeSignOnly(rV14Three, BlockFace.SOUTH);
        world.setLines(rV14Three, new String[] {coloredTitle, "0E", "1W", "2N"});
        assertFalse(service.tryAdoptLegacyRouter(world.blockAt(rV14Three), adoptLineId).isPresent());

        // Reject rendered non-router [Metro] station sign and blank-rule sign
        BlockPos fakeStation = pos(14, 65, 0);
        world.placeSignOnly(fakeStation, BlockFace.SOUTH);
        world.setLines(fakeStation, new String[] {
                coloredTitle,
                ChatColor.translateAlternateColorCodes('&', "AdoptLine &7[0]"),
                ChatColor.translateAlternateColorCodes('&', "&8> &5B &8<"),
                "A"
        });
        assertFalse(service.tryAdoptLegacyRouter(world.blockAt(fakeStation), adoptLineId).isPresent());

        BlockPos blankRules = pos(16, 63, 0);
        world.placeSignOnly(blankRules, BlockFace.WEST);
        world.setLines(blankRules, new String[] {coloredTitle, "AdoptLine", "", ""});
        assertFalse(service.tryAdoptLegacyRouter(world.blockAt(blankRules), adoptLineId).isPresent());

        // ProtectionGateway default contract
        assertFalse(ProtectionGateway.ALLOW_ALL.isSyntheticProbe(mock(Event.class)));
        assertTrue(ProtectionGateway.ALLOW_ALL.allows(player, ProtectionGateway.Action.CREATE, null));
        assertTrue(ProtectionGateway.ALLOW_ALL.canEnter(player, null));
    }

    @Test
    void removeRouterByCommandAndByPosition() {
        BlockPos p0 = pos(0, 65, 0);
        BlockPos r1 = pos(4, 63, 0);
        BlockPos r2 = pos(6, 63, 0);
        world.placeSignWithRail(p0, BlockFace.SOUTH);
        world.placeSignOnly(r1, BlockFace.WEST);
        world.placeSignOnly(r2, BlockFace.EAST);
        service.createOrAttachPlatform(player, p0, Direction.SOUTH, "RLine", 0, Direction.EAST, PlatformBound.BOTH, "A");
        service.createRouter(player, r1, Direction.WEST, "RLine", RouterRule.parse("0E"), RouterRule.empty());
        service.createRouter(player, r2, Direction.EAST, "RLine", RouterRule.parse("0W"), RouterRule.empty());

        // Command remove R1 clears sign
        OperationReport rm1 = service.removeRouter(player, "RLine", "R1", true);
        assertTrue(rm1.success());
        assertEquals(1, rm1.clearedRouters());
        assertArrayEquals(new String[] {"", "", "", ""}, world.lines(r1));

        // Physical break remove R2
        OperationReport rm2 = service.removeRouterByPos(player, r2);
        assertTrue(rm2.success());
        assertEquals("service.destroy.router-removed", rm2.summaryKey());
        assertEquals(0, registry.routerCount());

        // Invalid router tag fails cleanly
        OperationReport badTag = service.removeRouter(player, "RLine", "X9", false);
        assertFalse(badTag.success());
        assertEquals("common.invalid-router-tag", badTag.summaryKey());
    }

    private static BlockPos pos(int x, int y, int z) {
        return new BlockPos(WORLD_ID, x, y, z);
    }

    private static MessageService createMessages(String defaultLocale, final List<String> sink) {
        CatalogLoader loader = new CatalogLoader(new File("unused"), new Function<String, InputStream>() {
            @Override
            public InputStream apply(String path) {
                return MetroServiceAndReconcileTest.class.getClassLoader().getResourceAsStream(path);
            }
        });
        List<LocalizedMessage> issues = new ArrayList<LocalizedMessage>();
        Map<String, Map<String, MessageTemplate>> defaults = loader.loadJarDefaults(issues);
        Logger logger = Logger.getLogger("metro-service-test-" + UUID.randomUUID());
        logger.setUseParentHandlers(false);
        logger.setLevel(Level.ALL);
        logger.addHandler(new Handler() {
            @Override
            public void publish(LogRecord record) {
                sink.add(record.getLevel().getName() + ":" + record.getMessage());
            }

            @Override
            public void flush() {
            }

            @Override
            public void close() {
            }
        });
        return new MessageService(LocaleCatalog.of(defaults), defaultLocale, new LocaleResolver(), logger);
    }

    /**
     * Lightweight fake Bukkit world for deterministic main-thread unit testing without static Bukkit mocks.
     */
    private static final class FakeWorld {
        final UUID worldId;
        final World bukkitWorld;
        final Map<BlockPos, Block> blocks = new HashMap<BlockPos, Block>();
        final Map<BlockPos, SignState> signStates = new HashMap<BlockPos, SignState>();
        final Map<Sign, SignState> bySign = new IdentityHashMap<Sign, SignState>();
        final Set<Long> unloadedChunks = new HashSet<Long>();

        FakeWorld(UUID worldId, String name) {
            this.worldId = worldId;
            this.bukkitWorld = mock(World.class);
            when(bukkitWorld.getUID()).thenReturn(worldId);
            when(bukkitWorld.getName()).thenReturn(name);
            when(bukkitWorld.isChunkLoaded(org.mockito.ArgumentMatchers.anyInt(), org.mockito.ArgumentMatchers.anyInt()))
                    .thenAnswer(inv -> {
                        int cx = inv.getArgument(0);
                        int cz = inv.getArgument(1);
                        return !unloadedChunks.contains(Long.valueOf(BlockPos.chunkKey(cx, cz)));
                    });
            when(bukkitWorld.getBlockAt(
                    org.mockito.ArgumentMatchers.anyInt(),
                    org.mockito.ArgumentMatchers.anyInt(),
                    org.mockito.ArgumentMatchers.anyInt()))
                    .thenAnswer(inv -> {
                        int x = inv.getArgument(0);
                        int y = inv.getArgument(1);
                        int z = inv.getArgument(2);
                        BlockPos p = new BlockPos(worldId, x, y, z);
                        Block b = blocks.get(p);
                        if (b == null) {
                            b = createSimpleBlock(p, Material.AIR);
                            blocks.put(p, b);
                        }
                        return b;
                    });
        }

        void setChunkLoaded(int cx, int cz, boolean loaded) {
            long key = BlockPos.chunkKey(cx, cz);
            if (loaded) {
                unloadedChunks.remove(Long.valueOf(key));
            } else {
                unloadedChunks.add(Long.valueOf(key));
            }
        }

        void placeSignWithRail(BlockPos signPos, BlockFace facing) {
            placeSignOnly(signPos, facing);
            setBlockType(signPos.down(1), Material.RAIL);
        }

        void placeSignOnly(BlockPos signPos, BlockFace facing) {
            Block block = mock(Block.class);
            WallSign data = mock(WallSign.class);
            Sign sign = mock(Sign.class);
            when(block.getWorld()).thenReturn(bukkitWorld);
            when(block.getX()).thenReturn(signPos.x());
            when(block.getY()).thenReturn(signPos.y());
            when(block.getZ()).thenReturn(signPos.z());
            when(block.getType()).thenReturn(Material.WALL_SIGN);
            when(block.getBlockData()).thenReturn(data);
            when(data.getFacing()).thenReturn(facing);
            when(block.getState()).thenReturn(sign);

            SignState state = new SignState();
            blocks.put(signPos, block);
            signStates.put(signPos, state);
            bySign.put(sign, state);
        }

        void setBlockType(BlockPos pos, Material material) {
            blocks.put(pos, createSimpleBlock(pos, material));
            signStates.remove(pos);
        }

        Block blockAt(BlockPos pos) {
            return blocks.get(pos);
        }

        String[] lines(BlockPos pos) {
            SignState state = signStates.get(pos);
            return state == null ? null : state.lines.clone();
        }

        void setLines(BlockPos pos, String[] newLines) {
            SignState state = signStates.get(pos);
            if (state != null) {
                System.arraycopy(newLines, 0, state.lines, 0, 4);
            }
        }

        boolean isWaxed(BlockPos pos) {
            SignState state = signStates.get(pos);
            return state != null && state.waxed;
        }

        private Block createSimpleBlock(BlockPos pos, Material material) {
            Block block = mock(Block.class);
            when(block.getWorld()).thenReturn(bukkitWorld);
            when(block.getX()).thenReturn(pos.x());
            when(block.getY()).thenReturn(pos.y());
            when(block.getZ()).thenReturn(pos.z());
            when(block.getType()).thenReturn(material);
            return block;
        }

        SignAccess signAccess() {
            return new SignAccess() {
                @Override
                public String[] getFrontLines(Sign sign) {
                    SignState s = bySign.get(sign);
                    return s != null ? s.lines.clone() : new String[] {"", "", "", ""};
                }

                @Override
                public String getFrontLine(Sign sign, int index) {
                    return getFrontLines(sign)[index];
                }

                @Override
                public void setFrontLine(Sign sign, int index, String line) {
                    SignState s = bySign.get(sign);
                    if (s != null) {
                        s.lines[index] = line == null ? "" : line;
                    }
                }

                @Override
                public boolean isWaxed(Sign sign) {
                    SignState s = bySign.get(sign);
                    return s != null && s.waxed;
                }

                @Override
                public void setWaxed(Sign sign, boolean waxed) {
                    SignState s = bySign.get(sign);
                    if (s != null) {
                        s.waxed = waxed;
                    }
                }

                @Override
                public boolean supportsWaxing() {
                    return true;
                }

                @Override
                public Side getEditedSide(org.bukkit.event.block.SignChangeEvent event) {
                    return Side.FRONT;
                }

                @Override
                public Optional<org.bukkit.event.Listener> registerSignOpenProtector(
                        org.bukkit.plugin.Plugin plugin,
                        java.util.function.Predicate<Block> protectedSign) {
                    return Optional.empty();
                }
            };
        }

        private static final class SignState {
            final String[] lines = new String[] {"", "", "", ""};
            boolean waxed;
        }
    }

    /**
     * Thread-safe in-memory {@link MetroStorage} test double verifying atomic batch persistence.
     */
    private static final class InMemoryStorage implements MetroStorage {
        final Map<UUID, MetroLine> lines = new HashMap<UUID, MetroLine>();
        final Map<UUID, MetroStation> stations = new HashMap<UUID, MetroStation>();
        final Map<UUID, MetroPlatform> platforms = new HashMap<UUID, MetroPlatform>();
        final Map<UUID, MetroRouter> routers = new HashMap<UUID, MetroRouter>();
        final Map<BlockPos, OpenDoorRecord> doors = new HashMap<BlockPos, OpenDoorRecord>();
        final Map<String, String> meta = new HashMap<String, String>();
        volatile int applyCalls;

        @Override
        public String backendName() {
            return "memory";
        }

        @Override
        public synchronized StorageSnapshot loadAll() {
            return new StorageSnapshot(
                    lines.values(), stations.values(), platforms.values(), routers.values(), doors.values(), meta);
        }

        @Override
        public synchronized void apply(List<StorageOp> ops) {
            applyCalls++;
            for (StorageOp op : ops) {
                switch (op.kind()) {
                    case PUT_LINE:
                        lines.put(op.line().id(), op.line());
                        break;
                    case DELETE_LINE:
                        lines.remove(op.entityId());
                        break;
                    case PUT_STATION:
                        stations.put(op.station().id(), op.station());
                        break;
                    case DELETE_STATION:
                        stations.remove(op.entityId());
                        break;
                    case PUT_PLATFORM:
                        platforms.put(op.platform().id(), op.platform());
                        break;
                    case DELETE_PLATFORM:
                        platforms.remove(op.entityId());
                        break;
                    case PUT_ROUTER:
                        routers.put(op.router().id(), op.router());
                        break;
                    case DELETE_ROUTER:
                        routers.remove(op.entityId());
                        break;
                    case PUT_OPEN_DOOR:
                        doors.put(op.openDoor().pos(), op.openDoor());
                        break;
                    case DELETE_OPEN_DOOR:
                        doors.remove(op.doorPos());
                        break;
                    case PUT_META:
                        meta.put(op.metaKey(), op.metaValue());
                        break;
                    case DELETE_META:
                        meta.remove(op.metaKey());
                        break;
                    default:
                        break;
                }
            }
        }

        @Override
        public Map<String, String> diagnostics() {
            return Collections.singletonMap("backend", "memory");
        }

        @Override
        public void close() {
        }
    }
}
