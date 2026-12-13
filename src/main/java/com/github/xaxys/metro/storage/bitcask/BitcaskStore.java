package com.github.xaxys.metro.storage.bitcask;

import java.io.Closeable;
import java.io.IOException;
import java.nio.ByteBuffer;
import java.nio.channels.FileChannel;
import java.nio.channels.FileLock;
import java.nio.channels.OverlappingFileLockException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.nio.file.StandardCopyOption;
import java.nio.file.StandardOpenOption;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.SortedMap;
import java.util.TreeMap;
import java.util.zip.CRC32;

/**
 * Generic append-only key/value store (Bitcask style) with crash-safe batches.
 *
 * <p>File layout: an 8 byte file header ({@code "MWAL"}, u16 version, u16 reserved) followed by
 * frames {@code magic(2) | type(1) | crc32(4) | keyLen(2) | valLen(4) | key | value}, all big
 * endian. The CRC covers {@code type | keyLen | valLen | key | value}. Every {@link #write(List)}
 * appends {@code TX_BEGIN, PUT/DEL..., TX_COMMIT} and then calls {@code FileChannel.force(true)}
 * before the batch becomes visible, so a batch is durable when the call returns.
 *
 * <p>On open the log is replayed into memory. A torn tail, a corrupt frame or an uncommitted
 * transaction is cut off at the end of the last committed batch. When the cut is caused by a
 * corrupt frame (bad magic or CRC) a copy of the whole file is kept first for forensics.
 *
 * <p>Compaction rewrites the live set into {@code <file>.compact}, forces it, closes the old
 * channel, atomically replaces the log and reopens it. A leftover {@code .compact} file next to a
 * valid log is always discarded on open, because the move is the commit point.
 *
 * <p>A separate {@code <file>.lock} file is held with an exclusive {@link FileLock} for the
 * lifetime of the store, so two server instances can never append to the same log.
 *
 * <p>All public methods are thread safe (synchronized on the store).
 */
public final class BitcaskStore implements Closeable {

    static final int FILE_MAGIC = 0x4D57414C;
    static final short FILE_VERSION = 1;
    static final int FILE_HEADER_SIZE = 8;
    static final short FRAME_MAGIC = (short) 0xB17C;
    static final int FRAME_HEADER_SIZE = 13;
    static final byte TYPE_PUT = 1;
    static final byte TYPE_DEL = 2;
    static final byte TYPE_TX_BEGIN = 3;
    static final byte TYPE_TX_COMMIT = 4;
    static final int MAX_KEY_BYTES = 0xFFFF;
    static final int MAX_VALUE_BYTES = 16 * 1024 * 1024;

    private static final byte[] EMPTY_BYTES = new byte[0];
    private static final String COMPACT_SUFFIX = ".compact";
    private static final String LOCK_SUFFIX = ".lock";
    private static final String CORRUPT_SUFFIX = ".corrupt-";
    private static final int MOVE_ATTEMPTS = 10;
    private static final long MOVE_RETRY_MILLIS = 50L;
    static final int IO_BUFFER_SIZE = 64 * 1024;
    private static final int REPLAY_SCRATCH_MAX = 64 * 1024;

    private final Path file;
    private final BitcaskOptions options;
    private final Map<String, Entry> entries = new HashMap<>();
    private final RecoveryReport recovery;
    private FileChannel lockChannel;
    private FileLock lock;
    private FileChannel channel;
    private volatile long size;
    private volatile long liveBytes;
    private volatile int liveKeyCount;
    private volatile boolean closed;

    private BitcaskStore(Path file, BitcaskOptions options) throws IOException {
        this.file = file;
        this.options = options;
        Path parent = file.toAbsolutePath().getParent();
        if (parent != null) {
            Files.createDirectories(parent);
        }
        acquireLock();
        try {
            resolveLeftoverCompaction();
            this.channel = openChannel(file);
            this.recovery = replay();
        } catch (IOException | RuntimeException e) {
            closeQuietly(channel);
            releaseLock();
            throw e;
        }
    }

    /**
     * Opens (creating if needed) the store at {@code file} and replays it.
     *
     * @throws BitcaskLockedException if another process or store instance holds the lock
     */
    public static BitcaskStore open(Path file, BitcaskOptions options) throws IOException {
        return new BitcaskStore(file, options);
    }

