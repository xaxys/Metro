package com.github.xaxys.metro.storage.codec;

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
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.MethodSource;

import java.io.ByteArrayOutputStream;
import java.io.DataOutputStream;
import java.math.BigDecimal;
import java.nio.charset.StandardCharsets;
import java.util.Arrays;
import java.util.Collections;
import java.util.LinkedHashSet;
import java.util.Set;
import java.util.UUID;
import java.util.stream.Stream;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

class RecordCodecTest {

    static Stream<RecordCodec> allCodecs() {
        return Stream.of(new BuiltinBinaryCodec(), new BubblerRecordCodec());
    }

    @ParameterizedTest
    @MethodSource("allCodecs")
    void roundTripsAllEntityTypesWithVersionedHeaders(RecordCodec codec) throws StorageException {
        UUID worldId = UUID.randomUUID();
        UUID lineId = UUID.randomUUID();
        UUID creatorId = UUID.randomUUID();
        UUID stationId = UUID.randomUUID();
        UUID destStationId = UUID.randomUUID();
        UUID platformId = UUID.randomUUID();
        UUID routerId = UUID.randomUUID();

        MetroLine withCreator = new MetroLine(lineId, "Line_1-Express", LineMode.LOOP, 1.25d, creatorId);
        byte[] lineBytes = codec.encodeLine(withCreator);
        assertHeader(lineBytes, codec);
        assertEquals(withCreator, codec.decodeLine(lineBytes));

        MetroLine withoutCreator = new MetroLine(UUID.randomUUID(), "OneWay", LineMode.ONEWAY, 0.4d, null);
        byte[] lineBytes2 = codec.encodeLine(withoutCreator);
        assertHeader(lineBytes2, codec);
        assertEquals(withoutCreator, codec.decodeLine(lineBytes2));

        MetroStation station = new MetroStation(stationId, lineId, 7, "Central Hub \u5317\u4EAC\u7AD9");
        byte[] stationBytes = codec.encodeStation(station);
        assertHeader(stationBytes, codec);
        assertEquals(station, codec.decodeStation(stationBytes));

        MetroPlatform fullPlatform = new MetroPlatform(
                platformId,
                stationId,
                2,
                new BlockPos(worldId, -12345, 64, 98765),
                Direction.SOUTH,
                Direction.EAST,
                PlatformBound.FORWARD,
                destStationId);
        byte[] platformBytes = codec.encodePlatform(fullPlatform);
        assertHeader(platformBytes, codec);
        assertEquals(fullPlatform, codec.decodePlatform(platformBytes));

        MetroPlatform legacyPlatform = new MetroPlatform(
                UUID.randomUUID(),
                stationId,
                1,
                new BlockPos(worldId, 0, -64, 0),
                null,
                Direction.NORTH,
                PlatformBound.BOTH,
                null);
        byte[] legacyPlatformBytes = codec.encodePlatform(legacyPlatform);
        assertHeader(legacyPlatformBytes, codec);
        assertEquals(legacyPlatform, codec.decodePlatform(legacyPlatformBytes));

        MetroRouter router = new MetroRouter(
                routerId,
                lineId,
                3,
                new BlockPos(worldId, 100, 70, -200),
                Direction.WEST,
                RouterRule.parse("0,2-4,9-AE"),
                RouterRule.parse("[*]SW"));
        byte[] routerBytes = codec.encodeRouter(router);
        assertHeader(routerBytes, codec);
        assertEquals(router, codec.decodeRouter(routerBytes));

        MetroRouter emptyRouter = new MetroRouter(
                UUID.randomUUID(),
                lineId,
                4,
                new BlockPos(worldId, 1, 2, 3),
                Direction.EAST,
                RouterRule.empty(),
                RouterRule.empty());
        byte[] emptyRouterBytes = codec.encodeRouter(emptyRouter);
        assertHeader(emptyRouterBytes, codec);
        assertEquals(emptyRouter, codec.decodeRouter(emptyRouterBytes));

        OpenDoorRecord door = new OpenDoorRecord(
                new BlockPos(worldId, -5, 65, 12),
                "minecraft:white_stained_glass_pane[east=true,west=true]",
                1735689600123L);
        byte[] doorBytes = codec.encodeOpenDoor(door);
        assertHeader(doorBytes, codec);
        assertEquals(door, codec.decodeOpenDoor(doorBytes));

        byte[] metaBytes = codec.encodeMeta("imported-v1");
        assertHeader(metaBytes, codec);
        assertEquals("imported-v1", codec.decodeMeta(metaBytes));
    }

