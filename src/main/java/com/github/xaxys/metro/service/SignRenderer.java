package com.github.xaxys.metro.service;

import java.util.ArrayList;
import java.util.Collection;
import java.util.Collections;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.function.Supplier;

import org.bukkit.World;
import org.bukkit.block.Block;
import org.bukkit.block.BlockFace;
import org.bukkit.block.BlockState;
import org.bukkit.block.Sign;
import org.bukkit.block.data.BlockData;
import org.bukkit.block.data.Rotatable;

import com.github.xaxys.metro.compat.BlockCompat;
import com.github.xaxys.metro.compat.SignAccess;
import com.github.xaxys.metro.config.MetroConfig;
import com.github.xaxys.metro.config.SignConfig;
import com.github.xaxys.metro.i18n.MessageService;
import com.github.xaxys.metro.model.BlockPos;
import com.github.xaxys.metro.model.DestinationPlanner;
import com.github.xaxys.metro.model.Direction;
import com.github.xaxys.metro.model.MetroLine;
import com.github.xaxys.metro.model.MetroPlatform;
import com.github.xaxys.metro.model.MetroRouter;
import com.github.xaxys.metro.model.MetroStation;
import com.github.xaxys.metro.model.PlatformBound;
import com.github.xaxys.metro.model.RouterRule;
import com.github.xaxys.metro.state.MetroRegistry;

/**
 * Renders, updates, and clears Metro platform and router signs using {@link SignAccess},
 * {@link BlockCompat}, and {@code sign.*} templates in the default locale (spec 2.3, 4).
 *
 * <p>Critical invariants:
 * <ul>
 *     <li>Never recreates missing or destroyed blocks.</li>
 *     <li>On removal, verifies the block is still a sign, clears all front lines and unwaxes it
 *     while keeping the sign block itself.</li>
 *     <li>Logs before/after sign snapshots through {@link AuditGateway} whenever text or wax state
 *     actually changes.</li>
 *     <li>When {@code allowChunkLoad} is {@code false} (event paths), checks
 *     {@link World#isChunkLoaded(int, int)} before touching any block and never force-loads chunks.</li>
 * </ul>
 */
public final class SignRenderer {

    private static final String[] EMPTY_LINES = new String[] {"", "", "", ""};

    private final MetroRegistry registry;
    private final WorldLookup worlds;
    private final SignAccess signAccess;
    private final BlockCompat blockCompat;
    private final MessageService messages;
    private final Supplier<MetroConfig> configSupplier;
    private volatile AuditGateway auditGateway;

    public SignRenderer(
            MetroRegistry registry,
            WorldLookup worlds,
            SignAccess signAccess,
            BlockCompat blockCompat,
            MessageService messages,
            Supplier<MetroConfig> configSupplier,
            AuditGateway auditGateway) {
        this.registry = Objects.requireNonNull(registry, "registry");
        this.worlds = Objects.requireNonNull(worlds, "worlds");
        this.signAccess = Objects.requireNonNull(signAccess, "signAccess");
        this.blockCompat = Objects.requireNonNull(blockCompat, "blockCompat");
        this.messages = Objects.requireNonNull(messages, "messages");
        this.configSupplier = Objects.requireNonNull(configSupplier, "configSupplier");
        this.auditGateway = auditGateway == null ? AuditGateway.NOOP : auditGateway;
    }

    public AuditGateway auditGateway() {
        return auditGateway;
    }

    public void setAuditGateway(AuditGateway auditGateway) {
        this.auditGateway = auditGateway == null ? AuditGateway.NOOP : auditGateway;
    }

    /**
     * Checks whether {@code block} is a sign type accepted for Metro signs (wall signs, plus
     * hanging signs on 1.20+ when {@code sign.allow-hanging-signs} is enabled).
     */
    public boolean isAllowedSignBlock(Block block) {
        if (block == null) {
            return false;
        }
        if (blockCompat.isWallSign(block)) {
            return true;
        }
        SignConfig signConfig = configSupplier.get().sign();
        return signConfig.allowHangingSigns() && blockCompat.isHangingSign(block);
    }