    public static BitcaskStore open(Path file) throws IOException {
        return open(file, BitcaskOptions.defaults());
    }

    /** Result of the replay performed when the store was opened. */
    public synchronized RecoveryReport recoveryReport() {
        return recovery;
    }

    public synchronized byte[] get(String key) {
        ensureOpen();
        Entry entry = entries.get(key);
        return entry == null ? null : entry.value.clone();
    }

    public synchronized boolean containsKey(String key) {
        ensureOpen();
        return entries.containsKey(key);
    }

    public synchronized int keyCount() {
        ensureOpen();
        return entries.size();
    }

    public synchronized boolean isEmpty() {
        ensureOpen();
        return entries.isEmpty();
    }

    /** Sorted copy of every live key and value. */
    public synchronized SortedMap<String, byte[]> snapshot() {
        ensureOpen();
        SortedMap<String, byte[]> copy = new TreeMap<>();
        for (Map.Entry<String, Entry> e : entries.entrySet()) {
            copy.put(e.getKey(), e.getValue().value.clone());
        }
        return copy;
    }

    public synchronized void put(String key, byte[] value) throws IOException {
        write(Collections.singletonList(Mutation.put(key, value)));
    }

    public synchronized void delete(String key) throws IOException {
        write(Collections.singletonList(Mutation.delete(key)));
    }

    /**
     * Appends the mutations as one atomic transaction and forces it to disk. The in-memory view
     * changes only after the force succeeded. On an I/O error the tail is rolled back (best
     * effort) and the in-memory view is unchanged.
     */
    public synchronized void write(List<Mutation> mutations) throws IOException {
        ensureOpen();
        if (mutations.isEmpty()) {
            return;
        }
        List<byte[]> keys = new ArrayList<>(mutations.size());
        int total = FRAME_HEADER_SIZE * 2;
        for (Mutation m : mutations) {
            byte[] key = encodeKey(m.key());
            keys.add(key);
            byte[] value = m.value();
            int valueLength = value == null ? 0 : value.length;
            if (valueLength > MAX_VALUE_BYTES) {
                throw new IllegalArgumentException("storage.error.value-too-large");
            }
            total = Math.addExact(total, FRAME_HEADER_SIZE + key.length + valueLength);
        }
        ByteBuffer buffer = ByteBuffer.allocate(total);
        CRC32 crc = new CRC32();
        putFrame(buffer, crc, TYPE_TX_BEGIN, EMPTY_BYTES, null);
        for (int i = 0; i < mutations.size(); i++) {
            Mutation m = mutations.get(i);
            putFrame(buffer, crc, m.isDelete() ? TYPE_DEL : TYPE_PUT, keys.get(i), m.value());
        }
        putFrame(buffer, crc, TYPE_TX_COMMIT, EMPTY_BYTES, null);
        buffer.flip();
        long start = size;
        try {
            writeFully(channel, buffer, start);
            channel.force(true);
        } catch (IOException e) {
            rollbackTail(start);
            throw e;
        }
        size = start + total;
        for (int i = 0; i < mutations.size(); i++) {
            Mutation m = mutations.get(i);
            if (m.isDelete()) {
                removeEntry(m.key());
            } else {
                byte[] value = m.value();
                putEntry(m.key(), value, frameSize(keys.get(i).length, value.length));
            }
        }
        if (options.autoCompact() && needsCompaction()) {
            compact();
        }
    }

    /** True when the file is large enough and mostly dead (see {@link BitcaskOptions}). */
    public synchronized boolean needsCompaction() {
        ensureOpen();
        if (size < options.compactMinBytes()) {
            return false;
        }
        long dataBytes = size - FILE_HEADER_SIZE;
        if (dataBytes <= 0L) {
            return false;
        }
        long dead = dataBytes - liveBytes;
        return dead > (long) (dataBytes * options.compactDeadRatio());
    }

    /** Compacts when {@link #needsCompaction()}; returns whether a compaction ran. */
    public synchronized boolean compactIfNeeded() throws IOException {
        if (!needsCompaction()) {
            return false;
        }
        compact();
        return true;
    }

