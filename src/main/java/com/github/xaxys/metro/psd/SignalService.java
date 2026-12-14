package com.github.xaxys.metro.psd;

import java.util.ArrayList;
import java.util.Collection;
import java.util.Collections;
import java.util.HashMap;
import java.util.HashSet;
import java.util.Iterator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.function.Predicate;
import java.util.function.Supplier;

import org.bukkit.World;
import org.bukkit.block.Block;
import org.bukkit.block.BlockFace;
import org.bukkit.command.CommandSender;
import org.bukkit.entity.Player;

import com.github.xaxys.metro.compat.BlockCompat;
import com.github.xaxys.metro.config.MetroConfig;
import com.github.xaxys.metro.config.PsdConfig;
import com.github.xaxys.metro.i18n.LocalizedMessage;
import com.github.xaxys.metro.i18n.MessageService;
import com.github.xaxys.metro.i18n.WorldFormats;
import com.github.xaxys.metro.model.BlockPos;
import com.github.xaxys.metro.model.MetroLine;
import com.github.xaxys.metro.model.MetroPlatform;
import com.github.xaxys.metro.model.MetroStation;
import com.github.xaxys.metro.runtime.CartService;
import com.github.xaxys.metro.runtime.SchedulerAdapter;
import com.github.xaxys.metro.service.MetroService;
import com.github.xaxys.metro.service.OperationReport;
import com.github.xaxys.metro.service.SignRenderer;
import com.github.xaxys.metro.service.WorldLookup;
import com.github.xaxys.metro.state.MetroRegistry;
import com.github.xaxys.metro.storage.PersistenceExecutor;
import com.github.xaxys.metro.storage.StorageOp;

/**
 * Manages pure-redstone {@code [Metro:signal]} signs that toggle adjacent vanilla lever blocks and
 * simulate direct powering of their support block (lighting support/adjacent redstone lamps,
 * inverting attached redstone torches, powering adjacent redstone dust, and activating outgoing
 * repeaters via {@code BlockRedstoneEvent}) when a cart is waiting or stopped at the bound
 * platform (spec 8).
 */
public final class SignalService {

    private static final BlockFace[] SIX_FACES = {
        BlockFace.NORTH,
        BlockFace.SOUTH,
        BlockFace.EAST,
        BlockFace.WEST,
        BlockFace.UP,
        BlockFace.DOWN
    };

    private static final BlockFace[] HORIZONTAL_FACES = {
        BlockFace.NORTH,
        BlockFace.SOUTH,
        BlockFace.EAST,
        BlockFace.WEST
    };

    private static final int FORCED_POWER_ON = 15;
    private static final int FORCED_POWER_OFF = 0;

    private final MetroRegistry registry;
    private final MetroService metroService;
    private final CartService cartService;
    private final PersistenceExecutor persistence;
    private final SignRenderer signRenderer;
    private final PsdSignWriter signWriter;
    private final BlockCompat blockCompat;
    private final WorldLookup worlds;
    private final SchedulerAdapter scheduler;
    private final Supplier<MetroConfig> configSupplier;
    private final MessageService messages;
    private final Supplier<UUID> idGenerator;

    private volatile Predicate<BlockPos> extraPositionGuard = pos -> false;
    private volatile Runnable onPositionsChanged = new Runnable() {
        @Override
        public void run() {
        }
    };

    private final Map<BlockPos, SignalRecord> signalsByPos = new LinkedHashMap<BlockPos, SignalRecord>();
    private final Map<UUID, List<SignalRecord>> signalsByPlatform = new HashMap<UUID, List<SignalRecord>>();
    private final Set<UUID> poweredSignals = new HashSet<UUID>();
    private final Map<UUID, SchedulerAdapter.ScheduledHandle> pendingOffBySignal =
            new HashMap<UUID, SchedulerAdapter.ScheduledHandle>();
    private final Map<BlockPos, SignalRecord> pendingOrphanClears = new LinkedHashMap<BlockPos, SignalRecord>();
    private final Map<BlockPos, ForcedOutput> activeForcedByPos = new HashMap<BlockPos, ForcedOutput>();
    private final Map<UUID, Set<BlockPos>> forcedPositionsBySignal = new HashMap<UUID, Set<BlockPos>>();

    SignalService(
            MetroRegistry registry,
            MetroService metroService,
            CartService cartService,
            PersistenceExecutor persistence,
            SignRenderer signRenderer,
            PsdSignWriter signWriter,
            BlockCompat blockCompat,
            WorldLookup worlds,
            SchedulerAdapter scheduler,
            Supplier<MetroConfig> configSupplier,
            MessageService messages,
            Supplier<UUID> idGenerator) {
        this.registry = Objects.requireNonNull(registry, "registry");
        this.metroService = Objects.requireNonNull(metroService, "metroService");
        this.cartService = Objects.requireNonNull(cartService, "cartService");
        this.persistence = Objects.requireNonNull(persistence, "persistence");
        this.signRenderer = Objects.requireNonNull(signRenderer, "signRenderer");
        this.signWriter = Objects.requireNonNull(signWriter, "signWriter");
        this.blockCompat = Objects.requireNonNull(blockCompat, "blockCompat");
        this.worlds = Objects.requireNonNull(worlds, "worlds");
        this.scheduler = Objects.requireNonNull(scheduler, "scheduler");
        this.configSupplier = Objects.requireNonNull(configSupplier, "configSupplier");
        this.messages = Objects.requireNonNull(messages, "messages");
        this.idGenerator = Objects.requireNonNull(idGenerator, "idGenerator");
    }

