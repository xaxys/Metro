package com.github.xaxys.metro.storage.codec;

import com.github.xaxys.metro.model.BlockPos;
import com.github.xaxys.metro.model.Direction;
import com.github.xaxys.metro.model.LineMode;
import com.github.xaxys.metro.model.MetroException;
import com.github.xaxys.metro.model.MetroLine;
import com.github.xaxys.metro.model.MetroPlatform;
import com.github.xaxys.metro.model.MetroRouter;
import com.github.xaxys.metro.model.MetroStation;
import com.github.xaxys.metro.model.PlatformBound;
import com.github.xaxys.metro.model.RouterRule;
import com.github.xaxys.metro.storage.OpenDoorRecord;
import com.github.xaxys.metro.storage.StorageException;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.DataInputStream;
import java.io.DataOutputStream;
import java.io.IOException;
import java.math.BigDecimal;
import java.nio.charset.StandardCharsets;
import java.util.Collections;
import java.util.LinkedHashSet;
import java.util.Objects;
import java.util.Set;
import java.util.UUID;

/**
 * Default versioned binary {@link RecordCodec} built on {@link DataOutputStream}/{@link DataInputStream}.
 *
 * <p>Wire format: {@code codecId(1) = 1 | schemaVersion(1) = 2 | big-endian fields}. Strings are
 * written as 32-bit UTF-8 byte lengths followed by UTF-8 bytes. Decoders transparently read both
 * {@code schemaVersion = 1} (legacy) and {@code schemaVersion = 2} (franchise line fields) blobs.
 */
public final class BuiltinBinaryCodec implements RecordCodec {

    public static final byte CODEC_ID = 1;
    public static final String CODEC_NAME = "builtin";
    public static final byte SCHEMA_VERSION_V1 = 1;
    public static final byte SCHEMA_VERSION_V2 = 2;
    private static final int MAX_STRING_BYTES = 1024 * 1024;
    private static final int MAX_MANAGERS = 65536;

    @Override
    public byte codecId() {
        return CODEC_ID;
    }

    @Override
    public String name() {
        return CODEC_NAME;
    }

    @Override
    public byte schemaVersion() {
        return SCHEMA_VERSION_V2;
    }

    @Override
    public byte[] encodeLine(MetroLine line) throws StorageException {
        Objects.requireNonNull(line, "line");
        ByteArrayOutputStream baos = new ByteArrayOutputStream(128);
        try (DataOutputStream out = new DataOutputStream(baos)) {
            writeHeader(out);
            writeUuid(out, line.id());
            writeString(out, line.name());
            out.writeByte(CodecMappings.encodeLineMode(line.mode()));
            out.writeDouble(line.speed());
            writeNullableUuid(out, line.creatorUuid());
            Set<UUID> managers = line.managers();
            out.writeInt(managers.size());
            for (UUID managerId : managers) {
                writeUuid(out, managerId);
            }
            BigDecimal fare = line.fareOverride();
            if (fare == null) {
                out.writeBoolean(false);
            } else {
                out.writeBoolean(true);
                writeString(out, fare.toPlainString());
            }
            out.writeBoolean(line.isServerLine());
            return baos.toByteArray();
        } catch (IOException e) {
            throw new StorageException("storage.error.codec-encode", e);
        }
    }

    @Override
    public MetroLine decodeLine(byte[] encoded) throws StorageException {
        byte version = CodecMappings.validateHeader(encoded, CODEC_ID, SCHEMA_VERSION_V2);
        try (DataInputStream in = openPayload(encoded)) {
            UUID id = readUuid(in);
            String name = readString(in);
            LineMode mode = CodecMappings.decodeLineMode(in.readByte());
            double speed = in.readDouble();
            UUID creatorUuid = readNullableUuid(in);
            Set<UUID> managers = Collections.emptySet();
            BigDecimal fareOverride = null;
            if (version >= SCHEMA_VERSION_V2) {
                int managerCount = in.readInt();
                if (managerCount < 0 || managerCount > MAX_MANAGERS) {
                    throw new StorageException("storage.error.codec-decode");
                }
                if (managerCount > 0) {
                    managers = new LinkedHashSet<UUID>(managerCount);
                    for (int i = 0; i < managerCount; i++) {
                        managers.add(readUuid(in));
                    }
                }
                if (in.readBoolean()) {
                    fareOverride = MetroLine.parseFareOverride(readString(in));
                }
                if (in.readBoolean()) {
                    // Legacy v2.0.0-2.0.2 public lines normalize to server/creatorless lines.
                    creatorUuid = null;
                }
            }
            ensureFullyConsumed(in);
            return new MetroLine(id, name, mode, speed, creatorUuid, managers, fareOverride);
        } catch (StorageException e) {
            throw e;
        } catch (IOException | MetroException | IllegalArgumentException e) {
            throw new StorageException("storage.error.codec-decode", e);
        }
    }

