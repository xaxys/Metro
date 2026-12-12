package com.github.xaxys.metro.migration;

import java.io.BufferedInputStream;
import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.DataOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.InvalidClassException;
import java.io.InvalidObjectException;
import java.io.ObjectInputStream;
import java.io.ObjectStreamClass;
import java.io.ObjectStreamConstants;
import java.io.ObjectStreamField;
import java.io.Serializable;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.HashMap;
import java.util.IdentityHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.UUID;

/**
 * Strict allowlisted reader for legacy Metro V0/V1 {@code db.bin} Java serialization files
 * (versions v1.1.1 through v1.4.4).
 *
 * <p>Legacy class descriptors are remapped to private DTO mirror classes while preserving
 * the stream's own field descriptors, tolerating arbitrary V0 serialVersionUID values and
 * detecting missing optional fields ({@code isLoop}, {@code Speed}, {@code DestIndex})
 * through {@link ObjectInputStream.GetField} without any illegal JDK reflection.</p>
 */
final class LegacyDbReader {

    static final long MAX_LEGACY_FILE_BYTES = 64L * 1024L * 1024L;
    private static final int MAX_CLASS_FIELDS = 32;

    private static final String LEGACY_DATABASE = "com.github.xaxys.metro.DataBase";
    private static final String LEGACY_METRO_LINE = "com.github.xaxys.metro.MetroLine";
    private static final String LEGACY_METRO_STATION = "com.github.xaxys.metro.MetroStation";
    private static final String LEGACY_DIRECTION = "com.github.xaxys.metro.MetroStation$Direction";
    private static final String LEGACY_POSITION = "com.github.xaxys.metro.Position";

    private static final Map<String, Class<?>> LEGACY_TO_MIRROR;
    private static final Map<String, Class<?>> ALLOWED_JDK_CLASSES;
    private static final Map<String, Class<?>> RESOLVABLE_CLASSES;

    static {
        Map<String, Class<?>> legacy = new HashMap<>();
        legacy.put(LEGACY_DATABASE, LegacyDataBaseDto.class);
        legacy.put(LEGACY_METRO_LINE, LegacyMetroLineDto.class);
        legacy.put(LEGACY_METRO_STATION, LegacyMetroStationDto.class);
        legacy.put(LEGACY_DIRECTION, LegacyDirectionDto.class);
        legacy.put(LEGACY_POSITION, LegacyPositionDto.class);
        LEGACY_TO_MIRROR = Collections.unmodifiableMap(legacy);

        Map<String, Class<?>> jdk = new HashMap<>();
        jdk.put(HashMap.class.getName(), HashMap.class);
        jdk.put(ArrayList.class.getName(), ArrayList.class);
        jdk.put(UUID.class.getName(), UUID.class);
        jdk.put(Integer.class.getName(), Integer.class);
        jdk.put(Number.class.getName(), Number.class);
        jdk.put(Enum.class.getName(), Enum.class);
        jdk.put(String.class.getName(), String.class);
        ALLOWED_JDK_CLASSES = Collections.unmodifiableMap(jdk);

        Map<String, Class<?>> resolvable = new HashMap<>();
        for (Class<?> mirror : legacy.values()) {
            resolvable.put(mirror.getName(), mirror);
        }
        resolvable.putAll(jdk);
        RESOLVABLE_CLASSES = Collections.unmodifiableMap(resolvable);
    }

    private LegacyDbReader() {
    }

    static LegacyDatabase read(Path file) throws IOException {
        Objects.requireNonNull(file, "file");
        if (!Files.isRegularFile(file)) {
            throw new IOException("migration.error.file-not-regular");
        }
        long size = Files.size(file);
        if (size > MAX_LEGACY_FILE_BYTES) {
            throw new IOException("migration.error.file-too-large");
        }
        try (InputStream raw = new BufferedInputStream(Files.newInputStream(file))) {
            return read(raw);
        }
    }

    static LegacyDatabase read(InputStream input) throws IOException {
        return read(input, MAX_LEGACY_FILE_BYTES);
    }