    @ParameterizedTest
    @MethodSource("allCodecs")
    void rejectsWrongCodecIdNewerVersionTruncationAndTrailingBytes(RecordCodec codec) throws StorageException {
        MetroLine line = new MetroLine(UUID.randomUUID(), "TestLine", LineMode.NORMAL, 0.4d, null);
        byte[] valid = codec.encodeLine(line);

        byte[] wrongCodec = valid.clone();
        wrongCodec[0] = (byte) 99;
        StorageException mismatch = assertThrows(StorageException.class, () -> codec.decodeLine(wrongCodec));
        assertEquals("storage.error.codec-mismatch", mismatch.errorKey());

        byte[] futureVersion = valid.clone();
        futureVersion[1] = (byte) 42;
        StorageException versionErr = assertThrows(StorageException.class, () -> codec.decodeLine(futureVersion));
        assertEquals("storage.error.codec-version", versionErr.errorKey());

        byte[] truncated = Arrays.copyOf(valid, valid.length - 3);
        assertThrows(StorageException.class, () -> codec.decodeLine(truncated));

        byte[] trailing = Arrays.copyOf(valid, valid.length + 1);
        trailing[trailing.length - 1] = 0x7F;
        StorageException trailingErr = assertThrows(StorageException.class, () -> codec.decodeLine(trailing));
        assertEquals("storage.error.codec-trailing", trailingErr.errorKey());

        StorageException shortErr = assertThrows(StorageException.class, () -> codec.decodeMeta(new byte[] {codec.codecId()}));
        assertEquals("storage.error.codec-truncated", shortErr.errorKey());

        assertThrows(StorageException.class, () -> codec.decodeMeta(new byte[] {codec.codecId(), 1}));
        assertThrows(StorageException.class, () -> codec.decodeLine(new byte[] {codec.codecId(), 1}));
    }

    @Test
    void bubblerRejectsEmbeddedNulCharacterInStrings() {
        BubblerRecordCodec codec = new BubblerRecordCodec();
        StorageException ex = assertThrows(StorageException.class, () -> codec.encodeMeta("abc\0def"));
        assertEquals("storage.error.codec-nul", ex.errorKey());
    }

    @Test
    void codecRegistryDispatchesAcrossBothCodecs() throws StorageException {
        BuiltinBinaryCodec builtin = new BuiltinBinaryCodec();
        BubblerRecordCodec bubbler = new BubblerRecordCodec();
        RecordCodecRegistry registry = new RecordCodecRegistry(builtin, builtin, bubbler);

        MetroLine line = new MetroLine(UUID.randomUUID(), "CrossCodec", LineMode.LOOP, 0.8d, UUID.randomUUID());
        byte[] b1 = builtin.encodeLine(line);
        byte[] b2 = bubbler.encodeLine(line);

        assertEquals(line, registry.decoderFor(b1).decodeLine(b1));
        assertEquals(line, registry.decoderFor(b2).decodeLine(b2));
        StorageException unknown = assertThrows(
                StorageException.class,
                () -> registry.decoderFor(new byte[] {9, 1}));
        assertEquals("storage.error.codec-unknown", unknown.errorKey());
    }

    @ParameterizedTest
    @MethodSource("allCodecs")
    void roundTripsLineFranchiseFieldsAcrossBuiltinAndBubblerCodecs(RecordCodec codec) throws StorageException {
        UUID owner = UUID.randomUUID();
        UUID m1 = UUID.randomUUID();
        UUID m2 = UUID.randomUUID();
        Set<UUID> managers = new LinkedHashSet<UUID>(Arrays.asList(m1, m2));

        MetroLine richLine = new MetroLine(
                UUID.randomUUID(), "RichLine", LineMode.LOOP, 1.1d,
                owner, managers, new BigDecimal("12.345"), true);
        byte[] encoded = codec.encodeLine(richLine);
        assertHeader(encoded, codec);
        assertEquals(richLine, codec.decodeLine(encoded));

        MetroLine zeroFarePrivateConsole = new MetroLine(
                UUID.randomUUID(), "ZeroPrivate", LineMode.NORMAL, 0.4d,
                null, Collections.<UUID>emptySet(), BigDecimal.ZERO, false);
        byte[] encoded2 = codec.encodeLine(zeroFarePrivateConsole);
        assertHeader(encoded2, codec);
        assertEquals(zeroFarePrivateConsole, codec.decodeLine(encoded2));
    }

