package com.github.xaxys.metro.storage.codec;

import com.github.xaxys.metro.storage.StorageException;

import java.util.Arrays;
import java.util.Objects;

/**
 * Immutable TLV (Type-Length-Value) extension chunk attached to a framed Bubbler record.
 *
 * <p>Wire layout: {@code BbExtHeader(uint16 ext_id, uint32 ext_len)} followed by {@code ext_len}
 * opaque payload bytes (typically another Bubbler-generated struct). Unknown {@code extId}s are
 * skipped cleanly by older readers, enabling in-place forward and backward schema evolution.
 */
public final class TlvExtension {

    public static final int MIN_EXT_ID = 0;
    public static final int MAX_EXT_ID = 0xFFFF;

    private static final byte[] EMPTY_BYTES = new byte[0];

    private final int extId;
    private final byte[] payload;

    public TlvExtension(int extId, byte[] payload) {
        if (extId < MIN_EXT_ID || extId > MAX_EXT_ID) {
            throw new IllegalArgumentException(
                    "extId out of uint16 range [0..65535]: " + extId);
        }
        Objects.requireNonNull(payload, "payload");
        this.extId = extId;
        this.payload = payload.length == 0 ? EMPTY_BYTES : payload.clone();
    }

    TlvExtension(int extId, byte[] ownedPayload, boolean trusted) {
        this.extId = extId;
        this.payload = ownedPayload.length == 0 ? EMPTY_BYTES : ownedPayload;
    }

    public static TlvExtension of(int extId, byte[] payload) {
        return new TlvExtension(extId, payload);
    }

    /** Unsigned 16-bit extension identifier ({@code 0..65535}). */
    public int extId() {
        return extId;
    }

    /** Byte length of the extension payload. */
    public int payloadLength() {
        return payload.length;
    }

    /** Returns a defensive copy of the extension payload bytes. */
    public byte[] payload() {
        return payload.length == 0 ? EMPTY_BYTES : payload.clone();
    }

    byte[] payloadUnsafe() {
        return payload;
    }

    /**
     * Decodes this extension's payload with a Bubbler-generated struct, verifying that the entire
     * payload slice is consumed with no truncation or trailing bytes.
     */
    public void decodePayload(
            BubblerTlvFrame.SizeDecoder sizeDecoder,
            BubblerTlvFrame.BodyDecoder bodyDecoder) throws StorageException {
        BubblerTlvFrame.decodeExact(this.payload, sizeDecoder, bodyDecoder);
    }

    @Override
    public boolean equals(Object obj) {
        if (this == obj) {
            return true;
        }
        if (!(obj instanceof TlvExtension)) {
            return false;
        }
        TlvExtension other = (TlvExtension) obj;
        return this.extId == other.extId && Arrays.equals(this.payload, other.payload);
    }

    @Override
    public int hashCode() {
        int result = 17;
        result = 31 * result + extId;
        result = 31 * result + Arrays.hashCode(payload);
        return result;
    }

    @Override
    public String toString() {
        return "TlvExtension{extId=" + extId + ", payloadLength=" + payload.length + "}";
    }
}
