package com.github.xaxys.metro.storage.codec;

import com.github.xaxys.metro.storage.StorageException;
import com.github.xaxys.metro.storage.codec.bubbler.BbExtHeader;
import com.github.xaxys.metro.storage.codec.bubbler.BbRecordHeader;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.List;
import java.util.Objects;

/**
 * Fixed-header TLV extension frame for schemaVersion 2 Bubbler records.
 *
 * <p>Wire layout:
 * <pre>
 *   [0]      uint8  codecId       = 2 (Bubbler)
 *   [1]      uint8  schemaVersion = 2 (TLV framed)
 *   [2..13]  BbRecordHeader (12 bytes):
 *              uint8  magic        = 0xB7
 *              uint8  entity_type  (1=Line, 2=Station, 3=Platform, 4=Router, 5=OpenDoor, 6=Meta)
 *              uint8  base_version = 1
 *              uint8  flags        = 0 (advisory flags; ignored on read for forward compatibility)
 *              uint32 base_len     (byte length of base Bb* entity struct)
 *              uint16 ext_count    (number of trailing TLV extension chunks)
 *              uint16 reserved     = 0 (must be zero on write; ignored on read)
 *   [14 .. 14+base_len-1]
 *            Base Bubbler struct body (BbLine, BbStation, BbPlatform, BbRouter, BbOpenDoor, BbMeta)
 *   Repeated ext_count times:
 *            BbExtHeader (6 bytes: uint16 ext_id, uint32 ext_len)
 *            byte[ext_len] extension payload
 * </pre>
 */
public final class BubblerTlvFrame {

    public static final byte MAGIC = (byte) 0xB7;
    public static final byte BASE_VERSION_V1 = 1;

    public static final byte ENTITY_LINE = 1;
    public static final byte ENTITY_STATION = 2;
    public static final byte ENTITY_PLATFORM = 3;
    public static final byte ENTITY_ROUTER = 4;
    public static final byte ENTITY_OPEN_DOOR = 5;
    public static final byte ENTITY_META = 6;

    public static final int RECORD_HEADER_SIZE = BbRecordHeader.size();
    public static final int EXT_HEADER_SIZE = BbExtHeader.size();
    public static final int MIN_FRAME_SIZE = RecordCodec.HEADER_SIZE + RECORD_HEADER_SIZE;
    public static final int MAX_EXT_COUNT = 0xFFFF;

    private static final byte[] EMPTY_BYTES = new byte[0];

    private final byte entityType;
    private final byte baseVersion;
    private final byte flags;
    private final short reserved;
    private final byte[] baseBody;
    private final List<TlvExtension> extensions;

    public BubblerTlvFrame(byte entityType, byte[] baseBody, List<TlvExtension> extensions) {
        this(entityType, BASE_VERSION_V1, (byte) 0, (short) 0, baseBody, extensions);
    }

    public BubblerTlvFrame(
            byte entityType,
            byte baseVersion,
            byte flags,
            short reserved,
            byte[] baseBody,
            List<TlvExtension> extensions) {
        Objects.requireNonNull(baseBody, "baseBody");
        List<TlvExtension> copiedExts = copyExtensions(extensions);
        if (copiedExts.size() > MAX_EXT_COUNT) {
            throw new IllegalArgumentException(
                    "extension count exceeds uint16 max (65535): " + copiedExts.size());
        }
        this.entityType = entityType;
        this.baseVersion = baseVersion;
        this.flags = flags;
        this.reserved = reserved;
        this.baseBody = baseBody.length == 0 ? EMPTY_BYTES : baseBody.clone();
        this.extensions = copiedExts;
    }

    private BubblerTlvFrame(
            byte entityType,
            byte baseVersion,
            byte flags,
            short reserved,
            byte[] ownedBaseBody,
            List<TlvExtension> ownedUnmodifiableExtensions,
            boolean trusted) {
        this.entityType = entityType;
        this.baseVersion = baseVersion;
        this.flags = flags;
        this.reserved = reserved;
        this.baseBody = ownedBaseBody.length == 0 ? EMPTY_BYTES : ownedBaseBody;
        this.extensions = ownedUnmodifiableExtensions;
    }

    public byte entityType() {
        return entityType;
    }

