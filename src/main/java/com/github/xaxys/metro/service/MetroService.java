package com.github.xaxys.metro.service;

import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.List;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.function.Consumer;
import java.util.function.Supplier;

import org.bukkit.ChatColor;
import org.bukkit.Location;
import org.bukkit.World;
import org.bukkit.block.Block;
import org.bukkit.block.BlockState;
import org.bukkit.block.Sign;
import org.bukkit.command.CommandSender;
import org.bukkit.entity.Player;

import com.github.xaxys.metro.command.PermissionService;

import com.github.xaxys.metro.compat.BlockCompat;
import com.github.xaxys.metro.compat.SignAccess;
import com.github.xaxys.metro.config.CartConfig;
import com.github.xaxys.metro.config.MetroConfig;
import com.github.xaxys.metro.i18n.LocalizedMessage;
import com.github.xaxys.metro.i18n.MessageService;
import com.github.xaxys.metro.i18n.WorldFormats;
import com.github.xaxys.metro.model.BlockPos;
import com.github.xaxys.metro.model.Direction;
import com.github.xaxys.metro.model.ErrorCode;
import com.github.xaxys.metro.model.LineMode;
import com.github.xaxys.metro.model.MetroException;
import com.github.xaxys.metro.model.MetroLine;
import com.github.xaxys.metro.model.MetroPlatform;
import com.github.xaxys.metro.model.MetroRouter;
import com.github.xaxys.metro.model.MetroStation;
import com.github.xaxys.metro.model.NameRules;
import com.github.xaxys.metro.model.PlatformBound;
import com.github.xaxys.metro.model.RouterRule;
import com.github.xaxys.metro.state.MetroRegistry;
import com.github.xaxys.metro.state.MutationResult;
import com.github.xaxys.metro.state.RegistryDelta;
import com.github.xaxys.metro.storage.PersistenceExecutor;

/**
 * Single authoritative coordinator for all Metro domain state mutations (spec 4).
 *
 * <p>Every mutation runs on the Bukkit main thread: validates inputs, computes a pure
 * {@link MutationResult} on {@link MetroRegistry}, commits it atomically, submits its
 * {@link RegistryDelta} through {@link PersistenceExecutor}, invokes {@link TripCancelHook} on
 * removals, refreshes or clears affected signs via {@link SignRenderer}, and emits a localized
 * {@link OperationReport} to the acting sender and to the server console log.
 */
public final class MetroService {

    private final MetroRegistry registry;
    private final PersistenceExecutor persistence;
    private final SignRenderer signRenderer;
    private final ReconcileService reconcileService;
    private final MessageService messages;
    private final SignAccess signAccess;
    private final BlockCompat blockCompat;
    private final WorldLookup worlds;
    private final Supplier<MetroConfig> configSupplier;
    private final Supplier<UUID> idGenerator;

    private volatile ProtectionGateway protectionGateway;
    private volatile AuditGateway auditGateway;
    private volatile TripCancelHook tripCancelHook;
    private volatile PermissionService permissionService;

    public MetroService(
            MetroRegistry registry,
            PersistenceExecutor persistence,
            SignRenderer signRenderer,
            MessageService messages,
            SignAccess signAccess,
            BlockCompat blockCompat,
            WorldLookup worlds,
            Supplier<MetroConfig> configSupplier) {
        this(
                registry,
                persistence,
                signRenderer,
                messages,
                signAccess,
                blockCompat,
                worlds,
                configSupplier,
                UUID::randomUUID);
    }

    public MetroService(
            MetroRegistry registry,
            PersistenceExecutor persistence,
            SignRenderer signRenderer,
            MessageService messages,
            SignAccess signAccess,
            BlockCompat blockCompat,
            WorldLookup worlds,
            Supplier<MetroConfig> configSupplier,
            Supplier<UUID> idGenerator) {
        this.registry = Objects.requireNonNull(registry, "registry");
        this.persistence = Objects.requireNonNull(persistence, "persistence");
        this.signRenderer = Objects.requireNonNull(signRenderer, "signRenderer");
        this.messages = Objects.requireNonNull(messages, "messages");
        this.signAccess = Objects.requireNonNull(signAccess, "signAccess");
        this.blockCompat = Objects.requireNonNull(blockCompat, "blockCompat");
        this.worlds = Objects.requireNonNull(worlds, "worlds");
        this.configSupplier = Objects.requireNonNull(configSupplier, "configSupplier");
        this.idGenerator = Objects.requireNonNull(idGenerator, "idGenerator");
        this.protectionGateway = ProtectionGateway.ALLOW_ALL;
        this.auditGateway = signRenderer.auditGateway();
        this.tripCancelHook = TripCancelHook.NOOP;
        this.permissionService = new PermissionService(
                this::protectionGateway,
                this::resolveLineAnchorLocation,
                this.configSupplier,
                this.registry::lines);
        this.reconcileService = new ReconcileService(
                registry,
                persistence,
                signRenderer,
                messages,
                blockCompat,
                worlds,
                configSupplier,
                new Supplier<TripCancelHook>() {
                    @Override
                    public TripCancelHook get() {
                        return tripCancelHook;
                    }
                });
    }

    public MetroRegistry registry() {
        return registry;
    }

    public SignRenderer signRenderer() {
        return signRenderer;
    }

    public ReconcileService reconcileService() {
        return reconcileService;
    }

    public ProtectionGateway protectionGateway() {
        return protectionGateway;
    }

    public void setProtectionGateway(ProtectionGateway protectionGateway) {
        this.protectionGateway = protectionGateway == null ? ProtectionGateway.ALLOW_ALL : protectionGateway;
    }

    public PermissionService permissionService() {
        return permissionService;
    }

    public void setPermissionService(PermissionService permissionService) {
        this.permissionService = permissionService != null
                ? permissionService
                : new PermissionService(
                        this::protectionGateway,
                        this::resolveLineAnchorLocation,
                        this.configSupplier,
                        this.registry::lines);
    }

    /**
     * Resolves the anchor location of {@code line} (station 0, first platform sign) when its world
     * and chunk are currently loaded; returns {@code null} otherwise (never force-loads chunks).
     */
    public Location resolveLineAnchorLocation(MetroLine line) {
        if (line == null) {
            return null;
        }
        MetroStation firstStation = registry.stationAt(line.id(), 0);
        if (firstStation == null) {
            return null;
        }
        List<MetroPlatform> platforms = registry.platforms(firstStation.id());
        if (platforms.isEmpty()) {
            return null;
        }
        BlockPos pos = platforms.get(0).signPos();
        World world = worlds.getWorld(pos.worldId());
        if (world == null || !blockCompat.isChunkLoadedAt(world, pos.x(), pos.z())) {
            return null;
        }
        return new Location(world, pos.x(), pos.y(), pos.z());
    }

    /**
     * Returns all lines that {@code sender} has authority to manage or edit.
     */
    public List<MetroLine> getManageableLines(CommandSender sender) {
        return permissionService.getManageableLines(sender, registry.lines());
    }

