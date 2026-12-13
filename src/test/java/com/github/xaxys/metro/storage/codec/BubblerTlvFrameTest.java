package com.github.xaxys.metro.storage.codec;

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
import com.github.xaxys.metro.storage.OpenDoorRecord;
import com.github.xaxys.metro.storage.StorageException;
import com.github.xaxys.metro.storage.StorageLogger;
import com.github.xaxys.metro.storage.StorageOp;
import com.github.xaxys.metro.storage.StorageSnapshot;
import com.github.xaxys.metro.storage.bitcask.BitcaskMetroStorage;
import com.github.xaxys.metro.storage.bitcask.BitcaskOptions;
import com.github.xaxys.metro.storage.bitcask.BitcaskStore;
import com.github.xaxys.metro.storage.bitcask.Mutation;
import com.github.xaxys.metro.storage.codec.bubbler.BbExtHeader;
import com.github.xaxys.metro.storage.codec.bubbler.BbLine;
import com.github.xaxys.metro.storage.codec.bubbler.BbMeta;
import com.github.xaxys.metro.storage.codec.bubbler.BbOpenDoor;
import com.github.xaxys.metro.storage.codec.bubbler.BbPlatform;
import com.github.xaxys.metro.storage.codec.bubbler.BbRecordHeader;
import com.github.xaxys.metro.storage.codec.bubbler.BbRouter;
import com.github.xaxys.metro.storage.codec.bubbler.BbStation;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.IOException;
import java.math.BigDecimal;
import java.nio.charset.StandardCharsets;
import java.nio.file.Path;
import java.util.Arrays;
import java.util.Collections;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;
import java.util.SortedMap;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class BubblerTlvFrameTest {

    @TempDir
    Path tempDir;

    private final BubblerRecordCodec codec = new BubblerRecordCodec();

    @Test
    void generatedHeaderStructsHaveExpectedFixedSizesAndWireLayout() throws StorageException {
        assertFalse(BbRecordHeader.dynamic());
        assertEquals(12, BbRecordHeader.size());
        assertEquals(12, BubblerTlvFrame.RECORD_HEADER_SIZE);

        assertFalse(BbExtHeader.dynamic());
        assertEquals(6, BbExtHeader.size());
        assertEquals(6, BubblerTlvFrame.EXT_HEADER_SIZE);

        assertEquals(BubblerRecordCodec.SCHEMA_VERSION_TLV, codec.schemaVersion());
        assertEquals(2, codec.schemaVersion());

        MetroLine line = new MetroLine(UUID.randomUUID(), "Express-1", LineMode.LOOP, 1.2d, UUID.randomUUID());
        byte[] encoded = codec.encodeLine(line);

        assertEquals(BubblerRecordCodec.CODEC_ID, encoded[0]);
        assertEquals(BubblerRecordCodec.SCHEMA_VERSION_TLV, encoded[1]);

        BbRecordHeader header = new BbRecordHeader();
        assertEquals(12, header.decode(encoded, RecordCodec.HEADER_SIZE));
        assertEquals(BubblerTlvFrame.MAGIC, header.getMagic());
        assertEquals(BubblerTlvFrame.ENTITY_LINE, header.getEntityType());
        assertEquals(BubblerTlvFrame.BASE_VERSION_V1, header.getBaseVersion());
        assertEquals(0, header.getFlags());
        assertEquals(0, header.getExtCount());
        assertEquals(0, header.getReserved());
        assertEquals(encoded.length - BubblerTlvFrame.MIN_FRAME_SIZE, header.getBaseLen());

        BbLine base = new BbLine();
        assertEquals(header.getBaseLen(), base.decode(encoded, BubblerTlvFrame.MIN_FRAME_SIZE));
        assertEquals("Express-1", base.getName());
    }

    @Test
    void roundTripsAllEntityTypesUnderSchemaVersion2() throws StorageException {
        UUID worldId = UUID.randomUUID();
        UUID lineId = UUID.randomUUID();
        UUID creatorId = UUID.randomUUID();
        UUID stationId = UUID.randomUUID();
        UUID destStationId = UUID.randomUUID();

        MetroLine line = new MetroLine(lineId, "Central", LineMode.NORMAL, 0.75d, creatorId);
        byte[] lineBytes = codec.encodeLine(line);
        assertFramedHeader(lineBytes, BubblerTlvFrame.ENTITY_LINE, 0);
        assertEquals(line, codec.decodeLine(lineBytes));

        MetroStation station = new MetroStation(stationId, lineId, 3, "West Gate \u897F\u95E8");
        byte[] stationBytes = codec.encodeStation(station);
        assertFramedHeader(stationBytes, BubblerTlvFrame.ENTITY_STATION, 0);
        assertEquals(station, codec.decodeStation(stationBytes));

        MetroPlatform platform = new MetroPlatform(
                UUID.randomUUID(),
                stationId,
                2,
                new BlockPos(worldId, -100, 64, 250),
                Direction.NORTH,
                Direction.EAST,
                PlatformBound.BACKWARD,
                destStationId);
        byte[] platformBytes = codec.encodePlatform(platform);
        assertFramedHeader(platformBytes, BubblerTlvFrame.ENTITY_PLATFORM, 0);
        assertEquals(platform, codec.decodePlatform(platformBytes));

        MetroRouter router = new MetroRouter(
                UUID.randomUUID(),
                lineId,
                5,
                new BlockPos(worldId, 12, 70, -34),
                Direction.SOUTH,
                RouterRule.parse("0,2-5,9-N"),
                RouterRule.parse("[*]W"));
        byte[] routerBytes = codec.encodeRouter(router);
        assertFramedHeader(routerBytes, BubblerTlvFrame.ENTITY_ROUTER, 0);
        assertEquals(router, codec.decodeRouter(routerBytes));

        OpenDoorRecord door = new OpenDoorRecord(
                new BlockPos(worldId, 1, 65, 2),
                "minecraft:iron_bars[east=true,west=true]",
                1735689600999L);
        byte[] doorBytes = codec.encodeOpenDoor(door);
        assertFramedHeader(doorBytes, BubblerTlvFrame.ENTITY_OPEN_DOOR, 0);
        assertEquals(door, codec.decodeOpenDoor(doorBytes));

        byte[] metaBytes = codec.encodeMeta("schema-tlv-ready");
        assertFramedHeader(metaBytes, BubblerTlvFrame.ENTITY_META, 0);
        assertEquals("schema-tlv-ready", codec.decodeMeta(metaBytes));
    }

    @Test
    void forwardCompatSkipsUnknownExtensionsAndPreservesKnownFields() throws StorageException {
        UUID worldId = UUID.randomUUID();
        UUID lineId = UUID.randomUUID();
        UUID creatorId = UUID.randomUUID();
        UUID stationId = UUID.randomUUID();

        byte[] arbitrary = new byte[] {0x00, 0x01, (byte) 0xFE, (byte) 0xFF, 0x42, 0x00, 0x7F};
        BbMeta nestedStruct = new BbMeta();
        nestedStruct.setMetaValue("franchise-ext-payload");

        List<TlvExtension> extensions = Arrays.asList(
                TlvExtension.of(100, nestedStruct.encode()),
                TlvExtension.of(999, arbitrary),
                TlvExtension.of(0, new byte[0]),
                TlvExtension.of(32768, new byte[] {0x11, 0x22, 0x33}),
                TlvExtension.of(65535, "max-uint16-ext".getBytes(StandardCharsets.UTF_8)));

        MetroLine line = new MetroLine(lineId, "FranchiseLine", LineMode.ONEWAY, 1.5d, creatorId);
        byte[] framedLine = codec.encodeLine(line, extensions);
        assertFramedHeader(framedLine, BubblerTlvFrame.ENTITY_LINE, 5);
        assertEquals(line, codec.decodeLine(framedLine));

        // Inspect decoded frame extensions directly, including nested Bubbler struct decoding.
        BubblerTlvFrame decodedFrame = BubblerTlvFrame.decode(framedLine, BubblerTlvFrame.ENTITY_LINE);
        assertEquals(5, decodedFrame.extensionCount());
        assertTrue(decodedFrame.hasExtension(100));
        assertTrue(decodedFrame.hasExtension(999));
        assertTrue(decodedFrame.hasExtension(0));
        assertTrue(decodedFrame.hasExtension(32768));
        assertTrue(decodedFrame.hasExtension(65535));
        assertFalse(decodedFrame.hasExtension(42));
        assertNull(decodedFrame.findExtension(42));
        assertNull(decodedFrame.findExtensionPayload(42));
        assertNull(BubblerTlvFrame.findExtension(null, 100));
        assertNotNull(BubblerTlvFrame.findExtension(decodedFrame, 100));

        BbMeta decodedNested = new BbMeta();
        decodedFrame.findExtension(100).decodePayload(decodedNested::decodeSize, decodedNested::decode);
        assertEquals("franchise-ext-payload", decodedNested.getMetaValue());
        assertArrayEquals(arbitrary, decodedFrame.findExtensionPayload(999));
        assertEquals(0, decodedFrame.findExtension(0).payloadLength());
        assertArrayEquals(new byte[] {0x11, 0x22, 0x33}, decodedFrame.findExtensionPayload(32768));
        assertArrayEquals(
                "max-uint16-ext".getBytes(StandardCharsets.UTF_8),
                decodedFrame.findExtensionPayload(65535));

        // Inject unknown extId=999 into every other entity type via BubblerTlvFrame.withAddedExtension.
        TlvExtension unknownExt = TlvExtension.of(999, arbitrary);

        MetroStation station = new MetroStation(stationId, lineId, 0, "Alpha");
        byte[] stationWithExt = BubblerTlvFrame.decode(codec.encodeStation(station), BubblerTlvFrame.ENTITY_STATION)
                .withAddedExtension(unknownExt)
                .encode();
        assertEquals(station, codec.decodeStation(stationWithExt));

        MetroPlatform platform = new MetroPlatform(
                UUID.randomUUID(), stationId, 1, new BlockPos(worldId, 10, 64, 20),
                Direction.WEST, Direction.SOUTH, PlatformBound.BOTH, null);
        byte[] platformWithExt = BubblerTlvFrame.decode(codec.encodePlatform(platform), BubblerTlvFrame.ENTITY_PLATFORM)
                .withAddedExtension(unknownExt)
                .encode();
        assertEquals(platform, codec.decodePlatform(platformWithExt));

        MetroRouter router = new MetroRouter(
                UUID.randomUUID(), lineId, 1, new BlockPos(worldId, 20, 64, 30),
                Direction.EAST, RouterRule.parse("0N"), RouterRule.empty());
        byte[] routerWithExt = BubblerTlvFrame.decode(codec.encodeRouter(router), BubblerTlvFrame.ENTITY_ROUTER)
                .withAddedExtension(unknownExt)
                .encode();
        assertEquals(router, codec.decodeRouter(routerWithExt));

        OpenDoorRecord door = new OpenDoorRecord(new BlockPos(worldId, 3, 64, 4), "minecraft:glass_pane", 99999L);
        byte[] doorWithExt = BubblerTlvFrame.decode(codec.encodeOpenDoor(door), BubblerTlvFrame.ENTITY_OPEN_DOOR)
                .withAddedExtension(unknownExt)
                .encode();
        assertEquals(door, codec.decodeOpenDoor(doorWithExt));

        byte[] metaWithExt = codec.encodeMeta("meta-with-future-ext", Collections.singletonList(unknownExt));
        assertEquals("meta-with-future-ext", codec.decodeMeta(metaWithExt));
    }

    @Test
    void toleratesFutureAdvisoryFlagsReservedBitsAndRepeatedExtIds() throws StorageException {
        MetroLine line = new MetroLine(UUID.randomUUID(), "AdvisoryFlags", LineMode.NORMAL, 0.5d, null);
        BubblerTlvFrame original = BubblerTlvFrame.decode(codec.encodeLine(line), BubblerTlvFrame.ENTITY_LINE);
        TlvExtension first = TlvExtension.of(7, new byte[] {1, 2});
        TlvExtension second = TlvExtension.of(7, new byte[] {3, 4, 5});

        BubblerTlvFrame futureFrame = new BubblerTlvFrame(
                BubblerTlvFrame.ENTITY_LINE,
                BubblerTlvFrame.BASE_VERSION_V1,
                (byte) 0x5A,
                (short) 0x1234,
                original.baseBody(),
                Arrays.asList(first, second));
        byte[] raw = futureFrame.encode();

        assertEquals(line, codec.decodeLine(raw));

        BubblerTlvFrame parsed = BubblerTlvFrame.decode(raw, BubblerTlvFrame.ENTITY_LINE);
        assertEquals((byte) 0x5A, parsed.flags());
        assertEquals((short) 0x1234, parsed.reserved());
        assertEquals(first, parsed.findExtension(7));
        assertEquals(Arrays.asList(first, second), parsed.findExtensions(7));
        assertEquals(Collections.emptyList(), parsed.findExtensions(8));
    }

    @Test
    void handlesPayloadsExceeding64KilobytesWithoutLengthTruncation() throws StorageException {
        StringBuilder sb = new StringBuilder(70_000);
        for (int i = 0; i < 70_000; i++) {
            sb.append((char) ('a' + (i % 26)));
        }
        String largeValue = sb.toString();

        byte[] largeExtBytes = new byte[70_000];
        Arrays.fill(largeExtBytes, (byte) 0x5C);
        TlvExtension largeExt = TlvExtension.of(999, largeExtBytes);

        byte[] encodedMeta = codec.encodeMeta(largeValue, Collections.singletonList(largeExt));
        assertEquals(largeValue, codec.decodeMeta(encodedMeta));

        BubblerTlvFrame frame = BubblerTlvFrame.decode(encodedMeta, BubblerTlvFrame.ENTITY_META);
        assertTrue(frame.baseBodyLength() > 65_535);
        assertEquals(70_000, frame.findExtension(999).payloadLength());
        assertArrayEquals(largeExtBytes, frame.findExtensionPayload(999));

        OpenDoorRecord largeDoor = new OpenDoorRecord(new BlockPos(UUID.randomUUID(), 1, 2, 3), largeValue, 42L);
        byte[] encodedDoor = codec.encodeOpenDoor(largeDoor);
        assertEquals(largeDoor, codec.decodeOpenDoor(encodedDoor));
    }

    @Test
    void backwardCompatDecodesLegacySchemaVersion1UnframedBlobsForAllEntityTypes() throws StorageException {
        UUID worldId = UUID.randomUUID();
        UUID lineId = UUID.randomUUID();
        UUID creatorId = UUID.randomUUID();
        UUID stationId = UUID.randomUUID();
        UUID destStationId = UUID.randomUUID();
        UUID platformId = UUID.randomUUID();
        UUID routerId = UUID.randomUUID();

        // Line v1
        MetroLine expectedLine = new MetroLine(lineId, "LegacyLine", LineMode.LOOP, 0.9d, creatorId);
        BbLine bbLine = new BbLine();
        bbLine.setIdMsb(lineId.getMostSignificantBits());
        bbLine.setIdLsb(lineId.getLeastSignificantBits());
        bbLine.setName(expectedLine.name());
        bbLine.setMode((byte) 1);
        bbLine.setSpeed(expectedLine.speed());
        bbLine.setHasCreator(true);
        bbLine.setCreatorMsb(creatorId.getMostSignificantBits());
        bbLine.setCreatorLsb(creatorId.getLeastSignificantBits());
        byte[] v1Line = wrapLegacyV1(bbLine.encode());
        assertEquals(expectedLine, codec.decodeLine(v1Line));
        StorageException v1AsFrame = assertThrows(
                StorageException.class,
                () -> BubblerTlvFrame.decode(v1Line, BubblerTlvFrame.ENTITY_LINE));
        assertEquals("storage.error.codec-version", v1AsFrame.errorKey());

        // Station v1
        MetroStation expectedStation = new MetroStation(stationId, lineId, 4, "LegacyStation");
        BbStation bbStation = new BbStation();
        bbStation.setIdMsb(stationId.getMostSignificantBits());
        bbStation.setIdLsb(stationId.getLeastSignificantBits());
        bbStation.setLineIdMsb(lineId.getMostSignificantBits());
        bbStation.setLineIdLsb(lineId.getLeastSignificantBits());
        bbStation.setStationIndex(4);
        bbStation.setName("LegacyStation");
        assertEquals(expectedStation, codec.decodeStation(wrapLegacyV1(bbStation.encode())));

        // Platform v1
        MetroPlatform expectedPlatform = new MetroPlatform(
                platformId, stationId, 2, new BlockPos(worldId, -10, 64, 20),
                Direction.SOUTH, Direction.WEST, PlatformBound.FORWARD, destStationId);
        BbPlatform bbPlatform = new BbPlatform();
        bbPlatform.setIdMsb(platformId.getMostSignificantBits());
        bbPlatform.setIdLsb(platformId.getLeastSignificantBits());
        bbPlatform.setStationIdMsb(stationId.getMostSignificantBits());
        bbPlatform.setStationIdLsb(stationId.getLeastSignificantBits());
        bbPlatform.setTagNumber(2);
        bbPlatform.setWorldIdMsb(worldId.getMostSignificantBits());
        bbPlatform.setWorldIdLsb(worldId.getLeastSignificantBits());
        bbPlatform.setPosX(-10);
        bbPlatform.setPosY(64);
        bbPlatform.setPosZ(20);
        bbPlatform.setSignFacing("S");
        bbPlatform.setLaunchDirection("W");
        bbPlatform.setBound((byte) 1);
        bbPlatform.setHasSelectedDest(true);
        bbPlatform.setSelectedDestMsb(destStationId.getMostSignificantBits());
        bbPlatform.setSelectedDestLsb(destStationId.getLeastSignificantBits());
        assertEquals(expectedPlatform, codec.decodePlatform(wrapLegacyV1(bbPlatform.encode())));

        // Router v1
        MetroRouter expectedRouter = new MetroRouter(
                routerId, lineId, 3, new BlockPos(worldId, 5, 62, -8),
                Direction.NORTH, RouterRule.parse("0-3E"), RouterRule.parse("[*]W"));
        BbRouter bbRouter = new BbRouter();
        bbRouter.setIdMsb(routerId.getMostSignificantBits());
        bbRouter.setIdLsb(routerId.getLeastSignificantBits());
        bbRouter.setLineIdMsb(lineId.getMostSignificantBits());
        bbRouter.setLineIdLsb(lineId.getLeastSignificantBits());
        bbRouter.setTagNumber(3);
        bbRouter.setWorldIdMsb(worldId.getMostSignificantBits());
        bbRouter.setWorldIdLsb(worldId.getLeastSignificantBits());
        bbRouter.setPosX(5);
        bbRouter.setPosY(62);
        bbRouter.setPosZ(-8);
        bbRouter.setFacing("N");
        bbRouter.setRule1("0-3E");
        bbRouter.setRule2("[*]W");
        assertEquals(expectedRouter, codec.decodeRouter(wrapLegacyV1(bbRouter.encode())));

        // OpenDoor v1
        OpenDoorRecord expectedDoor = new OpenDoorRecord(
                new BlockPos(worldId, 7, 65, 9), "minecraft:glass_pane[north=true]", 1234567L);
        BbOpenDoor bbDoor = new BbOpenDoor();
        bbDoor.setWorldIdMsb(worldId.getMostSignificantBits());
        bbDoor.setWorldIdLsb(worldId.getLeastSignificantBits());
        bbDoor.setPosX(7);
        bbDoor.setPosY(65);
        bbDoor.setPosZ(9);
        bbDoor.setBlockData("minecraft:glass_pane[north=true]");
        bbDoor.setOpenedAt(1234567L);
        assertEquals(expectedDoor, codec.decodeOpenDoor(wrapLegacyV1(bbDoor.encode())));

        // Meta v1
        BbMeta bbMeta = new BbMeta();
        bbMeta.setMetaValue("legacy-meta-v1");
        byte[] v1Meta = wrapLegacyV1(bbMeta.encode());
        assertEquals("legacy-meta-v1", codec.decodeMeta(v1Meta));

        // Legacy v1 trailing and truncation rejection
        byte[] v1Trailing = Arrays.copyOf(v1Meta, v1Meta.length + 1);
        StorageException trailingEx = assertThrows(StorageException.class, () -> codec.decodeMeta(v1Trailing));
        assertEquals("storage.error.codec-trailing", trailingEx.errorKey());

        byte[] v1Truncated = Arrays.copyOf(v1Line, v1Line.length - 5);
        assertThrows(StorageException.class, () -> codec.decodeLine(v1Truncated));
    }

    @Test
    void bitcaskEndToEndRoundTripsFramedV2LegacyV1AndFutureUnknownTlvAcrossCompaction()
            throws StorageException, IOException {
        Path wal = tempDir.resolve("bubbler-tlv.wal");
        UUID worldId = UUID.randomUUID();
        UUID legacyLineId = UUID.randomUUID();
        UUID v2LineId = UUID.randomUUID();
        UUID futureLineId = UUID.randomUUID();
        UUID stationId = UUID.randomUUID();
        UUID platformId = UUID.randomUUID();
        UUID routerId = UUID.randomUUID();

        MetroLine legacyLine = new MetroLine(legacyLineId, "LegacyV1", LineMode.NORMAL, 0.4d, null);
        BbLine bbLegacy = new BbLine();
        bbLegacy.setIdMsb(legacyLineId.getMostSignificantBits());
        bbLegacy.setIdLsb(legacyLineId.getLeastSignificantBits());
        bbLegacy.setName("LegacyV1");
        bbLegacy.setMode((byte) 0);
        bbLegacy.setSpeed(0.4d);
        byte[] legacyV1LineBytes = wrapLegacyV1(bbLegacy.encode());

        MetroLine futureLine = new MetroLine(futureLineId, "FutureTLV", LineMode.LOOP, 1.3d, UUID.randomUUID());
        byte[] futureLineBytes = codec.encodeLine(
                futureLine,
                Collections.singletonList(TlvExtension.of(999, new byte[] {10, 20, 30, 40})));

        // Seed raw v1 legacy record and v2 future-extended record directly into Bitcask WAL.
        try (BitcaskStore rawStore = BitcaskStore.open(wal, BitcaskOptions.defaults())) {
            rawStore.write(Arrays.asList(
                    Mutation.put(BitcaskMetroStorage.lineKey(legacyLineId), legacyV1LineBytes),
                    Mutation.put(BitcaskMetroStorage.lineKey(futureLineId), futureLineBytes)));
        }

        MetroLine v2Line = new MetroLine(v2LineId, "FramedV2", LineMode.ONEWAY, 0.8d, UUID.randomUUID());
        MetroStation v2Station = new MetroStation(stationId, v2LineId, 0, "South Hub");
        MetroPlatform v2Platform = new MetroPlatform(
                platformId, stationId, 1, new BlockPos(worldId, 10, 64, 20),
                Direction.EAST, Direction.NORTH, PlatformBound.BOTH, null);
        MetroRouter v2Router = new MetroRouter(
                routerId, v2LineId, 1, new BlockPos(worldId, 15, 62, 20),
                Direction.SOUTH, RouterRule.parse("0W"), RouterRule.empty());
        OpenDoorRecord v2Door = new OpenDoorRecord(
                new BlockPos(worldId, 11, 65, 20), "minecraft:glass_pane", 555666L);

        try (BitcaskMetroStorage storage = BitcaskMetroStorage.open(
                wal,
                BitcaskOptions.defaults(),
                RecordCodecRegistry.forConfig(StorageConfig.BitcaskCodec.BUBBLER),
                StorageLogger.NOOP)) {
            StorageSnapshot initial = storage.loadAll();
            assertEquals(2, initial.lines().size());
            assertTrue(initial.lines().contains(legacyLine));
            assertTrue(initial.lines().contains(futureLine));

            storage.apply(Arrays.asList(
                    StorageOp.putLine(v2Line),
                    StorageOp.putStation(v2Station),
                    StorageOp.putPlatform(v2Platform),
                    StorageOp.putRouter(v2Router),
                    StorageOp.putOpenDoor(v2Door),
                    StorageOp.putMeta("tlv_note", "v2")));

            // Verify every newly written entity on disk uses schemaVersion == 2 framed TLV header.
            SortedMap<String, byte[]> rawEntries = storage.store().snapshot();
            assertFramedHeader(rawEntries.get(BitcaskMetroStorage.lineKey(v2LineId)), BubblerTlvFrame.ENTITY_LINE, 0);
            assertFramedHeader(rawEntries.get(BitcaskMetroStorage.stationKey(stationId)), BubblerTlvFrame.ENTITY_STATION, 0);
            assertFramedHeader(rawEntries.get(BitcaskMetroStorage.platformKey(platformId)), BubblerTlvFrame.ENTITY_PLATFORM, 0);
            assertFramedHeader(rawEntries.get(BitcaskMetroStorage.routerKey(routerId)), BubblerTlvFrame.ENTITY_ROUTER, 0);
            assertFramedHeader(rawEntries.get(BitcaskMetroStorage.openDoorKey(v2Door.pos())), BubblerTlvFrame.ENTITY_OPEN_DOOR, 0);
            assertFramedHeader(rawEntries.get(BitcaskMetroStorage.metaKey("tlv_note")), BubblerTlvFrame.ENTITY_META, 0);

            storage.store().compact();
        }

        // Reopen fresh BitcaskMetroStorage after compaction and verify all entities reload cleanly.
        try (BitcaskMetroStorage reopened = BitcaskMetroStorage.open(
                wal,
                BitcaskOptions.defaults(),
                RecordCodecRegistry.forConfig(StorageConfig.BitcaskCodec.BUBBLER),
                StorageLogger.NOOP)) {
            StorageSnapshot snap = reopened.loadAll();
            assertEquals(3, snap.lines().size());
            assertTrue(snap.lines().contains(legacyLine));
            assertTrue(snap.lines().contains(futureLine));
            assertTrue(snap.lines().contains(v2Line));
            assertEquals(Collections.singletonList(v2Station), snap.stations());
            assertEquals(Collections.singletonList(v2Platform), snap.platforms());
            assertEquals(Collections.singletonList(v2Router), snap.routers());
            assertEquals(Collections.singletonList(v2Door), snap.openDoors());
            assertEquals(Collections.singletonMap("tlv_note", "v2"), snap.meta());
        }
    }

    @Test
    void rejectsCorruptionBoundsOverflowMagicMismatchEntityMismatchAndTruncationCleanly()
            throws StorageException {
        MetroLine line = new MetroLine(UUID.randomUUID(), "CorruptTarget", LineMode.NORMAL, 0.5d, null);
        byte[] validNoExt = codec.encodeLine(line);
        byte[] validWithExts = codec.encodeLine(
                line,
                Arrays.asList(
                        TlvExtension.of(100, new byte[] {1, 2, 3, 4}),
                        TlvExtension.of(999, new byte[] {5, 6, 7, 8, 9})));

        // Null and every truncated prefix from 0 .. length-1 must throw StorageException (never AIOOBE).
        assertEquals(
                "storage.error.codec-truncated",
                assertThrows(StorageException.class, () -> codec.decodeLine(null)).errorKey());
        for (int len = 0; len < validWithExts.length; len++) {
            final byte[] prefix = Arrays.copyOf(validWithExts, len);
            assertThrows(StorageException.class, () -> codec.decodeLine(prefix));
        }

        // Wrong magic byte (offset 2)
        byte[] wrongMagic = validNoExt.clone();
        wrongMagic[2] = (byte) 0xB6;
        StorageException magicEx = assertThrows(StorageException.class, () -> codec.decodeLine(wrongMagic));
        assertEquals("storage.error.codec-magic", magicEx.errorKey());

        // Mismatched entityType (offset 3): pass framed Station to decodeLine and framed Line to every other decoder.
        MetroStation station = new MetroStation(UUID.randomUUID(), line.id(), 0, "St0");
        byte[] framedStation = codec.encodeStation(station);
        StorageException entityEx1 = assertThrows(StorageException.class, () -> codec.decodeLine(framedStation));
        assertEquals("storage.error.codec-entity", entityEx1.errorKey());
        assertEquals(
                "storage.error.codec-entity",
                assertThrows(StorageException.class, () -> codec.decodeStation(validNoExt)).errorKey());
        assertEquals(
                "storage.error.codec-entity",
                assertThrows(StorageException.class, () -> codec.decodePlatform(validNoExt)).errorKey());
        assertEquals(
                "storage.error.codec-entity",
                assertThrows(StorageException.class, () -> codec.decodeRouter(validNoExt)).errorKey());
        assertEquals(
                "storage.error.codec-entity",
                assertThrows(StorageException.class, () -> codec.decodeOpenDoor(validNoExt)).errorKey());
        assertEquals(
                "storage.error.codec-entity",
                assertThrows(StorageException.class, () -> codec.decodeMeta(validNoExt)).errorKey());

        // Unsupported baseVersion (offset 4): 0, 2, 0xFF
        for (byte badBaseVer : new byte[] {0, 2, (byte) 0xFF}) {
            byte[] bad = validNoExt.clone();
            bad[4] = badBaseVer;
            StorageException ex = assertThrows(StorageException.class, () -> codec.decodeLine(bad));
            assertEquals("storage.error.codec-version", ex.errorKey());
        }

        // Unsupported outer schemaVersion (offset 1): 0, 3, 0x80, 0xFF
        for (byte badSchemaVer : new byte[] {0, 3, (byte) 0x80, (byte) 0xFF}) {
            byte[] bad = validNoExt.clone();
            bad[1] = badSchemaVer;
            StorageException ex = assertThrows(StorageException.class, () -> codec.decodeLine(bad));
            assertEquals("storage.error.codec-version", ex.errorKey());
        }

        // baseLen exceeding buffer (including signed-int overflow values 0x80000000 and 0xFFFFFFFF)
        int actualBaseLen = validNoExt.length - BubblerTlvFrame.MIN_FRAME_SIZE;
        for (int badBaseLen : new int[] {actualBaseLen + 1, 1_000_000, Integer.MAX_VALUE, Integer.MIN_VALUE, -1}) {
            byte[] bad = validNoExt.clone();
            writeLeInt(bad, 6, badBaseLen);
            StorageException ex = assertThrows(StorageException.class, () -> codec.decodeLine(bad));
            assertEquals("storage.error.codec-truncated", ex.errorKey());
        }

        // baseLen too small (0 or truncated) must fail base decode cleanly, even when valid TLV bytes follow
        BubblerTlvFrame validFrame = BubblerTlvFrame.decode(validNoExt, BubblerTlvFrame.ENTITY_LINE);
        byte[] validBaseBody = validFrame.baseBody();
        for (int smallBaseLen : new int[] {0, 5, actualBaseLen - 1}) {
            byte[] truncatedBase = Arrays.copyOf(validBaseBody, smallBaseLen);
            byte[] withZeroExt = BubblerTlvFrame.encode(
                    BubblerTlvFrame.ENTITY_LINE,
                    truncatedBase,
                    Collections.singletonList(TlvExtension.of(999, new byte[64])));
            StorageException ex = assertThrows(StorageException.class, () -> codec.decodeLine(withZeroExt));
            assertEquals("storage.error.codec-decode", ex.errorKey());
        }

        // baseLen larger than actual base struct (trailing garbage embedded inside baseBody)
        byte[] paddedBase = new byte[validNoExt.length + 2];
        System.arraycopy(validNoExt, 0, paddedBase, 0, validNoExt.length);
        writeLeInt(paddedBase, 6, actualBaseLen + 2);
        StorageException paddedBaseEx = assertThrows(StorageException.class, () -> codec.decodeLine(paddedBase));
        assertEquals("storage.error.codec-trailing", paddedBaseEx.errorKey());

        // extCount exceeding available bytes (including DoS 0xFFFF = 65535 on small frame)
        for (int badExtCount : new int[] {1, 2, 0xFFFF}) {
            byte[] bad = validNoExt.clone();
            writeLeShort(bad, 10, badExtCount);
            StorageException ex = assertThrows(StorageException.class, () -> codec.decodeLine(bad));
            assertEquals("storage.error.codec-truncated", ex.errorKey());
        }

        // extLen exceeding buffer (including signed-int overflow values 0x80000000 and 0xFFFFFFFF)
        int firstExtHeaderOffset = BubblerTlvFrame.MIN_FRAME_SIZE + actualBaseLen;
        for (int badExtLen : new int[] {100, 1_000_000, Integer.MAX_VALUE, Integer.MIN_VALUE, -1}) {
            byte[] bad = validWithExts.clone();
            writeLeInt(bad, firstExtHeaderOffset + 2, badExtLen);
            StorageException ex = assertThrows(StorageException.class, () -> codec.decodeLine(bad));
            assertEquals("storage.error.codec-truncated", ex.errorKey());
        }

        // Trailing bytes after extensions
        byte[] trailingAfterExts = Arrays.copyOf(validWithExts, validWithExts.length + 3);
        StorageException trailingEx = assertThrows(StorageException.class, () -> codec.decodeLine(trailingAfterExts));
        assertEquals("storage.error.codec-trailing", trailingEx.errorKey());
    }

    @Test
    void rejectsEncodeTotalSizeOverflowWithCleanStorageException() {
        BubblerTlvFrame.PayloadWriter noopWriter = (buf, off) -> 0;

        StorageException maxIntOverflow = assertThrows(
                StorageException.class,
                () -> BubblerTlvFrame.encode(
                        BubblerTlvFrame.ENTITY_LINE,
                        Integer.MAX_VALUE,
                        noopWriter,
                        Collections.<TlvExtension>emptyList()));
        assertEquals("storage.error.codec-encode", maxIntOverflow.errorKey());

        StorageException boundaryOverflow = assertThrows(
                StorageException.class,
                () -> BubblerTlvFrame.encode(
                        BubblerTlvFrame.ENTITY_LINE,
                        Integer.MAX_VALUE - BubblerTlvFrame.MIN_FRAME_SIZE + 1,
                        noopWriter,
                        Collections.<TlvExtension>emptyList()));
        assertEquals("storage.error.codec-encode", boundaryOverflow.errorKey());

        StorageException negativeLen = assertThrows(
                StorageException.class,
                () -> BubblerTlvFrame.encode(
                        BubblerTlvFrame.ENTITY_LINE,
                        -1,
                        noopWriter,
                        Collections.<TlvExtension>emptyList()));
        assertEquals("storage.error.codec-encode", negativeLen.errorKey());

        StorageException extHeaderOverflow = assertThrows(
                StorageException.class,
                () -> BubblerTlvFrame.encode(
                        BubblerTlvFrame.ENTITY_LINE,
                        Integer.MAX_VALUE - BubblerTlvFrame.MIN_FRAME_SIZE,
                        noopWriter,
                        Collections.singletonList(TlvExtension.of(1, new byte[0]))));
        assertEquals("storage.error.codec-encode", extHeaderOverflow.errorKey());
    }

    @Test
    void validatesTlvExtensionArgumentsAndImmutability() {
        assertThrows(IllegalArgumentException.class, () -> TlvExtension.of(-1, new byte[0]));
        assertThrows(IllegalArgumentException.class, () -> TlvExtension.of(65536, new byte[0]));
        assertThrows(NullPointerException.class, () -> TlvExtension.of(1, null));

        byte[] input = new byte[] {1, 2, 3};
        TlvExtension ext = TlvExtension.of(10, input);
        input[0] = 99;
        assertArrayEquals(new byte[] {1, 2, 3}, ext.payload());

        byte[] returned = ext.payload();
        returned[1] = 88;
        assertArrayEquals(new byte[] {1, 2, 3}, ext.payload());
    }

    @Test
    void lineTlvExtensionsCompactlyOmitDefaultsRoundTripAllFieldsAndRejectCorruptPayloads()
            throws StorageException {
        UUID owner = UUID.randomUUID();
        UUID m1 = UUID.randomUUID();
        UUID m2 = UUID.randomUUID();

        // Default player line (private, no managers, no fare) -> 0 extensions
        MetroLine defaultPlayer = new MetroLine(UUID.randomUUID(), "CompactPlayer", LineMode.NORMAL, 0.4d, owner);
        assertFramedHeader(codec.encodeLine(defaultPlayer), BubblerTlvFrame.ENTITY_LINE, 0);

        // Default console line (public, no managers, no fare) -> 0 extensions
        MetroLine defaultConsole = new MetroLine(UUID.randomUUID(), "CompactConsole", LineMode.LOOP, 0.6d, null);
        assertFramedHeader(codec.encodeLine(defaultConsole), BubblerTlvFrame.ENTITY_LINE, 0);

        // All 3 extensions active + unknown future extId=999
        Set<UUID> managers = new LinkedHashSet<UUID>(Arrays.asList(m1, m2));
        MetroLine rich = new MetroLine(
                UUID.randomUUID(), "FranchiseTLV", LineMode.ONEWAY, 1.4d,
                owner, managers, new BigDecimal("9.25"), true);
        byte[] richEncoded = codec.encodeLine(rich);
        BubblerTlvFrame richFrame = BubblerTlvFrame.decode(richEncoded, BubblerTlvFrame.ENTITY_LINE);
        assertEquals(3, richFrame.extensionCount());
        assertEquals(32, richFrame.findExtension(BubblerRecordCodec.EXT_LINE_MANAGERS).payloadLength());
        assertEquals("9.25", new String(
                richFrame.findExtensionPayload(BubblerRecordCodec.EXT_LINE_FARE_OVERRIDE),
                StandardCharsets.UTF_8));
        assertArrayEquals(new byte[] {1}, richFrame.findExtensionPayload(BubblerRecordCodec.EXT_LINE_PUBLIC_LINE));
        assertEquals(rich, codec.decodeLine(richEncoded));

        // Coexistence with future unknown extension
        byte[] richWithFuture = codec.encodeLine(
                rich, Collections.singletonList(TlvExtension.of(999, new byte[] {42, 43})));
        assertFramedHeader(richWithFuture, BubblerTlvFrame.ENTITY_LINE, 4);
        assertEquals(rich, codec.decodeLine(richWithFuture));

        // Console line explicitly set private -> 1 extension (extId=3, payload [0])
        MetroLine privateConsole = defaultConsole.withPublicLine(false);
        byte[] privBytes = codec.encodeLine(privateConsole);
        BubblerTlvFrame privFrame = BubblerTlvFrame.decode(privBytes, BubblerTlvFrame.ENTITY_LINE);
        assertEquals(1, privFrame.extensionCount());
        assertArrayEquals(new byte[] {0}, privFrame.findExtensionPayload(BubblerRecordCodec.EXT_LINE_PUBLIC_LINE));
        assertEquals(privateConsole, codec.decodeLine(privBytes));

        // Corrupt known extension payloads must fail cleanly with storage.error.codec-decode
        byte[] badManagers = codec.encodeLine(
                defaultPlayer,
                Collections.singletonList(TlvExtension.of(BubblerRecordCodec.EXT_LINE_MANAGERS, new byte[] {1, 2, 3})));
        assertEquals("storage.error.codec-decode",
                assertThrows(StorageException.class, () -> codec.decodeLine(badManagers)).errorKey());

        byte[] badFareNeg = codec.encodeLine(
                defaultPlayer,
                Collections.singletonList(TlvExtension.of(
                        BubblerRecordCodec.EXT_LINE_FARE_OVERRIDE, "-5".getBytes(StandardCharsets.UTF_8))));
        assertEquals("storage.error.codec-decode",
                assertThrows(StorageException.class, () -> codec.decodeLine(badFareNeg)).errorKey());

        for (String badFareStr : new String[] {"1e-100000000", "1E+9", "0.00001"}) {
            byte[] badFareExt = codec.encodeLine(
                    defaultPlayer,
                    Collections.singletonList(TlvExtension.of(
                            BubblerRecordCodec.EXT_LINE_FARE_OVERRIDE,
                            badFareStr.getBytes(StandardCharsets.UTF_8))));
            assertEquals("storage.error.codec-decode",
                    assertThrows(StorageException.class, () -> codec.decodeLine(badFareExt)).errorKey());
        }

        byte[] badPublicFlag = codec.encodeLine(
                defaultPlayer,
                Collections.singletonList(TlvExtension.of(BubblerRecordCodec.EXT_LINE_PUBLIC_LINE, new byte[] {2})));
        assertEquals("storage.error.codec-decode",
                assertThrows(StorageException.class, () -> codec.decodeLine(badPublicFlag)).errorKey());
    }

    private static void assertFramedHeader(byte[] encoded, byte expectedEntityType, int expectedExtCount)
            throws StorageException {
        assertNotNull(encoded);
        assertEquals(BubblerRecordCodec.CODEC_ID, encoded[0]);
        assertEquals(BubblerRecordCodec.SCHEMA_VERSION_TLV, encoded[1]);
        BubblerTlvFrame frame = BubblerTlvFrame.decode(encoded, expectedEntityType);
        assertEquals(expectedEntityType, frame.entityType());
        assertEquals(BubblerTlvFrame.BASE_VERSION_V1, frame.baseVersion());
        assertEquals(expectedExtCount, frame.extensionCount());
    }

    private static byte[] wrapLegacyV1(byte[] rawStruct) {
        byte[] out = new byte[RecordCodec.HEADER_SIZE + rawStruct.length];
        out[0] = BubblerRecordCodec.CODEC_ID;
        out[1] = BubblerRecordCodec.SCHEMA_VERSION_V1;
        System.arraycopy(rawStruct, 0, out, RecordCodec.HEADER_SIZE, rawStruct.length);
        return out;
    }

    private static void writeLeInt(byte[] buf, int offset, int value) {
        buf[offset] = (byte) (value & 0xFF);
        buf[offset + 1] = (byte) ((value >>> 8) & 0xFF);
        buf[offset + 2] = (byte) ((value >>> 16) & 0xFF);
        buf[offset + 3] = (byte) ((value >>> 24) & 0xFF);
    }

    private static void writeLeShort(byte[] buf, int offset, int value) {
        buf[offset] = (byte) (value & 0xFF);
        buf[offset + 1] = (byte) ((value >>> 8) & 0xFF);
    }
}