    public byte baseVersion() {
        return baseVersion;
    }

    public byte flags() {
        return flags;
    }

    public short reserved() {
        return reserved;
    }

    public int baseBodyLength() {
        return baseBody.length;
    }

    /** Returns a defensive copy of the base Bubbler struct bytes. */
    public byte[] baseBody() {
        return baseBody.length == 0 ? EMPTY_BYTES : baseBody.clone();
    }

    /**
     * Decodes the base body slice into a Bubbler-generated struct, requiring exact consumption of
     * {@code base_len} bytes.
     */
    public void decodeBase(SizeDecoder sizeDecoder, BodyDecoder bodyDecoder) throws StorageException {
        decodeExact(this.baseBody, sizeDecoder, bodyDecoder);
    }

    /** Returns all TLV extensions in wire order (unmodifiable). */
    public List<TlvExtension> extensions() {
        return extensions;
    }

    public int extensionCount() {
        return extensions.size();
    }

    public boolean hasExtension(int extId) {
        return findExtension(extId) != null;
    }

    /** Returns the first extension matching {@code extId} from a nullable frame, or {@code null}. */
    public static TlvExtension findExtension(BubblerTlvFrame frame, int extId) {
        return frame == null ? null : frame.findExtension(extId);
    }

    /** Returns the first extension matching {@code extId}, or {@code null} if not present. */
    public TlvExtension findExtension(int extId) {
        for (int i = 0; i < extensions.size(); i++) {
            TlvExtension ext = extensions.get(i);
            if (ext.extId() == extId) {
                return ext;
            }
        }
        return null;
    }

    /** Returns all extensions matching {@code extId} in wire order (unmodifiable). */
    public List<TlvExtension> findExtensions(int extId) {
        List<TlvExtension> matches = null;
        for (int i = 0; i < extensions.size(); i++) {
            TlvExtension ext = extensions.get(i);
            if (ext.extId() == extId) {
                if (matches == null) {
                    matches = new ArrayList<TlvExtension>(2);
                }
                matches.add(ext);
            }
        }
        return matches == null ? Collections.<TlvExtension>emptyList() : Collections.unmodifiableList(matches);
    }

    /**
     * Returns a defensive copy of the payload for the first extension matching {@code extId},
     * or {@code null} if not present.
     */
    public byte[] findExtensionPayload(int extId) {
        TlvExtension ext = findExtension(extId);
        return ext == null ? null : ext.payload();
    }

    /** Returns a new frame with {@code extension} appended after existing extensions. */
    public BubblerTlvFrame withAddedExtension(TlvExtension extension) {
        Objects.requireNonNull(extension, "extension");
        return withAddedExtensions(Collections.singletonList(extension));
    }

    /** Returns a new frame with {@code extraExtensions} appended after existing extensions. */
    public BubblerTlvFrame withAddedExtensions(List<TlvExtension> extraExtensions) {
        Objects.requireNonNull(extraExtensions, "extraExtensions");
        if (extraExtensions.isEmpty()) {
            return this;
        }
        int newSize = this.extensions.size() + extraExtensions.size();
        if (newSize < 0 || newSize > MAX_EXT_COUNT) {
            throw new IllegalArgumentException(
                    "extension count exceeds uint16 max (65535): " + newSize);
        }
        List<TlvExtension> merged = new ArrayList<TlvExtension>(newSize);
        merged.addAll(this.extensions);
        for (int i = 0; i < extraExtensions.size(); i++) {
            merged.add(Objects.requireNonNull(extraExtensions.get(i), "extraExtensions[" + i + "]"));
        }
        return new BubblerTlvFrame(
                this.entityType,
                this.baseVersion,
                this.flags,
                this.reserved,
                this.baseBody,
                Collections.unmodifiableList(merged),
                true);
    }

    /** Encodes this frame into a complete schemaVersion 2 Bubbler record byte array. */
    public byte[] encode() throws StorageException {
        return encodeInternal(
                this.entityType,
                this.baseVersion,
                this.flags,
                this.reserved,
                this.baseBody.length,
                new PayloadWriter() {
                    @Override
                    public int write(byte[] buffer, int offset) {
                        System.arraycopy(baseBody, 0, buffer, offset, baseBody.length);
                        return baseBody.length;
                    }
                },
                this.extensions);
    }