    /**
     * Returns {@code true} if {@code sender} has authority to manage or edit at least one line.
     */
    public boolean canManageAnyLine(CommandSender sender) {
        return permissionService.canManageAnyLine(sender, registry.lines());
    }

    public AuditGateway auditGateway() {
        return auditGateway;
    }

    public void setAuditGateway(AuditGateway auditGateway) {
        AuditGateway effective = auditGateway == null ? AuditGateway.NOOP : auditGateway;
        this.auditGateway = effective;
        this.signRenderer.setAuditGateway(effective);
    }

    public TripCancelHook tripCancelHook() {
        return tripCancelHook;
    }

    public void setTripCancelHook(TripCancelHook tripCancelHook) {
        this.tripCancelHook = tripCancelHook == null ? TripCancelHook.NOOP : tripCancelHook;
    }

    /**
     * Convenience hook registration for callers that only provide a line-cancellation consumer.
     */
    public void setLineTripCanceller(Consumer<UUID> lineCanceller) {
        this.tripCancelHook = lineCanceller == null
                ? TripCancelHook.NOOP
                : TripCancelHook.forLineOnly(lineCanceller);
    }

    /**
     * Resolves a station selector within {@code lineId}: supports {@code #<index>} and exact
     * station names (spec 5).
     */
    public MetroStation resolveStation(UUID lineId, String stationSelector) {
        if (lineId == null || stationSelector == null) {
            return null;
        }
        String trimmed = stationSelector.trim();
        if (trimmed.isEmpty()) {
            return null;
        }
        if (trimmed.charAt(0) == '#' && trimmed.length() > 1) {
            int parsed = parseNonNegativeInt(trimmed.substring(1));
            if (parsed >= 0) {
                MetroStation byIndex = registry.stationAt(lineId, parsed);
                if (byIndex != null) {
                    return byIndex;
                }
            }
        }
        return registry.stationByName(lineId, trimmed);
    }

    // -------------------------------------------------------------------------
    // Platform & router creation
    // -------------------------------------------------------------------------

    /**
     * Creates a new station (and line if absent) or attaches a new platform to an existing station
     * on the line (spec 2.3).
     */
    public OperationReport createOrAttachPlatform(
            CommandSender actor,
            BlockPos signPos,
            Direction signFacing,
            String lineName,
            Integer indexOrNull,
            Direction launchDir,
            PlatformBound bound,
            String stationName) {
        Objects.requireNonNull(signPos, "signPos");
        Objects.requireNonNull(launchDir, "launchDir");
        Objects.requireNonNull(bound, "bound");

        String actorLabel = actorName(actor);
        if (registry.isMetroSignPosition(signPos)) {
            return failAndEmit(actor, actorLabel, LocalizedMessage.of("service.sign.duplicate-position"));
        }

        World world = worlds.getWorld(signPos.worldId());
        if (world != null && blockCompat.isChunkLoadedAt(world, signPos.x(), signPos.z())) {
            BlockPos railPos = signPos.down(1);
            Block railBlock = world.getBlockAt(railPos.x(), railPos.y(), railPos.z());
            if (!blockCompat.isRail(railBlock)) {
                return failAndEmit(actor, actorLabel, LocalizedMessage.of("service.sign.no-rail-below"));
            }
        }

        UUID creatorUuid = (actor instanceof Player) ? ((Player) actor).getUniqueId() : null;
        CartConfig cartConfig = configSupplier.get().cart();

        MutationResult<MetroRegistry.PlatformPlaceOutcome> result;
        try {
            result = registry.planCreateOrAttachPlatform(
                    lineName,
                    stationName,
                    indexOrNull,
                    signPos,
                    signFacing,
                    launchDir,
                    bound,
                    creatorUuid,
                    cartConfig.defaultSpeed(),
                    cartConfig.maxSpeed(),
                    idGenerator);
        } catch (MetroException e) {
            return failAndEmit(actor, actorLabel, translateException(e, lineName, stationName));
        }

        registry.commit(result);
        persistence.submit(result.delta());

        SignRenderer.BatchResult refresh = refreshDeltaSigns(result.delta(), actorLabel, false);
        MetroRegistry.PlatformPlaceOutcome outcome = result.value();

        OperationReport.Builder reportBuilder;
        if (outcome.attachedToExistingStation()) {
            reportBuilder = OperationReport.success(
                    "service.platform.attached",
                    outcome.platform().tag(),
                    outcome.station().name(),
                    outcome.line().name());
            if (outcome.existingIndexKept()) {
                reportBuilder.addNotice(
                        "service.platform.existing-index-kept",
                        outcome.station().name(),
                        Integer.valueOf(outcome.effectiveIndex()));
            }
        } else {
            reportBuilder = OperationReport.success(
                    "service.station.created",
                    outcome.station().name(),
                    outcome.line().name(),
                    Integer.valueOf(outcome.effectiveIndex()),
                    outcome.platform().tag());
            if (outcome.indexOmitted()) {
                reportBuilder.addNotice(
                        "service.station.appended-info",
                        outcome.station().name(),
                        Integer.valueOf(outcome.effectiveIndex()));
            } else if (outcome.indexClamped()) {
                reportBuilder.addNotice(
                        "service.station.index-clamped",
                        outcome.requestedIndex(),
                        Integer.valueOf(outcome.effectiveIndex()));
            }
        }

        applyBatchCounts(reportBuilder, refresh);
        OperationReport report = reportBuilder.build();
        report.emit(messages, actor, actorLabel, false);
        return report;
    }

    /**
     * Creates a new {@code [Metro:router]} on an existing line (spec 2.3, 2.4).
     */
    public OperationReport createRouter(
            CommandSender actor,
            BlockPos signPos,
            Direction facing,
            String lineName,
            RouterRule rule0,
            RouterRule rule1) {
        Objects.requireNonNull(signPos, "signPos");
        String actorLabel = actorName(actor);

        ErrorCode lineErr = NameRules.checkLineName(lineName);
        if (lineErr != null) {
            return failAndEmit(actor, actorLabel, LocalizedMessage.of("common.invalid-line-name", safeStr(lineName)));
        }
        MetroLine line = registry.lineByName(lineName);
        if (line == null) {
            return failAndEmit(actor, actorLabel, LocalizedMessage.of("common.line-not-found", lineName));
        }
        if (facing == null || !facing.isCardinal()) {
            return failAndEmit(actor, actorLabel, LocalizedMessage.of("service.sign.invalid-router-facing"));
        }

        RouterRule r0 = rule0 == null ? RouterRule.empty() : rule0;
        RouterRule r1 = rule1 == null ? RouterRule.empty() : rule1;

        MutationResult<MetroRouter> result;
        try {
            result = registry.planCreateRouter(
                    idGenerator.get(),
                    line.id(),
                    signPos,
                    facing,
                    Arrays.asList(r0, r1));
        } catch (MetroException e) {
            return failAndEmit(actor, actorLabel, translateException(e, lineName, null));
        }

        registry.commit(result);
        persistence.submit(result.delta());

        SignRenderer.BatchResult refresh = refreshDeltaSigns(result.delta(), actorLabel, false);
        OperationReport.Builder reportBuilder = OperationReport.success(
                "service.router.created",
                result.value().tag(),
                line.name());
        applyBatchCounts(reportBuilder, refresh);
        OperationReport report = reportBuilder.build();
        report.emit(messages, actor, actorLabel, false);
        return report;
    }