    void setExtraPositionGuard(Predicate<BlockPos> guard) {
        this.extraPositionGuard = guard != null ? guard : pos -> false;
    }

    void setOnPositionsChanged(Runnable callback) {
        this.onPositionsChanged = callback != null ? callback : new Runnable() {
            @Override
            public void run() {
            }
        };
    }

    public Collection<SignalRecord> allSignals() {
        return Collections.unmodifiableCollection(signalsByPos.values());
    }

    /** Replaces in-memory signal records from persisted metadata entries. */
    void loadRecords(Collection<SignalRecord> records) {
        cancelAllPendingOff();
        signalsByPos.clear();
        signalsByPlatform.clear();
        poweredSignals.clear();
        pendingOrphanClears.clear();
        activeForcedByPos.clear();
        forcedPositionsBySignal.clear();
        if (records != null) {
            for (SignalRecord record : records) {
                if (record != null) {
                    indexRecord(record);
                }
            }
        }
        onPositionsChanged.run();
    }

    public SignalRecord signalAt(BlockPos pos) {
        return pos == null ? null : signalsByPos.get(pos);
    }

    public List<SignalRecord> signalsForPlatform(UUID platformId) {
        if (platformId == null) {
            return Collections.emptyList();
        }
        List<SignalRecord> list = signalsByPlatform.get(platformId);
        return list == null ? Collections.<SignalRecord>emptyList() : Collections.unmodifiableList(list);
    }

    public int signalCount() {
        return signalsByPos.size();
    }

    public boolean isPowered(UUID signalId) {
        return signalId != null && poweredSignals.contains(signalId);
    }

    /** Zero-allocation fast-path check for {@code BlockRedstoneEvent}. */
    public boolean hasActiveForcedOutputs() {
        return !activeForcedByPos.isEmpty();
    }

    /**
     * Returns the forced redstone current ({@code 15} for lit lamps/wires/repeaters, {@code 0} for
     * inverted torches) if {@code pos} is actively driven by a {@code [Metro:signal]}, or
     * {@code -1} if unmanaged.
     */
    public int forcedCurrentAt(BlockPos pos) {
        if (pos == null || activeForcedByPos.isEmpty()) {
            return -1;
        }
        ForcedOutput output = activeForcedByPos.get(pos);
        return output != null ? output.forcedCurrent : -1;
    }

    /**
     * Registers a new {@code [Metro:signal]} sign at {@code signBlock} bound to a nearby platform.
     */
    public RegisterResult registerSignal(CommandSender actor, Block signBlock, PsdSignParser.ParsedPsdSign parsed) {
        Objects.requireNonNull(signBlock, "signBlock");
        Objects.requireNonNull(parsed, "parsed");

        PsdConfig psd = currentPsdConfig();
        if (!psd.enabled()) {
            return RegisterResult.failure(LocalizedMessage.of("psd.disabled"));
        }

        World world = signBlock.getWorld();
        if (world == null) {
            return RegisterResult.failure(LocalizedMessage.of("service.sign.invalid-format"));
        }
        BlockPos signPos = new BlockPos(world.getUID(), signBlock.getX(), signBlock.getY(), signBlock.getZ());
        if (signalsByPos.containsKey(signPos)
                || extraPositionGuard.test(signPos)
                || registry.isMetroSignPosition(signPos)) {
            return RegisterResult.failure(LocalizedMessage.of("service.sign.duplicate-position"));
        }

        int radius = psd.signalSearchRadius();
        PsdSignWriter.PlatformResolution resolved = signWriter.resolveTargetPlatform(
                signPos, parsed, radius, metroService, "psd.signal");
        if (!resolved.isSuccess()) {
            return RegisterResult.failure(resolved.error());
        }
        MetroLine line = resolved.line();
        MetroStation station = resolved.station();
        MetroPlatform platform = resolved.platform();

        if (actor instanceof Player && !metroService.permissionService().canEditLine(actor, line)) {
            return RegisterResult.cancelledFailure(LocalizedMessage.of("service.line.not-owner", line.name()));
        }

        SignalRecord record = new SignalRecord(idGenerator.get(), platform.id(), signPos);
        pendingOrphanClears.remove(signPos);
        indexRecord(record);
        onPositionsChanged.run();
        persistence.submit(Collections.singletonList(StorageOp.putMeta(record.toMetaKey(), record.toMetaValue())));

        boolean initiallyPowered = cartService.hasWaitingCart(platform.id());
        if (initiallyPowered) {
            poweredSignals.add(record.id());
            applyLeverState(record, true, false);
        }

        String[] lines = renderSignalLines(line, station, platform, initiallyPowered);
        String badge = signWriter.formatPlatformBadge(platform);
        OperationReport.success("psd.signal.created", line.name(), station.name(), badge)
                .build()
                .emit(messages, actor, resolveActorName(actor), false);
        if (actor != null && resolved.otherCandidatesInRange() > 0) {
            messages.send(
                    actor,
                    "psd.other-platforms-hint",
                    Integer.valueOf(resolved.otherCandidatesInRange()),
                    Integer.valueOf(radius));
        }
        return RegisterResult.success(record, lines);
    }

