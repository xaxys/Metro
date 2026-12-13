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

import java.util.Collections;
import java.util.List;
import java.util.Objects;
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
        return BubblerTlvFrame.encode(BubblerTlvFrame.ENTITY_LINE, bb.encodeSize(), bb::encode, extensions);
    }

    @Override
    public MetroLine decodeLine(byte[] encoded) throws StorageException {
        BbLine bb = new BbLine();
        decodeBaseWithOptionalFrame(encoded, BubblerTlvFrame.ENTITY_LINE, bb::decodeSize, bb::decode);
        try {
            UUID id = new UUID(bb.getIdMsb(), bb.getIdLsb());
            LineMode mode = CodecMappings.decodeLineMode(bb.getMode());
            UUID creator = bb.getHasCreator() ? new UUID(bb.getCreatorMsb(), bb.getCreatorLsb()) : null;
            return new MetroLine(id, bb.getName(), mode, bb.getSpeed(), creator);
        } catch (MetroException | IllegalArgumentException e) {
            throw new StorageException("storage.error.codec-decode", e);
        }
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