    /**
     * Lazily adopts a legacy unregistered router sign block when
     * {@code migration.adopt-legacy-routers} is enabled in config (without line context).
     */
    public Optional<MetroRouter> tryAdoptLegacyRouter(Block signBlock) {
        return tryAdoptLegacyRouter(signBlock, null);
    }

    /**
     * Lazily adopts a legacy unregistered router sign block when
     * {@code migration.adopt-legacy-routers} is enabled in config.
     *
     * <p>After stripping legacy colour codes, supports:
     * <ul>
     *     <li>Raw {@code [Metro:router]} signs (line 1 = line name, lines 2-3 = rules).</li>
     *     <li>Rendered v1.5.x router signs (line 0 = Metro title, line 1 = existing line name,
     *     lines 2-3 = rules with at least one non-empty rule).</li>
     *     <li>Rendered v1.4.4 router signs when {@code contextLineId != null} (line 0 = Metro
     *     title, line 1 not an existing line name, line 3 empty so all rules fit into 2 rows,
     *     lines 1-2 = rules with at least one non-empty rule).</li>
     * </ul>
     */
    public Optional<MetroRouter> tryAdoptLegacyRouter(Block signBlock, UUID contextLineId) {
        if (signBlock == null || !configSupplier.get().migration().adoptLegacyRouters()) {
            return Optional.empty();
        }
        if (!signRenderer.isAllowedSignBlock(signBlock)) {
            return Optional.empty();
        }
        BlockPos pos = new BlockPos(
                signBlock.getWorld().getUID(),
                signBlock.getX(),
                signBlock.getY(),
                signBlock.getZ());
        if (registry.isMetroSignPosition(pos)) {
            return Optional.empty();
        }
        Direction facing = signRenderer.resolveCardinalFacing(signBlock);
        if (facing == null) {
            return Optional.empty();
        }
        BlockState state = signBlock.getState();
        if (!(state instanceof Sign)) {
            return Optional.empty();
        }
        String[] rawLines = signAccess.getFrontLines((Sign) state);
        String[] stripped = new String[SignAccess.LINE_COUNT];
        for (int i = 0; i < SignAccess.LINE_COUNT; i++) {
            String raw = (rawLines != null && i < rawLines.length) ? rawLines[i] : "";
            stripped[i] = stripAndTrim(raw);
        }

        // (a) Raw [Metro:router] header
        if (SignParser.ROUTER_HEADER.equalsIgnoreCase(stripped[0])) {
            SignParser.ParseResult<SignParser.ParsedRouterSign> parsed = SignParser.parseRouterSign(stripped);
            if (!parsed.isSuccess()) {
                return Optional.empty();
            }
            SignParser.ParsedRouterSign data = parsed.value();
            if (registry.lineByName(data.lineName()) == null) {
                return Optional.empty();
            }
            return adoptRouterRecord(pos, facing, data.lineName(), data.rule0(), data.rule1());
        }

        if (!matchesLegacyTitle(stripped[0])) {
            return Optional.empty();
        }

        // (b) Rendered v1.5.x router sign: L1 matches an existing line, L2-L3 parse as RouterRules
        MetroLine namedLine = NameRules.checkLineName(stripped[1]) == null
                ? registry.lineByName(stripped[1])
                : null;
        if (namedLine != null) {
            RouterRule r0 = tryParseRouterRule(stripped[2]);
            RouterRule r1 = tryParseRouterRule(stripped[3]);
            if (r0 == null || r1 == null || (r0.isEmpty() && r1.isEmpty())) {
                return Optional.empty();
            }
            return adoptRouterRecord(pos, facing, namedLine.name(), r0, r1);
        }

        // (c) Rendered v1.4.4 router sign (no line name; rules on L1-L2 and L3 empty)
        if (contextLineId == null || !stripped[3].isEmpty()) {
            return Optional.empty();
        }
        MetroLine contextLine = registry.line(contextLineId);
        if (contextLine == null) {
            return Optional.empty();
        }
        RouterRule r0 = tryParseRouterRule(stripped[1]);
        RouterRule r1 = tryParseRouterRule(stripped[2]);
        if (r0 == null || r1 == null || (r0.isEmpty() && r1.isEmpty())) {
            return Optional.empty();
        }
        return adoptRouterRecord(pos, facing, contextLine.name(), r0, r1);
    }

    private Optional<MetroRouter> adoptRouterRecord(
            BlockPos pos,
            Direction facing,
            String lineName,
            RouterRule rule0,
            RouterRule rule1) {
        OperationReport report = createRouter(null, pos, facing, lineName, rule0, rule1);
        if (!report.success()) {
            return Optional.empty();
        }
        return Optional.ofNullable(registry.routerAtSign(pos));
    }

    private boolean matchesLegacyTitle(String strippedLine0) {
        if (strippedLine0.isEmpty()) {
            return false;
        }
        if (SignParser.PLATFORM_HEADER.equalsIgnoreCase(strippedLine0)) {
            return true;
        }
        String routerTitle = stripAndTrim(WorldFormats.routerTitle());
        if (!routerTitle.isEmpty() && routerTitle.equalsIgnoreCase(strippedLine0)) {
            return true;
        }
        String signTitle = stripAndTrim(WorldFormats.signTitle());
        return !signTitle.isEmpty() && signTitle.equalsIgnoreCase(strippedLine0);
    }

    private static RouterRule tryParseRouterRule(String text) {
        try {
            return RouterRule.parse(text);
        } catch (MetroException e) {
            return null;
        }
    }

    private static String stripAndTrim(String value) {
        if (value == null || value.isEmpty()) {
            return "";
        }
        String stripped = ChatColor.stripColor(value);
        return stripped == null ? "" : stripped.trim();
    }

    // -------------------------------------------------------------------------
    // Destination selection
    // -------------------------------------------------------------------------

    /**
     * Cycles a platform's selected destination forward (spec 2.2, 4).
     */
    public OperationReport cycleDestination(CommandSender actor, BlockPos platformPos) {
        return cycleDestination(actor, platformPos, true);
    }