    /**
     * Rewrites the live set into a fresh log and atomically replaces the current one. If anything
     * fails before the move the current log stays authoritative and is reopened.
     */
    public synchronized void compact() throws IOException {
        compactWithOps(DEFAULT_COMPACT_OPS);
    }

    synchronized void compactWithOps(CompactFileOps ops) throws IOException {
        ensureOpen();
        Path tmp = sibling(COMPACT_SUFFIX);
        ops.deleteIfExists(tmp);
        writeCompactFile(tmp);
        closeQuietly(channel);
        channel = null;
        try {
            ops.moveReplace(tmp, file);
            syncDirectory(file);
        } catch (IOException e) {
            try {
                ops.deleteIfExists(tmp);
            } catch (IOException deleteError) {
                e.addSuppressed(deleteError);
            }
            try {
                channel = openChannel(file);
                size = channel.size();
            } catch (IOException reopenError) {
                closeQuietly(channel);
                channel = null;
                closed = true;
                releaseLock();
                e.addSuppressed(reopenError);
            }
            throw e;
        }
        try {
            channel = openChannel(file);
            size = channel.size();
        } catch (IOException reopenError) {
            closeQuietly(channel);
            channel = null;
            closed = true;
            releaseLock();
            throw reopenError;
        }
        long recomputedLive = 0L;
        for (Map.Entry<String, Entry> e : entries.entrySet()) {
            recomputedLive += e.getValue().frameSize;
        }
        liveBytes = recomputedLive;
    }

    public long fileSize() {
        return size;
    }

    public long liveBytes() {
        return liveBytes;
    }

    /** Lock-free approximate live key count safe for main-thread diagnostics. */
    public int liveKeyCount() {
        return liveKeyCount;
    }

    public Path file() {
        return file;
    }

    public boolean isClosed() {
        return closed;
    }

    @Override
    public synchronized void close() throws IOException {
        if (closed) {
            return;
        }
        closed = true;
        try {
            if (channel != null) {
                channel.force(true);
                channel.close();
            }
        } finally {
            channel = null;
            releaseLock();
        }
    }

    // ------------------------------------------------------------------ replay

