package com.github.xaxys.metro.storage.bitcask;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.IOException;
import java.nio.ByteBuffer;
import java.nio.channels.FileChannel;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardOpenOption;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.List;
import java.util.Map;
import java.util.SortedMap;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class BitcaskStoreTest {

    @TempDir
    Path tempDir;

    @Test
    void putGetDeleteBatchAndReload() throws IOException {
        Path wal = tempDir.resolve("metro.wal");
        try (BitcaskStore store = BitcaskStore.open(wal)) {
            assertTrue(store.isEmpty());
            assertEquals(RecoveryReport.Reason.NONE, store.recoveryReport().reason());

            store.put("L:1", utf8("line-one"));
            store.put("M:empty", new byte[0]);
            store.write(Arrays.asList(
                    Mutation.put("S:1", utf8("station-one")),
                    Mutation.put("S:2", utf8("station-two")),
                    Mutation.delete("L:1"),
                    Mutation.put("L:2", utf8("line-two"))));

            assertNull(store.get("L:1"));
            assertArrayEquals(new byte[0], store.get("M:empty"));
            assertArrayEquals(utf8("station-one"), store.get("S:1"));
            assertArrayEquals(utf8("station-two"), store.get("S:2"));
            assertArrayEquals(utf8("line-two"), store.get("L:2"));
            assertEquals(4, store.keyCount());
        }

        try (BitcaskStore reopened = BitcaskStore.open(wal)) {
            assertEquals(RecoveryReport.Reason.NONE, reopened.recoveryReport().reason());
            assertEquals(0L, reopened.recoveryReport().truncatedBytes());
            assertNull(reopened.get("L:1"));
            assertArrayEquals(new byte[0], reopened.get("M:empty"));
            assertArrayEquals(utf8("station-one"), reopened.get("S:1"));
            assertArrayEquals(utf8("station-two"), reopened.get("S:2"));
            assertArrayEquals(utf8("line-two"), reopened.get("L:2"));
        }
    }

    @Test
    void truncatesTornTailFrameAndKeepsCommittedData() throws IOException {
        Path wal = tempDir.resolve("torn.wal");
        long committedSize;
        try (BitcaskStore store = BitcaskStore.open(wal)) {
            store.put("L:a", utf8("alpha"));
            store.put("L:b", utf8("beta"));
            committedSize = store.fileSize();
        }

        // Append a partial (torn) frame header as if SIGKILL interrupted mid-write.
        try (FileChannel ch = FileChannel.open(wal, StandardOpenOption.WRITE, StandardOpenOption.APPEND)) {
            ByteBuffer partial = ByteBuffer.allocate(7);
            partial.putShort(BitcaskStore.FRAME_MAGIC);
            partial.put(BitcaskStore.TYPE_TX_BEGIN);
            partial.putInt(0x12345678);
            partial.flip();
            ch.write(partial);
        }
        assertTrue(Files.size(wal) > committedSize);

        try (BitcaskStore recovered = BitcaskStore.open(wal)) {
            RecoveryReport report = recovered.recoveryReport();
            assertTrue(report.wasTruncated());
            assertEquals(RecoveryReport.Reason.TORN_TAIL, report.reason());
            assertEquals(7L, report.truncatedBytes());
            assertNull(report.corruptBackupFile());
            assertEquals(committedSize, recovered.fileSize());
            assertArrayEquals(utf8("alpha"), recovered.get("L:a"));
            assertArrayEquals(utf8("beta"), recovered.get("L:b"));

            // Subsequent writes still work cleanly after recovery.
            recovered.put("L:c", utf8("gamma"));
        }

        try (BitcaskStore finalStore = BitcaskStore.open(wal)) {
            assertEquals(RecoveryReport.Reason.NONE, finalStore.recoveryReport().reason());
            assertArrayEquals(utf8("gamma"), finalStore.get("L:c"));
        }
    }

    @Test
    void truncatesUncommittedTransactionAtomically() throws IOException {
        Path wal = tempDir.resolve("uncommitted.wal");
        long committedSize;
        try (BitcaskStore store = BitcaskStore.open(wal)) {
            store.put("L:keep", utf8("v1"));
            committedSize = store.fileSize();
            store.write(Arrays.asList(
                    Mutation.put("L:keep", utf8("v2")),
                    Mutation.put("L:ghost", utf8("never-committed"))));
        }

        // Chop off the final TX_COMMIT frame (13 bytes) so the second batch is uncommitted.
        long totalSize = Files.size(wal);
        try (FileChannel ch = FileChannel.open(wal, StandardOpenOption.WRITE)) {
            ch.truncate(totalSize - BitcaskStore.FRAME_HEADER_SIZE);
        }

        try (BitcaskStore recovered = BitcaskStore.open(wal)) {
            RecoveryReport report = recovered.recoveryReport();
            assertTrue(report.wasTruncated());
            assertEquals(RecoveryReport.Reason.UNCOMMITTED_TX, report.reason());
            assertEquals(committedSize, recovered.fileSize());
            assertArrayEquals(utf8("v1"), recovered.get("L:keep"));
            assertNull(recovered.get("L:ghost"));
        }
    }

    @Test
    void detectsCrcCorruptionCreatesBackupAndPreservesEarlierCommits() throws IOException {
        Path wal = tempDir.resolve("corrupt.wal");
        long firstEnd;
        try (BitcaskStore store = BitcaskStore.open(wal)) {
            store.put("L:good", utf8("intact-value"));
            firstEnd = store.fileSize();
            store.put("L:bad", utf8("corrupted-value"));
        }

        // Flip a bit inside the second transaction's payload.
        byte[] raw = Files.readAllBytes(wal);
        int flipIndex = (int) firstEnd + BitcaskStore.FRAME_HEADER_SIZE + BitcaskStore.FRAME_HEADER_SIZE + 2;
        raw[flipIndex] = (byte) (raw[flipIndex] ^ 0xFF);
        Files.write(wal, raw);

        try (BitcaskStore recovered = BitcaskStore.open(wal)) {
            RecoveryReport report = recovered.recoveryReport();
            assertTrue(report.wasTruncated());
            assertEquals(RecoveryReport.Reason.CORRUPT, report.reason());
            assertNotNull(report.corruptBackupFile());
            assertTrue(Files.exists(report.corruptBackupFile()));
            assertEquals(firstEnd, recovered.fileSize());
            assertArrayEquals(utf8("intact-value"), recovered.get("L:good"));
            assertNull(recovered.get("L:bad"));
        }
    }

    @Test
    void rejectsInvalidHeaderAndFutureFormatVersion() throws IOException {
        Path badMagic = tempDir.resolve("bad-magic.wal");
        Files.write(badMagic, new byte[] {0, 1, 2, 3, 4, 5, 6, 7});
        assertThrows(BitcaskFormatException.class, () -> BitcaskStore.open(badMagic));

        Path futureVersion = tempDir.resolve("future.wal");
        ByteBuffer hdr = ByteBuffer.allocate(BitcaskStore.FILE_HEADER_SIZE);
        hdr.putInt(BitcaskStore.FILE_MAGIC);
        hdr.putShort((short) 99);
        hdr.putShort((short) 0);
        Files.write(futureVersion, hdr.array());
        assertThrows(BitcaskFormatException.class, () -> BitcaskStore.open(futureVersion));
    }

    @Test
    void enforcesExclusiveLock() throws IOException {
        Path wal = tempDir.resolve("locked.wal");
        try (BitcaskStore first = BitcaskStore.open(wal)) {
            assertThrows(BitcaskLockedException.class, () -> BitcaskStore.open(wal));
            first.put("M:ok", utf8("yes"));
        }
        try (BitcaskStore second = BitcaskStore.open(wal)) {
            assertArrayEquals(utf8("yes"), second.get("M:ok"));
        }
    }

    @Test
    void compactsWhenDeadRatioAndSizeExceededAndPreservesLiveSet() throws IOException {
        Path wal = tempDir.resolve("compact.wal");
        BitcaskOptions opts = new BitcaskOptions(4096L, 0.50d, false);
        byte[] payload = new byte[512];
        Arrays.fill(payload, (byte) 0x42);

        try (BitcaskStore store = BitcaskStore.open(wal, opts)) {
            store.put("L:stay", utf8("survivor"));
            for (int i = 0; i < 20; i++) {
                store.put("L:churn", payload);
            }
            store.delete("L:churn");
            long beforeSize = store.fileSize();
            assertTrue(beforeSize > 4096L);
            assertTrue(store.needsCompaction());

            assertTrue(store.compactIfNeeded());
            long afterSize = store.fileSize();
            assertTrue(afterSize < beforeSize / 4L);
            assertFalse(store.needsCompaction());
            assertArrayEquals(utf8("survivor"), store.get("L:stay"));
            assertNull(store.get("L:churn"));
        }

        try (BitcaskStore reopened = BitcaskStore.open(wal, opts)) {
            assertEquals(1, reopened.keyCount());
            assertArrayEquals(utf8("survivor"), reopened.get("L:stay"));
            assertEquals(RecoveryReport.Reason.NONE, reopened.recoveryReport().reason());
        }
    }

    @Test
    void autoCompactionTriggersDuringWritesAndHandlesLeftoverCompactFile() throws IOException {
        Path wal = tempDir.resolve("auto.wal");
        BitcaskOptions opts = new BitcaskOptions(2048L, 0.50d, true);
        byte[] chunk = new byte[400];
        Arrays.fill(chunk, (byte) 0x5A);

        try (BitcaskStore store = BitcaskStore.open(wal, opts)) {
            store.put("L:keep", utf8("alive"));
            for (int i = 0; i < 10; i++) {
                store.put("L:temp", chunk);
            }
            store.delete("L:temp");
            assertTrue(store.fileSize() < 1024L);
        }

        // Simulate a crash leaving behind an unfinished .compact temp file while metro.wal exists.
        Path leftover = tempDir.resolve("auto.wal.compact");
        Files.write(leftover, new byte[] {1, 2, 3});
        try (BitcaskStore reopened = BitcaskStore.open(wal, opts)) {
            assertFalse(Files.exists(leftover));
            assertArrayEquals(utf8("alive"), reopened.get("L:keep"));
        }
    }

    @Test
    void duplicateKeysInSingleBatchAndSnapshotIsolation() throws IOException {
        Path wal = tempDir.resolve("dup.wal");
        try (BitcaskStore store = BitcaskStore.open(wal)) {
            store.write(Arrays.asList(
                    Mutation.put("L:1", utf8("v1")),
                    Mutation.put("L:1", utf8("v2")),
                    Mutation.put("L:2", utf8("x")),
                    Mutation.delete("L:2")));

            SortedMap<String, byte[]> snap = store.snapshot();
            assertEquals(Collections.singleton("L:1"), snap.keySet());
            assertArrayEquals(utf8("v2"), snap.get("L:1"));

            // Mutating returned array must not affect internal store copy.
            snap.get("L:1")[0] = 0;
            assertArrayEquals(utf8("v2"), store.get("L:1"));
        }
        try (BitcaskStore reopened = BitcaskStore.open(wal)) {
            Map<String, byte[]> snap = reopened.snapshot();
            assertEquals(1, snap.size());
            assertArrayEquals(utf8("v2"), snap.get("L:1"));
        }
    }

    @Test
    void recoversTornFileHeaderAndLeftoverCompactWithoutPrimaryFile() throws IOException {
        Path tornHeader = tempDir.resolve("torn-hdr.wal");
        Files.write(tornHeader, new byte[] {0x4D, 0x57, 0x41});
        try (BitcaskStore recovered = BitcaskStore.open(tornHeader)) {
            assertTrue(recovered.isEmpty());
            assertEquals(RecoveryReport.Reason.TORN_TAIL, recovered.recoveryReport().reason());
            assertEquals(3L, recovered.recoveryReport().truncatedBytes());
            assertEquals(BitcaskStore.FILE_HEADER_SIZE, recovered.fileSize());
        }

        // Create a valid compacted file, then rename it to .compact leaving primary missing.
        Path primary = tempDir.resolve("promote.wal");
        try (BitcaskStore store = BitcaskStore.open(primary)) {
            store.put("M:promoted", utf8("yes"));
            store.compact();
        }
        Path compactOnly = tempDir.resolve("promote.wal.compact");
        Files.move(primary, compactOnly);
        assertFalse(Files.exists(primary));

        try (BitcaskStore reopened = BitcaskStore.open(primary)) {
            assertTrue(Files.exists(primary));
            assertFalse(Files.exists(compactOnly));
            assertArrayEquals(utf8("yes"), reopened.get("M:promoted"));
        }
    }

    @Test
    void compactsEmptyStoreToHeaderSizeAndDiscardsTornMidTransaction() throws IOException {
        Path wal = tempDir.resolve("mid-tx.wal");
        long committedSize;
        try (BitcaskStore store = BitcaskStore.open(wal)) {
            store.put("L:base", utf8("ok"));
            committedSize = store.fileSize();
            store.write(Arrays.asList(
                    Mutation.put("L:partial-1", utf8("one")),
                    Mutation.put("L:partial-2", utf8("two"))));
        }

        // Truncate inside the second PUT frame of the second transaction.
        long total = Files.size(wal);
        try (FileChannel ch = FileChannel.open(wal, StandardOpenOption.WRITE)) {
            ch.truncate(total - BitcaskStore.FRAME_HEADER_SIZE - 5);
        }

        try (BitcaskStore recovered = BitcaskStore.open(wal)) {
            assertEquals(RecoveryReport.Reason.TORN_TAIL, recovered.recoveryReport().reason());
            assertEquals(committedSize, recovered.fileSize());
            assertArrayEquals(utf8("ok"), recovered.get("L:base"));
            assertNull(recovered.get("L:partial-1"));
            assertNull(recovered.get("L:partial-2"));

            recovered.delete("L:base");
            recovered.compact();
            assertEquals(BitcaskStore.FILE_HEADER_SIZE, recovered.fileSize());
            assertTrue(recovered.isEmpty());
        }
    }

    @Test
    void compactRecoveryReopensChannelWhenMoveAndTempDeleteBothFail() throws IOException {
        Path wal = tempDir.resolve("compact-fail.wal");
        try (BitcaskStore store = BitcaskStore.open(wal)) {
            store.put("L:1", utf8("v1"));
            store.put("L:1", utf8("v2"));

            BitcaskStore.CompactFileOps failingOps = new BitcaskStore.CompactFileOps() {
                private int deleteCalls;

                @Override
                public void moveReplace(Path source, Path target) throws IOException {
                    throw new IOException("simulated-move-locked");
                }

                @Override
                public void deleteIfExists(Path path) throws IOException {
                    deleteCalls++;
                    if (deleteCalls > 1) {
                        throw new IOException("simulated-tmp-delete-locked");
                    }
                    Files.deleteIfExists(path);
                }
            };

            IOException thrown = assertThrows(IOException.class, () -> store.compactWithOps(failingOps));
            assertEquals("simulated-move-locked", thrown.getMessage());
            assertEquals(1, thrown.getSuppressed().length,
                    "Failed temp cleanup must be attached as suppressed exception");
            assertEquals("simulated-tmp-delete-locked", thrown.getSuppressed()[0].getMessage());
            assertFalse(store.isClosed(), "Store must reopen original channel cleanly after failed compaction");

            // Subsequent writes MUST succeed (never NPE on null channel!)
            store.put("L:2", utf8("after-failed-compact"));
            assertArrayEquals(utf8("v2"), store.get("L:1"));
            assertArrayEquals(utf8("after-failed-compact"), store.get("L:2"));
        }

        // Remove leftover temp file if still present and verify durability on reopen
        Files.deleteIfExists(tempDir.resolve("compact-fail.wal.compact"));
        try (BitcaskStore reopened = BitcaskStore.open(wal)) {
            assertArrayEquals(utf8("v2"), reopened.get("L:1"));
            assertArrayEquals(utf8("after-failed-compact"), reopened.get("L:2"));
        }
    }

    @Test
    void bufferedCompactionAndReplayHandlesTwoThousandKeysLargeFramesAndBoundaryRecovery() throws IOException {
        Path wal = tempDir.resolve("buffered-2k.wal");
        byte[] largePayload = new byte[BitcaskStore.IO_BUFFER_SIZE + 8192]; // > 64 KB single frame!
        for (int i = 0; i < largePayload.length; i++) {
            largePayload[i] = (byte) ((i * 31 + 7) & 0xFF);
        }

        // 1. Write 2,000 keys + overwrite 1,000 + delete 500 + write >64KB frame, then compact!
        List<Mutation> batch1 = new ArrayList<Mutation>(2001);
        for (int i = 0; i < 2000; i++) {
            batch1.add(Mutation.put("P:key-" + i, utf8("initial-payload-value-number-" + i + "-padding-0123456789")));
        }
        batch1.add(Mutation.put("BIG:frame", largePayload));

        List<Mutation> batch2 = new ArrayList<Mutation>(1500);
        for (int i = 0; i < 1000; i++) {
            batch2.add(Mutation.put("P:key-" + i, utf8("updated-payload-value-number-" + i + "-padding-abcdefghij")));
        }
        for (int i = 1500; i < 2000; i++) {
            batch2.add(Mutation.delete("P:key-" + i));
        }

        long compactedSize;
        try (BitcaskStore store = BitcaskStore.open(wal)) {
            store.write(batch1);
            store.write(batch2);
            long beforeCompact = store.fileSize();
            assertTrue(beforeCompact > BitcaskStore.IO_BUFFER_SIZE * 3L,
                    "Test WAL must span multiple 64KB buffer boundaries");
            store.compact();
            compactedSize = store.fileSize();
            assertTrue(compactedSize < beforeCompact, "Buffered compaction must shrink dead frames");
            assertEquals(1501, store.keyCount());
        }

        // 2. Buffered replay across multiple 64KB boundaries & >64KB frame restores exact state!
        try (BitcaskStore reopened = BitcaskStore.open(wal)) {
            assertEquals(RecoveryReport.Reason.NONE, reopened.recoveryReport().reason());
            assertEquals(1501, reopened.keyCount());
            assertArrayEquals(largePayload, reopened.get("BIG:frame"));
            for (int i = 0; i < 1000; i++) {
                assertArrayEquals(utf8("updated-payload-value-number-" + i + "-padding-abcdefghij"),
                        reopened.get("P:key-" + i));
            }
            for (int i = 1000; i < 1500; i++) {
                assertArrayEquals(utf8("initial-payload-value-number-" + i + "-padding-0123456789"),
                        reopened.get("P:key-" + i));
            }
            for (int i = 1500; i < 2000; i++) {
                assertNull(reopened.get("P:key-" + i));
            }

            // Append one more tx and then tear it past the 64KB boundary
            reopened.put("P:torn", utf8("should-be-dropped-when-truncated"));
        }

        long afterTornAppend = Files.size(wal);
        try (FileChannel ch = FileChannel.open(wal, StandardOpenOption.WRITE)) {
            ch.truncate(afterTornAppend - 10L);
        }
        try (BitcaskStore recovered = BitcaskStore.open(wal)) {
            assertEquals(RecoveryReport.Reason.TORN_TAIL, recovered.recoveryReport().reason());
            assertEquals(compactedSize, recovered.fileSize());
            assertNull(recovered.get("P:torn"));
            assertArrayEquals(largePayload, recovered.get("BIG:frame"));
            assertEquals(1501, recovered.keyCount());

            // Now append a valid frame and flip a payload byte to verify CRC recovery past 64KB
            recovered.put("P:corrupt", utf8("will-be-corrupted"));
        }

        long afterCorruptAppend = Files.size(wal);
        try (FileChannel ch = FileChannel.open(wal, StandardOpenOption.READ, StandardOpenOption.WRITE)) {
            ByteBuffer one = ByteBuffer.allocate(1);
            long flipPos = afterCorruptAppend - BitcaskStore.FRAME_HEADER_SIZE - 2L;
            ch.read(one, flipPos);
            one.flip();
            one.put(0, (byte) (one.get(0) ^ 0x55));
            ch.write(one, flipPos);
        }
        try (BitcaskStore recovered = BitcaskStore.open(wal)) {
            assertEquals(RecoveryReport.Reason.CORRUPT, recovered.recoveryReport().reason());
            assertTrue(recovered.recoveryReport().corruptBackupFile() != null);
            assertEquals(compactedSize, recovered.fileSize());
            assertNull(recovered.get("P:corrupt"));
            assertEquals(1501, recovered.keyCount());
        }
    }

    private static byte[] utf8(String text) {
        return text.getBytes(StandardCharsets.UTF_8);
    }
}