    /** Removes the signal sign registered at {@code signPos}, unpowering its lever immediately. */
    public boolean removeSignalAt(CommandSender actor, BlockPos signPos, boolean clearSign, boolean allowChunkLoad) {
        if (signPos == null) {
            return false;
        }
        SignalRecord removed = unindexRecord(signPos);
        if (removed == null) {
            return false;
        }
        onPositionsChanged.run();
        cancelPendingOff(removed.id());
        poweredSignals.remove(removed.id());
        applyLeverState(removed, false, allowChunkLoad);
        persistence.submit(Collections.singletonList(StorageOp.deleteMeta(removed.toMetaKey())));

        if (clearSign) {
            String actorName = actor != null ? actor.getName() : null;
            signRenderer.clearSign(signPos, actorName, allowChunkLoad);
        }

        MetroPlatform plat = registry.platform(removed.platformId());
        MetroStation station = plat != null ? registry.station(plat.stationId()) : null;
        MetroLine line = station != null ? registry.line(station.lineId()) : null;
        OperationReport.success(
                "psd.signal.removed",
                line != null ? line.name() : "-",
                station != null ? station.name() : "-")
                .build()
                .emit(messages, actor, resolveActorName(actor), false);
        return true;
    }

    /** Powers all signals bound to {@code platformId} ON immediately (waiting or arrived cart). */
    public void activatePlatform(UUID platformId) {
        if (platformId == null || !currentPsdConfig().enabled()) {
            return;
        }
        List<SignalRecord> list = signalsByPlatform.get(platformId);
        if (list == null || list.isEmpty()) {
            return;
        }
        for (SignalRecord record : new ArrayList<SignalRecord>(list)) {
            cancelPendingOff(record.id());
            poweredSignals.add(record.id());
            applyLeverState(record, true, false);
            refreshSignalSign(record, false);
        }
    }

    /** Schedules unpowering all signals bound to {@code platformId} after {@code close-delay-ticks}. */
    public void scheduleDeactivatePlatform(UUID platformId) {
        if (platformId == null) {
            return;
        }
        List<SignalRecord> list = signalsByPlatform.get(platformId);
        if (list == null || list.isEmpty()) {
            return;
        }
        int delayTicks = currentPsdConfig().closeDelayTicks();
        for (final SignalRecord record : new ArrayList<SignalRecord>(list)) {
            cancelPendingOff(record.id());
            if (delayTicks <= 0 || !scheduler.isEnabled()) {
                deactivateSignalNow(record, false);
            } else {
                SchedulerAdapter.ScheduledHandle handle = scheduler.runLater(delayTicks, new Runnable() {
                    @Override
                    public void run() {
                        pendingOffBySignal.remove(record.id());
                        if (signalsByPos.containsKey(record.signPos())) {
                            deactivateSignalNow(record, false);
                        }
                    }
                });
                pendingOffBySignal.put(record.id(), handle);
            }
        }
    }

    /** Unpowers all currently powered signals immediately (called on {@code onDisable}). */
    public void shutdown() {
        cancelAllPendingOff();
        List<SignalRecord> snapshot = new ArrayList<SignalRecord>(signalsByPos.values());
        for (SignalRecord record : snapshot) {
            if (poweredSignals.remove(record.id())) {
                applyLeverState(record, false, false);
                refreshSignalSign(record, false);
            }
        }
        if (!activeForcedByPos.isEmpty()) {
            List<ForcedOutput> leftovers = new ArrayList<ForcedOutput>(activeForcedByPos.values());
            activeForcedByPos.clear();
            forcedPositionsBySignal.clear();
            for (ForcedOutput output : leftovers) {
                deactivateForcedOutput(output, false);
            }
        }
        poweredSignals.clear();
    }

