package com.github.xaxys.metro.model;

import java.util.Objects;
import java.util.UUID;

/**
 * Immutable logical station of a line. {@code index} is 0-based and contiguous within the line
 * (maintained by the registry). The name is unique within the line (exact match).
 */
public final class MetroStation {

    private final UUID id;
    private final UUID lineId;
    private final int index;
    private final String name;

    public MetroStation(UUID id, UUID lineId, int index, String name) {
        this.id = Objects.requireNonNull(id, "id");
        this.lineId = Objects.requireNonNull(lineId, "lineId");
        this.name = Objects.requireNonNull(name, "name");
        if (index < 0) {
            throw new MetroException(ErrorCode.STATION_INDEX_NEGATIVE, index);
        }
        if (name.isEmpty()) {
            throw new MetroException(ErrorCode.STATION_NAME_EMPTY, name);
        }
        this.index = index;
    }

    public UUID id() {
        return id;
    }

    public UUID lineId() {
        return lineId;
    }

    public int index() {
        return index;
    }

    public String name() {
        return name;
    }

    public MetroStation withIndex(int newIndex) {
        if (newIndex == index) {
            return this;
        }
        return new MetroStation(id, lineId, newIndex, name);
    }

    public MetroStation withName(String newName) {
        return new MetroStation(id, lineId, index, newName);
    }

    @Override
    public boolean equals(Object o) {
        if (this == o) {
            return true;
        }
        if (!(o instanceof MetroStation)) {
            return false;
        }
        MetroStation other = (MetroStation) o;
        return id.equals(other.id)
                && lineId.equals(other.lineId)
                && index == other.index
                && name.equals(other.name);
    }

    @Override
    public int hashCode() {
        return Objects.hash(id, lineId, index, name);
    }

    @Override
    public String toString() {
        return String.format("MetroStation{id=%s, line=%s, index=%d, name=%s}", id, lineId, index, name);
    }
}