    /**
     * Resolves the horizontal facing of a directional (wall / wall-hanging) or rotatable
     * (ceiling-hanging) sign block, or {@code null} if unavailable or non-horizontal.
     */
    public Direction resolveSignFacing(Block block) {
        if (block == null) {
            return null;
        }
        Optional<BlockFace> directional = blockCompat.getDirectionalFacing(block);
        if (directional.isPresent()) {
            Direction dir = Direction.fromBlockFace(directional.get());
            return (dir != null && !dir.isSloped()) ? dir : null;
        }
        BlockData data = block.getBlockData();
        if (data instanceof Rotatable) {
            Direction dir = Direction.fromBlockFace(((Rotatable) data).getRotation());
            return (dir != null && !dir.isSloped()) ? dir : null;
        }
        return null;
    }

    /**
     * Resolves a cardinal facing ({@code N, S, E, W}) required for router signs, or {@code null}.
     */
    public Direction resolveCardinalFacing(Block block) {
        Direction dir = resolveSignFacing(block);
        return (dir != null && dir.isCardinal()) ? dir : null;
    }

    /**
     * Formats the 4 front lines of a platform sign using the default locale templates.
     */
    public String[] renderPlatformLines(
            MetroLine line,
            MetroStation station,
            MetroPlatform platform,
            List<MetroStation> lineStations) {
        Objects.requireNonNull(line, "line");
        Objects.requireNonNull(station, "station");
        Objects.requireNonNull(platform, "platform");
        Objects.requireNonNull(lineStations, "lineStations");

        String line0 = messages.formatDefault("sign.title");
        String boundSymbol = boundSymbol(platform.bound());
        String line1 = messages.formatDefault(
                "sign.platform.line-header",
                line.name(),
                Integer.valueOf(station.index()),
                boundSymbol);

        MetroStation resolvedDest = DestinationPlanner.resolveDestination(
                line.mode(),
                platform.bound(),
                lineStations,
                station.index(),
                platform.selectedDestStationId());
        String line2 = resolvedDest != null
                ? messages.formatDefault("sign.platform.destination", resolvedDest.name())
                : messages.formatDefault("sign.platform.arrival-only");

        String line3 = messages.formatDefault("sign.platform.station", station.name());
        return new String[] {line0, line1, line2, line3};
    }

    /**
     * Looks up the platform's owning station and line from {@link MetroRegistry} and renders its
     * 4 front lines, or returns {@code null} if the entity is no longer registered.
     */
    public String[] renderPlatformLines(MetroPlatform platform) {
        if (platform == null) {
            return null;
        }
        MetroStation station = registry.station(platform.stationId());
        if (station == null) {
            return null;
        }
        MetroLine line = registry.line(station.lineId());
        if (line == null) {
            return null;
        }
        return renderPlatformLines(line, station, platform, registry.stations(line.id()));
    }

    /**
     * Formats the 4 front lines of a router sign using the default locale templates.
     */
    public String[] renderRouterLines(MetroLine line, MetroRouter router) {
        Objects.requireNonNull(line, "line");
        Objects.requireNonNull(router, "router");

        String line0 = messages.formatDefault("sign.router.title");
        String line1 = messages.formatDefault("sign.router.line", line.name());
        String line2 = renderRouterRuleLine(router.rule(0));
        String line3 = renderRouterRuleLine(router.rule(1));
        return new String[] {line0, line1, line2, line3};
    }

    /**
     * Looks up the router's owning line from {@link MetroRegistry} and renders its 4 front lines,
     * or returns {@code null} if the line is no longer registered.
     */
    public String[] renderRouterLines(MetroRouter router) {
        if (router == null) {
            return null;
        }
        MetroLine line = registry.line(router.lineId());
        if (line == null) {
            return null;
        }
        return renderRouterLines(line, router);
    }

    /**
     * Formats the 4 front lines displayed when a player enters an invalid Metro sign format.
     */
    public String[] renderErrorLines() {
        return new String[] {messages.formatDefault("sign.error"), "", "", ""};
    }