    /**
     * Unregisters any signal whose bound platform no longer exists in {@link MetroRegistry},
     * unpowers its lever, deletes its storage metadata, and clears/unwaxes its sign.
     *
     * @return number of orphaned signals cleaned up
     */
    public int cleanupOrphans(boolean allowChunkLoad) {
        if (signalsByPos.isEmpty()) {
            return 0;
        }
        List<SignalRecord> orphans = new ArrayList<SignalRecord>();
        for (SignalRecord record : signalsByPos.values()) {
            if (registry.platform(record.platformId()) == null) {
                orphans.add(record);
            }
        }
        if (orphans.isEmpty()) {
            return 0;
        }
        List<StorageOp> deleteOps = new ArrayList<StorageOp>(orphans.size());
        for (SignalRecord orphan : orphans) {
            unindexRecord(orphan.signPos());
            cancelPendingOff(orphan.id());
            poweredSignals.remove(orphan.id());
            boolean leverUpdated = applyLeverState(orphan, false, allowChunkLoad);
            deleteOps.add(StorageOp.deleteMeta(orphan.toMetaKey()));
            SignRenderer.RenderStatus status = signRenderer.clearSign(orphan.signPos(), null, allowChunkLoad);
            if (!leverUpdated || status == SignRenderer.RenderStatus.SKIPPED_UNLOADED) {
                pendingOrphanClears.put(orphan.signPos(), orphan);
            }
        }
        onPositionsChanged.run();
        persistence.submit(deleteOps);
        return orphans.size();
    }

    /** Re-renders and synchronizes levers for all registered {@code [Metro:signal]} signs belonging to {@code lineId}. */
    public void refreshSignalsForLine(UUID lineId, boolean allowChunkLoad) {
        if (lineId == null || signalsByPos.isEmpty()) {
            return;
        }
        for (SignalRecord record : new ArrayList<SignalRecord>(signalsByPos.values())) {
            MetroPlatform platform = registry.platform(record.platformId());
            if (platform == null) {
                continue;
            }
            MetroStation station = registry.station(platform.stationId());
            if (station != null && lineId.equals(station.lineId())) {
                applyLeverState(record, poweredSignals.contains(record.id()), allowChunkLoad);
                refreshSignalSign(record, allowChunkLoad);
            }
        }
    }

    /** Re-renders all signal signs and synchronizes adjacent lever power states. */
    public void refreshAllSigns(boolean allowChunkLoad) {
        for (SignalRecord record : new ArrayList<SignalRecord>(signalsByPos.values())) {
            applyLeverState(record, poweredSignals.contains(record.id()), allowChunkLoad);
            refreshSignalSign(record, allowChunkLoad);
        }
    }

    /** Re-renders all signal signs, synchronizes lever power states, and clears deferred orphans in a newly loaded chunk. */
    public void refreshSignsInChunk(UUID worldId, int chunkX, int chunkZ) {
        if (worldId == null) {
            return;
        }
        if (!pendingOrphanClears.isEmpty()) {
            Iterator<Map.Entry<BlockPos, SignalRecord>> it = pendingOrphanClears.entrySet().iterator();
            while (it.hasNext()) {
                Map.Entry<BlockPos, SignalRecord> entry = it.next();
                BlockPos pos = entry.getKey();
                if (worldId.equals(pos.worldId()) && (pos.x() >> 4) == chunkX && (pos.z() >> 4) == chunkZ) {
                    if (signalsByPos.containsKey(pos)
                            || extraPositionGuard.test(pos)
                            || registry.isMetroSignPosition(pos)) {
                        it.remove();
                        continue;
                    }
                    boolean leverUpdated = applyLeverState(entry.getValue(), false, false);
                    SignRenderer.RenderStatus status = signRenderer.clearSign(pos, null, false);
                    if (leverUpdated && status != SignRenderer.RenderStatus.SKIPPED_UNLOADED) {
                        it.remove();
                    }
                }
            }
        }
        if (signalsByPos.isEmpty()) {
            return;
        }
        for (SignalRecord record : new ArrayList<SignalRecord>(signalsByPos.values())) {
            BlockPos pos = record.signPos();
            if (worldId.equals(pos.worldId()) && (pos.x() >> 4) == chunkX && (pos.z() >> 4) == chunkZ) {
                applyLeverState(record, poweredSignals.contains(record.id()), false);
                refreshSignalSign(record, false);
            }
        }
    }

    /** Formats the 4 front lines of a {@code [Metro:signal]} sign using fixed-English templates. */
    public String[] renderSignalLines(
            MetroLine line,
            MetroStation station,
            MetroPlatform platform,
            boolean powered) {
        String title = WorldFormats.signalTitle();
        String lineText = WorldFormats.signalLine(line.name());
        String stationText = WorldFormats.signalStation(station.name(), signWriter.formatPlatformBadge(platform));
        String stateText = WorldFormats.signalState(powered);
        return new String[] {title, lineText, stationText, stateText};
    }

    private void deactivateSignalNow(SignalRecord record, boolean allowChunkLoad) {
        poweredSignals.remove(record.id());
        applyLeverState(record, false, allowChunkLoad);
        refreshSignalSign(record, allowChunkLoad);
    }

    private void refreshSignalSign(SignalRecord record, boolean allowChunkLoad) {
        MetroPlatform platform = registry.platform(record.platformId());
        if (platform == null) {
            return;
        }
        MetroStation station = registry.station(platform.stationId());
        if (station == null) {
            return;
        }
        MetroLine line = registry.line(station.lineId());
        if (line == null) {
            return;
        }
        String[] lines = renderSignalLines(line, station, platform, poweredSignals.contains(record.id()));
        signWriter.writeSign(record.signPos(), lines, null, allowChunkLoad);
    }