    @Override
    public byte[] encodeStation(MetroStation station) throws StorageException {
        Objects.requireNonNull(station, "station");
        ByteArrayOutputStream baos = new ByteArrayOutputStream(80);
        try (DataOutputStream out = new DataOutputStream(baos)) {
            writeHeader(out);
            writeUuid(out, station.id());
            writeUuid(out, station.lineId());
            out.writeInt(station.index());
            writeString(out, station.name());
            return baos.toByteArray();
        } catch (IOException e) {
            throw new StorageException("storage.error.codec-encode", e);
        }
    }

    @Override
    public MetroStation decodeStation(byte[] encoded) throws StorageException {
        CodecMappings.validateHeader(encoded, CODEC_ID, SCHEMA_VERSION_V2);
        try (DataInputStream in = openPayload(encoded)) {
            UUID id = readUuid(in);
            UUID lineId = readUuid(in);
            int index = in.readInt();
            String name = readString(in);
            ensureFullyConsumed(in);
            return new MetroStation(id, lineId, index, name);
        } catch (StorageException e) {
            throw e;
        } catch (IOException | MetroException | IllegalArgumentException e) {
            throw new StorageException("storage.error.codec-decode", e);
        }
    }

    @Override
    public byte[] encodePlatform(MetroPlatform platform) throws StorageException {
        Objects.requireNonNull(platform, "platform");
        ByteArrayOutputStream baos = new ByteArrayOutputStream(128);
        try (DataOutputStream out = new DataOutputStream(baos)) {
            writeHeader(out);
            writeUuid(out, platform.id());
            writeUuid(out, platform.stationId());
            out.writeInt(platform.tagNumber());
            writeBlockPos(out, platform.signPos());
            writeString(out, CodecMappings.encodeDirectionNullable(platform.signFacing()));
            writeString(out, platform.launchDirection().shortName());
            out.writeByte(CodecMappings.encodePlatformBound(platform.bound()));
            writeNullableUuid(out, platform.selectedDestStationId());
            return baos.toByteArray();
        } catch (IOException e) {
            throw new StorageException("storage.error.codec-encode", e);
        }
    }

    @Override
    public MetroPlatform decodePlatform(byte[] encoded) throws StorageException {
        CodecMappings.validateHeader(encoded, CODEC_ID, SCHEMA_VERSION_V2);
        try (DataInputStream in = openPayload(encoded)) {
            UUID id = readUuid(in);
            UUID stationId = readUuid(in);
            int tagNumber = in.readInt();
            BlockPos signPos = readBlockPos(in);
            Direction signFacing = CodecMappings.decodeDirectionNullable(readString(in));
            Direction launchDirection = CodecMappings.decodeDirectionRequired(readString(in));
            PlatformBound bound = CodecMappings.decodePlatformBound(in.readByte());
            UUID selectedDest = readNullableUuid(in);
            ensureFullyConsumed(in);
            return new MetroPlatform(
                    id, stationId, tagNumber, signPos, signFacing, launchDirection, bound, selectedDest);
        } catch (StorageException e) {
            throw e;
        } catch (IOException | MetroException | IllegalArgumentException e) {
            throw new StorageException("storage.error.codec-decode", e);
        }
    }

    @Override
    public byte[] encodeRouter(MetroRouter router) throws StorageException {
        Objects.requireNonNull(router, "router");
        ByteArrayOutputStream baos = new ByteArrayOutputStream(128);
        try (DataOutputStream out = new DataOutputStream(baos)) {
            writeHeader(out);
            writeUuid(out, router.id());
            writeUuid(out, router.lineId());
            out.writeInt(router.tagNumber());
            writeBlockPos(out, router.signPos());
            writeString(out, router.facing().shortName());
            writeString(out, router.rule(0).toSyntaxString());
            writeString(out, router.rule(1).toSyntaxString());
            return baos.toByteArray();
        } catch (IOException e) {
            throw new StorageException("storage.error.codec-encode", e);
        }
    }

    @Override
    public MetroRouter decodeRouter(byte[] encoded) throws StorageException {
        CodecMappings.validateHeader(encoded, CODEC_ID, SCHEMA_VERSION_V2);
        try (DataInputStream in = openPayload(encoded)) {
            UUID id = readUuid(in);
            UUID lineId = readUuid(in);
            int tagNumber = in.readInt();
            BlockPos signPos = readBlockPos(in);
            Direction facing = CodecMappings.decodeDirectionRequired(readString(in));
            RouterRule rule1 = CodecMappings.parseRouterRule(readString(in));
            RouterRule rule2 = CodecMappings.parseRouterRule(readString(in));
            ensureFullyConsumed(in);
            return new MetroRouter(id, lineId, tagNumber, signPos, facing, rule1, rule2);
        } catch (StorageException e) {
            throw e;
        } catch (IOException | MetroException | IllegalArgumentException e) {
            throw new StorageException("storage.error.codec-decode", e);
        }
    }

