package com.github.xaxys.metro.migration;

import com.github.xaxys.metro.model.BlockPos;
import com.github.xaxys.metro.model.DestinationPlanner;
import com.github.xaxys.metro.model.Direction;
import com.github.xaxys.metro.model.LineMode;
import com.github.xaxys.metro.model.MetroLine;
import com.github.xaxys.metro.model.MetroPlatform;
import com.github.xaxys.metro.model.MetroStation;
import com.github.xaxys.metro.model.NameRules;
import com.github.xaxys.metro.model.PlatformBound;

import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.UUID;
import java.util.function.Supplier;

/**
 * Pure converter mapping a parsed {@link LegacyDatabase} into validated v2.0 domain entities.
 *
 * <p>Migration rules applied:</p>
 * <ul>
 *     <li>{@code isLoop} maps to {@link LineMode#LOOP}, else {@link LineMode#NORMAL}.</li>
 *     <li>Missing, non-finite, or {@code <= 0} speed normalizes to {@link MetroLine#DEFAULT_SPEED} (0.4);
 *         positive speeds outside {@code [minSpeed, maxSpeed]} are clamped.</li>
 *     <li>{@code IncDire} maps 1:1 to {@code launchDirection} ({@code NORTH -> NORTH}, etc., never inverted).</li>
 *     <li>Each valid legacy station becomes one {@link MetroStation} plus one {@link PlatformBound#BOTH}
 *         {@link MetroPlatform} with tag {@code P1}, {@code signFacing = null} (resolved lazily on chunk load),
 *         and {@code signPos = Position}.</li>
 *     <li>{@code DestIndex} resolves through the original legacy index map; missing, self, skipped, or
 *         out-of-range destinations fall back to {@link DestinationPlanner#resolveDestination}.</li>
 *     <li>Duplicate or invalid lines/stations/positions are skipped and reported.</li>
 * </ul>
 */
final class LegacyConverter {

    static final String REASON_INVALID_LINE_ENTRY = "migration.reason.invalid-line-entry";
    static final String REASON_INVALID_LINE_NAME = "migration.reason.invalid-line-name";
    static final String REASON_DUPLICATE_LINE_NAME = "migration.reason.duplicate-line-name";
    static final String REASON_EMPTY_LINE = "migration.reason.empty-line";
    static final String REASON_MALFORMED_STATION = "migration.reason.malformed-station";
    static final String REASON_INVALID_STATION_NAME = "migration.reason.invalid-station-name";
    static final String REASON_DUPLICATE_STATION_NAME = "migration.reason.duplicate-station-name";
    static final String REASON_MISSING_DIRECTION = "migration.reason.missing-direction";
    static final String REASON_MISSING_POSITION = "migration.reason.missing-position";
    static final String REASON_DUPLICATE_POSITION = "migration.reason.duplicate-position";

    private final double minSpeed;
    private final double maxSpeed;
    private final Supplier<UUID> uuidGenerator;

    LegacyConverter(double minSpeed, double maxSpeed, Supplier<UUID> uuidGenerator) {
        this.minSpeed = minSpeed;
        this.maxSpeed = maxSpeed;
        this.uuidGenerator = Objects.requireNonNull(uuidGenerator, "uuidGenerator");
    }

