package com.github.xaxys.metro.psd;

import java.util.ArrayList;
import java.util.List;
import java.util.Objects;
import java.util.function.Supplier;

import org.bukkit.World;
import org.bukkit.block.Block;
import org.bukkit.block.BlockState;
import org.bukkit.block.Sign;

import com.github.xaxys.metro.compat.BlockCompat;
import com.github.xaxys.metro.compat.SignAccess;
import com.github.xaxys.metro.config.MetroConfig;
import com.github.xaxys.metro.i18n.LocalizedMessage;
import com.github.xaxys.metro.i18n.WorldFormats;
import com.github.xaxys.metro.model.BlockPos;
import com.github.xaxys.metro.model.MetroLine;
import com.github.xaxys.metro.model.MetroPlatform;
import com.github.xaxys.metro.model.MetroStation;
import com.github.xaxys.metro.service.AuditGateway;
import com.github.xaxys.metro.service.MetroService;
import com.github.xaxys.metro.service.WorldLookup;
import com.github.xaxys.metro.state.MetroRegistry;

/**
 * Shared sign writing, waxing, auditing, and platform binding helpers for {@code [Metro:gate]} and
 * {@code [Metro:signal]} signs.
 */
final class PsdSignWriter {

    private final MetroRegistry registry;
    private final WorldLookup worlds;
    private final SignAccess signAccess;
    private final BlockCompat blockCompat;
    private final Supplier<MetroConfig> configSupplier;
    private final Supplier<AuditGateway> auditSupplier;

    PsdSignWriter(
            MetroRegistry registry,
            WorldLookup worlds,
            SignAccess signAccess,
            BlockCompat blockCompat,
            Supplier<MetroConfig> configSupplier,
            Supplier<AuditGateway> auditSupplier) {
        this.registry = Objects.requireNonNull(registry, "registry");
        this.worlds = Objects.requireNonNull(worlds, "worlds");
        this.signAccess = Objects.requireNonNull(signAccess, "signAccess");
        this.blockCompat = Objects.requireNonNull(blockCompat, "blockCompat");
        this.configSupplier = Objects.requireNonNull(configSupplier, "configSupplier");
        this.auditSupplier = Objects.requireNonNull(auditSupplier, "auditSupplier");
    }

    /**
     * Resolves a target platform matching {@code parsed}'s optional line, station, and platform
     * filters within {@code maxDistance} blocks (Euclidean distance) in the same world.
     *
     * <p>When multiple matching platforms are within range, selects the strictly closest one; if
     * two or more matching platforms tie for the exact shortest distance, returns an ambiguity
     * error asking the builder to refine lines 2-4.</p>
     */
    PlatformResolution resolveTargetPlatform(
            BlockPos signPos,
            PsdSignParser.ParsedPsdSign parsed,
            int maxDistance,
            MetroService metroService,
            String keyPrefix) {
        if (signPos == null || parsed == null || maxDistance <= 0) {
            return PlatformResolution.failure(LocalizedMessage.of("service.sign.invalid-format"));
        }

        MetroLine explicitLine = null;
        MetroStation explicitStation = null;
        List<MetroPlatform> candidates = new ArrayList<MetroPlatform>();

        if (parsed.hasLineName()) {
            explicitLine = registry.lineByName(parsed.lineName());
            if (explicitLine == null) {
                return PlatformResolution.failure(LocalizedMessage.of("common.line-not-found", parsed.lineName()));
            }
            if (parsed.hasStationSelector()) {
                explicitStation = metroService.resolveStation(explicitLine.id(), parsed.stationSelector());
                if (explicitStation == null) {
                    return PlatformResolution.failure(LocalizedMessage.of(
                            "common.station-not-found", parsed.stationSelector(), explicitLine.name()));
                }
                candidates.addAll(registry.platforms(explicitStation.id()));
            } else {
                for (MetroStation station : registry.stations(explicitLine.id())) {
                    candidates.addAll(registry.platforms(station.id()));
                }
            }
        } else {
            for (MetroLine line : registry.lines()) {
                for (MetroStation station : registry.stations(line.id())) {
                    if (parsed.hasStationSelector() && !matchesStationSelector(station, parsed.stationSelector())) {
                        continue;
                    }
                    candidates.addAll(registry.platforms(station.id()));
                }
            }
        }

        long maxDistSq = (long) maxDistance * (long) maxDistance;
        MetroPlatform best = null;
        long bestDistSq = Long.MAX_VALUE;
        int tiedCount = 0;
        int inRangeCount = 0;

        for (MetroPlatform candidate : candidates) {
            if (!matchesFilter(candidate, parsed)) {
                continue;
            }
            BlockPos targetPos = candidate.signPos();
            if (!signPos.worldId().equals(targetPos.worldId())) {
                continue;
            }
            long distSq = distanceSquared(signPos, targetPos);
            if (distSq > maxDistSq) {
                continue;
            }
            inRangeCount++;
            if (distSq < bestDistSq) {
                bestDistSq = distSq;
                best = candidate;
                tiedCount = 1;
            } else if (distSq == bestDistSq) {
                tiedCount++;
            }
        }

        if (best == null) {
            if (explicitLine != null && explicitStation != null) {
                return PlatformResolution.failure(LocalizedMessage.of(
                        keyPrefix + ".no-platform",
                        explicitLine.name(),
                        explicitStation.name(),
                        Integer.valueOf(maxDistance)));
            }
            if (explicitLine != null) {
                return PlatformResolution.failure(LocalizedMessage.of(
                        keyPrefix + ".no-line-platform",
                        explicitLine.name(),
                        Integer.valueOf(maxDistance)));
            }
            return PlatformResolution.failure(LocalizedMessage.of(
                    keyPrefix + ".no-nearby-platform",
                    Integer.valueOf(maxDistance)));
        }

        if (tiedCount > 1) {
            return PlatformResolution.failure(LocalizedMessage.of(
                    keyPrefix + ".ambiguous-platform",
                    Integer.valueOf(maxDistance)));
        }

        MetroStation resolvedStation = registry.station(best.stationId());
        MetroLine resolvedLine = resolvedStation != null ? registry.line(resolvedStation.lineId()) : null;
        if (resolvedStation == null || resolvedLine == null) {
            return PlatformResolution.failure(LocalizedMessage.of(
                    keyPrefix + ".no-nearby-platform",
                    Integer.valueOf(maxDistance)));
        }
        return PlatformResolution.found(resolvedLine, resolvedStation, best, Math.max(0, inRangeCount - 1));
    }

