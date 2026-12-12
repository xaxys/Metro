package com.github.xaxys.metro.service;

import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.UUID;
import java.util.function.Supplier;

import org.bukkit.World;
import org.bukkit.block.Block;
import org.bukkit.block.Sign;
import org.bukkit.command.CommandSender;

import com.github.xaxys.metro.compat.BlockCompat;
import com.github.xaxys.metro.config.MetroConfig;
import com.github.xaxys.metro.i18n.LocalizedMessage;
import com.github.xaxys.metro.i18n.MessageService;
import com.github.xaxys.metro.model.BlockPos;
import com.github.xaxys.metro.model.Direction;
import com.github.xaxys.metro.model.MetroLine;
import com.github.xaxys.metro.model.MetroPlatform;
import com.github.xaxys.metro.model.MetroRouter;
import com.github.xaxys.metro.model.MetroStation;
import com.github.xaxys.metro.state.MetroRegistry;
import com.github.xaxys.metro.state.MutationResult;
import com.github.xaxys.metro.storage.PersistenceExecutor;
import com.github.xaxys.metro.storage.StorageOp;

/**
 * Non-destructive line/chunk reconciliation and explicit destroyed-position sync (spec 4).
 *
 * <ul>
 *     <li>{@link #updateLine(CommandSender, String, boolean)} non-destructively checks every sign,
 *     rail, and unresolved {@code signFacing}, re-rendering valid signs and reporting missing ones
 *     without placing blocks or deleting records.</li>
 *     <li>{@link #reconcileChunk(UUID, int, int)} uses {@link MetroRegistry#positionsInChunk} for
 *     O(1) chunk-load reconciliation without ever loading neighbour chunks.</li>
 *     <li>{@link #reconcileDestroyedPositions(CommandSender, String, Set, boolean)} removes
 *     records whose sign blocks were destroyed externally (WorldEdit / explosions), shifts
 *     remaining indices and routers, auto-deletes empty lines, cancels affected trips, and
 *     refreshes surviving signs.</li>
 * </ul>
 */
public final class ReconcileService {

    private final MetroRegistry registry;
    private final PersistenceExecutor persistence;
    private final SignRenderer signRenderer;
    private final MessageService messages;
    private final BlockCompat blockCompat;
    private final WorldLookup worlds;
    private final Supplier<MetroConfig> configSupplier;
    private final Supplier<TripCancelHook> tripCancelHookSupplier;

    public ReconcileService(
            MetroRegistry registry,
            PersistenceExecutor persistence,
            SignRenderer signRenderer,
            MessageService messages,
            BlockCompat blockCompat,
            WorldLookup worlds,
            Supplier<MetroConfig> configSupplier,
            Supplier<TripCancelHook> tripCancelHookSupplier) {
        this.registry = Objects.requireNonNull(registry, "registry");
        this.persistence = Objects.requireNonNull(persistence, "persistence");
        this.signRenderer = Objects.requireNonNull(signRenderer, "signRenderer");
        this.messages = Objects.requireNonNull(messages, "messages");
        this.blockCompat = Objects.requireNonNull(blockCompat, "blockCompat");
        this.worlds = Objects.requireNonNull(worlds, "worlds");
        this.configSupplier = Objects.requireNonNull(configSupplier, "configSupplier");
        this.tripCancelHookSupplier = Objects.requireNonNull(tripCancelHookSupplier, "tripCancelHookSupplier");
    }

