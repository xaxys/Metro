package com.github.xaxys.metro.ui;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Objects;
import java.util.UUID;

import com.github.xaxys.metro.model.LineMode;

/**
 * Immutable view-model snapshots built by {@link MetroPanelController} and rendered by any
 * {@link MetroGuiBackend} (Chest GUI, Spigot Dialog, or Paper Dialog).
 */
public final class PanelViewModel {

    private PanelViewModel() {
    }

    /** Summary row for one line inside {@link LineBrowserView}. */
    public static final class LineSummary {
        private final UUID lineId;
        private final String name;
        private final String roleTag;
        private final LineMode mode;
        private final String modeLabel;
        private final double speed;
        private final String effectiveFareText;
        private final String fareSourceLabel;
        private final boolean publicLine;
        private final String typeLabel;
        private final int stationCount;
        private final int platformCount;
        private final int routerCount;
        private final boolean manageable;

        public LineSummary(
                UUID lineId,
                String name,
                String roleTag,
                LineMode mode,
                String modeLabel,
                double speed,
                String effectiveFareText,
                String fareSourceLabel,
                boolean publicLine,
                String typeLabel,
                int stationCount,
                int platformCount,
                int routerCount,
                boolean manageable) {
            this.lineId = Objects.requireNonNull(lineId, "lineId");
            this.name = Objects.requireNonNull(name, "name");
            this.roleTag = roleTag == null ? "" : roleTag;
            this.mode = Objects.requireNonNull(mode, "mode");
            this.modeLabel = Objects.requireNonNull(modeLabel, "modeLabel");
            this.speed = speed;
            this.effectiveFareText = Objects.requireNonNull(effectiveFareText, "effectiveFareText");
            this.fareSourceLabel = Objects.requireNonNull(fareSourceLabel, "fareSourceLabel");
            this.publicLine = publicLine;
            this.typeLabel = Objects.requireNonNull(typeLabel, "typeLabel");
            this.stationCount = stationCount;
            this.platformCount = platformCount;
            this.routerCount = routerCount;
            this.manageable = manageable;
        }

        public UUID lineId() {
            return lineId;
        }

        public String name() {
            return name;
        }

        public String roleTag() {
            return roleTag;
        }

        public LineMode mode() {
            return mode;
        }

        public String modeLabel() {
            return modeLabel;
        }

        public double speed() {
            return speed;
        }

        public String effectiveFareText() {
            return effectiveFareText;
        }

        public String fareSourceLabel() {
            return fareSourceLabel;
        }

        public boolean publicLine() {
            return publicLine;
        }

        public String typeLabel() {
            return typeLabel;
        }

        public int stationCount() {
            return stationCount;
        }

        public int platformCount() {
            return platformCount;
        }

        public int routerCount() {
            return routerCount;
        }

        public boolean manageable() {
            return manageable;
        }
    }

    /** Paginated line browser screen. */
    public static final class LineBrowserView {
        private final boolean manageableOnly;
        private final boolean canToggleFilter;
        private final int page;
        private final int totalPages;
        private final int totalLines;
        private final List<LineSummary> lines;

        public LineBrowserView(
                boolean manageableOnly,
                boolean canToggleFilter,
                int page,
                int totalPages,
                int totalLines,
                List<LineSummary> lines) {
            this.manageableOnly = manageableOnly;
            this.canToggleFilter = canToggleFilter;
            this.page = page;
            this.totalPages = Math.max(1, totalPages);
            this.totalLines = Math.max(0, totalLines);
            this.lines = Collections.unmodifiableList(new ArrayList<LineSummary>(lines));
        }

        public boolean manageableOnly() {
            return manageableOnly;
        }

        public boolean canToggleFilter() {
            return canToggleFilter;
        }

        public int page() {
            return page;
        }

        public int totalPages() {
            return totalPages;
        }

        public int totalLines() {
            return totalLines;
        }

        public List<LineSummary> lines() {
            return lines;
        }
    }

    /** Single line inspection & management screen with per-control permission gates. */
    public static final class LineDetailView {
        private final UUID lineId;
        private final String name;
        private final String roleTag;
        private final String creatorLabel;
        private final LineMode mode;
        private final String modeLabel;
        private final double speed;
        private final double minSpeed;
        private final double maxSpeed;
        private final String fareOverrideText;
        private final String effectiveFareText;
        private final String fareSourceLabel;
        private final boolean publicLine;
        private final String typeLabel;
        private final boolean hasCreator;
        private final int stationCount;
        private final int platformCount;
        private final int routerCount;
        private final int managerCount;
        private final boolean canMode;
        private final boolean canSpeed;
        private final boolean canFare;
        private final boolean canTogglePublic;
        private final boolean canUpdate;
        private final boolean canTrust;
        private final boolean canRemove;
        private final boolean returnManageableOnly;
        private final int returnPage;

