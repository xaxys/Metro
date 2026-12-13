package com.github.xaxys.metro.storage;

import com.github.xaxys.metro.config.StorageConfig;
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
import com.github.xaxys.metro.state.MutationResult;
import com.github.xaxys.metro.storage.bitcask.BitcaskMetroStorage;
import com.github.xaxys.metro.storage.bitcask.BitcaskOptions;
import com.github.xaxys.metro.storage.codec.RecordCodecRegistry;
import com.github.xaxys.metro.storage.sqlite.SqliteBootstrap;
import com.github.xaxys.metro.storage.sqlite.SqliteDriverProbe;
import com.github.xaxys.metro.storage.sqlite.SqliteMetroStorage;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;

import java.math.BigDecimal;
import java.nio.file.Path;
import java.util.Arrays;
import java.util.Collections;
import java.util.LinkedHashSet;
import java.util.Set;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Shared contract test suite executed against SQLite WAL, Bitcask (builtin codec), and Bitcask
 * (Bubbler codec).
 */
class MetroStorageContractTest {

    enum BackendKind {
        SQLITE,
        BITCASK_BUILTIN,
        BITCASK_BUBBLER
    }

    @TempDir
    Path tempDir;

    private MetroStorage openBackend(BackendKind kind, Path dir) throws StorageException {
        if (kind == BackendKind.SQLITE) {
            return SqliteMetroStorage.open(
                    dir.resolve("metro.db"),
                    StorageConfig.SqliteSyncMode.NORMAL,
                    SqliteBootstrap.BUSY_TIMEOUT_MILLIS,
                    SqliteDriverProbe.DEFAULT,
                    StorageLogger.NOOP);
        }
        StorageConfig.BitcaskCodec codec = kind == BackendKind.BITCASK_BUBBLER
                ? StorageConfig.BitcaskCodec.BUBBLER
                : StorageConfig.BitcaskCodec.BUILTIN;
        return BitcaskMetroStorage.open(
                dir.resolve("metro.wal"),
                BitcaskOptions.defaults(),
                RecordCodecRegistry.forConfig(codec),
                StorageLogger.NOOP);
    }

    @ParameterizedTest
    @EnumSource(BackendKind.class)
    void putUpdateDeleteAndReloadPreservesAllEntitiesWithoutCascadeDataLoss(BackendKind kind)
            throws StorageException {
        Path dir = tempDir.resolve(kind.name());
        UUID worldId = UUID.randomUUID();
        UUID creator = UUID.randomUUID();

        MetroLine line1 = new MetroLine(UUID.randomUUID(), "RedLine", LineMode.NORMAL, 0.4d, creator);
        MetroLine line2 = new MetroLine(UUID.randomUUID(), "BlueLoop", LineMode.LOOP, 0.8d, null);
        MetroStation st0 = new MetroStation(UUID.randomUUID(), line1.id(), 0, "North Gate");
        MetroStation st1 = new MetroStation(UUID.randomUUID(), line1.id(), 1, "Central Hub");
        MetroPlatform p1 = new MetroPlatform(
                UUID.randomUUID(), st0.id(), 1, new BlockPos(worldId, 10, 64, 20),
                Direction.SOUTH, Direction.EAST, PlatformBound.FORWARD, st1.id());
        MetroPlatform p2 = new MetroPlatform(
                UUID.randomUUID(), st1.id(), 1, new BlockPos(worldId, 50, 64, 20),
                null, Direction.WEST, PlatformBound.BOTH, null);
        MetroRouter r1 = new MetroRouter(
                UUID.randomUUID(), line1.id(), 1, new BlockPos(worldId, 30, 62, 20),
                Direction.WEST, RouterRule.parse("0,2-5,9-N"), RouterRule.parse("[*]AE"));
        OpenDoorRecord door = new OpenDoorRecord(
                new BlockPos(worldId, 10, 65, 22), "minecraft:glass_pane[north=true]", 123456789L);

        try (MetroStorage storage = openBackend(kind, dir)) {
            assertTrue(storage.loadAll().isEmpty());

            // Put parent and children in reverse order in one batch to verify deferred FK / atomicity.
            storage.apply(Arrays.asList(
                    StorageOp.putPlatform(p1),
                    StorageOp.putPlatform(p2),
                    StorageOp.putRouter(r1),
                    StorageOp.putStation(st0),
                    StorageOp.putStation(st1),
                    StorageOp.putLine(line1),
                    StorageOp.putLine(line2),
                    StorageOp.putOpenDoor(door),
                    StorageOp.putMeta("last_check", "ok")));

            // Updating line and station MUST NOT wipe child platforms/routers via ON DELETE CASCADE.
            MetroLine updatedLine1 = line1.withSpeed(1.5d).withMode(LineMode.ONEWAY);
            MetroStation updatedSt0 = st0.withName("North Terminal");
            MetroPlatform updatedP2 = p2.withSignFacing(Direction.NORTH).withSelectedDestStationId(st0.id());
            storage.apply(Arrays.asList(
                    StorageOp.putLine(updatedLine1),
                    StorageOp.putStation(updatedSt0),
                    StorageOp.putPlatform(updatedP2)));

            // Delete line2, door, and meta key.
            storage.apply(Arrays.asList(
                    StorageOp.deleteLine(line2.id()),
                    StorageOp.deleteOpenDoor(door.pos()),
                    StorageOp.deleteMeta("last_check"),
                    StorageOp.putMeta("version_note", "v2")));
        }

        // Reload from disk in a fresh storage instance.
        try (MetroStorage reopened = openBackend(kind, dir)) {
            StorageSnapshot snap = reopened.loadAll();
            assertFalse(snap.isEmpty());
            assertEquals(1, snap.lines().size());
            assertEquals("RedLine", snap.lines().get(0).name());
            assertEquals(1.5d, snap.lines().get(0).speed());
            assertEquals(LineMode.ONEWAY, snap.lines().get(0).mode());
            assertEquals(creator, snap.lines().get(0).creatorUuid());

            assertEquals(2, snap.stations().size());
            assertEquals("North Terminal", snap.stations().get(0).name());
            assertEquals("Central Hub", snap.stations().get(1).name());

            assertEquals(2, snap.platforms().size());
            assertEquals(1, snap.routers().size());
            assertEquals(r1, snap.routers().get(0));
            assertTrue(snap.openDoors().isEmpty());
            assertEquals(Collections.singletonMap("version_note", "v2"), snap.meta());

            // Loaded snapshot must reconstruct MetroRegistry cleanly.
            MetroRegistry registry = MetroRegistry.fromSnapshot(
                    snap.lines(), snap.stations(), snap.platforms(), snap.routers());
            assertEquals(1, registry.lineCount());
            assertEquals(2, registry.stationCount());
            assertEquals(2, registry.platformCount());
            assertEquals(1, registry.routerCount());
        }
    }