    private boolean applyLeverState(SignalRecord record, boolean powered, boolean allowChunkLoad) {
        BlockPos pos = record.signPos();
        World world = worlds.getWorld(pos.worldId());
        if (world == null) {
            return false;
        }
        if (!allowChunkLoad && !blockCompat.isChunkLoadedAt(world, pos.x(), pos.z())) {
            return false;
        }
        Block signBlock = world.getBlockAt(pos.x(), pos.y(), pos.z());
        List<Block> levers = findAdjacentLevers(signBlock);
        Optional<Block> supportOpt = resolveSupportBlock(signBlock, blockCompat.isCeilingHangingSign(signBlock));

        if (powered) {
            // Register forced redstone overrides BEFORE firing physics updates so BlockRedstoneEvent
            // immediately preserves every simulated redstone component without flicker or reset.
            List<PendingActivation> activations = supportOpt.isPresent()
                    ? collectSimulatedOutputs(supportOpt.get())
                    : Collections.<PendingActivation>emptyList();
            boolean[] risingEdges = new boolean[activations.size()];
            for (int i = 0; i < activations.size(); i++) {
                risingEdges[i] = registerForcedOutput(record.id(), activations.get(i));
            }
            for (Block leverBlock : levers) {
                blockCompat.setLeverPowered(leverBlock, true);
            }
            for (int i = 0; i < activations.size(); i++) {
                activateOutputBlock(activations.get(i), risingEdges[i]);
            }
            return true;
        }

        // Unpower levers first so external-power checks on support/lamps see the updated state.
        for (Block leverBlock : levers) {
            blockCompat.setLeverPowered(leverBlock, false);
        }
        Set<BlockPos> released = releaseForcedOutputsForSignal(record.id(), allowChunkLoad);
        // Also reset any lamps/torches/wires/repeaters stuck from a previous crash when not in memory.
        if (supportOpt.isPresent()) {
            Block support = supportOpt.get();
            List<PendingActivation> discovered = collectSimulatedOutputs(support);
            for (PendingActivation item : discovered) {
                if (!released.contains(item.pos) && !activeForcedByPos.containsKey(item.pos)) {
                    deactivateDiscoveredOutput(item, support);
                }
            }
        }
        return true;
    }

    private Optional<Block> resolveSupportBlock(Block signBlock, boolean ceilingHanging) {
        if (signBlock == null) {
            return Optional.empty();
        }
        Optional<Block> supportOpt = blockCompat.getWallSignSupportBlock(signBlock);
        if (!supportOpt.isPresent() && ceilingHanging) {
            supportOpt = blockCompat.getRelativeIfLoaded(signBlock, BlockFace.UP);
        }
        return supportOpt;
    }

    private List<PendingActivation> collectSimulatedOutputs(Block support) {
        List<PendingActivation> out = new ArrayList<PendingActivation>();
        Set<BlockPos> seen = new HashSet<BlockPos>();
        UUID worldId = support.getWorld().getUID();
        BlockPos supportPos = new BlockPos(worldId, support.getX(), support.getY(), support.getZ());

        // 1. Support block itself if it is a directly activatable solid redstone block
        collectDirectComponent(support, supportPos, supportPos, out, seen);

        // 2. Redstone components on all 6 faces of the support block
        for (int i = 0; i < SIX_FACES.length; i++) {
            BlockFace face = SIX_FACES[i];
            Optional<Block> neighborOpt = blockCompat.getRelativeIfLoaded(support, face);
            if (!neighborOpt.isPresent()) {
                continue;
            }
            Block candidate = neighborOpt.get();
            BlockPos candPos = new BlockPos(worldId, candidate.getX(), candidate.getY(), candidate.getZ());
            if (collectDirectComponent(candidate, candPos, supportPos, out, seen)) {
                continue;
            }
            if (blockCompat.isRedstoneTorchAttachedTo(candidate, face)) {
                addActivation(out, seen, candPos, supportPos, candidate, OutputKind.TORCH, FORCED_POWER_OFF);
            } else if (blockCompat.isRedstoneWire(candidate)) {
                addActivation(out, seen, candPos, supportPos, candidate, OutputKind.WIRE, FORCED_POWER_ON);
            } else if (blockCompat.isActivableRedstoneRail(candidate)) {
                addActivation(out, seen, candPos, supportPos, candidate, OutputKind.REDSTONE_RAIL, FORCED_POWER_ON);
            } else if (blockCompat.isRedstoneOpenable(candidate)) {
                addActivation(out, seen, candPos, supportPos, candidate, OutputKind.OPENABLE, FORCED_POWER_ON);
                Optional<Block> partnerOpt = blockCompat.getDoorPartnerHalf(candidate);
                if (partnerOpt.isPresent()) {
                    Block partner = partnerOpt.get();
                    BlockPos partnerPos = new BlockPos(worldId, partner.getX(), partner.getY(), partner.getZ());
                    addActivation(out, seen, partnerPos, supportPos, partner, OutputKind.OPENABLE, FORCED_POWER_ON);
                }
            } else if (blockCompat.isBell(candidate)) {
                addActivation(out, seen, candPos, supportPos, candidate, OutputKind.BELL, FORCED_POWER_ON);
            }
        }

        // 3. Outgoing Repeaters and Comparators on horizontal faces pulling signal away from support
        for (int i = 0; i < HORIZONTAL_FACES.length; i++) {
            BlockFace face = HORIZONTAL_FACES[i];
            Optional<Block> neighborOpt = blockCompat.getRelativeIfLoaded(support, face);
            if (!neighborOpt.isPresent()) {
                continue;
            }
            Block candidate = neighborOpt.get();
            BlockPos candPos = new BlockPos(worldId, candidate.getX(), candidate.getY(), candidate.getZ());
            if (blockCompat.isRepeaterDrawingFrom(candidate, face)) {
                addActivation(out, seen, candPos, supportPos, candidate, OutputKind.REPEATER, FORCED_POWER_ON);
            } else if (blockCompat.isComparatorDrawingFrom(candidate, face)) {
                addActivation(out, seen, candPos, supportPos, candidate, OutputKind.COMPARATOR, FORCED_POWER_ON);
            }
        }
        return out;
    }

