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

import java.util.Objects;
import java.util.UUID;

/**
 * {@link RecordCodec} implementation backed by classes generated with Bubbler v3.2.0 from
 * {@code src/main/bubbler/metro.bb}.
 *
 * <p>Bubbler does not support in-place schema evolution, so every encoded value is strictly
 * prefixed with {@code codecId(1) = 2 | schemaVersion(1) = 1} before the Bubbler struct bytes.
 */
public final class BubblerRecordCodec implements RecordCodec {

    public static final byte CODEC_ID = 2;
    public static final String CODEC_NAME = "bubbler";

    @Override
    public byte codecId() {
        return CODEC_ID;
    }

    @Override
    public String name() {
        return CODEC_NAME;
    }

    @Override
    public byte[] encodeLine(MetroLine line) throws StorageException {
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
        return wrapWithHeader(bb.encodeSize(), bb::encode);
    }

    @Override
    public MetroLine decodeLine(byte[] encoded) throws StorageException {
        CodecMappings.validateHeader(encoded, CODEC_ID, CURRENT_SCHEMA_VERSION);
        BbLine bb = new BbLine();
        int read = bb.decode(encoded, HEADER_SIZE);
        verifyExactRead(encoded, read);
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
        Objects.requireNonNull(station, "station");
        CodecMappings.requireNoNul(station.name());
        BbStation bb = new BbStation();
        bb.setIdMsb(station.id().getMostSignificantBits());
        bb.setIdLsb(station.id().getLeastSignificantBits());
        bb.setLineIdMsb(station.lineId().getMostSignificantBits());
        bb.setLineIdLsb(station.lineId().getLeastSignificantBits());
        bb.setStationIndex(station.index());
        bb.setName(station.name());
        return wrapWithHeader(bb.encodeSize(), bb::encode);
    }

    @Override
    public MetroStation decodeStation(byte[] encoded) throws StorageException {
        CodecMappings.validateHeader(encoded, CODEC_ID, CURRENT_SCHEMA_VERSION);
        BbStation bb = new BbStation();
        int read = bb.decode(encoded, HEADER_SIZE);
        verifyExactRead(encoded, read);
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
        return wrapWithHeader(bb.encodeSize(), bb::encode);
    }

    @Override
    public MetroPlatform decodePlatform(byte[] encoded) throws StorageException {
        CodecMappings.validateHeader(encoded, CODEC_ID, CURRENT_SCHEMA_VERSION);
        BbPlatform bb = new BbPlatform();
        int read = bb.decode(encoded, HEADER_SIZE);
        verifyExactRead(encoded, read);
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
        return wrapWithHeader(bb.encodeSize(), bb::encode);
    }

    @Override
    public MetroRouter decodeRouter(byte[] encoded) throws StorageException {
        CodecMappings.validateHeader(encoded, CODEC_ID, CURRENT_SCHEMA_VERSION);
        BbRouter bb = new BbRouter();
        int read = bb.decode(encoded, HEADER_SIZE);
        verifyExactRead(encoded, read);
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
        return wrapWithHeader(bb.encodeSize(), bb::encode);
    }

    @Override
    public OpenDoorRecord decodeOpenDoor(byte[] encoded) throws StorageException {
        CodecMappings.validateHeader(encoded, CODEC_ID, CURRENT_SCHEMA_VERSION);
        BbOpenDoor bb = new BbOpenDoor();
        int read = bb.decode(encoded, HEADER_SIZE);
        verifyExactRead(encoded, read);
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
        Objects.requireNonNull(value, "value");
        CodecMappings.requireNoNul(value);
        BbMeta bb = new BbMeta();
        bb.setMetaValue(value);
        return wrapWithHeader(bb.encodeSize(), bb::encode);
    }

    @Override
    public String decodeMeta(byte[] encoded) throws StorageException {
        CodecMappings.validateHeader(encoded, CODEC_ID, CURRENT_SCHEMA_VERSION);
        BbMeta bb = new BbMeta();
        int read = bb.decode(encoded, HEADER_SIZE);
        verifyExactRead(encoded, read);
        return bb.getMetaValue();
    }

    private static byte[] wrapWithHeader(int payloadSize, PayloadWriter writer) {
        byte[] out = new byte[HEADER_SIZE + payloadSize];
        out[0] = CODEC_ID;
        out[1] = CURRENT_SCHEMA_VERSION;
        writer.write(out, HEADER_SIZE);
        return out;
    }

    private static void verifyExactRead(byte[] encoded, int bytesRead) throws StorageException {
        if (bytesRead < 0) {
            throw new StorageException("storage.error.codec-decode");
        }
        if (HEADER_SIZE + bytesRead != encoded.length) {
            throw new StorageException("storage.error.codec-trailing");
        }
    }

    private interface PayloadWriter {
        int write(byte[] buffer, int offset);
    }
}