    /**
     * Cycles a platform's selected destination forward or backward.
     */
    public OperationReport cycleDestination(CommandSender actor, BlockPos platformPos, boolean forward) {
        Objects.requireNonNull(platformPos, "platformPos");
        String actorLabel = actorName(actor);
        MetroPlatform platform = registry.platformAtSign(platformPos);
        if (platform == null) {
            return failAndEmit(actor, actorLabel, LocalizedMessage.of("service.sign.not-registered"));
        }
        MetroStation station = registry.station(platform.stationId());
        String stationName = station == null ? "" : station.name();

        MutationResult<MetroRegistry.DestinationCycleOutcome> result;
        try {
            result = registry.planCycleDestination(platform.id(), forward);
        } catch (MetroException e) {
            if (e.code() == ErrorCode.ARRIVAL_ONLY) {
                return failAndEmit(actor, actorLabel, LocalizedMessage.of("runtime.platform.arrival-only", stationName));
            }
            return failAndEmit(actor, actorLabel, translateException(e, null, stationName));
        }

        registry.commit(result);
        persistence.submit(result.delta());

        SignRenderer.RenderStatus status = signRenderer.renderPlatformSign(
                result.value().platform(), actorLabel, false);

        OperationReport.Builder reportBuilder = OperationReport.success(
                "runtime.platform.destination-selected",
                result.value().selectedDestination().name());
        applySinglePlatformRender(reportBuilder, status);
        OperationReport report = reportBuilder.build();
        report.emit(messages, actor, actorLabel, false);
        return report;
    }

    // -------------------------------------------------------------------------
    // Removals
    // -------------------------------------------------------------------------

    /**
     * Removes an entire line, cascade-deleting all its stations, platforms, and routers, cancelling
     * active trips, and clearing loaded signs (admin command path, {@code allowChunkLoad = true}).
     */
    public OperationReport removeLine(CommandSender actor, String lineName, boolean verbose) {
        String actorLabel = actorName(actor);
        MetroLine line = registry.lineByName(lineName);
        if (line == null) {
            return failAndEmit(actor, actorLabel, LocalizedMessage.of("common.line-not-found", safeStr(lineName)));
        }

        MutationResult<MetroLine> result = registry.planRemoveLine(line.id());
        RegistryDelta delta = result.delta();
        registry.commit(result);
        persistence.submit(delta);

        tripCancelHook.cancelTripsForLine(line.id(), true);

        List<LocalizedMessage> details = new ArrayList<LocalizedMessage>();
        OperationReport.Builder reportBuilder = OperationReport.success(
                "command.remove.line-done",
                line.name(),
                Integer.valueOf(delta.removedStations().size()),
                Integer.valueOf(delta.removedPlatforms().size()),
                Integer.valueOf(delta.removedRouters().size()))
                .verbose(verbose);

        clearRemovedEntities(
                delta.removedPlatforms(),
                delta.removedRouters(),
                null,
                actorLabel,
                true,
                reportBuilder,
                details);
        reportBuilder.addDetails(details);

        OperationReport report = reportBuilder.build();
        report.emit(messages, actor, actorLabel, verbose);
        return report;
    }

    /**
     * Removes a station and all its platforms. Shifts remaining stations and routers; when 0
     * stations remain on the line, automatically deletes the empty line and cascade-deletes all
     * its routers (admin command path, {@code allowChunkLoad = true}).
     */
    public OperationReport removeStation(
            CommandSender actor,
            String lineName,
            String stationSelector,
            boolean verbose) {
        String actorLabel = actorName(actor);
        MetroLine line = registry.lineByName(lineName);
        if (line == null) {
            return failAndEmit(actor, actorLabel, LocalizedMessage.of("common.line-not-found", safeStr(lineName)));
        }
        MetroStation station = resolveStation(line.id(), stationSelector);
        if (station == null) {
            return failAndEmit(
                    actor,
                    actorLabel,
                    LocalizedMessage.of("common.station-not-found", safeStr(stationSelector), line.name()));
        }

        MutationResult<MetroRegistry.StationRemoveOutcome> result = registry.planRemoveStation(station.id());
        RegistryDelta delta = result.delta();
        MetroRegistry.StationRemoveOutcome outcome = result.value();
        registry.commit(result);
        persistence.submit(delta);

        if (outcome.lineAutoDeleted()) {
            tripCancelHook.cancelTripsForLine(line.id(), true);
        } else {
            tripCancelHook.cancelTripsForStation(station.id(), true);
        }

        LocalizedMessage summary = outcome.lineAutoDeleted()
                ? LocalizedMessage.of(
                        "command.remove.station-and-line-done",
                        station.name(),
                        line.name(),
                        Integer.valueOf(outcome.cascadeRemovedRouters().size()))
                : LocalizedMessage.of(
                        "command.remove.station-done",
                        station.name(),
                        line.name(),
                        Integer.valueOf(outcome.removedPlatforms().size()));

        List<LocalizedMessage> details = new ArrayList<LocalizedMessage>();
        OperationReport.Builder reportBuilder = OperationReport.success(summary).verbose(verbose);

        clearRemovedEntities(
                delta.removedPlatforms(),
                delta.removedRouters(),
                null,
                actorLabel,
                true,
                reportBuilder,
                details);
        refreshSurvivingDelta(delta, actorLabel, true, reportBuilder, details);
        reportBuilder.addDetails(details);

        OperationReport report = reportBuilder.build();
        report.emit(messages, actor, actorLabel, verbose);
        return report;
    }

    /**
     * Removes a platform identified by line, station selector, and platform tag ({@code P<n>}).
     *
     * @param allowRemoveLastStation when {@code false} (command path), refuses to remove a
     *                               station's last platform; when {@code true}, removes the station
     *                               (and auto-deletes an empty line + its routers)
     */
    public OperationReport removePlatform(
            CommandSender actor,
            String lineName,
            String stationSelector,
            String platformTag,
            boolean allowRemoveLastStation,
            boolean verbose) {
        String actorLabel = actorName(actor);
        MetroLine line = registry.lineByName(lineName);
        if (line == null) {
            return failAndEmit(actor, actorLabel, LocalizedMessage.of("common.line-not-found", safeStr(lineName)));
        }
        MetroStation station = resolveStation(line.id(), stationSelector);
        if (station == null) {
            return failAndEmit(
                    actor,
                    actorLabel,
                    LocalizedMessage.of("common.station-not-found", safeStr(stationSelector), line.name()));
        }
        int tagNumber = MetroPlatform.parseTagNumber(platformTag);
        if (tagNumber < 1) {
            return failAndEmit(
                    actor,
                    actorLabel,
                    LocalizedMessage.of("common.invalid-platform-tag", safeStr(platformTag)));
        }
        MetroPlatform platform = registry.platformByTag(station.id(), tagNumber);
        if (platform == null) {
            return failAndEmit(
                    actor,
                    actorLabel,
                    LocalizedMessage.of(
                            "common.platform-not-found",
                            safeStr(platformTag),
                            station.name(),
                            line.name()));
        }
        return removePlatformInternal(actor, actorLabel, platform, allowRemoveLastStation, true, false, verbose);
    }

    /**
     * Physical sign-break path: removes the platform at {@code signPos} (removing the station if
     * it was the last platform, and auto-deleting the empty line + routers if 0 stations remain)
     * without force-loading chunks.
     */
    public OperationReport removePlatformByPos(CommandSender actor, BlockPos signPos) {
        return removePlatformByPos(actor, signPos, true, false);
    }