    /**
     * Non-destructively reconciles one line (when {@code lineNameOrNull} is non-null) or all lines
     * (when {@code null}). Admin commands permit synchronous chunk loading to verify and refresh
     * signs. Never creates blocks and never deletes records.
     */
    public OperationReport updateLine(CommandSender actor, String lineNameOrNull, boolean verbose) {
        String actorLabel = resolveActorName(actor, null);
        List<MetroLine> targetLines;
        MetroLine singleLine = null;
        if (lineNameOrNull != null) {
            singleLine = registry.lineByName(lineNameOrNull);
            if (singleLine == null) {
                OperationReport failure = OperationReport.failure("common.line-not-found", lineNameOrNull);
                failure.emit(messages, actor, actorLabel, verbose);
                return failure;
            }
            targetLines = Collections.singletonList(singleLine);
        } else {
            targetLines = registry.lines();
        }

        List<StorageOp> facingOps = new ArrayList<StorageOp>();
        List<LocalizedMessage> details = new ArrayList<LocalizedMessage>();
        int updatedSigns = 0;
        int skippedSigns = 0;
        int missingSigns = 0;
        int updatedRouters = 0;
        int skippedRouters = 0;
        int missingRouters = 0;

        for (MetroLine line : targetLines) {
            List<MetroStation> stations = registry.stations(line.id());
            for (MetroStation station : stations) {
                List<MetroPlatform> platforms = new ArrayList<MetroPlatform>(registry.platforms(station.id()));
                for (MetroPlatform platform : platforms) {
                    BlockPos signPos = platform.signPos();
                    String label = platformLabel(line, station, platform);
                    World world = worlds.getWorld(signPos.worldId());
                    if (world == null) {
                        skippedSigns++;
                        details.add(LocalizedMessage.of(
                                "service.reconcile.detail-world-unloaded",
                                label,
                                signPos.worldId().toString(),
                                Integer.valueOf(signPos.x()),
                                Integer.valueOf(signPos.y()),
                                Integer.valueOf(signPos.z())));
                        continue;
                    }
                    Block signBlock = world.getBlockAt(signPos.x(), signPos.y(), signPos.z());
                    if (!isSignBlock(signBlock)) {
                        missingSigns++;
                        details.add(LocalizedMessage.of(
                                "service.reconcile.detail-sign-missing",
                                label,
                                world.getName(),
                                Integer.valueOf(signPos.x()),
                                Integer.valueOf(signPos.y()),
                                Integer.valueOf(signPos.z())));
                        continue;
                    }

                    MetroPlatform current = platform;
                    if (current.signFacing() == null) {
                        Direction resolved = signRenderer.resolveSignFacing(signBlock);
                        if (resolved != null) {
                            MutationResult<MetroPlatform> facingRes = registry.planSetPlatformFacing(
                                    current.id(), resolved);
                            registry.commit(facingRes);
                            facingOps.addAll(StorageOp.fromDelta(facingRes.delta()));
                            current = facingRes.value();
                            details.add(LocalizedMessage.of(
                                    "service.reconcile.detail-facing-resolved",
                                    label,
                                    resolved.shortName(),
                                    world.getName(),
                                    Integer.valueOf(signPos.x()),
                                    Integer.valueOf(signPos.y()),
                                    Integer.valueOf(signPos.z())));
                        }
                    }

                    SignRenderer.RenderStatus status = signRenderer.renderPlatformSign(current, actorLabel, true);
                    if (status == SignRenderer.RenderStatus.UPDATED || status == SignRenderer.RenderStatus.UNCHANGED) {
                        updatedSigns++;
                        if (status == SignRenderer.RenderStatus.UPDATED) {
                            details.add(LocalizedMessage.of(
                                    "service.reconcile.detail-sign-refreshed",
                                    label,
                                    world.getName(),
                                    Integer.valueOf(signPos.x()),
                                    Integer.valueOf(signPos.y()),
                                    Integer.valueOf(signPos.z())));
                        }
                    } else if (status == SignRenderer.RenderStatus.MISSING_SIGN) {
                        missingSigns++;
                        details.add(LocalizedMessage.of(
                                "service.reconcile.detail-sign-missing",
                                label,
                                world.getName(),
                                Integer.valueOf(signPos.x()),
                                Integer.valueOf(signPos.y()),
                                Integer.valueOf(signPos.z())));
                    } else {
                        skippedSigns++;
                    }

                    BlockPos railPos = current.railPos();
                    Block railBlock = world.getBlockAt(railPos.x(), railPos.y(), railPos.z());
                    if (!blockCompat.isRail(railBlock)) {
                        details.add(LocalizedMessage.of(
                                "service.reconcile.detail-rail-missing",
                                label,
                                world.getName(),
                                Integer.valueOf(railPos.x()),
                                Integer.valueOf(railPos.y()),
                                Integer.valueOf(railPos.z())));
                    }
                }
            }

            List<MetroRouter> routers = new ArrayList<MetroRouter>(registry.routers(line.id()));
            for (MetroRouter router : routers) {
                BlockPos signPos = router.signPos();
                String label = routerLabel(line, router);
                World world = worlds.getWorld(signPos.worldId());
                if (world == null) {
                    skippedRouters++;
                    details.add(LocalizedMessage.of(
                            "service.reconcile.detail-world-unloaded",
                            label,
                            signPos.worldId().toString(),
                            Integer.valueOf(signPos.x()),
                            Integer.valueOf(signPos.y()),
                            Integer.valueOf(signPos.z())));
                    continue;
                }
                Block signBlock = world.getBlockAt(signPos.x(), signPos.y(), signPos.z());
                if (!isSignBlock(signBlock)) {
                    missingRouters++;
                    details.add(LocalizedMessage.of(
                            "service.reconcile.detail-sign-missing",
                            label,
                            world.getName(),
                            Integer.valueOf(signPos.x()),
                            Integer.valueOf(signPos.y()),
                            Integer.valueOf(signPos.z())));
                    continue;
                }

                SignRenderer.RenderStatus status = signRenderer.renderRouterSign(router, actorLabel, true);
                if (status == SignRenderer.RenderStatus.UPDATED || status == SignRenderer.RenderStatus.UNCHANGED) {
                    updatedRouters++;
                    if (status == SignRenderer.RenderStatus.UPDATED) {
                        details.add(LocalizedMessage.of(
                                "service.reconcile.detail-sign-refreshed",
                                label,
                                world.getName(),
                                Integer.valueOf(signPos.x()),
                                Integer.valueOf(signPos.y()),
                                Integer.valueOf(signPos.z())));
                    }
                } else if (status == SignRenderer.RenderStatus.MISSING_SIGN) {
                    missingRouters++;
                    details.add(LocalizedMessage.of(
                            "service.reconcile.detail-sign-missing",
                            label,
                            world.getName(),
                            Integer.valueOf(signPos.x()),
                            Integer.valueOf(signPos.y()),
                            Integer.valueOf(signPos.z())));
                } else {
                    skippedRouters++;
                }

                BlockPos railPos = router.targetRailPos();
                Block railBlock = world.getBlockAt(railPos.x(), railPos.y(), railPos.z());
                if (!blockCompat.isRail(railBlock)) {
                    details.add(LocalizedMessage.of(
                            "service.reconcile.detail-rail-missing",
                            label,
                            world.getName(),
                            Integer.valueOf(railPos.x()),
                            Integer.valueOf(railPos.y()),
                            Integer.valueOf(railPos.z())));
                }
            }
        }

        if (!facingOps.isEmpty()) {
            persistence.submit(facingOps);
        }

        int totalUpdated = updatedSigns + updatedRouters;
        int totalMissing = missingSigns + missingRouters;
        LocalizedMessage summary = singleLine != null
                ? LocalizedMessage.of(
                        "command.update.line-done",
                        singleLine.name(),
                        Integer.valueOf(totalUpdated),
                        Integer.valueOf(totalMissing))
                : LocalizedMessage.of(
                        "command.update.done",
                        Integer.valueOf(targetLines.size()),
                        Integer.valueOf(totalUpdated),
                        Integer.valueOf(totalMissing));

        OperationReport report = OperationReport.success(summary)
                .addDetails(details)
                .addUpdatedSigns(updatedSigns)
                .addSkippedSigns(skippedSigns)
                .addMissingSigns(missingSigns)
                .addUpdatedRouters(updatedRouters)
                .addSkippedRouters(skippedRouters)
                .addMissingRouters(missingRouters)
                .verbose(verbose)
                .build();
        report.emit(messages, actor, actorLabel, verbose);
        return report;
    }