    static LegacyDatabase read(InputStream input, long maxBytes) throws IOException {
        Objects.requireNonNull(input, "input");
        try (StrictLegacyObjectInputStream ois = new StrictLegacyObjectInputStream(
                new BoundedInputStream(input, maxBytes)
        )) {
            Object root = ois.readObject();
            if (!(root instanceof LegacyDataBaseDto)) {
                throw new InvalidObjectException("migration.error.unexpected-root");
            }
            return toSnapshot((LegacyDataBaseDto) root);
        } catch (ClassNotFoundException ex) {
            InvalidClassException ice = new InvalidClassException("migration.error.disallowed-class");
            ice.initCause(ex);
            throw ice;
        } catch (IllegalArgumentException | ClassCastException ex) {
            InvalidObjectException ioe = new InvalidObjectException("migration.error.corrupt-stream");
            ioe.initCause(ex);
            throw ioe;
        }
    }

    private static LegacyDatabase toSnapshot(LegacyDataBaseDto dto) {
        List<LegacyDatabase.LegacyLine> lines = new ArrayList<>();
        Set<LegacyMetroStationDto> seenStations = Collections.newSetFromMap(
                new IdentityHashMap<LegacyMetroStationDto, Boolean>()
        );
        int invalidLineEntries = 0;

        if (dto.metroMap != null) {
            List<Map.Entry<?, ?>> entries = new ArrayList<>(dto.metroMap.entrySet());
            Collections.sort(entries, new Comparator<Map.Entry<?, ?>>() {
                @Override
                public int compare(Map.Entry<?, ?> a, Map.Entry<?, ?> b) {
                    String ka = a.getKey() instanceof String ? (String) a.getKey() : "";
                    String kb = b.getKey() instanceof String ? (String) b.getKey() : "";
                    return ka.compareTo(kb);
                }
            });

            for (Map.Entry<?, ?> entry : entries) {
                Object rawKey = entry.getKey();
                Object rawValue = entry.getValue();
                if (!(rawKey instanceof String) || !(rawValue instanceof LegacyMetroLineDto)) {
                    invalidLineEntries++;
                    continue;
                }
                String mapKey = (String) rawKey;
                LegacyMetroLineDto lineDto = (LegacyMetroLineDto) rawValue;
                List<LegacyDatabase.LegacyStation> stations = new ArrayList<>(lineDto.size());
                for (int i = 0; i < lineDto.size(); i++) {
                    Object rawStation = lineDto.get(i);
                    if (!(rawStation instanceof LegacyMetroStationDto)) {
                        stations.add(LegacyDatabase.LegacyStation.malformed(i));
                        continue;
                    }
                    LegacyMetroStationDto stDto = (LegacyMetroStationDto) rawStation;
                    seenStations.add(stDto);
                    stations.add(LegacyDatabase.LegacyStation.of(
                            i,
                            stDto.lineName,
                            stDto.name,
                            toDirection(stDto.incDire),
                            toPosition(stDto.pos),
                            stDto.destIndexPresent,
                            stDto.destIndex
                    ));
                }
                lines.add(new LegacyDatabase.LegacyLine(
                        mapKey,
                        lineDto.name,
                        lineDto.loopPresent,
                        lineDto.isLoop,
                        lineDto.speedPresent,
                        lineDto.speed,
                        stations
                ));
            }
        }

        int orphanedPositionEntries = 0;
        if (dto.positionMap != null) {
            for (Object val : dto.positionMap.values()) {
                if (!(val instanceof LegacyMetroStationDto) || !seenStations.contains(val)) {
                    orphanedPositionEntries++;
                }
            }
        }

        return new LegacyDatabase(lines, invalidLineEntries, orphanedPositionEntries);
    }