    ConvertedData convert(LegacyDatabase legacy) {
        Objects.requireNonNull(legacy, "legacy");

        List<MetroLine> lines = new ArrayList<>();
        List<MetroStation> stations = new ArrayList<>();
        List<MetroPlatform> platforms = new ArrayList<>();
        List<MigrationReport.EntryNote> notes = new ArrayList<>();
        List<SpeedAdjustment> speedAdjustments = new ArrayList<>();

        Set<String> seenLineKeys = new HashSet<>();
        Set<BlockPos> seenSignPositions = new HashSet<>();
        int skippedCount = 0;

        for (int i = 0; i < legacy.getInvalidLineEntries(); i++) {
            skippedCount++;
            notes.add(new MigrationReport.EntryNote(
                    formatEntryIndex("MetroMap", i),
                    REASON_INVALID_LINE_ENTRY,
                    true
            ));
        }

        for (LegacyDatabase.LegacyLine rawLine : legacy.getLines()) {
            String candidateLineName = rawLine.getName();
            if (candidateLineName == null || candidateLineName.isEmpty()) {
                candidateLineName = rawLine.getMapKey();
            }
            String lineLabel = candidateLineName == null ? "<null>" : candidateLineName;

            if (NameRules.checkLineName(candidateLineName) != null) {
                skippedCount++;
                notes.add(new MigrationReport.EntryNote(lineLabel, REASON_INVALID_LINE_NAME, true));
                continue;
            }
            String lineKey = NameRules.lineKey(candidateLineName);
            if (seenLineKeys.contains(lineKey)) {
                skippedCount++;
                notes.add(new MigrationReport.EntryNote(candidateLineName, REASON_DUPLICATE_LINE_NAME, true));
                continue;
            }

            UUID lineId = uuidGenerator.get();
            LineMode mode = rawLine.isLoop() ? LineMode.LOOP : LineMode.NORMAL;
            double resolvedSpeed = normalizeSpeed(rawLine, candidateLineName, speedAdjustments);

            List<MetroStation> lineStations = new ArrayList<>();
            List<PendingPlatform> pendingPlatforms = new ArrayList<>();
            Map<Integer, MetroStation> stationByLegacyIndex = new HashMap<>();
            Set<String> seenStationNames = new HashSet<>();
            Set<BlockPos> lineClaimedPositions = new HashSet<>();

            for (LegacyDatabase.LegacyStation rawStation : rawLine.getStations()) {
                String stationLabel = formatStationLabel(candidateLineName, rawStation);
                if (rawStation == null || rawStation.isNullOrMalformed()) {
                    skippedCount++;
                    notes.add(new MigrationReport.EntryNote(stationLabel, REASON_MALFORMED_STATION, true));
                    continue;
                }
                if (NameRules.checkStationName(rawStation.getName()) != null) {
                    skippedCount++;
                    notes.add(new MigrationReport.EntryNote(stationLabel, REASON_INVALID_STATION_NAME, true));
                    continue;
                }
                String stationName = NameRules.normalizeStationName(rawStation.getName());
                if (seenStationNames.contains(stationName)) {
                    skippedCount++;
                    notes.add(new MigrationReport.EntryNote(stationLabel, REASON_DUPLICATE_STATION_NAME, true));
                    continue;
                }
                Direction launchDirection = mapDirection(rawStation.getIncDire());
                if (launchDirection == null) {
                    skippedCount++;
                    notes.add(new MigrationReport.EntryNote(stationLabel, REASON_MISSING_DIRECTION, true));
                    continue;
                }
                LegacyDatabase.LegacyPosition rawPos = rawStation.getPosition();
                if (rawPos == null || !rawPos.isComplete()) {
                    skippedCount++;
                    notes.add(new MigrationReport.EntryNote(stationLabel, REASON_MISSING_POSITION, true));
                    continue;
                }
                BlockPos signPos = new BlockPos(
                        rawPos.getWorldId(),
                        rawPos.getX().intValue(),
                        rawPos.getY().intValue(),
                        rawPos.getZ().intValue()
                );
                if (seenSignPositions.contains(signPos) || lineClaimedPositions.contains(signPos)) {
                    skippedCount++;
                    notes.add(new MigrationReport.EntryNote(stationLabel, REASON_DUPLICATE_POSITION, true));
                    continue;
                }

                int newIndex = lineStations.size();
                MetroStation station = new MetroStation(uuidGenerator.get(), lineId, newIndex, stationName);
                seenStationNames.add(stationName);
                lineClaimedPositions.add(signPos);
                lineStations.add(station);
                stationByLegacyIndex.put(Integer.valueOf(rawStation.getLegacyIndex()), station);
                pendingPlatforms.add(new PendingPlatform(
                        station,
                        signPos,
                        launchDirection,
                        rawStation.isDestIndexPresent(),
                        rawStation.getDestIndex()
                ));
            }

            if (lineStations.isEmpty()) {
                skippedCount++;
                notes.add(new MigrationReport.EntryNote(candidateLineName, REASON_EMPTY_LINE, true));
                continue;
            }

            seenLineKeys.add(lineKey);
            seenSignPositions.addAll(lineClaimedPositions);
            lines.add(new MetroLine(lineId, candidateLineName, mode, resolvedSpeed, null));
            stations.addAll(lineStations);

            for (PendingPlatform pending : pendingPlatforms) {
                UUID rawDestStationId = null;
                if (pending.destIndexPresent) {
                    MetroStation target = stationByLegacyIndex.get(Integer.valueOf(pending.destIndex));
                    if (target != null) {
                        rawDestStationId = target.id();
                    }
                }
                MetroStation resolvedDest = DestinationPlanner.resolveDestination(
                        mode,
                        PlatformBound.BOTH,
                        lineStations,
                        pending.station.index(),
                        rawDestStationId
                );
                UUID selectedDestId = resolvedDest == null ? null : resolvedDest.id();
                platforms.add(new MetroPlatform(
                        uuidGenerator.get(),
                        pending.station.id(),
                        1,
                        pending.signPos,
                        null,
                        pending.launchDirection,
                        PlatformBound.BOTH,
                        selectedDestId
                ));
            }
        }

        return new ConvertedData(
                lines,
                stations,
                platforms,
                skippedCount,
                legacy.getOrphanedPositionEntries(),
                notes,
                speedAdjustments
        );
    }