    /**
     * Removes the platform registered at {@code signPos} (event path, {@code allowChunkLoad = false}).
     */
    public OperationReport removePlatformByPos(
            CommandSender actor,
            BlockPos signPos,
            boolean allowRemoveLastStation,
            boolean verbose) {
        Objects.requireNonNull(signPos, "signPos");
        String actorLabel = actorName(actor);
        MetroPlatform platform = registry.platformAtSign(signPos);
        if (platform == null) {
            return failAndEmit(actor, actorLabel, LocalizedMessage.of("service.sign.not-registered"));
        }
        return removePlatformInternal(actor, actorLabel, platform, allowRemoveLastStation, false, true, verbose);
    }

    private OperationReport removePlatformInternal(
            CommandSender actor,
            String actorLabel,
            MetroPlatform platform,
            boolean allowRemoveLastStation,
            boolean allowChunkLoad,
            boolean physicalBreak,
            boolean verbose) {
        MetroStation station = registry.station(platform.stationId());
        MetroLine line = station == null ? null : registry.line(station.lineId());
        String lineName = line == null ? "" : line.name();
        String stationName = station == null ? "" : station.name();

        MutationResult<MetroRegistry.PlatformRemoveOutcome> result;
        try {
            result = registry.planRemovePlatform(platform.id(), allowRemoveLastStation);
        } catch (MetroException e) {
            if (e.code() == ErrorCode.PLATFORM_IS_LAST) {
                return failAndEmit(
                        actor,
                        actorLabel,
                        LocalizedMessage.of("command.remove.last-platform-refused", lineName, stationName));
            }
            return failAndEmit(actor, actorLabel, translateException(e, lineName, stationName));
        }

        RegistryDelta delta = result.delta();
        MetroRegistry.PlatformRemoveOutcome outcome = result.value();
        registry.commit(result);
        persistence.submit(delta);

        if (outcome.lineAutoDeleted()) {
            tripCancelHook.cancelTripsForLine(outcome.line().id(), allowChunkLoad);
        } else if (outcome.stationRemoved()) {
            tripCancelHook.cancelTripsForStation(outcome.station().id(), allowChunkLoad);
        } else {
            tripCancelHook.cancelTripsForPlatform(platform.id(), allowChunkLoad);
        }

        OperationReport.Builder reportBuilder;
        if (physicalBreak) {
            if (outcome.lineAutoDeleted()) {
                reportBuilder = OperationReport.success(
                        "service.destroy.station-removed",
                        stationName,
                        lineName)
                        .addNotice(
                                "service.destroy.line-removed",
                                lineName,
                                Integer.valueOf(outcome.cascadeRemovedRouters().size()));
            } else if (outcome.stationRemoved()) {
                reportBuilder = OperationReport.success(
                        "service.destroy.station-removed",
                        stationName,
                        lineName);
            } else {
                reportBuilder = OperationReport.success(
                        "service.destroy.platform-removed",
                        platform.tag(),
                        stationName,
                        lineName);
            }
        } else {
            if (outcome.lineAutoDeleted()) {
                reportBuilder = OperationReport.success(
                        "command.remove.station-and-line-done",
                        stationName,
                        lineName,
                        Integer.valueOf(outcome.cascadeRemovedRouters().size()));
            } else if (outcome.stationRemoved()) {
                reportBuilder = OperationReport.success(
                        "command.remove.station-done",
                        stationName,
                        lineName,
                        Integer.valueOf(1));
            } else {
                reportBuilder = OperationReport.success(
                        "command.remove.platform-done",
                        platform.tag(),
                        stationName,
                        lineName);
            }
        }
        reportBuilder.verbose(verbose);

        List<LocalizedMessage> details = new ArrayList<LocalizedMessage>();
        BlockPos skipClearPos = physicalBreak ? platform.signPos() : null;
        clearRemovedEntities(
                delta.removedPlatforms(),
                delta.removedRouters(),
                skipClearPos,
                actorLabel,
                allowChunkLoad,
                reportBuilder,
                details);
        refreshSurvivingDelta(delta, actorLabel, allowChunkLoad, reportBuilder, details);
        reportBuilder.addDetails(details);

        OperationReport report = reportBuilder.build();
        report.emit(messages, actor, actorLabel, verbose);
        return report;
    }

    /**
     * Removes a router identified by line name and router tag ({@code R<n>}) (admin command path,
     * {@code allowChunkLoad = true}).
     */
    public OperationReport removeRouter(
            CommandSender actor,
            String lineName,
            String routerTag,
            boolean verbose) {
        String actorLabel = actorName(actor);
        MetroLine line = registry.lineByName(lineName);
        if (line == null) {
            return failAndEmit(actor, actorLabel, LocalizedMessage.of("common.line-not-found", safeStr(lineName)));
        }
        int tagNumber = MetroRouter.parseTagNumber(routerTag);
        if (tagNumber < 1) {
            return failAndEmit(
                    actor,
                    actorLabel,
                    LocalizedMessage.of("common.invalid-router-tag", safeStr(routerTag)));
        }
        MetroRouter router = registry.routerByTag(line.id(), tagNumber);
        if (router == null) {
            return failAndEmit(
                    actor,
                    actorLabel,
                    LocalizedMessage.of("common.router-not-found", safeStr(routerTag), line.name()));
        }

        MutationResult<MetroRouter> result = registry.planRemoveRouter(router.id());
        RegistryDelta delta = result.delta();
        registry.commit(result);
        persistence.submit(delta);

        List<LocalizedMessage> details = new ArrayList<LocalizedMessage>();
        OperationReport.Builder reportBuilder = OperationReport.success(
                "command.remove.router-done",
                router.tag(),
                line.name())
                .verbose(verbose);
        clearRemovedEntities(
                Collections.<MetroPlatform>emptyList(),
                delta.removedRouters(),
                null,
                actorLabel,
                true,
                reportBuilder,
                details);
        reportBuilder.addDetails(details);

        OperationReport report = reportBuilder.build();
        report.emit(messages, actor, actorLabel, verbose);
        return report;
    }

    /**
     * Physical sign-break path: removes the router registered at {@code signPos} without
     * force-loading chunks.
     */
    public OperationReport removeRouterByPos(CommandSender actor, BlockPos signPos) {
        return removeRouterByPos(actor, signPos, false, false, false);
    }

    /**
     * Removes the router registered at {@code signPos}.
     */
    public OperationReport removeRouterByPos(
            CommandSender actor,
            BlockPos signPos,
            boolean clearSign,
            boolean allowChunkLoad,
            boolean verbose) {
        Objects.requireNonNull(signPos, "signPos");
        String actorLabel = actorName(actor);
        MetroRouter router = registry.routerAtSign(signPos);
        if (router == null) {
            return failAndEmit(actor, actorLabel, LocalizedMessage.of("service.sign.not-registered"));
        }
        MetroLine line = registry.line(router.lineId());
        String lineName = line == null ? "" : line.name();

        MutationResult<MetroRouter> result = registry.planRemoveRouter(router.id());
        RegistryDelta delta = result.delta();
        registry.commit(result);
        persistence.submit(delta);

        List<LocalizedMessage> details = new ArrayList<LocalizedMessage>();
        OperationReport.Builder reportBuilder = OperationReport.success(
                "service.destroy.router-removed",
                router.tag(),
                lineName)
                .verbose(verbose);

        if (clearSign) {
            clearRemovedEntities(
                    Collections.<MetroPlatform>emptyList(),
                    delta.removedRouters(),
                    null,
                    actorLabel,
                    allowChunkLoad,
                    reportBuilder,
                    details);
        }
        reportBuilder.addDetails(details);

        OperationReport report = reportBuilder.build();
        report.emit(messages, actor, actorLabel, verbose);
        return report;
    }

