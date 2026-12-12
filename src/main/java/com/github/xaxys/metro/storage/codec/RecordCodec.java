package com.github.xaxys.metro.storage.codec;

import com.github.xaxys.metro.model.MetroLine;
import com.github.xaxys.metro.model.MetroPlatform;
import com.github.xaxys.metro.model.MetroRouter;
import com.github.xaxys.metro.model.MetroStation;
import com.github.xaxys.metro.storage.OpenDoorRecord;
import com.github.xaxys.metro.storage.StorageException;

/**
 * Versioned binary record codec SPI for KV storage backends (spec 3).
 *
 * <p>Every encoded value MUST begin with the 2-byte header {@code codecId(1) | schemaVersion(1)}
 * followed by the codec payload so multiple codecs and schema revisions can coexist safely.
 */
public interface RecordCodec {

    int HEADER_SIZE = 2;
    byte CURRENT_SCHEMA_VERSION = 1;

    /** Unique 1-byte codec identifier written as byte 0 of every encoded value. */
    byte codecId();

    /** Short ASCII name of the codec (e.g. {@code builtin}, {@code bubbler}). */
    String name();

    /** Schema version written as byte 1 of every encoded value. */
    default byte schemaVersion() {
        return CURRENT_SCHEMA_VERSION;
    }

    byte[] encodeLine(MetroLine line) throws StorageException;

    MetroLine decodeLine(byte[] encoded) throws StorageException;

    byte[] encodeStation(MetroStation station) throws StorageException;

    MetroStation decodeStation(byte[] encoded) throws StorageException;

    byte[] encodePlatform(MetroPlatform platform) throws StorageException;

    MetroPlatform decodePlatform(byte[] encoded) throws StorageException;

    byte[] encodeRouter(MetroRouter router) throws StorageException;

    MetroRouter decodeRouter(byte[] encoded) throws StorageException;

    byte[] encodeOpenDoor(OpenDoorRecord door) throws StorageException;

    OpenDoorRecord decodeOpenDoor(byte[] encoded) throws StorageException;

    byte[] encodeMeta(String value) throws StorageException;

    String decodeMeta(byte[] encoded) throws StorageException;
}
