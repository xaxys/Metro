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
import com.github.xaxys.metro.storage.codec.bubbler.BbLine;
import com.github.xaxys.metro.storage.codec.bubbler.BbMeta;
import com.github.xaxys.metro.storage.codec.bubbler.BbOpenDoor;
import com.github.xaxys.metro.storage.codec.bubbler.BbPlatform;
import com.github.xaxys.metro.storage.codec.bubbler.BbRouter;
import com.github.xaxys.metro.storage.codec.bubbler.BbStation;

import java.math.BigDecimal;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Objects;
import java.util.Set;
import java.util.UUID;

/**
 * {@link RecordCodec} implementation backed by classes generated with Bubbler v3.2.0 from
 * {@code src/main/bubbler/metro.bb}.
 *
 * <p>Writes use {@code codecId = 2, schemaVersion = 2} with {@link BubblerTlvFrame} fixed-header
 * TLV extension framing so new optional fields can be appended as {@link TlvExtension} chunks
 * without breaking older readers or altering the v1 base struct layout. Reads accept both
 * {@code schemaVersion = 2} (TLV framed) and legacy {@code schemaVersion = 1} (unframed raw
 * {@code Bb*} struct) records.
 */
public final class BubblerRecordCodec implements RecordCodec {

    public static final byte CODEC_ID = 2;
    public static final String CODEC_NAME = "bubbler";
    public static final byte SCHEMA_VERSION_V1 = 1;
    public static final byte SCHEMA_VERSION_TLV = 2;

    /** TLV extension ID on {@link BubblerTlvFrame#ENTITY_LINE}: packed 16-byte MSB/LSB manager UUIDs. */
    public static final int EXT_LINE_MANAGERS = 1;
    /** TLV extension ID on {@link BubblerTlvFrame#ENTITY_LINE}: UTF-8 plain decimal fare override. */
    public static final int EXT_LINE_FARE_OVERRIDE = 2;
    /** TLV extension ID on {@link BubblerTlvFrame#ENTITY_LINE}: 1-byte boolean (0 or 1) public-line flag. */
    public static final int EXT_LINE_PUBLIC_LINE = 3;