    @ParameterizedTest
    @EnumSource(BackendKind.class)
    void persistsRegistryDeltaEndToEndIncludingEmptyLineCascadeDelete(BackendKind kind)
            throws StorageException {
        Path dir = tempDir.resolve(kind.name() + "-delta");
        UUID worldId = UUID.randomUUID();
        UUID creator = UUID.randomUUID();

        MetroRegistry registry = new MetroRegistry();
        try (MetroStorage storage = openBackend(kind, dir)) {
            MutationResult<MetroRegistry.PlatformPlaceOutcome> created =
                    registry.planCreateOrAttachPlatform(
                            "LineA", "Alpha", null,
                            new BlockPos(worldId, 0, 64, 0),
                            Direction.NORTH, Direction.EAST, PlatformBound.BOTH,
                            creator, MetroLine.DEFAULT_SPEED, MetroLine.DEFAULT_MAX_SPEED,
                            UUID::randomUUID);
            registry.commit(created);
            storage.apply(StorageOp.fromDelta(created.delta()));

            MutationResult<MetroRouter> routerRes = registry.planCreateRouter(
                    UUID.randomUUID(),
                    created.value().line().id(),
                    new BlockPos(worldId, 5, 62, 0),
                    Direction.WEST,
                    Arrays.asList(RouterRule.parse("0E"), RouterRule.empty()));
            registry.commit(routerRes);
            storage.apply(StorageOp.fromDelta(routerRes.delta()));

            // Removing the only station deletes the line and cascades the router in one delta.
            MetroStation onlyStation = created.value().station();
            MutationResult<MetroRegistry.StationRemoveOutcome> removed =
                    registry.planRemoveStation(onlyStation.id());
            registry.commit(removed);
            storage.apply(StorageOp.fromDelta(removed.delta()));
        }

        try (MetroStorage reopened = openBackend(kind, dir)) {
            StorageSnapshot snap = reopened.loadAll();
            assertTrue(snap.isEmpty());
        }
    }

    @ParameterizedTest
    @EnumSource(BackendKind.class)
    void batchAtomicityLeavesPreviousStateIntactWhenOpFails(BackendKind kind) throws StorageException {
        Path dir = tempDir.resolve(kind.name() + "-atomic");
        MetroLine goodLine = new MetroLine(UUID.randomUUID(), "Committed", LineMode.NORMAL, 0.4d, null);
        MetroLine uncommittedLine = new MetroLine(UUID.randomUUID(), "RolledBack", LineMode.LOOP, 0.6d, null);

        try (MetroStorage storage = openBackend(kind, dir)) {
            storage.apply(Collections.singletonList(StorageOp.putLine(goodLine)));

            if (kind == BackendKind.SQLITE) {
                // Violate FK constraint on second op in the batch; first op must roll back.
                MetroStation orphan = new MetroStation(UUID.randomUUID(), UUID.randomUUID(), 0, "Orphan");
                assertThrows(StorageException.class, () -> storage.apply(Arrays.asList(
                        StorageOp.putLine(uncommittedLine),
                        StorageOp.putStation(orphan))));
            } else {
                // Null element inside the batch fails before writing to WAL; first op must not be written.
                assertThrows(NullPointerException.class, () -> storage.apply(Arrays.asList(
                        StorageOp.putLine(uncommittedLine),
                        null)));
            }
        }

        try (MetroStorage reopened = openBackend(kind, dir)) {
            StorageSnapshot snap = reopened.loadAll();
            assertEquals(Collections.singletonList(goodLine), snap.lines());
            assertTrue(snap.stations().isEmpty());
        }
    }