    private static boolean matchesStationSelector(MetroStation station, String selector) {
        if (station == null || selector == null || selector.isEmpty()) {
            return false;
        }
        String trimmed = selector.trim();
        if (trimmed.length() > 1 && trimmed.charAt(0) == '#') {
            int parsedIdx = parseNonNegativeInt(trimmed.substring(1));
            if (parsedIdx >= 0 && station.index() == parsedIdx) {
                return true;
            }
        }
        return station.name().equals(trimmed);
    }

    private static int parseNonNegativeInt(String text) {
        if (text == null || text.isEmpty()) {
            return -1;
        }
        long acc = 0L;
        for (int i = 0; i < text.length(); i++) {
            char c = text.charAt(i);
            if (c < '0' || c > '9') {
                return -1;
            }
            acc = acc * 10L + (c - '0');
            if (acc > Integer.MAX_VALUE) {
                return -1;
            }
        }
        return (int) acc;
    }

    static final class PlatformResolution {
        private final MetroLine line;
        private final MetroStation station;
        private final MetroPlatform platform;
        private final int otherCandidatesInRange;
        private final LocalizedMessage error;

        private PlatformResolution(
                MetroLine line,
                MetroStation station,
                MetroPlatform platform,
                int otherCandidatesInRange,
                LocalizedMessage error) {
            this.line = line;
            this.station = station;
            this.platform = platform;
            this.otherCandidatesInRange = otherCandidatesInRange;
            this.error = error;
        }

        static PlatformResolution found(
                MetroLine line,
                MetroStation station,
                MetroPlatform platform,
                int otherCandidatesInRange) {
            return new PlatformResolution(line, station, platform, otherCandidatesInRange, null);
        }

        static PlatformResolution failure(LocalizedMessage error) {
            return new PlatformResolution(null, null, null, 0, error);
        }

        boolean isSuccess() {
            return platform != null;
        }

        MetroLine line() {
            return line;
        }

        MetroStation station() {
            return station;
        }

        MetroPlatform platform() {
            return platform;
        }

        int otherCandidatesInRange() {
            return otherCandidatesInRange;
        }

        LocalizedMessage error() {
            return error;
        }
    }

    /**
     * Resolves a platform of {@code station} matching {@code parsed}'s optional binding selector
     * within {@code maxDistance} blocks (Euclidean distance) in the same world, or {@code null}.
     */
    MetroPlatform resolveBoundPlatform(
            MetroStation station,
            BlockPos signPos,
            PsdSignParser.ParsedPsdSign parsed,
            int maxDistance) {
        if (station == null || signPos == null || parsed == null || maxDistance <= 0) {
            return null;
        }
        List<MetroPlatform> platforms = registry.platforms(station.id());
        if (platforms.isEmpty()) {
            return null;
        }

        long maxDistSq = (long) maxDistance * (long) maxDistance;
        MetroPlatform best = null;
        long bestDistSq = Long.MAX_VALUE;

        for (MetroPlatform candidate : platforms) {
            if (!matchesFilter(candidate, parsed)) {
                continue;
            }
            BlockPos targetPos = candidate.signPos();
            if (!signPos.worldId().equals(targetPos.worldId())) {
                continue;
            }
            long distSq = distanceSquared(signPos, targetPos);
            if (distSq <= maxDistSq && distSq < bestDistSq) {
                bestDistSq = distSq;
                best = candidate;
            }
        }
        return best;
    }