    private RecoveryReport replay() throws IOException {
        long fileLength = channel.size();
        if (fileLength < FILE_HEADER_SIZE) {
            boolean torn = fileLength > 0;
            writeHeader(channel);
            size = FILE_HEADER_SIZE;
            RecoveryReport.Reason reason = torn ? RecoveryReport.Reason.TORN_TAIL : RecoveryReport.Reason.NONE;
            return new RecoveryReport(0, 0, torn ? fileLength : 0L, reason, null);
        }
        BufferedChannelReader reader = new BufferedChannelReader(channel, fileLength, IO_BUFFER_SIZE);
        byte[] headerBytes = new byte[FILE_HEADER_SIZE];
        reader.readFully(headerBytes, 0, FILE_HEADER_SIZE);
        int magic = readIntBE(headerBytes, 0);
        short version = readShortBE(headerBytes, 4);
        if (magic != FILE_MAGIC || version > FILE_VERSION || version < 1) {
            throw new BitcaskFormatException("storage.error.wal-header");
        }
        long pos = FILE_HEADER_SIZE;
        long goodEnd = pos;
        List<PendingOp> pending = null;
        int frames = 0;
        int transactions = 0;
        RecoveryReport.Reason reason = RecoveryReport.Reason.NONE;
        byte[] frameHeaderBytes = new byte[FRAME_HEADER_SIZE];
        byte[] scratchBody = new byte[4096];
        CRC32 crc = new CRC32();
        while (pos < fileLength) {
            if (fileLength - pos < FRAME_HEADER_SIZE) {
                reason = RecoveryReport.Reason.TORN_TAIL;
                break;
            }
            reader.readFully(frameHeaderBytes, 0, FRAME_HEADER_SIZE);
            short frameMagic = readShortBE(frameHeaderBytes, 0);
            byte type = frameHeaderBytes[2];
            int storedCrc = readIntBE(frameHeaderBytes, 3);
            int keyLength = readShortBE(frameHeaderBytes, 7) & 0xFFFF;
            int valueLength = readIntBE(frameHeaderBytes, 9);
            if (frameMagic != FRAME_MAGIC || type < TYPE_PUT || type > TYPE_TX_COMMIT
                    || valueLength < 0 || valueLength > MAX_VALUE_BYTES) {
                reason = RecoveryReport.Reason.CORRUPT;
                break;
            }
            if ((type == TYPE_TX_BEGIN || type == TYPE_TX_COMMIT) && (keyLength != 0 || valueLength != 0)) {
                reason = RecoveryReport.Reason.CORRUPT;
                break;
            }
            if (type == TYPE_DEL && (keyLength == 0 || valueLength != 0)) {
                reason = RecoveryReport.Reason.CORRUPT;
                break;
            }
            if (type == TYPE_PUT && keyLength == 0) {
                reason = RecoveryReport.Reason.CORRUPT;
                break;
            }
            int bodyLength = keyLength + valueLength;
            long end = pos + FRAME_HEADER_SIZE + (long) bodyLength;
            if (end > fileLength) {
                reason = RecoveryReport.Reason.TORN_TAIL;
                break;
            }
            byte[] bodyBytes;
            if (bodyLength == 0) {
                bodyBytes = EMPTY_BYTES;
            } else if (bodyLength <= REPLAY_SCRATCH_MAX) {
                if (scratchBody.length < bodyLength) {
                    int nextCap = scratchBody.length;
                    while (nextCap < bodyLength) {
                        nextCap = Math.min(REPLAY_SCRATCH_MAX, nextCap << 1);
                    }
                    scratchBody = new byte[nextCap];
                }
                bodyBytes = scratchBody;
                reader.readFully(bodyBytes, 0, bodyLength);
            } else {
                bodyBytes = new byte[bodyLength];
                reader.readFully(bodyBytes, 0, bodyLength);
            }
            crc.reset();
            crc.update(type);
            crc.update((keyLength >>> 8) & 0xFF);
            crc.update(keyLength & 0xFF);
            crc.update((valueLength >>> 24) & 0xFF);
            crc.update((valueLength >>> 16) & 0xFF);
            crc.update((valueLength >>> 8) & 0xFF);
            crc.update(valueLength & 0xFF);
            if (bodyLength > 0) {
                crc.update(bodyBytes, 0, bodyLength);
            }
            if ((int) crc.getValue() != storedCrc) {
                reason = RecoveryReport.Reason.CORRUPT;
                break;
            }
            frames++;
            if (type == TYPE_TX_BEGIN) {
                if (pending != null) {
                    reason = RecoveryReport.Reason.CORRUPT;
                    break;
                }
                pending = new ArrayList<>();
            } else if (type == TYPE_TX_COMMIT) {
                if (pending == null) {
                    reason = RecoveryReport.Reason.CORRUPT;
                    break;
                }
                for (PendingOp op : pending) {
                    applyReplayed(op);
                }
                pending = null;
                transactions++;
                goodEnd = end;
            } else {
                String key = new String(bodyBytes, 0, keyLength, StandardCharsets.UTF_8);
                byte[] value = null;
                if (type == TYPE_PUT) {
                    value = new byte[valueLength];
                    System.arraycopy(bodyBytes, keyLength, value, 0, valueLength);
                }
                PendingOp op = new PendingOp(key, value, frameSize(keyLength, valueLength));
                if (pending != null) {
                    pending.add(op);
                } else {
                    applyReplayed(op);
                    goodEnd = end;
                }
            }
            pos = end;
        }
        if (reason == RecoveryReport.Reason.NONE && pending != null) {
            reason = RecoveryReport.Reason.UNCOMMITTED_TX;
        }
        Path backup = null;
        long dropped = fileLength - goodEnd;
        if (dropped > 0) {
            if (reason == RecoveryReport.Reason.CORRUPT) {
                backup = backupCorruptFile();
            }
            if (reason == RecoveryReport.Reason.NONE) {
                reason = RecoveryReport.Reason.UNCOMMITTED_TX;
            }
            channel.truncate(goodEnd);
            channel.force(true);
        }
        size = goodEnd;
        return new RecoveryReport(frames, transactions, dropped, reason, backup);
    }

    private void applyReplayed(PendingOp op) {
        if (op.value == null) {
            removeEntry(op.key);
        } else {
            putEntry(op.key, op.value, op.frameSize);
        }
    }

