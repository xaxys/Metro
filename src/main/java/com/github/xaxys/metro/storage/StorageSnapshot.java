package com.github.xaxys.metro.storage;

import com.github.xaxys.metro.model.BlockPos;
import com.github.xaxys.metro.model.MetroLine;
import com.github.xaxys.metro.model.MetroPlatform;
import com.github.xaxys.metro.model.MetroRouter;
import com.github.xaxys.metro.model.MetroStation;

import java.util.ArrayList;
import java.util.Collection;
import java.util.Collections;
import java.util.Comparator;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.TreeMap;

/**
 * Immutable full snapshot returned by {@link MetroStorage#loadAll()}.
 * Collections are deterministically sorted so snapshots from different backends compare equal.
 */
public final class StorageSnapshot {

    private static final Comparator<MetroLine> LINE_ORDER = new Comparator<MetroLine>() {
        @Override
        public int compare(MetroLine a, MetroLine b) {
            return a.id().compareTo(b.id());
        }
    };

    private static final Comparator<MetroStation> STATION_ORDER = new Comparator<MetroStation>() {
        @Override
        public int compare(MetroStation a, MetroStation b) {
            int cmp = a.lineId().compareTo(b.lineId());
            if (cmp != 0) {
                return cmp;
            }
            cmp = Integer.compare(a.index(), b.index());
            if (cmp != 0) {
                return cmp;
            }
            return a.id().compareTo(b.id());
        }
    };

    private static final Comparator<MetroPlatform> PLATFORM_ORDER = new Comparator<MetroPlatform>() {
        @Override
        public int compare(MetroPlatform a, MetroPlatform b) {
            int cmp = a.stationId().compareTo(b.stationId());
            if (cmp != 0) {
                return cmp;
            }
            cmp = Integer.compare(a.tagNumber(), b.tagNumber());
            if (cmp != 0) {
                return cmp;
            }
            return a.id().compareTo(b.id());
        }
    };

    private static final Comparator<MetroRouter> ROUTER_ORDER = new Comparator<MetroRouter>() {
        @Override
        public int compare(MetroRouter a, MetroRouter b) {
            int cmp = a.lineId().compareTo(b.lineId());
            if (cmp != 0) {
                return cmp;
            }
            cmp = Integer.compare(a.tagNumber(), b.tagNumber());
            if (cmp != 0) {
                return cmp;
            }
            return a.id().compareTo(b.id());
        }
    };

    private static final Comparator<OpenDoorRecord> DOOR_ORDER = new Comparator<OpenDoorRecord>() {
        @Override
        public int compare(OpenDoorRecord a, OpenDoorRecord b) {
            BlockPos pa = a.pos();
            BlockPos pb = b.pos();
            int cmp = pa.worldId().compareTo(pb.worldId());
            if (cmp != 0) {
                return cmp;
            }
            cmp = Integer.compare(pa.x(), pb.x());
            if (cmp != 0) {
                return cmp;
            }
            cmp = Integer.compare(pa.y(), pb.y());
            if (cmp != 0) {
                return cmp;
            }
            return Integer.compare(pa.z(), pb.z());
        }
    };

    private static final StorageSnapshot EMPTY = new StorageSnapshot(
            Collections.<MetroLine>emptyList(),
            Collections.<MetroStation>emptyList(),
            Collections.<MetroPlatform>emptyList(),
            Collections.<MetroRouter>emptyList(),
            Collections.<OpenDoorRecord>emptyList(),
            Collections.<String, String>emptyMap());

    private final List<MetroLine> lines;
    private final List<MetroStation> stations;
    private final List<MetroPlatform> platforms;
    private final List<MetroRouter> routers;
    private final List<OpenDoorRecord> openDoors;
    private final Map<String, String> meta;

    public StorageSnapshot(
            Collection<MetroLine> lines,
            Collection<MetroStation> stations,
            Collection<MetroPlatform> platforms,
            Collection<MetroRouter> routers,
            Collection<OpenDoorRecord> openDoors,
            Map<String, String> meta) {
        this.lines = sortedCopy(lines, LINE_ORDER);
        this.stations = sortedCopy(stations, STATION_ORDER);
        this.platforms = sortedCopy(platforms, PLATFORM_ORDER);
        this.routers = sortedCopy(routers, ROUTER_ORDER);
        this.openDoors = sortedCopy(openDoors, DOOR_ORDER);
        this.meta = meta == null || meta.isEmpty()
                ? Collections.<String, String>emptyMap()
                : Collections.unmodifiableMap(new TreeMap<String, String>(meta));
    }

    public static StorageSnapshot empty() {
        return EMPTY;
    }

    private static <T> List<T> sortedCopy(Collection<T> source, Comparator<T> comparator) {
        if (source == null || source.isEmpty()) {
            return Collections.emptyList();
        }
        List<T> copy = new ArrayList<T>(source);
        Collections.sort(copy, comparator);
        return Collections.unmodifiableList(copy);
    }

    public List<MetroLine> lines() {
        return lines;
    }

    public List<MetroStation> stations() {
        return stations;
    }

    public List<MetroPlatform> platforms() {
        return platforms;
    }

    public List<MetroRouter> routers() {
        return routers;
    }

    public List<OpenDoorRecord> openDoors() {
        return openDoors;
    }

    public Map<String, String> meta() {
        return meta;
    }

    public boolean hasDomainData() {
        return !lines.isEmpty()
                || !stations.isEmpty()
                || !platforms.isEmpty()
                || !routers.isEmpty()
                || !openDoors.isEmpty();
    }

    public boolean isEmpty() {
        return !hasDomainData() && meta.isEmpty();
    }

    @Override
    public boolean equals(Object o) {
        if (this == o) {
            return true;
        }
        if (!(o instanceof StorageSnapshot)) {
            return false;
        }
        StorageSnapshot other = (StorageSnapshot) o;
        return lines.equals(other.lines)
                && stations.equals(other.stations)
                && platforms.equals(other.platforms)
                && routers.equals(other.routers)
                && openDoors.equals(other.openDoors)
                && meta.equals(other.meta);
    }

    @Override
    public int hashCode() {
        return Objects.hash(lines, stations, platforms, routers, openDoors, meta);
    }

    @Override
    public String toString() {
        return String.format(
                "StorageSnapshot{lines=%d, stations=%d, platforms=%d, routers=%d, openDoors=%d, meta=%d}",
                lines.size(), stations.size(), platforms.size(), routers.size(), openDoors.size(), meta.size());
    }
}