    /**
     * Reconciles a set of externally modified positions (for example after a WorldEdit session or
     * explosion): valid signs still present are refreshed; destroyed signs have their records
     * removed, indices/routers shifted, empty lines auto-deleted, active trips cancelled, and
     * surviving signs refreshed without force-loading unloaded chunks.
     */
    public OperationReport reconcileDestroyedPositions(
            CommandSender actor,
            String explicitActorName,
            Set<BlockPos> positions,
            boolean verbose) {
        if (positions == null || positions.isEmpty()) {
            return OperationReport.empty();
        }
        String actorLabel = resolveActorName(actor, explicitActorName);
        Set<BlockPos> uniquePositions = new LinkedHashSet<BlockPos>(positions);

        List<StorageOp> facingOps = new ArrayList<StorageOp>();
        Map<UUID, BlockPos> destroyedPlatforms = new LinkedHashMap<UUID, BlockPos>();
        Map<UUID, BlockPos> destroyedRouters = new LinkedHashMap<UUID, BlockPos>();
        Set<UUID> skippedPlatformIds = new LinkedHashSet<UUID>();
        Set<UUID> skippedRouterIds = new LinkedHashSet<UUID>();
        Set<UUID> refreshPlatformIds = new LinkedHashSet<UUID>();
        Set<UUID> refreshRouterIds = new LinkedHashSet<UUID>();
        List<LocalizedMessage> details = new ArrayList<LocalizedMessage>();

        int updatedSigns = 0;
        int skippedSigns = 0;
        int missingSigns = 0;
        int clearedSigns = 0;
        int updatedRouters = 0;
        int skippedRouters = 0;
        int missingRouters = 0;
        int clearedRouters = 0;
        int touchedSignCount = 0;

        // Pass 1: inspect touched positions without rendering yet so surviving signs render once
        // with their final post-shift state and skipped unloaded signs are never double-counted.
        for (BlockPos pos : uniquePositions) {
            if (pos == null) {
                continue;
            }
            MetroPlatform platform = registry.platformAtSign(pos);
            if (platform != null) {
                touchedSignCount++;
                World world = worlds.getWorld(pos.worldId());
                if (world == null || !blockCompat.isChunkLoadedAt(world, pos.x(), pos.z())) {
                    if (skippedPlatformIds.add(platform.id())) {
                        skippedSigns++;
                        details.add(LocalizedMessage.of(
                                "service.reconcile.detail-sign-skipped",
                                platform.tag(),
                                worlds.worldName(pos.worldId()),
                                Integer.valueOf(pos.x()),
                                Integer.valueOf(pos.y()),
                                Integer.valueOf(pos.z())));
                    }
                    continue;
                }
                Block block = world.getBlockAt(pos.x(), pos.y(), pos.z());
                if (isSignBlock(block)) {
                    MetroPlatform current = platform;
                    if (current.signFacing() == null) {
                        Direction facing = signRenderer.resolveSignFacing(block);
                        if (facing != null) {
                            MutationResult<MetroPlatform> facingRes = registry.planSetPlatformFacing(
                                    current.id(), facing);
                            registry.commit(facingRes);
                            facingOps.addAll(StorageOp.fromDelta(facingRes.delta()));
                            current = facingRes.value();
                        }
                    }
                    refreshPlatformIds.add(current.id());
                } else {
                    destroyedPlatforms.put(platform.id(), pos);
                }
                continue;
            }

            MetroRouter router = registry.routerAtSign(pos);
            if (router != null) {
                touchedSignCount++;
                World world = worlds.getWorld(pos.worldId());
                if (world == null || !blockCompat.isChunkLoadedAt(world, pos.x(), pos.z())) {
                    if (skippedRouterIds.add(router.id())) {
                        skippedRouters++;
                        details.add(LocalizedMessage.of(
                                "service.reconcile.detail-sign-skipped",
                                router.tag(),
                                worlds.worldName(pos.worldId()),
                                Integer.valueOf(pos.x()),
                                Integer.valueOf(pos.y()),
                                Integer.valueOf(pos.z())));
                    }
                    continue;
                }
                Block block = world.getBlockAt(pos.x(), pos.y(), pos.z());
                if (isSignBlock(block)) {
                    refreshRouterIds.add(router.id());
                } else {
                    destroyedRouters.put(router.id(), pos);
                }
            }
        }

        if (touchedSignCount == 0) {
            return OperationReport.empty();
        }
        if (!facingOps.isEmpty()) {
            persistence.submit(facingOps);
        }

        Map<UUID, MetroRouter> cascadeRoutersToClear = new LinkedHashMap<UUID, MetroRouter>();
        Map<UUID, String> cascadeRouterLabels = new LinkedHashMap<UUID, String>();
        TripCancelHook tripHook = tripCancelHookSupplier.get();

        // Pass 2: remove destroyed routers and platforms (shifting surviving stations/routers)
        for (Map.Entry<UUID, BlockPos> entry : destroyedRouters.entrySet()) {
            UUID routerId = entry.getKey();
            MetroRouter router = registry.router(routerId);
            if (router == null) {
                continue;
            }
            MetroLine line = registry.line(router.lineId());
            String label = line != null ? routerLabel(line, router) : router.tag();
            MutationResult<MetroRouter> res = registry.planRemoveRouter(routerId);
            registry.commit(res);
            persistence.submit(res.delta());
            missingRouters++;
            BlockPos pos = entry.getValue();
            details.add(LocalizedMessage.of(
                    "service.reconcile.detail-sign-missing",
                    label,
                    worlds.worldName(pos.worldId()),
                    Integer.valueOf(pos.x()),
                    Integer.valueOf(pos.y()),
                    Integer.valueOf(pos.z())));
        }

        for (Map.Entry<UUID, BlockPos> entry : destroyedPlatforms.entrySet()) {
            UUID platformId = entry.getKey();
            MetroPlatform platform = registry.platform(platformId);
            if (platform == null) {
                continue;
            }
            MetroStation station = registry.station(platform.stationId());
            MetroLine line = station != null ? registry.line(station.lineId()) : null;
            String label = (line != null && station != null)
                    ? platformLabel(line, station, platform)
                    : platform.tag();

            MutationResult<MetroRegistry.PlatformRemoveOutcome> res = registry.planRemovePlatform(platformId, true);
            registry.commit(res);
            persistence.submit(res.delta());

            MetroRegistry.PlatformRemoveOutcome outcome = res.value();
            if (outcome.lineAutoDeleted()) {
                tripHook.cancelTripsForLine(outcome.line().id());
                for (MetroRouter cascadeRouter : outcome.cascadeRemovedRouters()) {
                    if (!destroyedRouters.containsKey(cascadeRouter.id())
                            && !skippedRouterIds.contains(cascadeRouter.id())) {
                        cascadeRoutersToClear.put(cascadeRouter.id(), cascadeRouter);
                        cascadeRouterLabels.put(cascadeRouter.id(), routerLabel(outcome.line(), cascadeRouter));
                    }
                }
            } else if (outcome.stationRemoved()) {
                tripHook.cancelTripsForStation(outcome.station().id());
            } else {
                tripHook.cancelTripsForPlatform(platformId);
            }

            for (MetroPlatform p : res.delta().signRefreshPlatforms()) {
                if (!skippedPlatformIds.contains(p.id())) {
                    refreshPlatformIds.add(p.id());
                }
            }
            for (MetroRouter r : res.delta().signRefreshRouters()) {
                if (!skippedRouterIds.contains(r.id())) {
                    refreshRouterIds.add(r.id());
                }
            }

            missingSigns++;
            BlockPos pos = entry.getValue();
            details.add(LocalizedMessage.of(
                    "service.reconcile.detail-sign-missing",
                    label,
                    worlds.worldName(pos.worldId()),
                    Integer.valueOf(pos.x()),
                    Integer.valueOf(pos.y()),
                    Integer.valueOf(pos.z())));
        }

        int removedMissingCount = missingSigns + missingRouters;

        // Pass 3: clear cascade-deleted router signs and refresh surviving signs once, recording details
        for (Map.Entry<UUID, MetroRouter> entry : cascadeRoutersToClear.entrySet()) {
            MetroRouter r = entry.getValue();
            String label = cascadeRouterLabels.get(entry.getKey());
            BlockPos pos = r.signPos();
            SignRenderer.RenderStatus status = signRenderer.clearSign(pos, actorLabel, false);
            if (status == SignRenderer.RenderStatus.UPDATED) {
                clearedRouters++;
                details.add(LocalizedMessage.of(
                        "service.reconcile.detail-sign-cleared",
                        label,
                        worlds.worldName(pos.worldId()),
                        Integer.valueOf(pos.x()),
                        Integer.valueOf(pos.y()),
                        Integer.valueOf(pos.z())));
            } else if (status == SignRenderer.RenderStatus.SKIPPED_UNLOADED) {
                skippedRouters++;
                details.add(LocalizedMessage.of(
                        "service.reconcile.detail-sign-skipped",
                        label,
                        worlds.worldName(pos.worldId()),
                        Integer.valueOf(pos.x()),
                        Integer.valueOf(pos.y()),
                        Integer.valueOf(pos.z())));
            } else if (status == SignRenderer.RenderStatus.MISSING_SIGN) {
                missingRouters++;
                details.add(LocalizedMessage.of(
                        "service.reconcile.detail-sign-missing",
                        label,
                        worlds.worldName(pos.worldId()),
                        Integer.valueOf(pos.x()),
                        Integer.valueOf(pos.y()),
                        Integer.valueOf(pos.z())));
            }
        }

        for (UUID pid : refreshPlatformIds) {
            MetroPlatform p = registry.platform(pid);
            if (p == null) {
                continue;
            }
            MetroStation st = registry.station(p.stationId());
            MetroLine ln = st != null ? registry.line(st.lineId()) : null;
            String label = (ln != null && st != null) ? platformLabel(ln, st, p) : p.tag();
            BlockPos pos = p.signPos();
            SignRenderer.RenderStatus status = signRenderer.renderPlatformSign(p, actorLabel, false);
            if (status == SignRenderer.RenderStatus.UPDATED) {
                updatedSigns++;
                details.add(LocalizedMessage.of(
                        "service.reconcile.detail-sign-refreshed",
                        label,
                        worlds.worldName(pos.worldId()),
                        Integer.valueOf(pos.x()),
                        Integer.valueOf(pos.y()),
                        Integer.valueOf(pos.z())));
            } else if (status == SignRenderer.RenderStatus.SKIPPED_UNLOADED) {
                skippedSigns++;
                details.add(LocalizedMessage.of(
                        "service.reconcile.detail-sign-skipped",
                        label,
                        worlds.worldName(pos.worldId()),
                        Integer.valueOf(pos.x()),
                        Integer.valueOf(pos.y()),
                        Integer.valueOf(pos.z())));
            } else if (status == SignRenderer.RenderStatus.MISSING_SIGN) {
                missingSigns++;
                details.add(LocalizedMessage.of(
                        "service.reconcile.detail-sign-missing",
                        label,
                        worlds.worldName(pos.worldId()),
                        Integer.valueOf(pos.x()),
                        Integer.valueOf(pos.y()),
                        Integer.valueOf(pos.z())));
            }
        }

        for (UUID rid : refreshRouterIds) {
            MetroRouter r = registry.router(rid);
            if (r == null) {
                continue;
            }
            MetroLine ln = registry.line(r.lineId());
            String label = ln != null ? routerLabel(ln, r) : r.tag();
            BlockPos pos = r.signPos();
            SignRenderer.RenderStatus status = signRenderer.renderRouterSign(r, actorLabel, false);
            if (status == SignRenderer.RenderStatus.UPDATED) {
                updatedRouters++;
                details.add(LocalizedMessage.of(
                        "service.reconcile.detail-sign-refreshed",
                        label,
                        worlds.worldName(pos.worldId()),
                        Integer.valueOf(pos.x()),
                        Integer.valueOf(pos.y()),
                        Integer.valueOf(pos.z())));
            } else if (status == SignRenderer.RenderStatus.SKIPPED_UNLOADED) {
                skippedRouters++;
                details.add(LocalizedMessage.of(
                        "service.reconcile.detail-sign-skipped",
                        label,
                        worlds.worldName(pos.worldId()),
                        Integer.valueOf(pos.x()),
                        Integer.valueOf(pos.y()),
                        Integer.valueOf(pos.z())));
            } else if (status == SignRenderer.RenderStatus.MISSING_SIGN) {
                missingRouters++;
                details.add(LocalizedMessage.of(
                        "service.reconcile.detail-sign-missing",
                        label,
                        worlds.worldName(pos.worldId()),
                        Integer.valueOf(pos.x()),
                        Integer.valueOf(pos.y()),
                        Integer.valueOf(pos.z())));
            }
        }

        int totalRefreshed = updatedSigns + updatedRouters;
        OperationReport report = OperationReport.success(
                        "service.reconcile.summary",
                        Integer.valueOf(touchedSignCount),
                        Integer.valueOf(totalRefreshed),
                        Integer.valueOf(removedMissingCount))
                .addDetails(details)
                .addUpdatedSigns(updatedSigns)
                .addClearedSigns(clearedSigns)
                .addSkippedSigns(skippedSigns)
                .addMissingSigns(missingSigns)
                .addUpdatedRouters(updatedRouters)
                .addClearedRouters(clearedRouters)
                .addSkippedRouters(skippedRouters)
                .addMissingRouters(missingRouters)
                .verbose(verbose)
                .build();
        report.emit(messages, actor, actorLabel, verbose);
        return report;
    }