    private Path backupCorruptFile() throws IOException {
        Path backup = sibling(CORRUPT_SUFFIX.concat(Long.toString(System.currentTimeMillis())));
        Files.copy(file, backup, StandardCopyOption.REPLACE_EXISTING);
        return backup;
    }

    // ------------------------------------------------------------------ compaction helpers

    private void writeCompactFile(Path tmp) throws IOException {
        SortedMap<String, Entry> sorted = new TreeMap<>(entries);
        try (FileChannel out = FileChannel.open(tmp, StandardOpenOption.CREATE_NEW, StandardOpenOption.WRITE)) {
            ByteBuffer buffer = ByteBuffer.allocate(IO_BUFFER_SIZE);
            CRC32 crc = new CRC32();
            long[] posRef = new long[] {0L};
            buffer.putInt(FILE_MAGIC);
            buffer.putShort(FILE_VERSION);
            buffer.putShort((short) 0);
            if (!sorted.isEmpty()) {
                writeBufferedFrame(out, buffer, posRef, crc, TYPE_TX_BEGIN, EMPTY_BYTES, null);
                for (Map.Entry<String, Entry> e : sorted.entrySet()) {
                    writeBufferedFrame(out, buffer, posRef, crc, TYPE_PUT, encodeKey(e.getKey()), e.getValue().value);
                }
                writeBufferedFrame(out, buffer, posRef, crc, TYPE_TX_COMMIT, EMPTY_BYTES, null);
            }
            flushWriteBuffer(out, buffer, posRef);
            out.force(true);
        } catch (IOException e) {
            try {
                Files.deleteIfExists(tmp);
            } catch (IOException deleteError) {
                e.addSuppressed(deleteError);
            }
            throw e;
        }
    }

    private static void writeBufferedFrame(
            FileChannel out,
            ByteBuffer buffer,
            long[] posRef,
            CRC32 crc,
            byte type,
            byte[] key,
            byte[] value) throws IOException {
        int valueLength = value == null ? 0 : value.length;
        int frameLen = FRAME_HEADER_SIZE + key.length + valueLength;
        if (frameLen > buffer.capacity()) {
            flushWriteBuffer(out, buffer, posRef);
            ByteBuffer large = ByteBuffer.allocate(frameLen);
            putFrame(large, crc, type, key, value);
            large.flip();
            writeFully(out, large, posRef[0]);
            posRef[0] += frameLen;
            return;
        }
        if (buffer.remaining() < frameLen) {
            flushWriteBuffer(out, buffer, posRef);
        }
        putFrame(buffer, crc, type, key, value);
    }

    private static void flushWriteBuffer(FileChannel out, ByteBuffer buffer, long[] posRef) throws IOException {
        if (buffer.position() == 0) {
            return;
        }
        buffer.flip();
        int bytes = buffer.remaining();
        writeFully(out, buffer, posRef[0]);
        posRef[0] += bytes;
        buffer.clear();
    }

    private void resolveLeftoverCompaction() throws IOException {
        Path tmp = sibling(COMPACT_SUFFIX);
        if (!Files.exists(tmp)) {
            return;
        }
        if (Files.exists(file)) {
            Files.delete(tmp);
        } else {
            moveReplace(tmp, file);
            syncDirectory(file);
        }
    }

    static void moveReplace(Path source, Path target) throws IOException {
        IOException last = null;
        for (int attempt = 1; attempt <= MOVE_ATTEMPTS; attempt++) {
            try {
                try {
                    Files.move(source, target, StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING);
                } catch (java.nio.file.AtomicMoveNotSupportedException e) {
                    Files.move(source, target, StandardCopyOption.REPLACE_EXISTING);
                }
                return;
            } catch (java.nio.file.FileSystemException e) {
                // Windows: a virus scanner or indexer may briefly hold a handle on the target.
                last = e;
                sleepQuietly(MOVE_RETRY_MILLIS * attempt);
            }
        }
        throw last;
    }

    private static void syncDirectory(Path path) {
        Path dir = path.toAbsolutePath().getParent();
        if (dir == null) {
            return;
        }
        try (FileChannel dirChannel = FileChannel.open(dir, StandardOpenOption.READ)) {
            dirChannel.force(true);
        } catch (IOException | RuntimeException e) {
            // Not supported on Windows (directories cannot be opened); the move is still durable
            // there because NTFS journals metadata.
        }
    }