        public LineDetailView(
                UUID lineId,
                String name,
                String roleTag,
                String creatorLabel,
                LineMode mode,
                String modeLabel,
                double speed,
                double minSpeed,
                double maxSpeed,
                String fareOverrideText,
                String effectiveFareText,
                String fareSourceLabel,
                boolean publicLine,
                String typeLabel,
                boolean hasCreator,
                int stationCount,
                int platformCount,
                int routerCount,
                int managerCount,
                boolean canMode,
                boolean canSpeed,
                boolean canFare,
                boolean canTogglePublic,
                boolean canUpdate,
                boolean canTrust,
                boolean canRemove,
                boolean returnManageableOnly,
                int returnPage) {
            this.lineId = Objects.requireNonNull(lineId, "lineId");
            this.name = Objects.requireNonNull(name, "name");
            this.roleTag = roleTag == null ? "" : roleTag;
            this.creatorLabel = Objects.requireNonNull(creatorLabel, "creatorLabel");
            this.mode = Objects.requireNonNull(mode, "mode");
            this.modeLabel = Objects.requireNonNull(modeLabel, "modeLabel");
            this.speed = speed;
            this.minSpeed = minSpeed;
            this.maxSpeed = maxSpeed;
            this.fareOverrideText = fareOverrideText;
            this.effectiveFareText = Objects.requireNonNull(effectiveFareText, "effectiveFareText");
            this.fareSourceLabel = Objects.requireNonNull(fareSourceLabel, "fareSourceLabel");
            this.publicLine = publicLine;
            this.typeLabel = Objects.requireNonNull(typeLabel, "typeLabel");
            this.hasCreator = hasCreator;
            this.stationCount = stationCount;
            this.platformCount = platformCount;
            this.routerCount = routerCount;
            this.managerCount = managerCount;
            this.canMode = canMode;
            this.canSpeed = canSpeed;
            this.canFare = canFare;
            this.canTogglePublic = canTogglePublic;
            this.canUpdate = canUpdate;
            this.canTrust = canTrust;
            this.canRemove = canRemove;
            this.returnManageableOnly = returnManageableOnly;
            this.returnPage = Math.max(0, returnPage);
        }

        public UUID lineId() {
            return lineId;
        }

        public String name() {
            return name;
        }

        public String roleTag() {
            return roleTag;
        }

        public String creatorLabel() {
            return creatorLabel;
        }

        public LineMode mode() {
            return mode;
        }

        public String modeLabel() {
            return modeLabel;
        }

        public double speed() {
            return speed;
        }

        public double minSpeed() {
            return minSpeed;
        }

        public double maxSpeed() {
            return maxSpeed;
        }

        public String fareOverrideText() {
            return fareOverrideText;
        }

        public String effectiveFareText() {
            return effectiveFareText;
        }

        public String fareSourceLabel() {
            return fareSourceLabel;
        }

        public boolean publicLine() {
            return publicLine;
        }

        public String typeLabel() {
            return typeLabel;
        }

        public boolean hasCreator() {
            return hasCreator;
        }

        public int stationCount() {
            return stationCount;
        }

        public int platformCount() {
            return platformCount;
        }

        public int routerCount() {
            return routerCount;
        }

        public int managerCount() {
            return managerCount;
        }

        public boolean canMode() {
            return canMode;
        }

        public boolean canSpeed() {
            return canSpeed;
        }

        public boolean canFare() {
            return canFare;
        }

        public boolean canTogglePublic() {
            return canTogglePublic;
        }

        public boolean canTogglePublicNow() {
            return canTogglePublic && (!publicLine || hasCreator);
        }

        public boolean canUpdate() {
            return canUpdate;
        }

        public boolean canTrust() {
            return canTrust;
        }

        public boolean canRemove() {
            return canRemove;
        }

        public boolean hasAnyEditableSetting() {
            return canMode || canSpeed || canFare || canTogglePublicNow();
        }

        public boolean returnManageableOnly() {
            return returnManageableOnly;
        }

        public int returnPage() {
            return returnPage;
        }
    }

    /** Platform display entry inside {@link StationEntry}. */
    public static final class PlatformEntry {
        private final int tagNumber;
        private final String boundLabel;
        private final String directionShort;
        private final String destinationLabel;

        public PlatformEntry(int tagNumber, String boundLabel, String directionShort, String destinationLabel) {
            this.tagNumber = tagNumber;
            this.boundLabel = Objects.requireNonNull(boundLabel, "boundLabel");
            this.directionShort = Objects.requireNonNull(directionShort, "directionShort");
            this.destinationLabel = Objects.requireNonNull(destinationLabel, "destinationLabel");
        }

        public int tagNumber() {
            return tagNumber;
        }

        public String boundLabel() {
            return boundLabel;
        }

        public String directionShort() {
            return directionShort;
        }

        public String destinationLabel() {
            return destinationLabel;
        }
    }

    /** Station display entry inside {@link StationsView}. */
    public static final class StationEntry {
        private final int index;
        private final String name;
        private final List<PlatformEntry> platforms;

        public StationEntry(int index, String name, List<PlatformEntry> platforms) {
            this.index = index;
            this.name = Objects.requireNonNull(name, "name");
            this.platforms = Collections.unmodifiableList(new ArrayList<PlatformEntry>(platforms));
        }