    @Test
    void rejectsReservedSchemaVersionMetaKey() {
        assertThrows(IllegalArgumentException.class, () -> StorageOp.putMeta("schema_version", "99"));
        assertThrows(IllegalArgumentException.class, () -> StorageOp.deleteMeta("schema_version"));
    }

    @Test
    void bitcaskReadsRecordsWrittenByBothBuiltinAndBubblerCodecsAcrossCompaction() throws StorageException {
        Path wal = tempDir.resolve("mixed-codec.wal");
        MetroLine lineBuiltin = new MetroLine(UUID.randomUUID(), "LineBuiltin", LineMode.NORMAL, 0.5d, null);
        MetroLine lineBubbler = new MetroLine(UUID.randomUUID(), "LineBubbler", LineMode.LOOP, 1.0d, UUID.randomUUID());

        try (BitcaskMetroStorage s1 = BitcaskMetroStorage.open(
                wal,
                BitcaskOptions.defaults(),
                RecordCodecRegistry.forConfig(StorageConfig.BitcaskCodec.BUILTIN),
                StorageLogger.NOOP)) {
            s1.apply(Collections.singletonList(StorageOp.putLine(lineBuiltin)));
        }

        try (BitcaskMetroStorage s2 = BitcaskMetroStorage.open(
                wal,
                BitcaskOptions.defaults(),
                RecordCodecRegistry.forConfig(StorageConfig.BitcaskCodec.BUBBLER),
                StorageLogger.NOOP)) {
            assertEquals(Collections.singletonList(lineBuiltin), s2.loadAll().lines());
            s2.apply(Collections.singletonList(StorageOp.putLine(lineBubbler)));
            s2.store().compact();
        } catch (java.io.IOException e) {
            throw new StorageException("storage.error.wal-write", e);
        }

        try (BitcaskMetroStorage s3 = BitcaskMetroStorage.open(
                wal,
                BitcaskOptions.defaults(),
                RecordCodecRegistry.forConfig(StorageConfig.BitcaskCodec.BUILTIN),
                StorageLogger.NOOP)) {
            StorageSnapshot snap = s3.loadAll();
            assertEquals(2, snap.lines().size());
            assertTrue(snap.lines().contains(lineBuiltin));
            assertTrue(snap.lines().contains(lineBubbler));
        }
    }

    @ParameterizedTest
    @EnumSource(BackendKind.class)
    void roundTripsLineFranchiseFieldsAcrossAllStorageBackends(BackendKind kind) throws StorageException {
        Path dir = tempDir.resolve(kind.name() + "-franchise");
        UUID owner = UUID.randomUUID();
        UUID mgr1 = UUID.randomUUID();
        UUID mgr2 = UUID.randomUUID();
        Set<UUID> managers = new LinkedHashSet<UUID>(Arrays.asList(mgr1, mgr2));

        MetroLine franchiseLine = new MetroLine(
                UUID.randomUUID(), "FranchiseExpress", LineMode.LOOP, 1.2d,
                owner, managers, new BigDecimal("7.50"), false);
        MetroLine freePublicPlayerLine = new MetroLine(
                UUID.randomUUID(), "FreeShuttle", LineMode.NORMAL, 0.4d,
                owner, Collections.<UUID>emptySet(), BigDecimal.ZERO, true);
        MetroLine privateConsoleLine = new MetroLine(
                UUID.randomUUID(), "PrivateServer", LineMode.ONEWAY, 0.6d,
                null, Collections.singleton(mgr1), null, false);

        try (MetroStorage storage = openBackend(kind, dir)) {
            storage.apply(Arrays.asList(
                    StorageOp.putLine(franchiseLine),
                    StorageOp.putLine(freePublicPlayerLine),
                    StorageOp.putLine(privateConsoleLine)));
        }

        try (MetroStorage reopened = openBackend(kind, dir)) {
            StorageSnapshot snap = reopened.loadAll();
            assertEquals(3, snap.lines().size());
            assertTrue(snap.lines().contains(franchiseLine));
            assertTrue(snap.lines().contains(freePublicPlayerLine));
            assertTrue(snap.lines().contains(privateConsoleLine));

            // Update managers/fare/public flag and verify clear round-trip
            MetroLine cleared = franchiseLine
                    .withRemovedManager(mgr1)
                    .withFareOverride(null)
                    .withPublicLine(true);
            reopened.apply(Collections.singletonList(StorageOp.putLine(cleared)));
        }

        try (MetroStorage reopenedAgain = openBackend(kind, dir)) {
            MetroLine reloaded = reopenedAgain.loadAll().lines().stream()
                    .filter(l -> l.id().equals(franchiseLine.id()))
                    .findFirst()
                    .orElseThrow(AssertionError::new);
            assertEquals(Collections.singleton(mgr2), reloaded.managers());
            assertEquals(null, reloaded.fareOverride());
            assertTrue(reloaded.publicLine());
        }
    }
}
