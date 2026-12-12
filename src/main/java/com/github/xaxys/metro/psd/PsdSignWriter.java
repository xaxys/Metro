package com.github.xaxys.metro.psd;

import java.util.List;
import java.util.Locale;
import java.util.Objects;
import java.util.function.Supplier;

import org.bukkit.World;
import org.bukkit.block.Block;
import org.bukkit.block.BlockState;
import org.bukkit.block.Sign;

import com.github.xaxys.metro.compat.BlockCompat;
import com.github.xaxys.metro.compat.SignAccess;
import com.github.xaxys.metro.config.MetroConfig;
import com.github.xaxys.metro.i18n.MessageService;
import com.github.xaxys.metro.model.BlockPos;
import com.github.xaxys.metro.model.MetroPlatform;
import com.github.xaxys.metro.model.MetroStation;
import com.github.xaxys.metro.model.PlatformBound;
import com.github.xaxys.metro.service.AuditGateway;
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
    private final MessageService messages;
    private final Supplier<MetroConfig> configSupplier;
    private final Supplier<AuditGateway> auditSupplier;

    PsdSignWriter(
            MetroRegistry registry,
            WorldLookup worlds,
            SignAccess signAccess,
            BlockCompat blockCompat,
            MessageService messages,
            Supplier<MetroConfig> configSupplier,
            Supplier<AuditGateway> auditSupplier) {
        this.registry = Objects.requireNonNull(registry, "registry");
        this.worlds = Objects.requireNonNull(worlds, "worlds");
        this.signAccess = Objects.requireNonNull(signAccess, "signAccess");
        this.blockCompat = Objects.requireNonNull(blockCompat, "blockCompat");
        this.messages = Objects.requireNonNull(messages, "messages");
        this.configSupplier = Objects.requireNonNull(configSupplier, "configSupplier");
        this.auditSupplier = Objects.requireNonNull(auditSupplier, "auditSupplier");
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
        String suffix = boundSymbol(platform.bound());
        if (suffix.isEmpty()) {
            return platform.tag();
        }
        return String.format(Locale.ROOT, "%1$s%2$s", platform.tag(), suffix);
    }

    private String boundSymbol(PlatformBound bound) {
        switch (bound) {
            case FORWARD:
                return messages.formatDefault("sign.bound.forward");
            case BACKWARD:
                return messages.formatDefault("sign.bound.backward");
            case BOTH:
            default:
                return messages.formatDefault("sign.bound.both");
        }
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