    private static LegacyDatabase.LegacyDirection toDirection(LegacyDirectionDto dto) {
        if (dto == null) {
            return null;
        }
        switch (dto) {
            case NORTH:
                return LegacyDatabase.LegacyDirection.NORTH;
            case SOUTH:
                return LegacyDatabase.LegacyDirection.SOUTH;
            case EAST:
                return LegacyDatabase.LegacyDirection.EAST;
            case WEST:
                return LegacyDatabase.LegacyDirection.WEST;
            default:
                return null;
        }
    }

    private static LegacyDatabase.LegacyPosition toPosition(LegacyPositionDto dto) {
        if (dto == null) {
            return null;
        }
        return new LegacyDatabase.LegacyPosition(dto.world, dto.x, dto.y, dto.z);
    }

    /**
     * Synthesizes a valid {@link ObjectStreamClass} for {@code mirrorClass} carrying the
     * exact field descriptors from {@code streamDesc} while using {@code mirrorClass}'s name
     * and serialVersionUID. Uses only public {@link ObjectInputStream} APIs (works on Java 8..25
     * without {@code --add-opens}).
     */
    private static ObjectStreamClass rewriteDescriptor(
            ObjectStreamClass streamDesc,
            Class<?> mirrorClass
    ) throws IOException {
        boolean isEnum = mirrorClass.isEnum();
        ObjectStreamField[] fields = streamDesc.getFields();
        if (isEnum && fields.length != 0) {
            throw new InvalidClassException(streamDesc.getName(), "migration.error.corrupt-stream");
        }
        if (fields.length > MAX_CLASS_FIELDS) {
            throw new InvalidClassException(streamDesc.getName(), "migration.error.corrupt-stream");
        }

        long localSuid;
        byte flags;
        if (isEnum) {
            localSuid = 0L;
            flags = (byte) (ObjectStreamConstants.SC_SERIALIZABLE | ObjectStreamConstants.SC_ENUM);
        } else {
            ObjectStreamClass localDesc = ObjectStreamClass.lookup(mirrorClass);
            if (localDesc == null) {
                throw new InvalidClassException(mirrorClass.getName(), "migration.error.corrupt-stream");
            }
            localSuid = localDesc.getSerialVersionUID();
            flags = ObjectStreamConstants.SC_SERIALIZABLE;
        }

        ByteArrayOutputStream baos = new ByteArrayOutputStream(128);
        DataOutputStream dos = new DataOutputStream(baos);
        dos.writeShort(ObjectStreamConstants.STREAM_MAGIC);
        dos.writeShort(ObjectStreamConstants.STREAM_VERSION);
        dos.writeByte(ObjectStreamConstants.TC_CLASS);
        dos.writeByte(ObjectStreamConstants.TC_CLASSDESC);
        dos.writeUTF(mirrorClass.getName());
        dos.writeLong(localSuid);
        dos.writeByte(flags);
        dos.writeShort(fields.length);
        for (ObjectStreamField field : fields) {
            char typeCode = field.getTypeCode();
            if (typeCode == '[') {
                throw new InvalidClassException(streamDesc.getName(), "migration.error.disallowed-class");
            }
            dos.writeByte((byte) typeCode);
            dos.writeUTF(field.getName());
            if (!field.isPrimitive()) {
                String typeString = field.getTypeString();
                if (typeString == null) {
                    throw new InvalidClassException(streamDesc.getName(), "migration.error.corrupt-stream");
                }
                dos.writeByte(ObjectStreamConstants.TC_STRING);
                dos.writeUTF(typeString);
            }
        }
        dos.writeByte(ObjectStreamConstants.TC_ENDBLOCKDATA);
        dos.writeByte(ObjectStreamConstants.TC_NULL);
        dos.flush();

        try (DescriptorReader reader = new DescriptorReader(new ByteArrayInputStream(baos.toByteArray()), mirrorClass)) {
            return reader.readSyntheticDescriptor();
        } catch (ClassNotFoundException ex) {
            InvalidClassException ice = new InvalidClassException(
                    mirrorClass.getName(),
                    "migration.error.corrupt-stream"
            );
            ice.initCause(ex);
            throw ice;
        }
    }

