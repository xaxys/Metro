package com.github.xaxys.metro.storage.codec;

import com.github.xaxys.metro.model.Direction;
import com.github.xaxys.metro.model.LineMode;
import com.github.xaxys.metro.model.MetroException;
import com.github.xaxys.metro.model.PlatformBound;
import com.github.xaxys.metro.model.RouterRule;
import com.github.xaxys.metro.storage.StorageException;

/**
 * Shared deterministic enum/header validation helpers for {@link RecordCodec} implementations.
 */
final class CodecMappings {

    private static final byte MODE_NORMAL = 0;
    private static final byte MODE_LOOP = 1;
    private static final byte MODE_ONEWAY = 2;

    private static final byte BOUND_BOTH = 0;
    private static final byte BOUND_FORWARD = 1;
    private static final byte BOUND_BACKWARD = 2;

    private CodecMappings() {
    }

    static byte encodeLineMode(LineMode mode) throws StorageException {
        if (mode == LineMode.NORMAL) {
            return MODE_NORMAL;
        }
        if (mode == LineMode.LOOP) {
            return MODE_LOOP;
        }
        if (mode == LineMode.ONEWAY) {
            return MODE_ONEWAY;
        }
        throw new StorageException("storage.error.codec-enum", String.valueOf(mode));
    }

    static LineMode decodeLineMode(byte code) throws StorageException {
        if (code == MODE_NORMAL) {
            return LineMode.NORMAL;
        }
        if (code == MODE_LOOP) {
            return LineMode.LOOP;
        }
        if (code == MODE_ONEWAY) {
            return LineMode.ONEWAY;
        }
        throw new StorageException("storage.error.codec-enum", Integer.valueOf(code & 0xFF));
    }

    static byte encodePlatformBound(PlatformBound bound) throws StorageException {
        if (bound == PlatformBound.BOTH) {
            return BOUND_BOTH;
        }
        if (bound == PlatformBound.FORWARD) {
            return BOUND_FORWARD;
        }
        if (bound == PlatformBound.BACKWARD) {
            return BOUND_BACKWARD;
        }
        throw new StorageException("storage.error.codec-enum", String.valueOf(bound));
    }

    static PlatformBound decodePlatformBound(byte code) throws StorageException {
        if (code == BOUND_BOTH) {
            return PlatformBound.BOTH;
        }
        if (code == BOUND_FORWARD) {
            return PlatformBound.FORWARD;
        }
        if (code == BOUND_BACKWARD) {
            return PlatformBound.BACKWARD;
        }
        throw new StorageException("storage.error.codec-enum", Integer.valueOf(code & 0xFF));
    }

    static String encodeDirectionNullable(Direction direction) {
        return direction == null ? "" : direction.shortName();
    }

    static Direction decodeDirectionNullable(String raw) throws StorageException {
        if (raw == null || raw.isEmpty()) {
            return null;
        }
        Direction direction = Direction.parse(raw);
        if (direction == null) {
            throw new StorageException("storage.error.codec-enum", raw);
        }
        return direction;
    }

    static Direction decodeDirectionRequired(String raw) throws StorageException {
        Direction direction = decodeDirectionNullable(raw);
        if (direction == null) {
            throw new StorageException("storage.error.codec-enum", String.valueOf(raw));
        }
        return direction;
    }

    static RouterRule parseRouterRule(String raw) throws StorageException {
        try {
            return RouterRule.parse(raw);
        } catch (MetroException e) {
            throw new StorageException("storage.error.codec-decode", e);
        }
    }

    static byte validateHeader(byte[] encoded, byte expectedCodecId, byte maxSchemaVersion)
            throws StorageException {
        if (encoded == null || encoded.length < RecordCodec.HEADER_SIZE) {
            throw new StorageException("storage.error.codec-truncated");
        }
        byte actualCodecId = encoded[0];
        if (actualCodecId != expectedCodecId) {
            throw new StorageException(
                    "storage.error.codec-mismatch",
                    Integer.valueOf(expectedCodecId & 0xFF),
                    Integer.valueOf(actualCodecId & 0xFF));
        }
        byte version = encoded[1];
        if (version < 1 || version > maxSchemaVersion) {
            throw new StorageException(
                    "storage.error.codec-version",
                    Integer.valueOf(version & 0xFF),
                    Integer.valueOf(maxSchemaVersion & 0xFF));
        }
        return version;
    }

    static void requireNoNul(String value) throws StorageException {
        if (value != null && value.indexOf('\0') >= 0) {
            throw new StorageException("storage.error.codec-nul");
        }
    }
}