    private boolean collectDirectComponent(
            Block candidate,
            BlockPos candPos,
            BlockPos supportPos,
            List<PendingActivation> out,
            Set<BlockPos> seen) {
        if (blockCompat.isRedstoneLamp(candidate)) {
            addActivation(out, seen, candPos, supportPos, candidate, OutputKind.LAMP, FORCED_POWER_ON);
            return true;
        }
        if (blockCompat.isCopperBulb(candidate)) {
            addActivation(out, seen, candPos, supportPos, candidate, OutputKind.COPPER_BULB, FORCED_POWER_ON);
            return true;
        }
        if (blockCompat.isNoteBlock(candidate)) {
            addActivation(out, seen, candPos, supportPos, candidate, OutputKind.NOTE_BLOCK, FORCED_POWER_ON);
            return true;
        }
        if (blockCompat.isDispenserOrDropper(candidate)) {
            addActivation(out, seen, candPos, supportPos, candidate, OutputKind.DISPENSER_DROPPER, FORCED_POWER_ON);
            return true;
        }
        if (blockCompat.isHopper(candidate)) {
            addActivation(out, seen, candPos, supportPos, candidate, OutputKind.HOPPER, FORCED_POWER_ON);
            return true;
        }
        return false;
    }

    private static void addActivation(
            List<PendingActivation> out,
            Set<BlockPos> seen,
            BlockPos pos,
            BlockPos supportPos,
            Block block,
            OutputKind kind,
            int forcedCurrent) {
        if (seen.add(pos)) {
            out.add(new PendingActivation(pos, supportPos, block, kind, forcedCurrent));
        }
    }

    private boolean registerForcedOutput(UUID signalId, PendingActivation activation) {
        ForcedOutput existing = activeForcedByPos.get(activation.pos);
        boolean risingEdge = false;
        if (existing == null) {
            existing = new ForcedOutput(activation.pos, activation.supportPos, activation.kind, activation.forcedCurrent);
            activeForcedByPos.put(activation.pos, existing);
            risingEdge = true;
        }
        existing.signalIds.add(signalId);

        Set<BlockPos> bySignal = forcedPositionsBySignal.get(signalId);
        if (bySignal == null) {
            bySignal = new HashSet<BlockPos>();
            forcedPositionsBySignal.put(signalId, bySignal);
        }
        bySignal.add(activation.pos);
        return risingEdge;
    }

    private void activateOutputBlock(PendingActivation activation, boolean risingEdge) {
        switch (activation.kind) {
            case LAMP:
                blockCompat.setRedstoneLampLit(activation.block, true);
                break;
            case COPPER_BULB:
                blockCompat.setCopperBulbPowered(activation.block, true, risingEdge);
                break;
            case TORCH:
                blockCompat.setRedstoneTorchLit(activation.block, false);
                break;
            case WIRE:
                blockCompat.setRedstoneWirePower(activation.block, FORCED_POWER_ON);
                break;
            case REPEATER:
                blockCompat.setRepeaterPowered(activation.block, true);
                break;
            case COMPARATOR:
                blockCompat.setComparatorOutput(activation.block, true, FORCED_POWER_ON);
                break;
            case REDSTONE_RAIL:
                blockCompat.setActivableRedstoneRailPowered(activation.block, true);
                break;
            case OPENABLE:
                blockCompat.setRedstoneOpenablePowered(activation.block, true);
                break;
            case NOTE_BLOCK:
                blockCompat.setNoteBlockPowered(activation.block, true, risingEdge);
                break;
            case BELL:
                blockCompat.setBellPowered(activation.block, true, risingEdge);
                break;
            case DISPENSER_DROPPER:
                if (risingEdge) {
                    blockCompat.triggerDispenserOrDropper(activation.block);
                }
                break;
            case HOPPER:
                blockCompat.setHopperLocked(activation.block, true);
                break;
            default:
                break;
        }
    }