    public static byte[] encode(byte entityType, final byte[] baseBody, List<TlvExtension> extensions)
            throws StorageException {
        Objects.requireNonNull(baseBody, "baseBody");
        return encode(
                entityType,
                BASE_VERSION_V1,
                (byte) 0,
                baseBody.length,
                new PayloadWriter() {
                    @Override
                    public int write(byte[] buffer, int offset) {
                        System.arraycopy(baseBody, 0, buffer, offset, baseBody.length);
                        return baseBody.length;
                    }
                },
                extensions);
    }

    public static byte[] encode(
            byte entityType,
            int baseLen,
            PayloadWriter baseWriter,
            List<TlvExtension> extensions) throws StorageException {
        return encode(entityType, BASE_VERSION_V1, (byte) 0, baseLen, baseWriter, extensions);
    }

    public static byte[] encode(
            byte entityType,
            byte baseVersion,
            byte flags,
            int baseLen,
            PayloadWriter baseWriter,
            List<TlvExtension> extensions) throws StorageException {
        return encodeInternal(entityType, baseVersion, flags, (short) 0, baseLen, baseWriter, extensions);
    }

    private static byte[] encodeInternal(
            byte entityType,
            byte baseVersion,
            byte flags,
            short reserved,
            int baseLen,
            PayloadWriter baseWriter,
            List<TlvExtension> extensions) throws StorageException {
        Objects.requireNonNull(baseWriter, "baseWriter");
        if (baseLen < 0) {
            throw new StorageException("storage.error.codec-encode");
        }
        List<TlvExtension> extList = extensions == null
                ? Collections.<TlvExtension>emptyList()
                : extensions;
        int extCount = extList.size();
        if (extCount > MAX_EXT_COUNT) {
            throw new StorageException("storage.error.codec-encode");
        }

        long totalSize = (long) MIN_FRAME_SIZE + baseLen;
        if (totalSize > Integer.MAX_VALUE) {
            throw new StorageException("storage.error.codec-encode");
        }
        for (int i = 0; i < extCount; i++) {
            TlvExtension ext = extList.get(i);
            if (ext == null) {
                throw new NullPointerException("extensions[" + i + "]");
            }
            totalSize += (long) EXT_HEADER_SIZE + ext.payloadLength();
            if (totalSize > Integer.MAX_VALUE) {
                throw new StorageException("storage.error.codec-encode");
            }
        }

        byte[] out = new byte[(int) totalSize];
        out[0] = BubblerRecordCodec.CODEC_ID;
        out[1] = BubblerRecordCodec.SCHEMA_VERSION_TLV;

        BbRecordHeader header = new BbRecordHeader();
        header.setMagic(MAGIC);
        header.setEntityType(entityType);
        header.setBaseVersion(baseVersion);
        header.setFlags(flags);
        header.setBaseLen(baseLen);
        header.setExtCount((short) extCount);
        header.setReserved(reserved);
        int headerWritten = header.encode(out, RecordCodec.HEADER_SIZE);
        if (headerWritten != RECORD_HEADER_SIZE) {
            throw new StorageException("storage.error.codec-encode");
        }

        int pos = MIN_FRAME_SIZE;
        int baseWritten = baseWriter.write(out, pos);
        if (baseWritten != baseLen) {
            throw new StorageException("storage.error.codec-encode");
        }
        pos += baseLen;

        if (extCount > 0) {
            BbExtHeader extHeader = new BbExtHeader();
            for (int i = 0; i < extCount; i++) {
                TlvExtension ext = extList.get(i);
                byte[] payload = ext.payloadUnsafe();
                extHeader.setExtId((short) ext.extId());
                extHeader.setExtLen(payload.length);
                int extHeaderWritten = extHeader.encode(out, pos);
                if (extHeaderWritten != EXT_HEADER_SIZE) {
                    throw new StorageException("storage.error.codec-encode");
                }
                pos += EXT_HEADER_SIZE;
                if (payload.length > 0) {
                    System.arraycopy(payload, 0, out, pos, payload.length);
                    pos += payload.length;
                }
            }
        }

        if (pos != out.length) {
            throw new StorageException("storage.error.codec-encode");
        }
        return out;
    }

