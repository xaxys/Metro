package com.github.xaxys.metro.migration;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.InvalidClassException;
import java.io.InvalidObjectException;
import java.io.ObjectOutputStream;
import java.io.Serializable;
import java.lang.reflect.InvocationHandler;
import java.lang.reflect.Method;
import java.lang.reflect.Proxy;
import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.PriorityQueue;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class LegacyDbReaderTest {

    private static final UUID W1 = UUID.fromString("6a1c1d1e-0000-4000-8000-000000000001");
    private static final UUID W2 = UUID.fromString("6a1c1d1e-0000-4000-8000-000000000002");

    private static final long SUID_DATABASE = -6319034836500942224L;
    private static final long SUID_METRO_LINE = -5903088337869471028L;
    private static final long SUID_METRO_STATION = -6390181463722350211L;
    private static final long SUID_POSITION = 455651403437390838L;

    @Test
    void readsRealV0FixtureWithMissingLoopSpeedAndDestIndex() throws Exception {
        byte[] raw = loadResource("legacy/v0_db.bin");
        String ascii = new String(raw, StandardCharsets.ISO_8859_1);
        assertFalse(ascii.contains("isLoop"), "V0 fixture must not contain isLoop");
        assertFalse(ascii.contains("Speed"), "V0 fixture must not contain Speed");
        assertFalse(ascii.contains("DestIndex"), "V0 fixture must not contain DestIndex");

        LegacyDatabase db = LegacyDbReader.read(new ByteArrayInputStream(raw));
        assertEquals(0, db.getInvalidLineEntries());
        assertEquals(0, db.getOrphanedPositionEntries());
        assertEquals(2, db.getLines().size());

        LegacyDatabase.LegacyLine blue = findLine(db, "Blue");
        assertFalse(blue.isLoopPresent());
        assertFalse(blue.isLoop());
        assertFalse(blue.isSpeedPresent());
        assertEquals(0.4D, blue.getSpeed(), 1e-9);
        assertEquals(2, blue.getStations().size());
        assertEquals("Delta", blue.getStations().get(0).getName());
        assertEquals(LegacyDatabase.LegacyDirection.WEST, blue.getStations().get(0).getIncDire());
        assertFalse(blue.getStations().get(0).isDestIndexPresent());
        assertEquals(new LegacyDatabase.LegacyPosition(W2, 0, 70, 100), blue.getStations().get(0).getPosition());

        LegacyDatabase.LegacyLine red = findLine(db, "Red");
        assertEquals(3, red.getStations().size());
        assertEquals(LegacyDatabase.LegacyDirection.NORTH, red.getStations().get(0).getIncDire());
        assertEquals(LegacyDatabase.LegacyDirection.EAST, red.getStations().get(1).getIncDire());
        assertEquals(LegacyDatabase.LegacyDirection.SOUTH, red.getStations().get(2).getIncDire());
    }

    @Test
    void toleratesArbitrarySerialVersionUidsOnV0Stream() throws Exception {
        byte[] mutated = loadResource("legacy/v0_db.bin");
        assertTrue(replaceLong(mutated, SUID_DATABASE, 1111111111111111L));
        assertTrue(replaceLong(mutated, SUID_METRO_LINE, 2222222222222222L));
        assertTrue(replaceLong(mutated, SUID_METRO_STATION, 3333333333333333L));
        assertTrue(replaceLong(mutated, SUID_POSITION, 4444444444444444L));

        LegacyDatabase db = LegacyDbReader.read(new ByteArrayInputStream(mutated));
        assertEquals(2, db.getLines().size());
        LegacyDatabase.LegacyLine red = findLine(db, "Red");
        assertFalse(red.isLoopPresent());
        assertFalse(red.isSpeedPresent());
        assertEquals(3, red.getStations().size());
        assertEquals("Alpha", red.getStations().get(0).getName());
        assertEquals(LegacyDatabase.LegacyDirection.NORTH, red.getStations().get(0).getIncDire());
        assertEquals(new LegacyDatabase.LegacyPosition(W1, 0, 65, 0), red.getStations().get(0).getPosition());
        assertFalse(red.getStations().get(0).isDestIndexPresent());
    }

    @Test
    void readsRealV117FixtureWithLoopAndMissingSpeedDestIndex() throws Exception {
        byte[] raw = loadResource("legacy/v1_1_7_db.bin");
        String ascii = new String(raw, StandardCharsets.ISO_8859_1);
        assertTrue(ascii.contains("isLoop"), "v1.1.7 fixture must contain isLoop");
        assertFalse(ascii.contains("Speed"), "v1.1.7 fixture must not contain Speed");
        assertFalse(ascii.contains("DestIndex"), "v1.1.7 fixture must not contain DestIndex");

        LegacyDatabase db = LegacyDbReader.read(new ByteArrayInputStream(raw));
        assertEquals(2, db.getLines().size());

        LegacyDatabase.LegacyLine red = findLine(db, "Red");
        assertTrue(red.isLoopPresent());
        assertFalse(red.isLoop());
        assertFalse(red.isSpeedPresent());

        LegacyDatabase.LegacyLine ring = findLine(db, "Ring");
        assertTrue(ring.isLoopPresent());
        assertTrue(ring.isLoop());
        assertFalse(ring.isSpeedPresent());
        assertEquals(3, ring.getStations().size());
        assertEquals("North Gate", ring.getStations().get(0).getName());
        assertEquals(LegacyDatabase.LegacyDirection.WEST, ring.getStations().get(0).getIncDire());
        assertFalse(ring.getStations().get(0).isDestIndexPresent());
    }

    @Test
    void readsRealV120FixtureWithUtf8StationNames() throws Exception {
        byte[] raw = loadResource("legacy/v1_2_0_db.bin");
        LegacyDatabase db = LegacyDbReader.read(new ByteArrayInputStream(raw));
        assertEquals(2, db.getLines().size());

        LegacyDatabase.LegacyLine green = findLine(db, "Green");
        assertTrue(green.isLoopPresent());
        assertFalse(green.isLoop());
        assertFalse(green.isSpeedPresent());
        assertEquals("\u4eba\u6c11\u5e7f\u573a", green.getStations().get(0).getName());
        assertEquals("\u897f\u7ad9", green.getStations().get(1).getName());
    }

    @Test
    void readsRealV144FixtureWithAllFieldsPresent() throws Exception {
        byte[] raw = loadResource("legacy/v1_4_4_db.bin");
        LegacyDatabase db = LegacyDbReader.read(new ByteArrayInputStream(raw));
        assertEquals(3, db.getLines().size());

        LegacyDatabase.LegacyLine red = findLine(db, "Red");
        assertTrue(red.isLoopPresent());
        assertFalse(red.isLoop());
        assertTrue(red.isSpeedPresent());
        assertEquals(0.8D, red.getSpeed(), 1e-9);
        assertEquals(3, red.getStations().size());
        assertTrue(red.getStations().get(0).isDestIndexPresent());
        assertEquals(2, red.getStations().get(0).getDestIndex());
        assertEquals(1, red.getStations().get(1).getDestIndex());
        assertEquals(0, red.getStations().get(2).getDestIndex());

        LegacyDatabase.LegacyLine ring = findLine(db, "Ring");
        assertTrue(ring.isLoop());
        assertTrue(ring.isSpeedPresent());
        assertEquals(0.0D, ring.getSpeed(), 1e-9);
        assertEquals(99, ring.getStations().get(0).getDestIndex());
        assertEquals(0, ring.getStations().get(1).getDestIndex());
        assertEquals(-1, ring.getStations().get(2).getDestIndex());

        LegacyDatabase.LegacyLine slow = findLine(db, "Slow");
        assertTrue(slow.isSpeedPresent());
        assertEquals(-1.0D, slow.getSpeed(), 1e-9);
    }

    @Test
    void readsRealDirtyV144FixturePreservingMalformedEntriesForValidation() throws Exception {
        byte[] raw = loadResource("legacy/v1_4_4_dirty_db.bin");
        LegacyDatabase db = LegacyDbReader.read(new ByteArrayInputStream(raw));
        assertEquals(4, db.getLines().size());

        LegacyDatabase.LegacyLine dup = findLine(db, "Dup");
        assertEquals(8, dup.getStations().size());
        assertEquals(6, dup.getStations().get(0).getDestIndex());
        assertNull(dup.getStations().get(2).getIncDire());
        assertNull(dup.getStations().get(3).getPosition());
        assertTrue(dup.getStations().get(5).isNullOrMalformed());
        assertEquals("S5", dup.getStations().get(6).getName());
    }

    @Test
    void rejectsDisallowedCustomClass() throws Exception {
        byte[] payload = serialize(new EvilPayload());
        assertThrows(InvalidClassException.class, () -> LegacyDbReader.read(new ByteArrayInputStream(payload)));
    }

    @Test
    void rejectsDisallowedJdkGadgetClass() throws Exception {
        PriorityQueue<String> gadget = new PriorityQueue<>();
        gadget.add("a");
        byte[] payload = serialize(gadget);
        assertThrows(InvalidClassException.class, () -> LegacyDbReader.read(new ByteArrayInputStream(payload)));
    }

    @Test
    void rejectsDynamicProxyPayload() throws Exception {
        Object proxy = Proxy.newProxyInstance(
                LegacyDbReaderTest.class.getClassLoader(),
                new Class<?>[] { Runnable.class, Serializable.class },
                new DummyHandler()
        );
        byte[] payload = serialize(proxy);
        assertThrows(InvalidClassException.class, () -> LegacyDbReader.read(new ByteArrayInputStream(payload)));
    }

    @Test
    void rejectsArrayPayload() throws Exception {
        byte[] payload = serialize(new String[] { "a", "b" });
        assertThrows(InvalidClassException.class, () -> LegacyDbReader.read(new ByteArrayInputStream(payload)));
    }

    @Test
    void rejectsAllowedJdkClassAsRoot() throws Exception {
        Map<String, String> rootMap = new HashMap<>();
        rootMap.put("k", "v");
        byte[] payload = serialize(rootMap);
        assertThrows(InvalidObjectException.class, () -> LegacyDbReader.read(new ByteArrayInputStream(payload)));
    }

    @Test
    void rejectsDirectoryAsInputFile(@TempDir Path tempDir) {
        assertThrows(IOException.class, () -> LegacyDbReader.read(tempDir));
    }

    @Test
    void rejectsCorruptNonJavaSerializationBytes() {
        byte[] garbage = "not-a-java-serialization-stream".getBytes(StandardCharsets.UTF_8);
        assertThrows(IOException.class, () -> LegacyDbReader.read(new ByteArrayInputStream(garbage)));
    }

    @Test
    void rejectsOversizedInputStream() throws Exception {
        byte[] raw = loadResource("legacy/v1_4_4_db.bin");
        assertThrows(IOException.class, () -> LegacyDbReader.read(new ByteArrayInputStream(raw), 128L));
    }

    @Test
    void rejectsDirectMirrorClassNameInStream() throws Exception {
        ByteArrayOutputStream baos = new ByteArrayOutputStream();
        java.io.DataOutputStream dos = new java.io.DataOutputStream(baos);
        dos.writeShort(java.io.ObjectStreamConstants.STREAM_MAGIC);
        dos.writeShort(java.io.ObjectStreamConstants.STREAM_VERSION);
        dos.writeByte(java.io.ObjectStreamConstants.TC_OBJECT);
        dos.writeByte(java.io.ObjectStreamConstants.TC_CLASSDESC);
        dos.writeUTF("com.github.xaxys.metro.migration.LegacyDbReader$LegacyDataBaseDto");
        dos.writeLong(SUID_DATABASE);
        dos.writeByte(java.io.ObjectStreamConstants.SC_SERIALIZABLE);
        dos.writeShort(0);
        dos.writeByte(java.io.ObjectStreamConstants.TC_ENDBLOCKDATA);
        dos.writeByte(java.io.ObjectStreamConstants.TC_NULL);
        dos.flush();
        assertThrows(InvalidClassException.class, () -> LegacyDbReader.read(new ByteArrayInputStream(baos.toByteArray())));
    }

    @Test
    void readsFromPath(@TempDir Path tempDir) throws Exception {
        Path dbFile = tempDir.resolve("db.bin");
        Files.write(dbFile, loadResource("legacy/v1_4_4_db.bin"));
        LegacyDatabase db = LegacyDbReader.read(dbFile);
        assertEquals(3, db.getLines().size());
    }

    private static LegacyDatabase.LegacyLine findLine(LegacyDatabase db, String name) {
        List<LegacyDatabase.LegacyLine> lines = db.getLines();
        for (LegacyDatabase.LegacyLine line : lines) {
            if (name.equals(line.getName())) {
                return line;
            }
        }
        assertNotNull(null, "Line not found: " + name);
        return null;
    }

    private static byte[] loadResource(String path) throws IOException {
        try (InputStream in = LegacyDbReaderTest.class.getClassLoader().getResourceAsStream(path)) {
            assertNotNull(in, "Missing test resource: " + path);
            ByteArrayOutputStream out = new ByteArrayOutputStream();
            byte[] buf = new byte[4096];
            int n;
            while ((n = in.read(buf)) >= 0) {
                out.write(buf, 0, n);
            }
            return out.toByteArray();
        }
    }

    private static byte[] serialize(Object obj) throws IOException {
        ByteArrayOutputStream baos = new ByteArrayOutputStream();
        try (ObjectOutputStream oos = new ObjectOutputStream(baos)) {
            oos.writeObject(obj);
        }
        return baos.toByteArray();
    }

    private static boolean replaceLong(byte[] data, long oldVal, long newVal) {
        byte[] oldBytes = ByteBuffer.allocate(8).putLong(oldVal).array();
        byte[] newBytes = ByteBuffer.allocate(8).putLong(newVal).array();
        for (int i = 0; i <= data.length - 8; i++) {
            boolean match = true;
            for (int j = 0; j < 8; j++) {
                if (data[i + j] != oldBytes[j]) {
                    match = false;
                    break;
                }
            }
            if (match) {
                System.arraycopy(newBytes, 0, data, i, 8);
                return true;
            }
        }
        return false;
    }

    private static final class EvilPayload implements Serializable {
        private static final long serialVersionUID = 1L;
        @SuppressWarnings("unused")
        private String cmd = "calc";
    }

    private static final class DummyHandler implements InvocationHandler, Serializable {
        private static final long serialVersionUID = 1L;

        @Override
        public Object invoke(Object proxy, Method method, Object[] args) {
            return null;
        }
    }
}