    /**
     * Fast O(1) chunk-load reconciliation via {@link MetroRegistry#positionsInChunk}: lazily fixes
     * unresolved legacy {@code signFacing} values and refreshes signs/routers inside
     * {@code (chunkX, chunkZ)} without force-loading neighbour chunks. Non-destructive.
     */
    public OperationReport reconcileChunk(UUID worldId, int chunkX, int chunkZ) {
        Set<BlockPos> positions = registry.positionsInChunk(worldId, chunkX, chunkZ);
        if (positions.isEmpty()) {
            return OperationReport.empty();
        }
        World world = worlds.getWorld(worldId);
        if (world == null || !world.isChunkLoaded(chunkX, chunkZ)) {
            return OperationReport.empty();
        }

        String actorLabel = resolveActorName(null, null);
        List<StorageOp> facingOps = new ArrayList<StorageOp>();
        List<LocalizedMessage> details = new ArrayList<LocalizedMessage>();
        int facingFixed = 0;
        int updatedSigns = 0;
        int missingSigns = 0;
        int updatedRouters = 0;
        int missingRouters = 0;

        for (BlockPos pos : positions) {
            if (pos.chunkX() != chunkX || pos.chunkZ() != chunkZ) {
                continue;
            }
            MetroPlatform platform = registry.platformAtSign(pos);
            if (platform != null) {
                Block block = world.getBlockAt(pos.x(), pos.y(), pos.z());
                if (!isSignBlock(block)) {
                    missingSigns++;
                    details.add(LocalizedMessage.of(
                            "service.reconcile.detail-sign-missing",
                            platform.tag(),
                            world.getName(),
                            Integer.valueOf(pos.x()),
                            Integer.valueOf(pos.y()),
                            Integer.valueOf(pos.z())));
                    continue;
                }
                MetroPlatform current = platform;
                if (current.signFacing() == null) {
                    Direction facing = signRenderer.resolveSignFacing(block);
                    if (facing != null) {
                        MutationResult<MetroPlatform> facingRes = registry.planSetPlatformFacing(
                                current.id(), facing);
                        registry.commit(facingRes);
                        facingOps.addAll(StorageOp.fromDelta(facingRes.delta()));
                        current = facingRes.value();
                        facingFixed++;
                    }
                }
                SignRenderer.RenderStatus status = signRenderer.renderPlatformSign(current, actorLabel, false);
                if (status == SignRenderer.RenderStatus.UPDATED) {
                    updatedSigns++;
                } else if (status == SignRenderer.RenderStatus.MISSING_SIGN) {
                    missingSigns++;
                }
                continue;
            }

            MetroRouter router = registry.routerAtSign(pos);
            if (router != null) {
                Block block = world.getBlockAt(pos.x(), pos.y(), pos.z());
                if (!isSignBlock(block)) {
                    missingRouters++;
                    details.add(LocalizedMessage.of(
                            "service.reconcile.detail-sign-missing",
                            router.tag(),
                            world.getName(),
                            Integer.valueOf(pos.x()),
                            Integer.valueOf(pos.y()),
                            Integer.valueOf(pos.z())));
                    continue;
                }
                SignRenderer.RenderStatus status = signRenderer.renderRouterSign(router, actorLabel, false);
                if (status == SignRenderer.RenderStatus.UPDATED) {
                    updatedRouters++;
                } else if (status == SignRenderer.RenderStatus.MISSING_SIGN) {
                    missingRouters++;
                }
            }
        }

        if (!facingOps.isEmpty()) {
            persistence.submit(facingOps);
        }

        if (facingFixed == 0
                && updatedSigns == 0
                && updatedRouters == 0
                && missingSigns == 0
                && missingRouters == 0) {
            return OperationReport.empty();
        }

        OperationReport report = OperationReport.success(
                        "log.service.chunk-reconciled",
                        Integer.valueOf(chunkX),
                        Integer.valueOf(chunkZ),
                        world.getName(),
                        Integer.valueOf(updatedSigns + updatedRouters),
                        Integer.valueOf(facingFixed),
                        Integer.valueOf(missingSigns + missingRouters))
                .addDetails(details)
                .addUpdatedSigns(updatedSigns)
                .addMissingSigns(missingSigns)
                .addUpdatedRouters(updatedRouters)
                .addMissingRouters(missingRouters)
                .build();
        report.emit(messages, null, actorLabel, false);
        return report;
    }

    private boolean isSignBlock(Block block) {
        return blockCompat.isSign(block) && block.getState() instanceof Sign;
    }

    private String resolveActorName(CommandSender actor, String explicitActorName) {
        if (explicitActorName != null && !explicitActorName.isEmpty()) {
            return explicitActorName;
        }
        if (actor != null) {
            String name = actor.getName();
            if (name != null && !name.isEmpty()) {
                return name;
            }
        }
        return configSupplier.get().integration().coreProtectActorName();
    }

    private static String platformLabel(MetroLine line, MetroStation station, MetroPlatform platform) {
        return String.format("%1$s/%2$s/%3$s", line.name(), station.name(), platform.tag());
    }

    private static String routerLabel(MetroLine line, MetroRouter router) {
        return String.format("%1$s/%2$s", line.name(), router.tag());
    }
}