    // -------------------------------------------------------------------------
    // Line configuration mutations
    // -------------------------------------------------------------------------

    /**
     * Updates a line's cruising speed (validated against {@code [0.1, config.cart.max-speed]}).
     */
    public OperationReport setLineSpeed(CommandSender actor, String lineName, double speed) {
        String actorLabel = actorName(actor);
        MetroLine line = registry.lineByName(lineName);
        if (line == null) {
            return failAndEmit(actor, actorLabel, LocalizedMessage.of("common.line-not-found", safeStr(lineName)));
        }
        double maxSpeed = configSupplier.get().cart().maxSpeed();
        if (MetroLine.checkSpeed(speed, maxSpeed) != null) {
            return failAndEmit(
                    actor,
                    actorLabel,
                    LocalizedMessage.of(
                            "common.invalid-speed",
                            Double.toString(speed),
                            Double.valueOf(MetroLine.MIN_SPEED),
                            Double.valueOf(maxSpeed)));
        }

        MutationResult<MetroLine> result = registry.planSetLineSpeed(line.id(), speed, maxSpeed);
        registry.commit(result);
        persistence.submit(result.delta());

        OperationReport report = OperationReport.success(
                "command.speed.updated",
                line.name(),
                Double.valueOf(speed))
                .build();
        report.emit(messages, actor, actorLabel, false);
        return report;
    }

    /**
     * Updates a line's {@link LineMode}, reconciles affected platform destinations, persists the
     * delta atomically, and re-renders updated platform signs (admin command path,
     * {@code allowChunkLoad = true}).
     */
    public OperationReport setLineMode(CommandSender actor, String lineName, LineMode mode) {
        String actorLabel = actorName(actor);
        if (mode == null) {
            return failAndEmit(actor, actorLabel, LocalizedMessage.of("common.invalid-mode", ""));
        }
        MetroLine line = registry.lineByName(lineName);
        if (line == null) {
            return failAndEmit(actor, actorLabel, LocalizedMessage.of("common.line-not-found", safeStr(lineName)));
        }

        MutationResult<MetroLine> result = registry.planSetLineMode(line.id(), mode);
        RegistryDelta delta = result.delta();
        registry.commit(result);
        persistence.submit(delta);

        List<LocalizedMessage> details = new ArrayList<LocalizedMessage>();
        OperationReport.Builder reportBuilder = OperationReport.success(
                "command.mode.updated",
                line.name(),
                mode.key());
        refreshSurvivingDelta(delta, actorLabel, true, reportBuilder, details);
        reportBuilder.addDetails(details);

        OperationReport report = reportBuilder.build();
        report.emit(messages, actor, actorLabel, false);
        return report;
    }

    /**
     * Sets or clears ({@code null}) a line's per-line fare override, persists the change, and logs
     * the mutation.
     */
    public OperationReport setLineFareOverride(CommandSender actor, String lineName, BigDecimal fareOverride) {
        String actorLabel = actorName(actor);
        MetroLine line = registry.lineByName(lineName);
        if (line == null) {
            return failAndEmit(actor, actorLabel, LocalizedMessage.of("common.line-not-found", safeStr(lineName)));
        }
        if (fareOverride != null && !MetroLine.isValidFareOverride(fareOverride)) {
            return failAndEmit(
                    actor,
                    actorLabel,
                    LocalizedMessage.of("command.fare.invalid-price", fareOverride.toString()));
        }

        MutationResult<MetroLine> result = registry.planSetLineFareOverride(line.id(), fareOverride);
        registry.commit(result);
        persistence.submit(result.delta());

        MetroLine updated = result.value();
        OperationReport report;
        if (updated.fareOverride() == null) {
            report = OperationReport.success("command.fare.reset", line.name()).build();
        } else {
            report = OperationReport.success(
                    "command.fare.updated",
                    line.name(),
                    updated.fareOverride().toPlainString()).build();
        }
        report.emit(messages, actor, actorLabel, false);
        return report;
    }

    /**
     * Adds {@code managerUuid} as a trusted collaborator on {@code lineName}, persists the change,
     * and logs the mutation.
     */
    public OperationReport addLineManager(
            CommandSender actor,
            String lineName,
            UUID managerUuid,
            String managerDisplayName) {
        String actorLabel = actorName(actor);
        MetroLine line = registry.lineByName(lineName);
        if (line == null) {
            return failAndEmit(actor, actorLabel, LocalizedMessage.of("common.line-not-found", safeStr(lineName)));
        }
        if (managerUuid == null) {
            return failAndEmit(
                    actor,
                    actorLabel,
                    LocalizedMessage.of("command.trust.player-not-found", safeStr(managerDisplayName)));
        }
        String label = (managerDisplayName != null && !managerDisplayName.isEmpty())
                ? managerDisplayName
                : managerUuid.toString();
        if (line.isCreator(managerUuid)) {
            return failAndEmit(
                    actor,
                    actorLabel,
                    LocalizedMessage.of("command.trust.is-owner", label, line.name()));
        }
        if (line.isManager(managerUuid)) {
            return failAndEmit(
                    actor,
                    actorLabel,
                    LocalizedMessage.of("command.trust.already-trusted", label, line.name()));
        }

        MutationResult<MetroLine> result = registry.planAddLineManager(line.id(), managerUuid);
        registry.commit(result);
        persistence.submit(result.delta());

        OperationReport report = OperationReport.success("command.trust.added", label, line.name()).build();
        report.emit(messages, actor, actorLabel, false);
        return report;
    }

    /**
     * Removes {@code managerUuid} from {@code lineName}'s trusted managers, persists the change,
     * and logs the mutation.
     */
    public OperationReport removeLineManager(
            CommandSender actor,
            String lineName,
            UUID managerUuid,
            String managerDisplayName) {
        String actorLabel = actorName(actor);
        MetroLine line = registry.lineByName(lineName);
        if (line == null) {
            return failAndEmit(actor, actorLabel, LocalizedMessage.of("common.line-not-found", safeStr(lineName)));
        }
        if (managerUuid == null) {
            return failAndEmit(
                    actor,
                    actorLabel,
                    LocalizedMessage.of("command.trust.player-not-found", safeStr(managerDisplayName)));
        }
        String label = (managerDisplayName != null && !managerDisplayName.isEmpty())
                ? managerDisplayName
                : managerUuid.toString();
        if (!line.isManager(managerUuid)) {
            return failAndEmit(
                    actor,
                    actorLabel,
                    LocalizedMessage.of("command.trust.not-trusted", label, line.name()));
        }

        MutationResult<MetroLine> result = registry.planRemoveLineManager(line.id(), managerUuid);
        registry.commit(result);
        persistence.submit(result.delta());

        OperationReport report = OperationReport.success("command.trust.removed", label, line.name()).build();
        report.emit(messages, actor, actorLabel, false);
        return report;
    }