    private double normalizeSpeed(
            LegacyDatabase.LegacyLine rawLine,
            String lineName,
            List<SpeedAdjustment> speedAdjustments
    ) {
        if (!rawLine.isSpeedPresent()) {
            return clamp(MetroLine.DEFAULT_SPEED, minSpeed, maxSpeed);
        }
        double raw = rawLine.getSpeed();
        if (Double.isNaN(raw) || Double.isInfinite(raw) || raw <= 0.0D) {
            double fallback = clamp(MetroLine.DEFAULT_SPEED, minSpeed, maxSpeed);
            speedAdjustments.add(new SpeedAdjustment(lineName, String.valueOf(raw), fallback));
            return fallback;
        }
        double clamped = clamp(raw, minSpeed, maxSpeed);
        if (Double.compare(clamped, raw) != 0) {
            speedAdjustments.add(new SpeedAdjustment(lineName, String.valueOf(raw), clamped));
        }
        return clamped;
    }

    private static double clamp(double value, double min, double max) {
        if (value < min) {
            return min;
        }
        if (value > max) {
            return max;
        }
        return value;
    }

    /**
     * Maps legacy V0/V1 {@code IncDire} 1:1 to v2.0 {@link Direction}.
     * Legacy {@code IncDire} is the direction of increasing station index; do NOT invert it.
     */
    static Direction mapDirection(LegacyDatabase.LegacyDirection incDire) {
        if (incDire == null) {
            return null;
        }
        switch (incDire) {
            case NORTH:
                return Direction.NORTH;
            case SOUTH:
                return Direction.SOUTH;
            case EAST:
                return Direction.EAST;
            case WEST:
                return Direction.WEST;
            default:
                return null;
        }
    }

    private static String formatEntryIndex(String container, int index) {
        return String.format(Locale.ROOT, "%1$s#%2$d", container, Integer.valueOf(index));
    }

    private static String formatStationLabel(String lineName, LegacyDatabase.LegacyStation rawStation) {
        if (rawStation == null) {
            return String.format(Locale.ROOT, "%1$s#?", lineName);
        }
        String stationName = rawStation.getName();
        if (stationName == null || stationName.trim().isEmpty()) {
            return String.format(Locale.ROOT, "%1$s#%2$d", lineName, Integer.valueOf(rawStation.getLegacyIndex()));
        }
        return String.format(
                Locale.ROOT,
                "%1$s#%2$d(%3$s)",
                lineName,
                Integer.valueOf(rawStation.getLegacyIndex()),
                stationName.trim()
        );
    }

    private static final class PendingPlatform {

        private final MetroStation station;
        private final BlockPos signPos;
        private final Direction launchDirection;
        private final boolean destIndexPresent;
        private final int destIndex;

        private PendingPlatform(
                MetroStation station,
                BlockPos signPos,
                Direction launchDirection,
                boolean destIndexPresent,
                int destIndex
        ) {
            this.station = station;
            this.signPos = signPos;
            this.launchDirection = launchDirection;
            this.destIndexPresent = destIndexPresent;
            this.destIndex = destIndex;
        }
    }

    static final class SpeedAdjustment {

        private final String lineName;
        private final String originalValue;
        private final double adjustedValue;

        SpeedAdjustment(String lineName, String originalValue, double adjustedValue) {
            this.lineName = lineName;
            this.originalValue = originalValue;
            this.adjustedValue = adjustedValue;
        }

        String lineName() {
            return lineName;
        }

        String originalValue() {
            return originalValue;
        }

        double adjustedValue() {
            return adjustedValue;
        }
    }

    static final class ConvertedData {

        private final List<MetroLine> lines;
        private final List<MetroStation> stations;
        private final List<MetroPlatform> platforms;
        private final int skippedEntries;
        private final int orphanedPositionEntries;
        private final List<MigrationReport.EntryNote> notes;
        private final List<SpeedAdjustment> speedAdjustments;

        ConvertedData(
                List<MetroLine> lines,
                List<MetroStation> stations,
                List<MetroPlatform> platforms,
                int skippedEntries,
                int orphanedPositionEntries,
                List<MigrationReport.EntryNote> notes,
                List<SpeedAdjustment> speedAdjustments
        ) {
            this.lines = Collections.unmodifiableList(new ArrayList<>(lines));
            this.stations = Collections.unmodifiableList(new ArrayList<>(stations));
            this.platforms = Collections.unmodifiableList(new ArrayList<>(platforms));
            this.skippedEntries = skippedEntries;
            this.orphanedPositionEntries = orphanedPositionEntries;
            this.notes = Collections.unmodifiableList(new ArrayList<>(notes));
            this.speedAdjustments = Collections.unmodifiableList(new ArrayList<>(speedAdjustments));
        }

        List<MetroLine> lines() {
            return lines;
        }

        List<MetroStation> stations() {
            return stations;
        }

        List<MetroPlatform> platforms() {
            return platforms;
        }

        int skippedEntries() {
            return skippedEntries;
        }

        int orphanedPositionEntries() {
            return orphanedPositionEntries;
        }

        List<MigrationReport.EntryNote> notes() {
            return notes;
        }

        List<SpeedAdjustment> speedAdjustments() {
            return speedAdjustments;
        }
    }
}