    private static boolean matchesFilter(MetroPlatform platform, PsdSignParser.ParsedPsdSign parsed) {
        switch (parsed.bindingMode()) {
            case TAG:
                return platform.tagNumber() == parsed.platformTagNumber();
            case BOUND:
                return platform.bound() == parsed.boundFilter();
            case NEAREST:
            default:
                return true;
        }
    }

    private static long distanceSquared(BlockPos a, BlockPos b) {
        long dx = (long) a.x() - (long) b.x();
        long dy = (long) a.y() - (long) b.y();
        long dz = (long) a.z() - (long) b.z();
        return dx * dx + dy * dy + dz * dz;
    }

    /** Formats a concise platform badge such as {@code P1}, {@code P1+}, or {@code P2-}. */
    String formatPlatformBadge(MetroPlatform platform) {
        return WorldFormats.platformBadge(platform.tag(), platform.bound());
    }

    /** Writes front lines and applies waxing on MC 1.20+ without recreating missing blocks. */
    boolean writeSign(BlockPos pos, String[] targetLines, String actor, boolean allowChunkLoad) {
        World world = worlds.getWorld(pos.worldId());
        if (world == null) {
            return false;
        }
        if (!allowChunkLoad && !blockCompat.isChunkLoadedAt(world, pos.x(), pos.z())) {
            return false;
        }
        Block block = world.getBlockAt(pos.x(), pos.y(), pos.z());
        if (!blockCompat.isSign(block)) {
            return false;
        }
        BlockState beforeState = block.getState();
        if (!(beforeState instanceof Sign)) {
            return false;
        }
        Sign beforeSign = (Sign) beforeState;
        boolean supportsWaxing = signAccess.supportsWaxing();
        boolean wantWaxed = currentConfig().sign().waxSigns();
        if (linesMatch(signAccess.getFrontLines(beforeSign), targetLines)
                && (!supportsWaxing || signAccess.isWaxed(beforeSign) == wantWaxed)) {
            return false;
        }

        BlockState editState = block.getState();
        Sign editSign = (editState instanceof Sign) ? (Sign) editState : beforeSign;
        signAccess.setFrontLines(editSign, targetLines);
        if (supportsWaxing) {
            signAccess.setWaxed(editSign, wantWaxed);
        }
        editSign.update();

        BlockState afterState = block.getState();
        AuditGateway audit = auditSupplier.get();
        if (audit != null) {
            audit.logSignEdit(effectiveActor(actor), beforeState, afterState != null ? afterState : editSign);
        }
        return true;
    }

    /** Ensures an already-placed PSD sign is waxed on 1.20+ without forcing chunk loads. */
    boolean ensureWaxed(BlockPos pos) {
        if (pos == null || !signAccess.supportsWaxing() || !currentConfig().sign().waxSigns()) {
            return false;
        }
        World world = worlds.getWorld(pos.worldId());
        if (world == null || !blockCompat.isChunkLoadedAt(world, pos.x(), pos.z())) {
            return false;
        }
        Block block = world.getBlockAt(pos.x(), pos.y(), pos.z());
        if (!blockCompat.isSign(block)) {
            return false;
        }
        BlockState state = block.getState();
        if (!(state instanceof Sign)) {
            return false;
        }
        Sign sign = (Sign) state;
        if (signAccess.isWaxed(sign)) {
            return false;
        }
        signAccess.setWaxed(sign, true);
        sign.update();
        return true;
    }

    private String effectiveActor(String actor) {
        if (actor != null && !actor.isEmpty()) {
            return actor;
        }
        return currentConfig().integration().coreProtectActorName();
    }

    private MetroConfig currentConfig() {
        MetroConfig cfg = configSupplier.get();
        return cfg != null ? cfg : MetroConfig.defaults();
    }

    private static boolean linesMatch(String[] current, String[] target) {
        for (int i = 0; i < SignAccess.LINE_COUNT; i++) {
            String cur = (current != null && i < current.length && current[i] != null) ? current[i] : "";
            String tgt = (target != null && i < target.length && target[i] != null) ? target[i] : "";
            if (!cur.equals(tgt)) {
                return false;
            }
        }
        return true;
    }
}