    /**
     * Transfers {@code lineName}'s creator to {@code newCreatorUuid} (or {@code null} for a
     * Server/public line) while keeping existing managers and admin permissions unchanged
     * (deduplicating only {@code newCreatorUuid} if they were previously listed as a manager),
     * persists the change, and logs the mutation.
     */
    public OperationReport transferLineCreator(
            CommandSender actor,
            String lineName,
            UUID newCreatorUuid,
            String newCreatorDisplayName) {
        String actorLabel = actorName(actor);
        MetroLine line = registry.lineByName(lineName);
        if (line == null) {
            return failAndEmit(actor, actorLabel, LocalizedMessage.of("common.line-not-found", safeStr(lineName)));
        }
        if (newCreatorUuid == null) {
            if (line.isServerLine()) {
                return failAndEmit(
                        actor,
                        actorLabel,
                        LocalizedMessage.of("command.owner.already-server", line.name()));
            }
            MutationResult<MetroLine> result = registry.planTransferLineCreator(line.id(), null);
            registry.commit(result);
            persistence.submit(result.delta());

            OperationReport report = OperationReport.success("command.owner.transferred-server", line.name()).build();
            report.emit(messages, actor, actorLabel, false);
            return report;
        }
        String label = (newCreatorDisplayName != null && !newCreatorDisplayName.isEmpty())
                ? newCreatorDisplayName
                : newCreatorUuid.toString();
        if (line.isCreator(newCreatorUuid)) {
            return failAndEmit(
                    actor,
                    actorLabel,
                    LocalizedMessage.of("command.owner.already-creator", label, line.name()));
        }

        MutationResult<MetroLine> result = registry.planTransferLineCreator(line.id(), newCreatorUuid);
        registry.commit(result);
        persistence.submit(result.delta());

        OperationReport report = OperationReport.success("command.owner.transferred", line.name(), label).build();
        report.emit(messages, actor, actorLabel, false);
        return report;
    }

    // -------------------------------------------------------------------------
    // Reconciliation delegation
    // -------------------------------------------------------------------------

    /**
     * Non-destructively reconciles one line (or all lines when {@code lineNameOrNull == null}).
     */
    public OperationReport updateLine(CommandSender actor, String lineNameOrNull, boolean verbose) {
        return reconcileService.updateLine(actor, lineNameOrNull, verbose);
    }

    /**
     * Explicitly reconciles positions touched by WorldEdit/explosions, removing destroyed records
     * and refreshing surviving signs.
     */
    public OperationReport reconcileDestroyedPositions(CommandSender actor, Set<BlockPos> positions) {
        return reconcileService.reconcileDestroyedPositions(actor, null, positions, false);
    }

    /**
     * Explicitly reconciles positions touched by WorldEdit/explosions attributed to
     * {@code actorName}.
     */
    public OperationReport reconcileDestroyedPositions(
            String actorName,
            Set<BlockPos> positions,
            boolean verbose) {
        return reconcileService.reconcileDestroyedPositions(null, actorName, positions, verbose);
    }

    /**
     * Fast O(1) chunk-load reconciliation via {@link MetroRegistry#positionsInChunk}.
     */
    public OperationReport reconcileChunk(UUID worldId, int chunkX, int chunkZ) {
        return reconcileService.reconcileChunk(worldId, chunkX, chunkZ);
    }

    // -------------------------------------------------------------------------
    // Internal helpers
    // -------------------------------------------------------------------------

    private SignRenderer.BatchResult refreshDeltaSigns(
            RegistryDelta delta,
            String actorLabel,
            boolean allowChunkLoad) {
        if (delta.signRefreshPlatforms().isEmpty() && delta.signRefreshRouters().isEmpty()) {
            return SignRenderer.BatchResult.EMPTY;
        }
        List<BlockPos> positions = new ArrayList<BlockPos>(
                delta.signRefreshPlatforms().size() + delta.signRefreshRouters().size());
        for (MetroPlatform p : delta.signRefreshPlatforms()) {
            positions.add(p.signPos());
        }
        for (MetroRouter r : delta.signRefreshRouters()) {
            positions.add(r.signPos());
        }
        return signRenderer.refreshPositions(positions, actorLabel, allowChunkLoad);
    }

    private void refreshSurvivingDelta(
            RegistryDelta delta,
            String actorLabel,
            boolean allowChunkLoad,
            OperationReport.Builder reportBuilder,
            List<LocalizedMessage> details) {
        for (MetroPlatform p : delta.signRefreshPlatforms()) {
            SignRenderer.RenderStatus status = signRenderer.renderPlatformSign(p, actorLabel, allowChunkLoad);
            applySinglePlatformRender(reportBuilder, status);
            recordSignStatusDetail(p.tag(), p.signPos(), status, false, details);
        }
        for (MetroRouter r : delta.signRefreshRouters()) {
            SignRenderer.RenderStatus status = signRenderer.renderRouterSign(r, actorLabel, allowChunkLoad);
            applySingleRouterRender(reportBuilder, status);
            recordSignStatusDetail(r.tag(), r.signPos(), status, false, details);
        }
    }

    private void clearRemovedEntities(
            List<MetroPlatform> removedPlatforms,
            List<MetroRouter> removedRouters,
            BlockPos skipPos,
            String actorLabel,
            boolean allowChunkLoad,
            OperationReport.Builder reportBuilder,
            List<LocalizedMessage> details) {
        for (MetroPlatform p : removedPlatforms) {
            if (skipPos != null && skipPos.equals(p.signPos())) {
                continue;
            }
            SignRenderer.RenderStatus status = signRenderer.clearSign(p.signPos(), actorLabel, allowChunkLoad);
            switch (status) {
                case UPDATED:
                    reportBuilder.addClearedSigns(1);
                    break;
                case SKIPPED_UNLOADED:
                    reportBuilder.addSkippedSigns(1);
                    break;
                case MISSING_SIGN:
                    reportBuilder.addMissingSigns(1);
                    break;
                default:
                    break;
            }
            recordSignStatusDetail(p.tag(), p.signPos(), status, true, details);
        }
        for (MetroRouter r : removedRouters) {
            if (skipPos != null && skipPos.equals(r.signPos())) {
                continue;
            }
            SignRenderer.RenderStatus status = signRenderer.clearSign(r.signPos(), actorLabel, allowChunkLoad);
            switch (status) {
                case UPDATED:
                    reportBuilder.addClearedRouters(1);
                    break;
                case SKIPPED_UNLOADED:
                    reportBuilder.addSkippedRouters(1);
                    break;
                case MISSING_SIGN:
                    reportBuilder.addMissingRouters(1);
                    break;
                default:
                    break;
            }
            recordSignStatusDetail(r.tag(), r.signPos(), status, true, details);
        }
    }