    private static String asString(Object value) throws InvalidObjectException {
        if (value == null) {
            return null;
        }
        if (!(value instanceof String)) {
            throw new InvalidObjectException("migration.error.corrupt-stream");
        }
        return (String) value;
    }

    private static <T> T asType(Object value, Class<T> expected) throws InvalidObjectException {
        if (value == null) {
            return null;
        }
        if (!expected.isInstance(value)) {
            throw new InvalidObjectException("migration.error.corrupt-stream");
        }
        return expected.cast(value);
    }

    private static final class DescriptorReader extends ObjectInputStream {

        private final Class<?> targetClass;
        private ObjectStreamClass captured;

        DescriptorReader(InputStream in, Class<?> targetClass) throws IOException {
            super(in);
            this.targetClass = targetClass;
        }

        ObjectStreamClass readSyntheticDescriptor() throws IOException, ClassNotFoundException {
            readObject();
            if (captured == null) {
                throw new InvalidClassException(targetClass.getName(), "migration.error.corrupt-stream");
            }
            return captured;
        }

        @Override
        protected ObjectStreamClass readClassDescriptor() throws IOException, ClassNotFoundException {
            captured = super.readClassDescriptor();
            return captured;
        }

        @Override
        protected Class<?> resolveClass(ObjectStreamClass desc) throws IOException {
            if (targetClass.getName().equals(desc.getName())) {
                return targetClass;
            }
            throw new InvalidClassException(String.valueOf(desc.getName()), "migration.error.disallowed-class");
        }

        @Override
        protected Class<?> resolveProxyClass(String[] interfaces) throws IOException {
            throw new InvalidClassException("migration.error.disallowed-proxy");
        }
    }

    private static final class BoundedInputStream extends InputStream {

        private final InputStream delegate;
        private final long maxBytes;
        private long readBytes;

        BoundedInputStream(InputStream delegate, long maxBytes) {
            this.delegate = delegate;
            this.maxBytes = maxBytes;
        }

        @Override
        public int read() throws IOException {
            int b = delegate.read();
            if (b >= 0) {
                account(1);
            }
            return b;
        }

        @Override
        public int read(byte[] b, int off, int len) throws IOException {
            int n = delegate.read(b, off, len);
            if (n > 0) {
                account(n);
            }
            return n;
        }

        @Override
        public void close() throws IOException {
            delegate.close();
        }

        private void account(int delta) throws IOException {
            readBytes += delta;
            if (readBytes > maxBytes) {
                throw new IOException("migration.error.file-too-large");
            }
        }
    }

    private static final class StrictLegacyObjectInputStream extends ObjectInputStream {

        StrictLegacyObjectInputStream(InputStream in) throws IOException {
            super(in);
        }

        @Override
        protected ObjectStreamClass readClassDescriptor() throws IOException, ClassNotFoundException {
            ObjectStreamClass streamDesc = super.readClassDescriptor();
            String name = streamDesc.getName();
            if (name == null || name.startsWith("[")) {
                throw new InvalidClassException(String.valueOf(name), "migration.error.disallowed-class");
            }
            Class<?> mirror = LEGACY_TO_MIRROR.get(name);
            if (mirror != null) {
                return rewriteDescriptor(streamDesc, mirror);
            }
            if (ALLOWED_JDK_CLASSES.containsKey(name)) {
                return streamDesc;
            }
            throw new InvalidClassException(name, "migration.error.disallowed-class");
        }

        @Override
        protected Class<?> resolveClass(ObjectStreamClass desc) throws IOException, ClassNotFoundException {
            String name = desc.getName();
            Class<?> allowed = RESOLVABLE_CLASSES.get(name);
            if (allowed == null) {
                throw new InvalidClassException(String.valueOf(name), "migration.error.disallowed-class");
            }
            return allowed;
        }

        @Override
        protected Class<?> resolveProxyClass(String[] interfaces) throws IOException, ClassNotFoundException {
            throw new InvalidClassException("migration.error.disallowed-proxy");
        }
    }

    private static final class LegacyDataBaseDto implements Serializable {