        public int index() {
            return index;
        }

        public String name() {
            return name;
        }

        public List<PlatformEntry> platforms() {
            return platforms;
        }
    }

    /** Paginated stations list for a line. */
    public static final class StationsView {
        private final UUID lineId;
        private final String lineName;
        private final int page;
        private final int totalPages;
        private final List<StationEntry> stations;
        private final boolean returnManageableOnly;
        private final int returnPage;

        public StationsView(
                UUID lineId,
                String lineName,
                int page,
                int totalPages,
                List<StationEntry> stations,
                boolean returnManageableOnly,
                int returnPage) {
            this.lineId = Objects.requireNonNull(lineId, "lineId");
            this.lineName = Objects.requireNonNull(lineName, "lineName");
            this.page = page;
            this.totalPages = Math.max(1, totalPages);
            this.stations = Collections.unmodifiableList(new ArrayList<StationEntry>(stations));
            this.returnManageableOnly = returnManageableOnly;
            this.returnPage = Math.max(0, returnPage);
        }

        public UUID lineId() {
            return lineId;
        }

        public String lineName() {
            return lineName;
        }

        public int page() {
            return page;
        }

        public int totalPages() {
            return totalPages;
        }

        public List<StationEntry> stations() {
            return stations;
        }

        public boolean returnManageableOnly() {
            return returnManageableOnly;
        }

        public int returnPage() {
            return returnPage;
        }
    }

    /** Trusted manager or online candidate player entry. */
    public static final class PlayerEntry {
        private final UUID uuid;
        private final String displayName;

        public PlayerEntry(UUID uuid, String displayName) {
            this.uuid = Objects.requireNonNull(uuid, "uuid");
            this.displayName = (displayName == null || displayName.isEmpty()) ? uuid.toString() : displayName;
        }

        public UUID uuid() {
            return uuid;
        }

        public String displayName() {
            return displayName;
        }
    }

    /** Trusted managers screen with remove & online quick-add / text-add controls. */
    public static final class ManagersView {
        private final UUID lineId;
        private final String lineName;
        private final int page;
        private final int totalPages;
        private final int totalManagers;
        private final List<PlayerEntry> managers;
        private final List<PlayerEntry> onlineCandidates;
        private final boolean returnManageableOnly;
        private final int returnPage;

        public ManagersView(
                UUID lineId,
                String lineName,
                int page,
                int totalPages,
                int totalManagers,
                List<PlayerEntry> managers,
                List<PlayerEntry> onlineCandidates,
                boolean returnManageableOnly,
                int returnPage) {
            this.lineId = Objects.requireNonNull(lineId, "lineId");
            this.lineName = Objects.requireNonNull(lineName, "lineName");
            this.page = page;
            this.totalPages = Math.max(1, totalPages);
            this.totalManagers = Math.max(0, totalManagers);
            this.managers = Collections.unmodifiableList(new ArrayList<PlayerEntry>(managers));
            this.onlineCandidates = Collections.unmodifiableList(new ArrayList<PlayerEntry>(onlineCandidates));
            this.returnManageableOnly = returnManageableOnly;
            this.returnPage = Math.max(0, returnPage);
        }

        public UUID lineId() {
            return lineId;
        }

        public String lineName() {
            return lineName;
        }

        public int page() {
            return page;
        }

        public int totalPages() {
            return totalPages;
        }

        public int totalManagers() {
            return totalManagers;
        }

        public List<PlayerEntry> managers() {
            return managers;
        }

        public List<PlayerEntry> onlineCandidates() {
            return onlineCandidates;
        }

        public boolean returnManageableOnly() {
            return returnManageableOnly;
        }

        public int returnPage() {
            return returnPage;
        }
    }

    /** 2-step confirmation screen before permanently deleting a line. */
    public static final class ConfirmRemoveView {
        private final UUID lineId;
        private final String lineName;
        private final int stationCount;
        private final int platformCount;
        private final int routerCount;
        private final boolean returnManageableOnly;
        private final int returnPage;

        public ConfirmRemoveView(
                UUID lineId,
                String lineName,
                int stationCount,
                int platformCount,
                int routerCount,
                boolean returnManageableOnly,
                int returnPage) {
            this.lineId = Objects.requireNonNull(lineId, "lineId");
            this.lineName = Objects.requireNonNull(lineName, "lineName");
            this.stationCount = stationCount;
            this.platformCount = platformCount;
            this.routerCount = routerCount;
            this.returnManageableOnly = returnManageableOnly;
            this.returnPage = Math.max(0, returnPage);
        }

        public UUID lineId() {
            return lineId;
        }

        public String lineName() {
            return lineName;
        }

        public int stationCount() {
            return stationCount;
        }

        public int platformCount() {
            return platformCount;
        }

        public int routerCount() {
            return routerCount;
        }

        public boolean returnManageableOnly() {
            return returnManageableOnly;
        }

        public int returnPage() {
            return returnPage;
        }
    }
}