    @Override
    public byte[] encodeOpenDoor(OpenDoorRecord door) throws StorageException {
        Objects.requireNonNull(door, "door");
        ByteArrayOutputStream baos = new ByteArrayOutputStream(96);
        try (DataOutputStream out = new DataOutputStream(baos)) {
            writeHeader(out);
            writeBlockPos(out, door.pos());
            writeString(out, door.blockData());
            out.writeLong(door.openedAt());
            return baos.toByteArray();
        } catch (IOException e) {
            throw new StorageException("storage.error.codec-encode", e);
        }
    }

    @Override
    public OpenDoorRecord decodeOpenDoor(byte[] encoded) throws StorageException {
        CodecMappings.validateHeader(encoded, CODEC_ID, SCHEMA_VERSION_V2);
        try (DataInputStream in = openPayload(encoded)) {
            BlockPos pos = readBlockPos(in);
            String blockData = readString(in);
            long openedAt = in.readLong();
            ensureFullyConsumed(in);
            return new OpenDoorRecord(pos, blockData, openedAt);
        } catch (StorageException e) {
            throw e;
        } catch (IOException | IllegalArgumentException e) {
            throw new StorageException("storage.error.codec-decode", e);
        }
    }

    @Override
    public byte[] encodeMeta(String value) throws StorageException {
        Objects.requireNonNull(value, "value");
        ByteArrayOutputStream baos = new ByteArrayOutputStream(32);
        try (DataOutputStream out = new DataOutputStream(baos)) {
            writeHeader(out);
            writeString(out, value);
            return baos.toByteArray();
        } catch (IOException e) {
            throw new StorageException("storage.error.codec-encode", e);
        }
    }

    @Override
    public String decodeMeta(byte[] encoded) throws StorageException {
        CodecMappings.validateHeader(encoded, CODEC_ID, SCHEMA_VERSION_V2);
        try (DataInputStream in = openPayload(encoded)) {
            String value = readString(in);
            ensureFullyConsumed(in);
            return value;
        } catch (StorageException e) {
            throw e;
        } catch (IOException e) {
            throw new StorageException("storage.error.codec-decode", e);
        }
    }

    private static void writeHeader(DataOutputStream out) throws IOException {
        out.writeByte(CODEC_ID);
        out.writeByte(SCHEMA_VERSION_V2);
    }

    private static DataInputStream openPayload(byte[] encoded) {
        return new DataInputStream(new ByteArrayInputStream(
                encoded, HEADER_SIZE, encoded.length - HEADER_SIZE));
    }

    private static void ensureFullyConsumed(DataInputStream in) throws IOException, StorageException {
        if (in.read() != -1) {
            throw new StorageException("storage.error.codec-trailing");
        }
    }

    private static void writeUuid(DataOutputStream out, UUID uuid) throws IOException {
        out.writeLong(uuid.getMostSignificantBits());
        out.writeLong(uuid.getLeastSignificantBits());
    }

    private static UUID readUuid(DataInputStream in) throws IOException {
        long msb = in.readLong();
        long lsb = in.readLong();
        return new UUID(msb, lsb);
    }

    private static void writeNullableUuid(DataOutputStream out, UUID uuid) throws IOException {
        if (uuid == null) {
            out.writeBoolean(false);
        } else {
            out.writeBoolean(true);
            writeUuid(out, uuid);
        }
    }

    private static UUID readNullableUuid(DataInputStream in) throws IOException {
        return in.readBoolean() ? readUuid(in) : null;
    }

    private static void writeBlockPos(DataOutputStream out, BlockPos pos) throws IOException {
        writeUuid(out, pos.worldId());
        out.writeInt(pos.x());
        out.writeInt(pos.y());
        out.writeInt(pos.z());
    }

    private static BlockPos readBlockPos(DataInputStream in) throws IOException {
        UUID worldId = readUuid(in);
        int x = in.readInt();
        int y = in.readInt();
        int z = in.readInt();
        return new BlockPos(worldId, x, y, z);
    }

    private static void writeString(DataOutputStream out, String value) throws IOException {
        byte[] bytes = value.getBytes(StandardCharsets.UTF_8);
        out.writeInt(bytes.length);
        out.write(bytes);
    }

    private static String readString(DataInputStream in) throws IOException, StorageException {
        int length = in.readInt();
        if (length < 0 || length > MAX_STRING_BYTES) {
            throw new StorageException("storage.error.codec-decode");
        }
        byte[] bytes = new byte[length];
        in.readFully(bytes);
        return new String(bytes, StandardCharsets.UTF_8);
    }
}