    private void recordSignStatusDetail(
            String label,
            BlockPos pos,
            SignRenderer.RenderStatus status,
            boolean isClear,
            List<LocalizedMessage> details) {
        String worldName = worlds.worldName(pos.worldId());
        switch (status) {
            case UPDATED:
                details.add(LocalizedMessage.of(
                        isClear ? "service.reconcile.detail-sign-cleared" : "service.reconcile.detail-sign-refreshed",
                        label,
                        worldName,
                        Integer.valueOf(pos.x()),
                        Integer.valueOf(pos.y()),
                        Integer.valueOf(pos.z())));
                break;
            case SKIPPED_UNLOADED:
                details.add(LocalizedMessage.of(
                        "service.reconcile.detail-sign-skipped",
                        label,
                        worldName,
                        Integer.valueOf(pos.x()),
                        Integer.valueOf(pos.y()),
                        Integer.valueOf(pos.z())));
                break;
            case MISSING_SIGN:
                details.add(LocalizedMessage.of(
                        "service.reconcile.detail-sign-missing",
                        label,
                        worldName,
                        Integer.valueOf(pos.x()),
                        Integer.valueOf(pos.y()),
                        Integer.valueOf(pos.z())));
                break;
            default:
                break;
        }
    }

    private static void applyBatchCounts(OperationReport.Builder builder, SignRenderer.BatchResult batch) {
        builder.addUpdatedSigns(batch.updatedSigns())
                .addSkippedSigns(batch.skippedSigns())
                .addMissingSigns(batch.missingSigns())
                .addUpdatedRouters(batch.updatedRouters())
                .addSkippedRouters(batch.skippedRouters())
                .addMissingRouters(batch.missingRouters());
    }

    private static void applySinglePlatformRender(
            OperationReport.Builder builder,
            SignRenderer.RenderStatus status) {
        switch (status) {
            case UPDATED:
                builder.addUpdatedSigns(1);
                break;
            case SKIPPED_UNLOADED:
                builder.addSkippedSigns(1);
                break;
            case MISSING_SIGN:
                builder.addMissingSigns(1);
                break;
            default:
                break;
        }
    }

    private static void applySingleRouterRender(
            OperationReport.Builder builder,
            SignRenderer.RenderStatus status) {
        switch (status) {
            case UPDATED:
                builder.addUpdatedRouters(1);
                break;
            case SKIPPED_UNLOADED:
                builder.addSkippedRouters(1);
                break;
            case MISSING_SIGN:
                builder.addMissingRouters(1);
                break;
            default:
                break;
        }
    }

    private OperationReport failAndEmit(CommandSender actor, String actorLabel, LocalizedMessage message) {
        OperationReport report = OperationReport.failure(message);
        report.emit(messages, actor, actorLabel, false);
        return report;
    }

    private LocalizedMessage translateException(MetroException e, String lineName, String stationName) {
        Object[] args = e.args();
        switch (e.code()) {
            case LINE_NAME_EMPTY:
            case LINE_NAME_TOO_LONG:
            case LINE_NAME_INVALID_CHAR:
                return LocalizedMessage.of("common.invalid-line-name", firstArgOr(args, lineName));
            case STATION_NAME_EMPTY:
            case STATION_NAME_TOO_LONG:
            case STATION_NAME_INVALID_CHAR:
                return LocalizedMessage.of("common.invalid-station-name", firstArgOr(args, stationName));
            case SPEED_NOT_FINITE:
            case SPEED_TOO_LOW:
            case SPEED_TOO_HIGH:
                return LocalizedMessage.of(
                        "common.invalid-speed",
                        firstArgOr(args, ""),
                        Double.valueOf(MetroLine.MIN_SPEED),
                        Double.valueOf(configSupplier.get().cart().maxSpeed()));
            case PLATFORM_CODE_INVALID:
                return LocalizedMessage.of("service.sign.invalid-platform-code", firstArgOr(args, ""));
            case RULE_MISSING_DIRECTION:
            case RULE_INVALID_DIRECTION:
            case RULE_INVALID_TARGET:
            case RULE_INVALID_RANGE:
            case RULE_OPEN_RANGE_NOT_LAST:
            case RULE_NUMBER_TOO_LARGE:
            case ROUTER_RULE_COUNT:
                return LocalizedMessage.of("service.sign.invalid-router-rule", firstArgOr(args, ""));
            case ROUTER_TAG_INVALID:
                return LocalizedMessage.of("common.invalid-router-tag", firstArgOr(args, ""));
            case ROUTER_FACING_INVALID:
                return LocalizedMessage.of("service.sign.invalid-router-facing");
            case LINE_NOT_FOUND:
                return LocalizedMessage.of("common.line-not-found", firstArgOr(args, lineName));
            case LINE_NAME_TAKEN:
                return LocalizedMessage.of("service.line.name-taken", firstArgOr(args, lineName));
            case STATION_NOT_FOUND:
                return LocalizedMessage.of("common.station-not-found", firstArgOr(args, stationName), safeStr(lineName));
            case STATION_NAME_TAKEN:
                return LocalizedMessage.of("service.station.name-taken", firstArgOr(args, stationName));
            case PLATFORM_TAG_INVALID:
                return LocalizedMessage.of("common.invalid-platform-tag", firstArgOr(args, ""));
            case PLATFORM_IS_LAST:
                return LocalizedMessage.of("command.remove.last-platform-refused", safeStr(lineName), safeStr(stationName));
            case SIGN_POSITION_TAKEN:
                return LocalizedMessage.of("service.sign.duplicate-position");
            case DESTINATION_NOT_CANDIDATE:
                return LocalizedMessage.of("runtime.platform.no-destination");
            case ARRIVAL_ONLY:
                return LocalizedMessage.of("runtime.platform.arrival-only", safeStr(stationName));
            default:
                return LocalizedMessage.of("service.sign.invalid-format");
        }
    }

    private String actorName(CommandSender actor) {
        if (actor != null) {
            String name = actor.getName();
            if (name != null && !name.isEmpty()) {
                return name;
            }
        }
        return configSupplier.get().integration().coreProtectActorName();
    }

    private static String firstArgOr(Object[] args, String fallback) {
        if (args != null && args.length > 0 && args[0] != null) {
            return String.valueOf(args[0]);
        }
        return safeStr(fallback);
    }

    private static String safeStr(String value) {
        return value == null ? "" : value;
    }

    private static int parseNonNegativeInt(String digits) {
        if (digits.isEmpty()) {
            return -1;
        }
        for (int i = 0; i < digits.length(); i++) {
            char c = digits.charAt(i);
            if (c < '0' || c > '9') {
                return -1;
            }
        }
        try {
            return Integer.parseInt(digits);
        } catch (NumberFormatException e) {
            return -1;
        }
    }
}