    /**
     * Parses and fully validates a schemaVersion 2 Bubbler TLV frame, ensuring the expected entity
     * type matches, all base and TLV bounds lie strictly within {@code encoded}, and no trailing
     * bytes remain after the final extension chunk.
     */
    public static BubblerTlvFrame decode(byte[] encoded, byte expectedEntityType) throws StorageException {
        byte schemaVersion = CodecMappings.validateHeader(
                encoded,
                BubblerRecordCodec.CODEC_ID,
                BubblerRecordCodec.SCHEMA_VERSION_TLV);
        if (schemaVersion != BubblerRecordCodec.SCHEMA_VERSION_TLV) {
            throw new StorageException(
                    "storage.error.codec-version",
                    Integer.valueOf(schemaVersion & 0xFF),
                    Integer.valueOf(BubblerRecordCodec.SCHEMA_VERSION_TLV & 0xFF));
        }
        return decodeValidatedV2(encoded, expectedEntityType);
    }

    static BubblerTlvFrame decodeValidatedV2(byte[] encoded, byte expectedEntityType)
            throws StorageException {
        if (encoded == null || encoded.length < MIN_FRAME_SIZE) {
            throw new StorageException("storage.error.codec-truncated");
        }

        BbRecordHeader header = new BbRecordHeader();
        int headerRead = header.decode(encoded, RecordCodec.HEADER_SIZE);
        if (headerRead != RECORD_HEADER_SIZE) {
            throw new StorageException("storage.error.codec-truncated");
        }

        if (header.getMagic() != MAGIC) {
            throw new StorageException(
                    "storage.error.codec-magic",
                    Integer.valueOf(MAGIC & 0xFF),
                    Integer.valueOf(header.getMagic() & 0xFF));
        }
        if (header.getEntityType() != expectedEntityType) {
            throw new StorageException(
                    "storage.error.codec-entity",
                    Integer.valueOf(expectedEntityType & 0xFF),
                    Integer.valueOf(header.getEntityType() & 0xFF));
        }
        byte baseVersion = header.getBaseVersion();
        if (baseVersion != BASE_VERSION_V1) {
            throw new StorageException(
                    "storage.error.codec-version",
                    Integer.valueOf(baseVersion & 0xFF),
                    Integer.valueOf(BASE_VERSION_V1 & 0xFF));
        }

        int pos = MIN_FRAME_SIZE;
        int baseLen = header.getBaseLen();
        int remaining = encoded.length - pos;
        if (baseLen < 0 || baseLen > remaining) {
            throw new StorageException("storage.error.codec-truncated");
        }
        byte[] baseBody = baseLen == 0
                ? EMPTY_BYTES
                : Arrays.copyOfRange(encoded, pos, pos + baseLen);
        pos += baseLen;

        int extCount = header.getExtCount() & 0xFFFF;
        remaining = encoded.length - pos;
        long minExtBytes = (long) extCount * EXT_HEADER_SIZE;
        if (minExtBytes > remaining) {
            throw new StorageException("storage.error.codec-truncated");
        }

        List<TlvExtension> extensions;
        if (extCount == 0) {
            extensions = Collections.emptyList();
        } else {
            List<TlvExtension> parsed = new ArrayList<TlvExtension>(extCount);
            BbExtHeader extHeader = new BbExtHeader();
            for (int i = 0; i < extCount; i++) {
                if (encoded.length - pos < EXT_HEADER_SIZE) {
                    throw new StorageException("storage.error.codec-truncated");
                }
                int extHeaderRead = extHeader.decode(encoded, pos);
                if (extHeaderRead != EXT_HEADER_SIZE) {
                    throw new StorageException("storage.error.codec-truncated");
                }
                pos += EXT_HEADER_SIZE;

                int extId = extHeader.getExtId() & 0xFFFF;
                int extLen = extHeader.getExtLen();
                int extRemaining = encoded.length - pos;
                if (extLen < 0 || extLen > extRemaining) {
                    throw new StorageException("storage.error.codec-truncated");
                }
                byte[] extPayload = extLen == 0
                        ? EMPTY_BYTES
                        : Arrays.copyOfRange(encoded, pos, pos + extLen);
                pos += extLen;
                parsed.add(new TlvExtension(extId, extPayload, true));
            }
            extensions = Collections.unmodifiableList(parsed);
        }

        if (pos != encoded.length) {
            throw new StorageException("storage.error.codec-trailing");
        }

        return new BubblerTlvFrame(
                header.getEntityType(),
                baseVersion,
                header.getFlags(),
                header.getReserved(),
                baseBody,
                extensions,
                true);
    }