    /**
     * Renders and applies text (and waxing on 1.20+) to a platform sign in the world.
     */
    public RenderStatus renderPlatformSign(MetroPlatform platform, String actor, boolean allowChunkLoad) {
        Objects.requireNonNull(platform, "platform");
        String[] lines = renderPlatformLines(platform);
        if (lines == null) {
            return RenderStatus.MISSING_SIGN;
        }
        boolean wantWaxed = configSupplier.get().sign().waxSigns();
        return writeSign(platform.signPos(), lines, wantWaxed, actor, allowChunkLoad);
    }

    /**
     * Renders and applies text (and waxing on 1.20+) to a router sign in the world.
     */
    public RenderStatus renderRouterSign(MetroRouter router, String actor, boolean allowChunkLoad) {
        Objects.requireNonNull(router, "router");
        String[] lines = renderRouterLines(router);
        if (lines == null) {
            return RenderStatus.MISSING_SIGN;
        }
        boolean wantWaxed = configSupplier.get().sign().waxSigns();
        return writeSign(router.signPos(), lines, wantWaxed, actor, allowChunkLoad);
    }

    /**
     * Ensures an already-rendered sign at {@code pos} is waxed on MC 1.20+ without forcing chunk
     * loads or logging a duplicate sign edit (intended for 1-tick post-{@code SignChangeEvent}
     * waxing).
     *
     * @return {@code true} if waxing was applied
     */
    public boolean ensureWaxed(BlockPos pos) {
        if (pos == null || !signAccess.supportsWaxing() || !configSupplier.get().sign().waxSigns()) {
            return false;
        }
        if (!registry.isMetroSignPosition(pos)) {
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

    /**
     * Clears all 4 front lines and unwaxes the sign at {@code pos}, keeping the sign block itself
     * intact and logging before/after states through {@link AuditGateway}. Never recreates missing
     * blocks.
     */
    public RenderStatus clearSign(BlockPos pos, String actor, boolean allowChunkLoad) {
        Objects.requireNonNull(pos, "pos");
        return writeSign(pos, EMPTY_LINES, false, actor, allowChunkLoad);
    }

    /**
     * Refreshes all registered platform and router signs at {@code positions} using the default
     * system actor name.
     */
    public BatchResult refreshPositions(Collection<BlockPos> positions, boolean allowChunkLoad) {
        return refreshPositions(positions, null, allowChunkLoad);
    }

    /**
     * Refreshes all registered platform and router signs at {@code positions}.
     */
    public BatchResult refreshPositions(
            Collection<BlockPos> positions,
            String actor,
            boolean allowChunkLoad) {
        if (positions == null || positions.isEmpty()) {
            return BatchResult.EMPTY;
        }
        Set<BlockPos> unique = new LinkedHashSet<BlockPos>(positions);
        int updatedSigns = 0;
        int unchangedSigns = 0;
        int skippedSigns = 0;
        int missingSigns = 0;
        int updatedRouters = 0;
        int unchangedRouters = 0;
        int skippedRouters = 0;
        int missingRouters = 0;
        List<BlockPos> missingPlatforms = new ArrayList<BlockPos>();
        List<BlockPos> missingRouterList = new ArrayList<BlockPos>();

        for (BlockPos pos : unique) {
            if (pos == null) {
                continue;
            }
            MetroPlatform platform = registry.platformAtSign(pos);
            if (platform != null) {
                RenderStatus status = renderPlatformSign(platform, actor, allowChunkLoad);
                switch (status) {
                    case UPDATED:
                        updatedSigns++;
                        break;
                    case UNCHANGED:
                        unchangedSigns++;
                        break;
                    case SKIPPED_UNLOADED:
                        skippedSigns++;
                        break;
                    case MISSING_SIGN:
                        missingSigns++;
                        missingPlatforms.add(pos);
                        break;
                    default:
                        break;
                }
                continue;
            }
            MetroRouter router = registry.routerAtSign(pos);
            if (router != null) {
                RenderStatus status = renderRouterSign(router, actor, allowChunkLoad);
                switch (status) {
                    case UPDATED:
                        updatedRouters++;
                        break;
                    case UNCHANGED:
                        unchangedRouters++;
                        break;
                    case SKIPPED_UNLOADED:
                        skippedRouters++;
                        break;
                    case MISSING_SIGN:
                        missingRouters++;
                        missingRouterList.add(pos);
                        break;
                    default:
                        break;
                }
            }
        }
        return new BatchResult(
                updatedSigns,
                unchangedSigns,
                skippedSigns,
                missingSigns,
                updatedRouters,
                unchangedRouters,
                skippedRouters,
                missingRouters,
                missingPlatforms,
                missingRouterList);
    }

    /**
     * Clears and unwaxes every sign at {@code positions}, keeping the sign blocks themselves.
     */
    public ClearResult clearSigns(Collection<BlockPos> positions, String actor, boolean allowChunkLoad) {
        if (positions == null || positions.isEmpty()) {
            return ClearResult.EMPTY;
        }
        Set<BlockPos> unique = new LinkedHashSet<BlockPos>(positions);
        int cleared = 0;
        int unchanged = 0;
        int skipped = 0;
        int missing = 0;
        List<BlockPos> missingPositions = new ArrayList<BlockPos>();

        for (BlockPos pos : unique) {
            if (pos == null) {
                continue;
            }
            RenderStatus status = clearSign(pos, actor, allowChunkLoad);
            switch (status) {
                case UPDATED:
                    cleared++;
                    break;
                case UNCHANGED:
                    unchanged++;
                    break;
                case SKIPPED_UNLOADED:
                    skipped++;
                    break;
                case MISSING_SIGN:
                    missing++;
                    missingPositions.add(pos);
                    break;
                default:
                    break;
            }
        }
        return new ClearResult(cleared, unchanged, skipped, missing, missingPositions);
    }

    private RenderStatus writeSign(
            BlockPos pos,
            String[] targetLines,
            boolean wantWaxed,
            String actor,
            boolean allowChunkLoad) {
        World world = worlds.getWorld(pos.worldId());
        if (world == null) {
            return RenderStatus.SKIPPED_UNLOADED;
        }
        if (!allowChunkLoad && !blockCompat.isChunkLoadedAt(world, pos.x(), pos.z())) {
            return RenderStatus.SKIPPED_UNLOADED;
        }
        Block block = world.getBlockAt(pos.x(), pos.y(), pos.z());
        if (!blockCompat.isSign(block)) {
            return RenderStatus.MISSING_SIGN;
        }
        BlockState beforeState = block.getState();
        if (!(beforeState instanceof Sign)) {
            return RenderStatus.MISSING_SIGN;
        }
        Sign beforeSign = (Sign) beforeState;
        boolean supportsWaxing = signAccess.supportsWaxing();
        if (linesMatch(signAccess.getFrontLines(beforeSign), targetLines)
                && (!supportsWaxing || signAccess.isWaxed(beforeSign) == wantWaxed)) {
            return RenderStatus.UNCHANGED;
        }

        BlockState editState = block.getState();
        Sign editSign = (editState instanceof Sign) ? (Sign) editState : beforeSign;
        signAccess.setFrontLines(editSign, targetLines);
        if (supportsWaxing) {
            signAccess.setWaxed(editSign, wantWaxed);
        }
        editSign.update();

        BlockState afterState = block.getState();
        auditGateway.logSignEdit(
                effectiveActor(actor),
                beforeState,
                afterState != null ? afterState : editSign);
        return RenderStatus.UPDATED;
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

    private String renderRouterRuleLine(RouterRule rule) {
        if (rule == null || rule.isEmpty()) {
            return messages.formatDefault("sign.router.rule-empty");
        }
        String body;
        if (rule.isMatchAll()) {
            body = messages.formatDefault("sign.router.match-all", rule.direction().shortName());
        } else {
            body = rule.format();
        }
        return messages.formatDefault("sign.router.rule", body);
    }

    private String effectiveActor(String actor) {
        if (actor != null && !actor.isEmpty()) {
            return actor;
        }
        return configSupplier.get().integration().coreProtectActorName();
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

    /**
     * Outcome of a single sign write or clear attempt.
     */
    public enum RenderStatus {
        UPDATED,
        UNCHANGED,
        SKIPPED_UNLOADED,
        MISSING_SIGN
    }

    /**
     * Aggregate result of {@link #refreshPositions(Collection, String, boolean)}.
     */
    public static final class BatchResult {
        public static final BatchResult EMPTY = new BatchResult(
                0, 0, 0, 0, 0, 0, 0, 0,
                Collections.<BlockPos>emptyList(),
                Collections.<BlockPos>emptyList());

        private final int updatedSigns;
        private final int unchangedSigns;
        private final int skippedSigns;
        private final int missingSigns;
        private final int updatedRouters;
        private final int unchangedRouters;
        private final int skippedRouters;
        private final int missingRouters;
        private final List<BlockPos> missingPlatformPositions;
        private final List<BlockPos> missingRouterPositions;

        BatchResult(
                int updatedSigns,
                int unchangedSigns,
                int skippedSigns,
                int missingSigns,
                int updatedRouters,
                int unchangedRouters,
                int skippedRouters,
                int missingRouters,
                List<BlockPos> missingPlatformPositions,
                List<BlockPos> missingRouterPositions) {
            this.updatedSigns = updatedSigns;
            this.unchangedSigns = unchangedSigns;
            this.skippedSigns = skippedSigns;
            this.missingSigns = missingSigns;
            this.updatedRouters = updatedRouters;
            this.unchangedRouters = unchangedRouters;
            this.skippedRouters = skippedRouters;
            this.missingRouters = missingRouters;
            this.missingPlatformPositions = Collections.unmodifiableList(
                    new ArrayList<BlockPos>(missingPlatformPositions));
            this.missingRouterPositions = Collections.unmodifiableList(
                    new ArrayList<BlockPos>(missingRouterPositions));
        }

        public int updatedSigns() {
            return updatedSigns;
        }

        public int unchangedSigns() {
            return unchangedSigns;
        }

        public int presentSigns() {
            return updatedSigns + unchangedSigns;
        }

        public int skippedSigns() {
            return skippedSigns;
        }

        public int missingSigns() {
            return missingSigns;
        }

        public int updatedRouters() {
            return updatedRouters;
        }

        public int unchangedRouters() {
            return unchangedRouters;
        }

        public int presentRouters() {
            return updatedRouters + unchangedRouters;
        }

        public int skippedRouters() {
            return skippedRouters;
        }

        public int missingRouters() {
            return missingRouters;
        }

        public List<BlockPos> missingPlatformPositions() {
            return missingPlatformPositions;
        }

        public List<BlockPos> missingRouterPositions() {
            return missingRouterPositions;
        }
    }

    /**
     * Aggregate result of {@link #clearSigns(Collection, String, boolean)}.
     */
    public static final class ClearResult {
        public static final ClearResult EMPTY = new ClearResult(
                0, 0, 0, 0, Collections.<BlockPos>emptyList());

        private final int cleared;
        private final int unchanged;
        private final int skipped;
        private final int missing;
        private final List<BlockPos> missingPositions;

        ClearResult(int cleared, int unchanged, int skipped, int missing, List<BlockPos> missingPositions) {
            this.cleared = cleared;
            this.unchanged = unchanged;
            this.skipped = skipped;
            this.missing = missing;
            this.missingPositions = Collections.unmodifiableList(new ArrayList<BlockPos>(missingPositions));
        }

        public int cleared() {
            return cleared;
        }

        public int unchanged() {
            return unchanged;
        }

        public int skipped() {
            return skipped;
        }

        public int missing() {
            return missing;
        }

        public List<BlockPos> missingPositions() {
            return missingPositions;
        }
    }
}
