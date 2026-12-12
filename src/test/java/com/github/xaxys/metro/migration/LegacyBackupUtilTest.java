package com.github.xaxys.metro.migration;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

class LegacyBackupUtilTest {

    @Test
    void createsSha256VerifiedBackupWithoutOverwritingExisting(@TempDir Path dir) throws Exception {
        byte[] content = "legacy-db-content".getBytes(StandardCharsets.UTF_8);
        Path db = dir.resolve("db.bin");
        Files.write(db, content);

        LegacyBackupUtil.VerifiedBackup first = LegacyBackupUtil.createVerifiedBackup(db, "20261213-010203");
        assertEquals("db.bin.bak-20261213-010203", first.getBackupPath().getFileName().toString());
        assertArrayEquals(content, Files.readAllBytes(first.getBackupPath()));
        assertEquals(64, first.getSha256Hex().length());
        assertEquals(
                LegacyBackupUtil.toHex(LegacyBackupUtil.computeSha256(db)),
                first.getSha256Hex()
        );

        LegacyBackupUtil.VerifiedBackup second = LegacyBackupUtil.createVerifiedBackup(db, "20261213-010203");
        assertEquals("db.bin.bak-20261213-010203-2", second.getBackupPath().getFileName().toString());
        assertArrayEquals(content, Files.readAllBytes(second.getBackupPath()));
    }

    @Test
    void renamesLegacyDbToMigratedTimestampedFile(@TempDir Path tempDir) throws Exception {
        byte[] content = "legacy-db-content".getBytes(StandardCharsets.UTF_8);
        Path db = tempDir.resolve("db.bin");
        Files.write(db, content);

        Path migrated = LegacyBackupUtil.renameToMigrated(db, "20261213-010203");
        assertEquals("db.bin.migrated-20261213-010203", migrated.getFileName().toString());
        assertFalse(Files.exists(db));
        assertTrue(Files.exists(migrated));
        assertArrayEquals(content, Files.readAllBytes(migrated));
    }
}