    @Test
    void builtinCodecDecodesLegacyV1LineBlobsWithFranchiseDefaults() throws Exception {
        BuiltinBinaryCodec codec = new BuiltinBinaryCodec();
        assertEquals(BuiltinBinaryCodec.SCHEMA_VERSION_V2, codec.schemaVersion());

        UUID playerLineId = UUID.randomUUID();
        UUID creatorId = UUID.randomUUID();
        byte[] v1PlayerBlob = encodeBuiltinV1Line(playerLineId, "OldPlayerLine", (byte) 0, 0.5d, creatorId);
        MetroLine decodedPlayer = codec.decodeLine(v1PlayerBlob);
        assertEquals(new MetroLine(playerLineId, "OldPlayerLine", LineMode.NORMAL, 0.5d, creatorId), decodedPlayer);
        assertEquals(Collections.emptySet(), decodedPlayer.managers());
        assertEquals(null, decodedPlayer.fareOverride());
        assertEquals(false, decodedPlayer.publicLine());

        UUID consoleLineId = UUID.randomUUID();
        byte[] v1ConsoleBlob = encodeBuiltinV1Line(consoleLineId, "OldConsoleLine", (byte) 1, 0.9d, null);
        MetroLine decodedConsole = codec.decodeLine(v1ConsoleBlob);
        assertEquals(new MetroLine(consoleLineId, "OldConsoleLine", LineMode.LOOP, 0.9d, null), decodedConsole);
        assertEquals(true, decodedConsole.publicLine());

        // Builtin v2 rejects scientific notation and >4 decimal places cleanly without OOM
        for (String badFare : new String[] {"1e-100000000", "0.00001"}) {
            byte[] badV2 = encodeBuiltinV2LineWithRawFare(playerLineId, "BadFare", badFare);
            StorageException ex = assertThrows(StorageException.class, () -> codec.decodeLine(badV2));
            assertEquals("storage.error.codec-decode", ex.errorKey());
        }
    }

    private static byte[] encodeBuiltinV2LineWithRawFare(UUID id, String name, String rawFare) throws Exception {
        ByteArrayOutputStream baos = new ByteArrayOutputStream();
        try (DataOutputStream out = new DataOutputStream(baos)) {
            out.writeByte(BuiltinBinaryCodec.CODEC_ID);
            out.writeByte(BuiltinBinaryCodec.SCHEMA_VERSION_V2);
            out.writeLong(id.getMostSignificantBits());
            out.writeLong(id.getLeastSignificantBits());
            byte[] nameBytes = name.getBytes(StandardCharsets.UTF_8);
            out.writeInt(nameBytes.length);
            out.write(nameBytes);
            out.writeByte(0);
            out.writeDouble(0.4d);
            out.writeBoolean(false);
            out.writeInt(0);
            out.writeBoolean(true);
            byte[] fareBytes = rawFare.getBytes(StandardCharsets.UTF_8);
            out.writeInt(fareBytes.length);
            out.write(fareBytes);
            out.writeBoolean(true);
        }
        return baos.toByteArray();
    }

    private static byte[] encodeBuiltinV1Line(
            UUID id,
            String name,
            byte modeCode,
            double speed,
            UUID creator) throws Exception {
        ByteArrayOutputStream baos = new ByteArrayOutputStream();
        try (DataOutputStream out = new DataOutputStream(baos)) {
            out.writeByte(BuiltinBinaryCodec.CODEC_ID);
            out.writeByte(BuiltinBinaryCodec.SCHEMA_VERSION_V1);
            out.writeLong(id.getMostSignificantBits());
            out.writeLong(id.getLeastSignificantBits());
            byte[] nameBytes = name.getBytes(StandardCharsets.UTF_8);
            out.writeInt(nameBytes.length);
            out.write(nameBytes);
            out.writeByte(modeCode);
            out.writeDouble(speed);
            if (creator == null) {
                out.writeBoolean(false);
            } else {
                out.writeBoolean(true);
                out.writeLong(creator.getMostSignificantBits());
                out.writeLong(creator.getLeastSignificantBits());
            }
        }
        return baos.toByteArray();
    }

    private static void assertHeader(byte[] encoded, RecordCodec codec) {
        assertEquals(codec.codecId(), encoded[0]);
        assertEquals(codec.schemaVersion(), encoded[1]);
    }
}
