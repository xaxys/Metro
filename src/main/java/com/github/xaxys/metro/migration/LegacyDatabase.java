package com.github.xaxys.metro.migration;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Objects;
import java.util.UUID;

/**
 * Immutable snapshot of raw data read from a legacy V0/V1 {@code plugins/Metro/db.bin} file.
 * Keeps missing-field markers and raw entries intact so migration validation and reporting
 * can apply defaults and skip invalid records cleanly.
 */
final class LegacyDatabase {

    private final List<LegacyLine> lines;
    private final int invalidLineEntries;
    private final int orphanedPositionEntries;

    LegacyDatabase(List<LegacyLine> lines, int invalidLineEntries, int orphanedPositionEntries) {
        this.lines = Collections.unmodifiableList(new ArrayList<>(lines));
        this.invalidLineEntries = invalidLineEntries;
        this.orphanedPositionEntries = orphanedPositionEntries;
    }

    List<LegacyLine> getLines() {
        return lines;
    }

    int getInvalidLineEntries() {
        return invalidLineEntries;
    }

    int getOrphanedPositionEntries() {
        return orphanedPositionEntries;
    }

    enum LegacyDirection {
        NORTH,
        SOUTH,
        EAST,
        WEST
    }

    static final class LegacyPosition {

        private final UUID worldId;
        private final Integer x;
        private final Integer y;
        private final Integer z;

        LegacyPosition(UUID worldId, Integer x, Integer y, Integer z) {
            this.worldId = worldId;
            this.x = x;
            this.y = y;
            this.z = z;
        }

        UUID getWorldId() {
            return worldId;
        }

        Integer getX() {
            return x;
        }

        Integer getY() {
            return y;
        }

        Integer getZ() {
            return z;
        }

        boolean isComplete() {
            return worldId != null && x != null && y != null && z != null;
        }

        @Override
        public boolean equals(Object o) {
            if (this == o) {
                return true;
            }
            if (!(o instanceof LegacyPosition)) {
                return false;
            }
            LegacyPosition that = (LegacyPosition) o;
            return Objects.equals(worldId, that.worldId)
                    && Objects.equals(x, that.x)
                    && Objects.equals(y, that.y)
                    && Objects.equals(z, that.z);
        }

        @Override
        public int hashCode() {
            return Objects.hash(worldId, x, y, z);
        }
    }

    static final class LegacyStation {

        private final int legacyIndex;
        private final boolean nullOrMalformed;
        private final String lineName;
        private final String name;
        private final LegacyDirection incDire;
        private final LegacyPosition position;
        private final boolean destIndexPresent;
        private final int destIndex;

        private LegacyStation(
                int legacyIndex,
                boolean nullOrMalformed,
                String lineName,
                String name,
                LegacyDirection incDire,
                LegacyPosition position,
                boolean destIndexPresent,
                int destIndex
        ) {
            this.legacyIndex = legacyIndex;
            this.nullOrMalformed = nullOrMalformed;
            this.lineName = lineName;
            this.name = name;
            this.incDire = incDire;
            this.position = position;
            this.destIndexPresent = destIndexPresent;
            this.destIndex = destIndex;
        }

        static LegacyStation malformed(int legacyIndex) {
            return new LegacyStation(legacyIndex, true, null, null, null, null, false, -1);
        }

        static LegacyStation of(
                int legacyIndex,
                String lineName,
                String name,
                LegacyDirection incDire,
                LegacyPosition position,
                boolean destIndexPresent,
                int destIndex
        ) {
            return new LegacyStation(
                    legacyIndex,
                    false,
                    lineName,
                    name,
                    incDire,
                    position,
                    destIndexPresent,
                    destIndex
            );
        }

        int getLegacyIndex() {
            return legacyIndex;
        }

        boolean isNullOrMalformed() {
            return nullOrMalformed;
        }

        String getLineName() {
            return lineName;
        }

        String getName() {
            return name;
        }

        LegacyDirection getIncDire() {
            return incDire;
        }

        LegacyPosition getPosition() {
            return position;
        }

        boolean isDestIndexPresent() {
            return destIndexPresent;
        }

        int getDestIndex() {
            return destIndex;
        }
    }

    static final class LegacyLine {

        private final String mapKey;
        private final String name;
        private final boolean loopPresent;
        private final boolean loop;
        private final boolean speedPresent;
        private final double speed;
        private final List<LegacyStation> stations;

        LegacyLine(
                String mapKey,
                String name,
                boolean loopPresent,
                boolean loop,
                boolean speedPresent,
                double speed,
                List<LegacyStation> stations
        ) {
            this.mapKey = mapKey;
            this.name = name;
            this.loopPresent = loopPresent;
            this.loop = loop;
            this.speedPresent = speedPresent;
            this.speed = speed;
            this.stations = Collections.unmodifiableList(new ArrayList<>(stations));
        }

        String getMapKey() {
            return mapKey;
        }

        String getName() {
            return name;
        }

        boolean isLoopPresent() {
            return loopPresent;
        }

        boolean isLoop() {
            return loop;
        }

        boolean isSpeedPresent() {
            return speedPresent;
        }

        double getSpeed() {
            return speed;
        }

        List<LegacyStation> getStations() {
            return stations;
        }
    }
}
