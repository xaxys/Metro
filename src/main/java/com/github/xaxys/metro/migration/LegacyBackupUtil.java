package com.github.xaxys.metro.migration;

import java.io.IOException;
import java.io.InputStream;
import java.nio.ByteBuffer;
import java.nio.channels.FileChannel;
import java.nio.file.AtomicMoveNotSupportedException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.nio.file.StandardOpenOption;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.Objects;

/**
 * File backup (SHA-256 verified + fsynced) and post-commit rename utilities for legacy {@code db.bin}.
 */
final class LegacyBackupUtil {

    private static final int BUFFER_SIZE = 8192;
    private static final char[] HEX = "0123456789abcdef".toCharArray();

    private LegacyBackupUtil() {
    }

    static VerifiedBackup createVerifiedBackup(Path sourceFile, String timestamp) throws IOException {
        Objects.requireNonNull(sourceFile, "sourceFile");
        Objects.requireNonNull(timestamp, "timestamp");

        Path parent = sourceFile.getParent();
        String baseName = sourceFile.getFileName().toString() + ".bak-" + timestamp;
        Path backupPath = resolveUniqueSibling(parent, baseName);

        boolean created = false;
        try {
            byte[] sourceDigest;
            try (InputStream in = Files.newInputStream(sourceFile);
                 FileChannel out = FileChannel.open(
                         backupPath,
                         StandardOpenOption.CREATE_NEW,
                         StandardOpenOption.WRITE
                 )) {
                created = true;
                sourceDigest = copyStreamToChannelAndSync(in, out);
            }
            byte[] backupDigest = computeSha256(backupPath);
            if (!MessageDigest.isEqual(sourceDigest, backupDigest)) {
                deleteQuietly(backupPath);
                throw new IOException("migration.error.backup-checksum-mismatch");
            }
            return new VerifiedBackup(backupPath, toHex(sourceDigest));
        } catch (IOException ex) {
            if (created) {
                deleteQuietly(backupPath);
            }
            throw ex;
        }
    }

    static Path renameToMigrated(Path sourceFile, String timestamp) throws IOException {
        Objects.requireNonNull(sourceFile, "sourceFile");
        Objects.requireNonNull(timestamp, "timestamp");

        Path parent = sourceFile.getParent();
        String baseName = sourceFile.getFileName().toString() + ".migrated-" + timestamp;
        Path target = resolveUniqueSibling(parent, baseName);
        try {
            return Files.move(sourceFile, target, StandardCopyOption.ATOMIC_MOVE);
        } catch (AtomicMoveNotSupportedException ex) {
            return Files.move(sourceFile, target);
        }
    }

    static byte[] computeSha256(Path file) throws IOException {
        MessageDigest digest = newSha256();
        byte[] buffer = new byte[BUFFER_SIZE];
        try (InputStream in = Files.newInputStream(file)) {
            int read;
            while ((read = in.read(buffer)) >= 0) {
                if (read > 0) {
                    digest.update(buffer, 0, read);
                }
            }
        }
        return digest.digest();
    }

    static String toHex(byte[] bytes) {
        char[] out = new char[bytes.length * 2];
        for (int i = 0; i < bytes.length; i++) {
            int v = bytes[i] & 0xFF;
            out[i * 2] = HEX[v >>> 4];
            out[i * 2 + 1] = HEX[v & 0x0F];
        }
        return new String(out);
    }

    private static byte[] copyStreamToChannelAndSync(InputStream in, FileChannel out) throws IOException {
        MessageDigest digest = newSha256();
        byte[] buffer = new byte[BUFFER_SIZE];
        int read;
        while ((read = in.read(buffer)) >= 0) {
            if (read == 0) {
                continue;
            }
            digest.update(buffer, 0, read);
            ByteBuffer bb = ByteBuffer.wrap(buffer, 0, read);
            while (bb.hasRemaining()) {
                out.write(bb);
            }
        }
        out.force(true);
        return digest.digest();
    }

    private static Path resolveUniqueSibling(Path parent, String baseName) {
        Path candidate = parent == null ? PathUtils.of(baseName) : parent.resolve(baseName);
        if (!Files.exists(candidate)) {
            return candidate;
        }
        for (int suffix = 2; suffix < 10_000; suffix++) {
            String name = baseName + "-" + suffix;
            Path next = parent == null ? PathUtils.of(name) : parent.resolve(name);
            if (!Files.exists(next)) {
                return next;
            }
        }
        throw new IllegalStateException("migration.error.backup-failed");
    }

    private static void deleteQuietly(Path path) {
        try {
            Files.deleteIfExists(path);
        } catch (IOException ignored) {
            // Best-effort cleanup of failed backup file.
        }
    }

    private static MessageDigest newSha256() {
        try {
            return MessageDigest.getInstance("SHA-256");
        } catch (NoSuchAlgorithmException ex) {
            throw new IllegalStateException("migration.error.backup-failed", ex);
        }
    }

    private static final class PathUtils {
        private static Path of(String name) {
            return java.nio.file.Paths.get(name);
        }
    }

    static final class VerifiedBackup {

        private final Path backupPath;
        private final String sha256Hex;

        VerifiedBackup(Path backupPath, String sha256Hex) {
            this.backupPath = backupPath;
            this.sha256Hex = sha256Hex;
        }

        Path getBackupPath() {
            return backupPath;
        }

        String getSha256Hex() {
            return sha256Hex;
        }
    }
}