    // ------------------------------------------------------------------ low level helpers

    private void acquireLock() throws IOException {
        Path lockFile = sibling(LOCK_SUFFIX);
        lockChannel = FileChannel.open(lockFile, StandardOpenOption.CREATE, StandardOpenOption.WRITE);
        try {
            lock = lockChannel.tryLock();
        } catch (OverlappingFileLockException e) {
            lock = null;
        }
        if (lock == null) {
            closeQuietly(lockChannel);
            lockChannel = null;
            throw new BitcaskLockedException("storage.error.locked");
        }
    }

    private void releaseLock() {
        try {
            if (lock != null && lock.isValid()) {
                lock.release();
            }
        } catch (IOException e) {
            // closing the channel below releases it anyway
        }
        lock = null;
        closeQuietly(lockChannel);
        lockChannel = null;
    }

    private void rollbackTail(long start) {
        try {
            if (channel != null && channel.isOpen() && channel.size() > start) {
                channel.truncate(start);
            }
        } catch (IOException e) {
            // Later writes overwrite from 'start' anyway; replay drops any junk after the last
            // commit.
        }
    }

    private void putEntry(String key, byte[] value, int frameSize) {
        Entry old = entries.put(key, new Entry(value, frameSize));
        long nextLive = liveBytes;
        if (old != null) {
            nextLive -= old.frameSize;
        }
        liveBytes = nextLive + frameSize;
        liveKeyCount = entries.size();
    }

    private void removeEntry(String key) {
        Entry old = entries.remove(key);
        if (old != null) {
            liveBytes -= old.frameSize;
            liveKeyCount = entries.size();
        }
    }

    private static void putFrame(ByteBuffer buffer, CRC32 crc, byte type, byte[] key, byte[] value) {
        int valueLength = value == null ? 0 : value.length;
        crc.reset();
        crc.update(type);
        crc.update((key.length >>> 8) & 0xFF);
        crc.update(key.length & 0xFF);
        crc.update((valueLength >>> 24) & 0xFF);
        crc.update((valueLength >>> 16) & 0xFF);
        crc.update((valueLength >>> 8) & 0xFF);
        crc.update(valueLength & 0xFF);
        crc.update(key, 0, key.length);
        if (value != null) {
            crc.update(value, 0, value.length);
        }
        buffer.putShort(FRAME_MAGIC);
        buffer.put(type);
        buffer.putInt((int) crc.getValue());
        buffer.putShort((short) key.length);
        buffer.putInt(valueLength);
        buffer.put(key);
        if (value != null) {
            buffer.put(value);
        }
    }

    private static short readShortBE(byte[] buf, int offset) {
        return (short) (((buf[offset] & 0xFF) << 8) | (buf[offset + 1] & 0xFF));
    }

    private static int readIntBE(byte[] buf, int offset) {
        return ((buf[offset] & 0xFF) << 24)
                | ((buf[offset + 1] & 0xFF) << 16)
                | ((buf[offset + 2] & 0xFF) << 8)
                | (buf[offset + 3] & 0xFF);
    }

    private static final class BufferedChannelReader {
        private final FileChannel channel;
        private final long fileLength;
        private final byte[] data;
        private final ByteBuffer wrapper;
        private long nextFilePos;
        private int pos;
        private int limit;

        BufferedChannelReader(FileChannel channel, long fileLength, int bufferSize) {
            this.channel = channel;
            this.fileLength = fileLength;
            this.data = new byte[bufferSize];
            this.wrapper = ByteBuffer.wrap(this.data);
        }

        void readFully(byte[] dst, int offset, int length) throws IOException {
            int remaining = length;
            int outOffset = offset;
            while (remaining > 0) {
                int avail = limit - pos;
                if (avail > 0) {
                    int take = Math.min(avail, remaining);
                    System.arraycopy(data, pos, dst, outOffset, take);
                    pos += take;
                    outOffset += take;
                    remaining -= take;
                } else if (remaining >= data.length) {
                    ByteBuffer direct = ByteBuffer.wrap(dst, outOffset, remaining);
                    BitcaskStore.readFully(channel, direct, nextFilePos);
                    nextFilePos += remaining;
                    outOffset += remaining;
                    remaining = 0;
                } else {
                    fill();
                }
            }
        }

