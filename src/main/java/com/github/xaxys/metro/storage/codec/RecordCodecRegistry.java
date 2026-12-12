package com.github.xaxys.metro.storage.codec;

import com.github.xaxys.metro.config.StorageConfig;
import com.github.xaxys.metro.storage.StorageException;

import java.util.Collections;
import java.util.HashMap;
import java.util.Map;
import java.util.Objects;

/**
 * Resolves the active encoder for writes and dispatches decoding by the leading {@code codecId}
 * byte so an existing WAL can safely mix or migrate between codecs.
 */
public final class RecordCodecRegistry {

    private final RecordCodec writeCodec;
    private final Map<Byte, RecordCodec> codecsById;

    public RecordCodecRegistry(RecordCodec writeCodec, RecordCodec... knownCodecs) {
        this.writeCodec = Objects.requireNonNull(writeCodec, "writeCodec");
        Map<Byte, RecordCodec> map = new HashMap<Byte, RecordCodec>();
        map.put(Byte.valueOf(writeCodec.codecId()), writeCodec);
        if (knownCodecs != null) {
            for (RecordCodec codec : knownCodecs) {
                if (codec != null) {
                    map.put(Byte.valueOf(codec.codecId()), codec);
                }
            }
        }
        this.codecsById = Collections.unmodifiableMap(map);
    }

    public static RecordCodecRegistry forConfig(StorageConfig.BitcaskCodec selection) {
        BuiltinBinaryCodec builtin = new BuiltinBinaryCodec();
        BubblerRecordCodec bubbler = new BubblerRecordCodec();
        RecordCodec active = selection == StorageConfig.BitcaskCodec.BUBBLER ? bubbler : builtin;
        return new RecordCodecRegistry(active, builtin, bubbler);
    }

    public RecordCodec writeCodec() {
        return writeCodec;
    }

    public RecordCodec decoderFor(byte[] encoded) throws StorageException {
        if (encoded == null || encoded.length < RecordCodec.HEADER_SIZE) {
            throw new StorageException("storage.error.codec-truncated");
        }
        byte codecId = encoded[0];
        RecordCodec codec = codecsById.get(Byte.valueOf(codecId));
        if (codec == null) {
            throw new StorageException("storage.error.codec-unknown", Integer.valueOf(codecId & 0xFF));
        }
        return codec;
    }
}