    private Set<BlockPos> releaseForcedOutputsForSignal(UUID signalId, boolean allowChunkLoad) {
        Set<BlockPos> tracked = forcedPositionsBySignal.remove(signalId);
        if (tracked == null || tracked.isEmpty()) {
            return Collections.emptySet();
        }
        Set<BlockPos> released = new HashSet<BlockPos>();
        for (BlockPos outputPos : tracked) {
            ForcedOutput entry = activeForcedByPos.get(outputPos);
            if (entry == null) {
                continue;
            }
            entry.signalIds.remove(signalId);
            if (entry.signalIds.isEmpty()) {
                activeForcedByPos.remove(outputPos);
                released.add(outputPos);
                deactivateForcedOutput(entry, allowChunkLoad);
            }
        }
        return released;
    }

    private void deactivateForcedOutput(ForcedOutput output, boolean allowChunkLoad) {
        World world = worlds.getWorld(output.pos.worldId());
        if (world == null) {
            return;
        }
        if (!allowChunkLoad && !blockCompat.isChunkLoadedAt(world, output.pos.x(), output.pos.z())) {
            return;
        }
        Block target = world.getBlockAt(output.pos.x(), output.pos.y(), output.pos.z());
        Block support = null;
        if (output.supportPos != null
                && (allowChunkLoad || blockCompat.isChunkLoadedAt(world, output.supportPos.x(), output.supportPos.z()))) {
            support = world.getBlockAt(output.supportPos.x(), output.supportPos.y(), output.supportPos.z());
        }
        applyDeactivation(output.kind, target, support);
    }

    private void deactivateDiscoveredOutput(PendingActivation item, Block support) {
        applyDeactivation(item.kind, item.block, support);
    }

    private void applyDeactivation(OutputKind kind, Block target, Block support) {
        if (target == null) {
            return;
        }
        boolean targetPoweredExternally = target.isBlockPowered() || target.isBlockIndirectlyPowered();
        boolean supportPoweredExternally = support != null
                && (support.isBlockPowered() || support.isBlockIndirectlyPowered());
        switch (kind) {
            case LAMP:
                if (!targetPoweredExternally) {
                    blockCompat.setRedstoneLampLit(target, false);
                }
                break;
            case COPPER_BULB:
                if (!targetPoweredExternally) {
                    blockCompat.setCopperBulbPowered(target, false, false);
                }
                break;
            case TORCH:
                if (!supportPoweredExternally) {
                    blockCompat.setRedstoneTorchLit(target, true);
                }
                break;
            case WIRE:
                if (!supportPoweredExternally) {
                    blockCompat.setRedstoneWirePower(target, FORCED_POWER_OFF);
                }
                break;
            case REPEATER:
                if (!supportPoweredExternally) {
                    blockCompat.setRepeaterPowered(target, false);
                }
                break;
            case COMPARATOR:
                if (!supportPoweredExternally) {
                    blockCompat.setComparatorOutput(target, false, FORCED_POWER_OFF);
                }
                break;
            case REDSTONE_RAIL:
                if (!targetPoweredExternally) {
                    blockCompat.setActivableRedstoneRailPowered(target, false);
                }
                break;
            case OPENABLE:
                if (!targetPoweredExternally) {
                    Optional<Block> partner = blockCompat.getDoorPartnerHalf(target);
                    boolean partnerPowered = partner.isPresent()
                            && (partner.get().isBlockPowered() || partner.get().isBlockIndirectlyPowered());
                    if (!partnerPowered) {
                        blockCompat.setRedstoneOpenablePowered(target, false);
                    }
                }
                break;
            case NOTE_BLOCK:
                if (!targetPoweredExternally) {
                    blockCompat.setNoteBlockPowered(target, false, false);
                }
                break;
            case BELL:
                if (!targetPoweredExternally) {
                    blockCompat.setBellPowered(target, false, false);
                }
                break;
            case HOPPER:
                if (!targetPoweredExternally) {
                    blockCompat.setHopperLocked(target, false);
                }
                break;
            case DISPENSER_DROPPER:
            default:
                break;
        }
    }

    private List<Block> findAdjacentLevers(Block signBlock) {
        return findAdjacentLevers(signBlock, blockCompat.isCeilingHangingSign(signBlock));
    }

    List<Block> findAdjacentLevers(Block signBlock, boolean ceilingHanging) {
        List<Block> levers = new ArrayList<Block>();
        Set<BlockPos> seen = new HashSet<BlockPos>();
        collectAdjacentLevers(signBlock, levers, seen);
        Optional<Block> supportOpt = blockCompat.getWallSignSupportBlock(signBlock);
        if (!supportOpt.isPresent() && ceilingHanging) {
            supportOpt = blockCompat.getRelativeIfLoaded(signBlock, BlockFace.UP);
        }
        if (supportOpt.isPresent()) {
            collectAdjacentLevers(supportOpt.get(), levers, seen);
        }
        return levers;
    }