    private static final int UUID_BYTES = 16;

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
        return SCHEMA_VERSION_TLV;
    }

    @Override
    public byte[] encodeLine(MetroLine line) throws StorageException {
        return encodeLine(line, Collections.<TlvExtension>emptyList());
    }

    /** Encodes a {@link MetroLine} as a schemaVersion 2 TLV frame with optional extension chunks. */
    public byte[] encodeLine(MetroLine line, List<TlvExtension> extensions) throws StorageException {
        Objects.requireNonNull(line, "line");
        CodecMappings.requireNoNul(line.name());
        BbLine bb = new BbLine();
        bb.setIdMsb(line.id().getMostSignificantBits());
        bb.setIdLsb(line.id().getLeastSignificantBits());
        bb.setName(line.name());
        bb.setMode(CodecMappings.encodeLineMode(line.mode()));
        bb.setSpeed(line.speed());
        UUID creator = line.creatorUuid();
        if (creator != null) {
            bb.setHasCreator(true);
            bb.setCreatorMsb(creator.getMostSignificantBits());
            bb.setCreatorLsb(creator.getLeastSignificantBits());
        }
        List<TlvExtension> merged = mergeLineExtensions(line, extensions);
        return BubblerTlvFrame.encode(BubblerTlvFrame.ENTITY_LINE, bb.encodeSize(), bb::encode, merged);
    }

    @Override
    public MetroLine decodeLine(byte[] encoded) throws StorageException {
        BbLine bb = new BbLine();
        BubblerTlvFrame frame = decodeBaseWithOptionalFrame(
                encoded, BubblerTlvFrame.ENTITY_LINE, bb::decodeSize, bb::decode);
        try {
            UUID id = new UUID(bb.getIdMsb(), bb.getIdLsb());
            LineMode mode = CodecMappings.decodeLineMode(bb.getMode());
            UUID creator = bb.getHasCreator() ? new UUID(bb.getCreatorMsb(), bb.getCreatorLsb()) : null;
            Set<UUID> managers = Collections.emptySet();
            BigDecimal fareOverride = null;
            boolean publicLine = (creator == null);
            if (frame != null) {
                TlvExtension managersExt = frame.findExtension(EXT_LINE_MANAGERS);
                if (managersExt != null) {
                    managers = decodePackedUuids(managersExt.payloadUnsafe());
                }
                TlvExtension fareExt = frame.findExtension(EXT_LINE_FARE_OVERRIDE);
                if (fareExt != null) {
                    fareOverride = decodeFareOverride(fareExt.payloadUnsafe());
                }
                TlvExtension publicExt = frame.findExtension(EXT_LINE_PUBLIC_LINE);
                if (publicExt != null) {
                    publicLine = decodePublicLineFlag(publicExt.payloadUnsafe());
                }
            }
            return new MetroLine(id, bb.getName(), mode, bb.getSpeed(), creator, managers, fareOverride, publicLine);
        } catch (StorageException e) {
            throw e;
        } catch (MetroException | IllegalArgumentException e) {
            throw new StorageException("storage.error.codec-decode", e);
        }
    }

    private static List<TlvExtension> mergeLineExtensions(MetroLine line, List<TlvExtension> extra) {
        boolean hasManagers = !line.managers().isEmpty();
        boolean hasFare = line.fareOverride() != null;
        boolean hasNonDefaultPublic = line.publicLine() != (line.creatorUuid() == null);
        boolean hasExtra = extra != null && !extra.isEmpty();
        if (!hasManagers && !hasFare && !hasNonDefaultPublic) {
            return hasExtra ? extra : Collections.<TlvExtension>emptyList();
        }
        int capacity = (hasManagers ? 1 : 0) + (hasFare ? 1 : 0) + (hasNonDefaultPublic ? 1 : 0)
                + (hasExtra ? extra.size() : 0);
        List<TlvExtension> combined = new ArrayList<TlvExtension>(capacity);
        if (hasManagers) {
            combined.add(TlvExtension.of(EXT_LINE_MANAGERS, encodePackedUuids(line.managers())));
        }
        if (hasFare) {
            combined.add(TlvExtension.of(
                    EXT_LINE_FARE_OVERRIDE,
                    line.fareOverride().toPlainString().getBytes(StandardCharsets.UTF_8)));
        }
        if (hasNonDefaultPublic) {
            combined.add(TlvExtension.of(
                    EXT_LINE_PUBLIC_LINE,
                    new byte[] {line.publicLine() ? (byte) 1 : (byte) 0}));
        }
        if (hasExtra) {
            combined.addAll(extra);
        }
        return combined;
    }

    private static byte[] encodePackedUuids(Set<UUID> uuids) {
        byte[] out = new byte[uuids.size() * UUID_BYTES];
        int offset = 0;
        for (UUID uuid : uuids) {
            writeLongBE(out, offset, uuid.getMostSignificantBits());
            writeLongBE(out, offset + 8, uuid.getLeastSignificantBits());
            offset += UUID_BYTES;
        }
        return out;
    }

    private static Set<UUID> decodePackedUuids(byte[] payload) throws StorageException {
        if (payload.length % UUID_BYTES != 0) {
            throw new StorageException("storage.error.codec-decode");
        }
        int count = payload.length / UUID_BYTES;
        if (count == 0) {
            return Collections.emptySet();
        }
        Set<UUID> result = new LinkedHashSet<UUID>(count);
        for (int i = 0; i < count; i++) {
            int offset = i * UUID_BYTES;
            long msb = readLongBE(payload, offset);
            long lsb = readLongBE(payload, offset + 8);
            result.add(new UUID(msb, lsb));
        }
        return result;
    }

    private static BigDecimal decodeFareOverride(byte[] payload) throws StorageException {
        if (payload.length == 0 || payload.length > 64) {
            throw new StorageException("storage.error.codec-decode");
        }
        String raw = new String(payload, StandardCharsets.UTF_8);
        try {
            return MetroLine.parseFareOverride(raw);
        } catch (IllegalArgumentException e) {
            throw new StorageException("storage.error.codec-decode", e);
        }
    }

    private static boolean decodePublicLineFlag(byte[] payload) throws StorageException {
        if (payload.length != 1 || (payload[0] != 0 && payload[0] != 1)) {
            throw new StorageException("storage.error.codec-decode");
        }
        return payload[0] == 1;
    }

    private static void writeLongBE(byte[] buf, int offset, long value) {
        buf[offset] = (byte) (value >>> 56);
        buf[offset + 1] = (byte) (value >>> 48);
        buf[offset + 2] = (byte) (value >>> 40);
        buf[offset + 3] = (byte) (value >>> 32);
        buf[offset + 4] = (byte) (value >>> 24);
        buf[offset + 5] = (byte) (value >>> 16);
        buf[offset + 6] = (byte) (value >>> 8);
        buf[offset + 7] = (byte) value;
    }

    private static long readLongBE(byte[] buf, int offset) {
        return (((long) buf[offset] & 0xFFL) << 56)
                | (((long) buf[offset + 1] & 0xFFL) << 48)
                | (((long) buf[offset + 2] & 0xFFL) << 40)
                | (((long) buf[offset + 3] & 0xFFL) << 32)
                | (((long) buf[offset + 4] & 0xFFL) << 24)
                | (((long) buf[offset + 5] & 0xFFL) << 16)
                | (((long) buf[offset + 6] & 0xFFL) << 8)
                | ((long) buf[offset + 7] & 0xFFL);
    }

    @Override
    public byte[] encodeStation(MetroStation station) throws StorageException {
        return encodeStation(station, Collections.<TlvExtension>emptyList());
    }

    /** Encodes a {@link MetroStation} as a schemaVersion 2 TLV frame with optional extension chunks. */
    public byte[] encodeStation(MetroStation station, List<TlvExtension> extensions) throws StorageException {
        Objects.requireNonNull(station, "station");
        CodecMappings.requireNoNul(station.name());
        BbStation bb = new BbStation();
        bb.setIdMsb(station.id().getMostSignificantBits());
        bb.setIdLsb(station.id().getLeastSignificantBits());
        bb.setLineIdMsb(station.lineId().getMostSignificantBits());
        bb.setLineIdLsb(station.lineId().getLeastSignificantBits());
        bb.setStationIndex(station.index());
        bb.setName(station.name());
        return BubblerTlvFrame.encode(BubblerTlvFrame.ENTITY_STATION, bb.encodeSize(), bb::encode, extensions);
    }

    @Override
    public MetroStation decodeStation(byte[] encoded) throws StorageException {
        BbStation bb = new BbStation();
        decodeBaseWithOptionalFrame(encoded, BubblerTlvFrame.ENTITY_STATION, bb::decodeSize, bb::decode);
        try {
            UUID id = new UUID(bb.getIdMsb(), bb.getIdLsb());
            UUID lineId = new UUID(bb.getLineIdMsb(), bb.getLineIdLsb());
            return new MetroStation(id, lineId, bb.getStationIndex(), bb.getName());
        } catch (MetroException | IllegalArgumentException e) {
            throw new StorageException("storage.error.codec-decode", e);
        }
    }

    @Override
    public byte[] encodePlatform(MetroPlatform platform) throws StorageException {
        return encodePlatform(platform, Collections.<TlvExtension>emptyList());
    }

    /** Encodes a {@link MetroPlatform} as a schemaVersion 2 TLV frame with optional extension chunks. */
    public byte[] encodePlatform(MetroPlatform platform, List<TlvExtension> extensions) throws StorageException {
        Objects.requireNonNull(platform, "platform");
        BbPlatform bb = new BbPlatform();
        bb.setIdMsb(platform.id().getMostSignificantBits());
        bb.setIdLsb(platform.id().getLeastSignificantBits());
        bb.setStationIdMsb(platform.stationId().getMostSignificantBits());
        bb.setStationIdLsb(platform.stationId().getLeastSignificantBits());
        bb.setTagNumber(platform.tagNumber());
        BlockPos pos = platform.signPos();
        bb.setWorldIdMsb(pos.worldId().getMostSignificantBits());
        bb.setWorldIdLsb(pos.worldId().getLeastSignificantBits());
        bb.setPosX(pos.x());
        bb.setPosY(pos.y());
        bb.setPosZ(pos.z());
        bb.setSignFacing(CodecMappings.encodeDirectionNullable(platform.signFacing()));
        bb.setLaunchDirection(platform.launchDirection().shortName());
        bb.setBound(CodecMappings.encodePlatformBound(platform.bound()));
        UUID dest = platform.selectedDestStationId();
        if (dest != null) {
            bb.setHasSelectedDest(true);
            bb.setSelectedDestMsb(dest.getMostSignificantBits());
            bb.setSelectedDestLsb(dest.getLeastSignificantBits());
        }
        return BubblerTlvFrame.encode(BubblerTlvFrame.ENTITY_PLATFORM, bb.encodeSize(), bb::encode, extensions);
    }

    @Override
    public MetroPlatform decodePlatform(byte[] encoded) throws StorageException {
        BbPlatform bb = new BbPlatform();
        decodeBaseWithOptionalFrame(encoded, BubblerTlvFrame.ENTITY_PLATFORM, bb::decodeSize, bb::decode);
        try {
            UUID id = new UUID(bb.getIdMsb(), bb.getIdLsb());
            UUID stationId = new UUID(bb.getStationIdMsb(), bb.getStationIdLsb());
            BlockPos pos = new BlockPos(
                    new UUID(bb.getWorldIdMsb(), bb.getWorldIdLsb()),
                    bb.getPosX(),
                    bb.getPosY(),
                    bb.getPosZ());
            Direction signFacing = CodecMappings.decodeDirectionNullable(bb.getSignFacing());
            Direction launchDirection = CodecMappings.decodeDirectionRequired(bb.getLaunchDirection());
            PlatformBound bound = CodecMappings.decodePlatformBound(bb.getBound());
            UUID selectedDest = bb.getHasSelectedDest()
                    ? new UUID(bb.getSelectedDestMsb(), bb.getSelectedDestLsb())
                    : null;
            return new MetroPlatform(
                    id, stationId, bb.getTagNumber(), pos, signFacing, launchDirection, bound, selectedDest);
        } catch (MetroException | IllegalArgumentException e) {
            throw new StorageException("storage.error.codec-decode", e);
        }
    }

    @Override
    public byte[] encodeRouter(MetroRouter router) throws StorageException {
        return encodeRouter(router, Collections.<TlvExtension>emptyList());
    }

    /** Encodes a {@link MetroRouter} as a schemaVersion 2 TLV frame with optional extension chunks. */
    public byte[] encodeRouter(MetroRouter router, List<TlvExtension> extensions) throws StorageException {
        Objects.requireNonNull(router, "router");
        String rule1 = router.rule(0).toSyntaxString();
        String rule2 = router.rule(1).toSyntaxString();
        CodecMappings.requireNoNul(rule1);
        CodecMappings.requireNoNul(rule2);
        BbRouter bb = new BbRouter();
        bb.setIdMsb(router.id().getMostSignificantBits());
        bb.setIdLsb(router.id().getLeastSignificantBits());
        bb.setLineIdMsb(router.lineId().getMostSignificantBits());
        bb.setLineIdLsb(router.lineId().getLeastSignificantBits());
        bb.setTagNumber(router.tagNumber());
        BlockPos pos = router.signPos();
        bb.setWorldIdMsb(pos.worldId().getMostSignificantBits());
        bb.setWorldIdLsb(pos.worldId().getLeastSignificantBits());
        bb.setPosX(pos.x());
        bb.setPosY(pos.y());
        bb.setPosZ(pos.z());
        bb.setFacing(router.facing().shortName());
        bb.setRule1(rule1);
        bb.setRule2(rule2);
        return BubblerTlvFrame.encode(BubblerTlvFrame.ENTITY_ROUTER, bb.encodeSize(), bb::encode, extensions);
    }

    @Override
    public MetroRouter decodeRouter(byte[] encoded) throws StorageException {
        BbRouter bb = new BbRouter();
        decodeBaseWithOptionalFrame(encoded, BubblerTlvFrame.ENTITY_ROUTER, bb::decodeSize, bb::decode);
        try {
            UUID id = new UUID(bb.getIdMsb(), bb.getIdLsb());
            UUID lineId = new UUID(bb.getLineIdMsb(), bb.getLineIdLsb());
            BlockPos pos = new BlockPos(
                    new UUID(bb.getWorldIdMsb(), bb.getWorldIdLsb()),
                    bb.getPosX(),
                    bb.getPosY(),
                    bb.getPosZ());
            Direction facing = CodecMappings.decodeDirectionRequired(bb.getFacing());
            RouterRule rule1 = CodecMappings.parseRouterRule(bb.getRule1());
            RouterRule rule2 = CodecMappings.parseRouterRule(bb.getRule2());
            return new MetroRouter(id, lineId, bb.getTagNumber(), pos, facing, rule1, rule2);
        } catch (MetroException | IllegalArgumentException e) {
            throw new StorageException("storage.error.codec-decode", e);
        }
    }

    @Override
    public byte[] encodeOpenDoor(OpenDoorRecord door) throws StorageException {
        return encodeOpenDoor(door, Collections.<TlvExtension>emptyList());
    }

    /** Encodes an {@link OpenDoorRecord} as a schemaVersion 2 TLV frame with optional extension chunks. */
    public byte[] encodeOpenDoor(OpenDoorRecord door, List<TlvExtension> extensions) throws StorageException {
        Objects.requireNonNull(door, "door");
        CodecMappings.requireNoNul(door.blockData());
        BbOpenDoor bb = new BbOpenDoor();
        BlockPos pos = door.pos();
        bb.setWorldIdMsb(pos.worldId().getMostSignificantBits());
        bb.setWorldIdLsb(pos.worldId().getLeastSignificantBits());
        bb.setPosX(pos.x());
        bb.setPosY(pos.y());
        bb.setPosZ(pos.z());
        bb.setBlockData(door.blockData());
        bb.setOpenedAt(door.openedAt());
        return BubblerTlvFrame.encode(BubblerTlvFrame.ENTITY_OPEN_DOOR, bb.encodeSize(), bb::encode, extensions);
    }

    @Override
    public OpenDoorRecord decodeOpenDoor(byte[] encoded) throws StorageException {
        BbOpenDoor bb = new BbOpenDoor();
        decodeBaseWithOptionalFrame(encoded, BubblerTlvFrame.ENTITY_OPEN_DOOR, bb::decodeSize, bb::decode);
        try {
            BlockPos pos = new BlockPos(
                    new UUID(bb.getWorldIdMsb(), bb.getWorldIdLsb()),
                    bb.getPosX(),
                    bb.getPosY(),
                    bb.getPosZ());
            return new OpenDoorRecord(pos, bb.getBlockData(), bb.getOpenedAt());
        } catch (IllegalArgumentException e) {
            throw new StorageException("storage.error.codec-decode", e);
        }
    }

    @Override
    public byte[] encodeMeta(String value) throws StorageException {
        return encodeMeta(value, Collections.<TlvExtension>emptyList());
    }

    /** Encodes a metadata string as a schemaVersion 2 TLV frame with optional extension chunks. */
    public byte[] encodeMeta(String value, List<TlvExtension> extensions) throws StorageException {
        Objects.requireNonNull(value, "value");
        CodecMappings.requireNoNul(value);
        BbMeta bb = new BbMeta();
        bb.setMetaValue(value);
        return BubblerTlvFrame.encode(BubblerTlvFrame.ENTITY_META, bb.encodeSize(), bb::encode, extensions);
    }

    @Override
    public String decodeMeta(byte[] encoded) throws StorageException {
        BbMeta bb = new BbMeta();
        decodeBaseWithOptionalFrame(encoded, BubblerTlvFrame.ENTITY_META, bb::decodeSize, bb::decode);
        return bb.getMetaValue();
    }

    /**
     * Decodes a Bubbler entity base struct across both {@link #SCHEMA_VERSION_V1} (unframed legacy)
     * and {@link #SCHEMA_VERSION_TLV} (TLV framed) encodings.
     *
     * @return the decoded {@link BubblerTlvFrame} for schemaVersion 2 records, or {@code null} for
     *         legacy schemaVersion 1 records (which contain no TLV extensions)
     */
    static BubblerTlvFrame decodeBaseWithOptionalFrame(
            byte[] encoded,
            byte expectedEntityType,
            BubblerTlvFrame.SizeDecoder sizeDecoder,
            BubblerTlvFrame.BodyDecoder bodyDecoder) throws StorageException {
        byte schemaVersion = CodecMappings.validateHeader(encoded, CODEC_ID, SCHEMA_VERSION_TLV);
        if (schemaVersion == SCHEMA_VERSION_V1) {
            BubblerTlvFrame.decodeExactSlice(
                    encoded,
                    HEADER_SIZE,
                    encoded.length - HEADER_SIZE,
                    sizeDecoder,
                    bodyDecoder);
            return null;
        }
        BubblerTlvFrame frame = BubblerTlvFrame.decodeValidatedV2(encoded, expectedEntityType);
        frame.decodeBase(sizeDecoder, bodyDecoder);
        return frame;
    }
}