    /**
     * Decodes a Bubbler struct from an entire byte array, rejecting truncated or trailing bytes.
     */
    public static void decodeExact(byte[] payload, SizeDecoder sizeDecoder, BodyDecoder bodyDecoder)
            throws StorageException {
        Objects.requireNonNull(payload, "payload");
        decodeExactSlice(payload, 0, payload.length, sizeDecoder, bodyDecoder);
    }

    /**
     * Decodes a Bubbler struct from {@code buffer[offset .. offset+length)}, verifying exact size
     * match before invoking {@code bodyDecoder}.
     */
    public static void decodeExactSlice(
            byte[] buffer,
            int offset,
            int length,
            SizeDecoder sizeDecoder,
            BodyDecoder bodyDecoder) throws StorageException {
        Objects.requireNonNull(buffer, "buffer");
        Objects.requireNonNull(sizeDecoder, "sizeDecoder");
        Objects.requireNonNull(bodyDecoder, "bodyDecoder");
        if (offset < 0 || length < 0 || offset > buffer.length || length > buffer.length - offset) {
            throw new StorageException("storage.error.codec-truncated");
        }
        int expectedSize = sizeDecoder.decodeSize(buffer, offset);
        if (expectedSize < 0) {
            throw new StorageException("storage.error.codec-decode");
        }
        if (expectedSize < length) {
            throw new StorageException("storage.error.codec-trailing");
        }
        if (expectedSize > length) {
            throw new StorageException("storage.error.codec-truncated");
        }
        int actualRead = bodyDecoder.decode(buffer, offset);
        if (actualRead != length) {
            throw new StorageException("storage.error.codec-decode");
        }
    }

    private static List<TlvExtension> copyExtensions(List<TlvExtension> extensions) {
        if (extensions == null || extensions.isEmpty()) {
            return Collections.emptyList();
        }
        List<TlvExtension> copy = new ArrayList<TlvExtension>(extensions.size());
        for (int i = 0; i < extensions.size(); i++) {
            copy.add(Objects.requireNonNull(extensions.get(i), "extensions[" + i + "]"));
        }
        return Collections.unmodifiableList(copy);
    }

    @Override
    public boolean equals(Object obj) {
        if (this == obj) {
            return true;
        }
        if (!(obj instanceof BubblerTlvFrame)) {
            return false;
        }
        BubblerTlvFrame other = (BubblerTlvFrame) obj;
        return this.entityType == other.entityType
                && this.baseVersion == other.baseVersion
                && this.flags == other.flags
                && this.reserved == other.reserved
                && Arrays.equals(this.baseBody, other.baseBody)
                && this.extensions.equals(other.extensions);
    }

    @Override
    public int hashCode() {
        int result = 17;
        result = 31 * result + entityType;
        result = 31 * result + baseVersion;
        result = 31 * result + flags;
        result = 31 * result + reserved;
        result = 31 * result + Arrays.hashCode(baseBody);
        result = 31 * result + extensions.hashCode();
        return result;
    }

    @Override
    public String toString() {
        return "BubblerTlvFrame{entityType=" + (entityType & 0xFF)
                + ", baseVersion=" + (baseVersion & 0xFF)
                + ", flags=" + (flags & 0xFF)
                + ", baseBodyLength=" + baseBody.length
                + ", extCount=" + extensions.size()
                + "}";
    }

    @FunctionalInterface
    public interface PayloadWriter {
        int write(byte[] buffer, int offset);
    }

    @FunctionalInterface
    public interface SizeDecoder {
        int decodeSize(byte[] buffer, int offset);
    }

    @FunctionalInterface
    public interface BodyDecoder {
        int decode(byte[] buffer, int offset);
    }
}