    private void collectAdjacentLevers(Block origin, List<Block> out, Set<BlockPos> seen) {
        UUID worldId = origin.getWorld().getUID();
        for (int i = 0; i < SIX_FACES.length; i++) {
            Optional<Block> neighborOpt = blockCompat.getRelativeIfLoaded(origin, SIX_FACES[i]);
            if (!neighborOpt.isPresent()) {
                continue;
            }
            Block candidate = neighborOpt.get();
            if (!blockCompat.isLever(candidate)) {
                continue;
            }
            BlockPos pos = new BlockPos(worldId, candidate.getX(), candidate.getY(), candidate.getZ());
            if (seen.add(pos)) {
                out.add(candidate);
            }
        }
    }

    private void indexRecord(SignalRecord record) {
        signalsByPos.put(record.signPos(), record);
        List<SignalRecord> list = signalsByPlatform.get(record.platformId());
        if (list == null) {
            list = new ArrayList<SignalRecord>();
            signalsByPlatform.put(record.platformId(), list);
        }
        list.add(record);
    }

    private SignalRecord unindexRecord(BlockPos pos) {
        SignalRecord removed = signalsByPos.remove(pos);
        if (removed == null) {
            return null;
        }
        List<SignalRecord> list = signalsByPlatform.get(removed.platformId());
        if (list != null) {
            list.remove(removed);
            if (list.isEmpty()) {
                signalsByPlatform.remove(removed.platformId());
            }
        }
        return removed;
    }

    private void cancelPendingOff(UUID signalId) {
        SchedulerAdapter.ScheduledHandle handle = pendingOffBySignal.remove(signalId);
        if (handle != null) {
            handle.cancel();
        }
    }

    private void cancelAllPendingOff() {
        for (SchedulerAdapter.ScheduledHandle handle : pendingOffBySignal.values()) {
            handle.cancel();
        }
        pendingOffBySignal.clear();
    }

    private String resolveActorName(CommandSender actor) {
        if (actor != null) {
            String name = actor.getName();
            if (name != null && !name.isEmpty()) {
                return name;
            }
        }
        MetroConfig cfg = configSupplier.get();
        return cfg != null ? cfg.integration().coreProtectActorName() : "#metro";
    }

    private PsdConfig currentPsdConfig() {
        MetroConfig cfg = configSupplier.get();
        return cfg != null ? cfg.psd() : PsdConfig.defaults();
    }

    private enum OutputKind {
        LAMP,
        COPPER_BULB,
        TORCH,
        WIRE,
        REPEATER,
        COMPARATOR,
        REDSTONE_RAIL,
        OPENABLE,
        NOTE_BLOCK,
        BELL,
        DISPENSER_DROPPER,
        HOPPER
    }

    private static final class PendingActivation {
        final BlockPos pos;
        final BlockPos supportPos;
        final Block block;
        final OutputKind kind;
        final int forcedCurrent;

        PendingActivation(BlockPos pos, BlockPos supportPos, Block block, OutputKind kind, int forcedCurrent) {
            this.pos = pos;
            this.supportPos = supportPos;
            this.block = block;
            this.kind = kind;
            this.forcedCurrent = forcedCurrent;
        }
    }

    private static final class ForcedOutput {
        final BlockPos pos;
        final BlockPos supportPos;
        final OutputKind kind;
        final int forcedCurrent;
        final Set<UUID> signalIds = new HashSet<UUID>();

        ForcedOutput(BlockPos pos, BlockPos supportPos, OutputKind kind, int forcedCurrent) {
            this.pos = pos;
            this.supportPos = supportPos;
            this.kind = kind;
            this.forcedCurrent = forcedCurrent;
        }
    }

    public static final class RegisterResult {
        private final SignalRecord record;
        private final String[] renderedLines;
        private final LocalizedMessage error;
        private final boolean cancelEvent;

        private RegisterResult(
                SignalRecord record,
                String[] renderedLines,
                LocalizedMessage error,
                boolean cancelEvent) {
            this.record = record;
            this.renderedLines = renderedLines;
            this.error = error;
            this.cancelEvent = cancelEvent;
        }

        public static RegisterResult success(SignalRecord record, String[] renderedLines) {
            return new RegisterResult(record, renderedLines, null, false);
        }

        public static RegisterResult failure(LocalizedMessage error) {
            return new RegisterResult(null, null, error, false);
        }

        public static RegisterResult cancelledFailure(LocalizedMessage error) {
            return new RegisterResult(null, null, error, true);
        }

        public boolean isSuccess() {
            return record != null;
        }

        public boolean cancelEvent() {
            return cancelEvent;
        }

        public SignalRecord record() {
            return record;
        }

        public String[] renderedLines() {
            return renderedLines;
        }

        public LocalizedMessage error() {
            return error;
        }
    }
}