        private void fill() throws IOException {
            long unread = fileLength - nextFilePos;
            if (unread <= 0L) {
                throw new IOException("storage.error.unexpected-eof");
            }
            int toRead = (int) Math.min((long) data.length, unread);
            wrapper.clear();
            wrapper.limit(toRead);
            int totalRead = 0;
            while (totalRead < toRead) {
                int n = channel.read(wrapper, nextFilePos + totalRead);
                if (n < 0) {
                    throw new IOException("storage.error.unexpected-eof");
                }
                totalRead += n;
            }
            nextFilePos += totalRead;
            pos = 0;
            limit = totalRead;
        }
    }

    private static void writeHeader(FileChannel out) throws IOException {
        ByteBuffer header = ByteBuffer.allocate(FILE_HEADER_SIZE);
        header.putInt(FILE_MAGIC);
        header.putShort(FILE_VERSION);
        header.putShort((short) 0);
        header.flip();
        out.truncate(0L);
        writeFully(out, header, 0L);
        out.force(true);
    }

    private static byte[] encodeKey(String key) {
        if (key == null || key.isEmpty()) {
            throw new IllegalArgumentException("storage.error.empty-key");
        }
        byte[] bytes = key.getBytes(StandardCharsets.UTF_8);
        if (bytes.length > MAX_KEY_BYTES) {
            throw new IllegalArgumentException("storage.error.key-too-large");
        }
        return bytes;
    }

    static int frameSize(int keyLength, int valueLength) {
        return FRAME_HEADER_SIZE + keyLength + valueLength;
    }

    private static void writeFully(FileChannel out, ByteBuffer buffer, long position) throws IOException {
        long pos = position;
        while (buffer.hasRemaining()) {
            pos += out.write(buffer, pos);
        }
    }

    private static void readFully(FileChannel in, ByteBuffer buffer, long position) throws IOException {
        long pos = position;
        while (buffer.hasRemaining()) {
            int n = in.read(buffer, pos);
            if (n < 0) {
                throw new java.io.EOFException("storage.error.wal-eof");
            }
            pos += n;
        }
    }

    private static FileChannel openChannel(Path path) throws IOException {
        return FileChannel.open(path, StandardOpenOption.CREATE, StandardOpenOption.READ, StandardOpenOption.WRITE);
    }

    private Path sibling(String suffix) {
        Path name = file.getFileName();
        String base = name == null ? "metro.wal" : name.toString();
        Path parent = file.toAbsolutePath().getParent();
        String siblingName = base.concat(suffix);
        return parent == null ? Paths.get(siblingName) : parent.resolve(siblingName);
    }

    private void ensureOpen() {
        if (closed) {
            throw new IllegalStateException("storage.error.closed");
        }
    }

    private static void closeQuietly(Closeable closeable) {
        if (closeable == null) {
            return;
        }
        try {
            closeable.close();
        } catch (IOException e) {
            // ignored
        }
    }

    private static void sleepQuietly(long millis) {
        try {
            Thread.sleep(millis);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        }
    }

    interface CompactFileOps {
        void moveReplace(Path source, Path target) throws IOException;

        void deleteIfExists(Path path) throws IOException;
    }

    private static final CompactFileOps DEFAULT_COMPACT_OPS = new CompactFileOps() {
        @Override
        public void moveReplace(Path source, Path target) throws IOException {
            BitcaskStore.moveReplace(source, target);
        }

        @Override
        public void deleteIfExists(Path path) throws IOException {
            Files.deleteIfExists(path);
        }
    };

    private static final class Entry {
        final byte[] value;
        final int frameSize;

        Entry(byte[] value, int frameSize) {
            this.value = value;
            this.frameSize = frameSize;
        }
    }

    private static final class PendingOp {
        final String key;
        final byte[] value;
        final int frameSize;

        PendingOp(String key, byte[] value, int frameSize) {
            this.key = key;
            this.value = value;
            this.frameSize = frameSize;
        }
    }
}