        private static final long serialVersionUID = -6319034836500942224L;

        @SuppressWarnings("unused")
        private HashMap<?, ?> MetroMap;
        @SuppressWarnings("unused")
        private HashMap<?, ?> PositionMap;

        private transient HashMap<?, ?> metroMap;
        private transient HashMap<?, ?> positionMap;

        private void readObject(ObjectInputStream in) throws IOException, ClassNotFoundException {
            ObjectInputStream.GetField fields = in.readFields();
            this.metroMap = asType(fields.get("MetroMap", null), HashMap.class);
            this.positionMap = asType(fields.get("PositionMap", null), HashMap.class);
        }
    }

    private static final class LegacyMetroLineDto extends ArrayList<Object> implements Serializable {

        private static final long serialVersionUID = -5903088337869471028L;

        @SuppressWarnings("unused")
        private String Name;
        @SuppressWarnings("unused")
        private boolean isLoop;
        @SuppressWarnings("unused")
        private double Speed;

        private transient String name;
        private transient boolean loopPresent;
        private transient boolean speedPresent;
        private transient double speed;

        private void readObject(ObjectInputStream in) throws IOException, ClassNotFoundException {
            ObjectInputStream.GetField fields = in.readFields();
            this.name = asString(fields.get("Name", null));
            this.loopPresent = !fields.defaulted("isLoop");
            this.isLoop = fields.get("isLoop", false);
            this.speedPresent = !fields.defaulted("Speed");
            this.speed = fields.get("Speed", 0.4D);
        }
    }

    private static final class LegacyMetroStationDto implements Serializable {

        private static final long serialVersionUID = -6390181463722350211L;

        @SuppressWarnings("unused")
        private String LineName;
        @SuppressWarnings("unused")
        private String Name;
        @SuppressWarnings("unused")
        private LegacyDirectionDto IncDire;
        @SuppressWarnings("unused")
        private LegacyPositionDto Pos;
        @SuppressWarnings("unused")
        private int DestIndex;

        private transient String lineName;
        private transient String name;
        private transient LegacyDirectionDto incDire;
        private transient LegacyPositionDto pos;
        private transient boolean destIndexPresent;
        private transient int destIndex;

        private void readObject(ObjectInputStream in) throws IOException, ClassNotFoundException {
            ObjectInputStream.GetField fields = in.readFields();
            this.lineName = asString(fields.get("LineName", null));
            this.name = asString(fields.get("Name", null));
            this.incDire = asType(fields.get("IncDire", null), LegacyDirectionDto.class);
            this.pos = asType(fields.get("Pos", null), LegacyPositionDto.class);
            this.destIndexPresent = !fields.defaulted("DestIndex");
            this.destIndex = fields.get("DestIndex", -1);
        }
    }

    private enum LegacyDirectionDto {
        NORTH,
        SOUTH,
        EAST,
        WEST
    }

    private static final class LegacyPositionDto implements Serializable {

        private static final long serialVersionUID = 455651403437390838L;

        private Integer x;
        private Integer y;
        private Integer z;
        private UUID world;

        private void readObject(ObjectInputStream in) throws IOException, ClassNotFoundException {
            ObjectInputStream.GetField fields = in.readFields();
            this.x = asType(fields.get("x", null), Integer.class);
            this.y = asType(fields.get("y", null), Integer.class);
            this.z = asType(fields.get("z", null), Integer.class);
            this.world = asType(fields.get("world", null), UUID.class);
        }

        @Override
        public boolean equals(Object o) {
            if (this == o) {
                return true;
            }
            if (!(o instanceof LegacyPositionDto)) {
                return false;
            }
            LegacyPositionDto that = (LegacyPositionDto) o;
            return Objects.equals(x, that.x)
                    && Objects.equals(y, that.y)
                    && Objects.equals(z, that.z)
                    && Objects.equals(world, that.world);
        }

        @Override
        public int hashCode() {
            return Objects.hash(x, y, z, world);
        }
    }
}
