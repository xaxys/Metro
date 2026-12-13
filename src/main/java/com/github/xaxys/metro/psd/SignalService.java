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

import org.bukkit.Material;
import org.bukkit.World;
import org.bukkit.block.Block;
import org.bukkit.block.BlockFace;
import org.bukkit.block.BlockState;
import org.bukkit.block.data.BlockData;
import org.bukkit.block.data.Directional;
import org.bukkit.block.data.Powerable;
import org.bukkit.block.data.type.Switch;
import org.bukkit.command.CommandSender;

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
 * Manages pure-redstone {@code [Metro:signal]} signs that toggle adjacent vanilla {@link Material#LEVER}
 * blocks via Bukkit's native {@link Powerable} API when a cart is waiting at or stopped at the
 * bound platform (spec 8).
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

        MetroLine line = registry.lineByName(parsed.lineName());
        if (line == null) {
            return RegisterResult.failure(LocalizedMessage.of("common.line-not-found", parsed.lineName()));
        }
        MetroStation station = metroService.resolveStation(line.id(), parsed.stationSelector());
        if (station == null) {
            return RegisterResult.failure(
                    LocalizedMessage.of("common.station-not-found", parsed.stationSelector(), line.name()));
        }

        int radius = psd.signalSearchRadius();
        MetroPlatform platform = signWriter.resolveBoundPlatform(station, signPos, parsed, radius);
        if (platform == null) {
            return RegisterResult.failure(LocalizedMessage.of(
                    "psd.signal.no-platform", line.name(), station.name(), Integer.valueOf(radius)));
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
        for (Block leverBlock : levers) {
            BlockData data = leverBlock.getBlockData();
            if (data instanceof Powerable) {
                Powerable powerable = (Powerable) data;
                if (powerable.isPowered() != powered) {
                    powerable.setPowered(powered);
                    leverBlock.setBlockData(powerable, true);
                    notifyLeverSupportBlock(leverBlock, data);
                }
            }
        }
        return true;
    }

    /**
     * Triggers a neighbor redstone/physics update on the solid block a lever is mounted onto,
     * since Spigot's {@code leverBlock.setBlockData(powerable, true)} only notifies direct
     * neighbors of the lever and misses redstone behind the wall.
     */
    private void notifyLeverSupportBlock(Block leverBlock, BlockData leverData) {
        BlockFace supportFace = resolveLeverSupportFace(leverData);
        if (supportFace == null) {
            return;
        }
        Optional<Block> supportOpt = blockCompat.getRelativeIfLoaded(leverBlock, supportFace);
        if (!supportOpt.isPresent()) {
            return;
        }
        Block support = supportOpt.get();
        if (support.getType() == Material.AIR) {
            return;
        }
        BlockState state = support.getState();
        if (state != null) {
            state.update(true, true);
        }
        BlockData supportData = support.getBlockData();
        if (supportData != null) {
            support.setBlockData(supportData, true);
        }
    }

    private static BlockFace resolveLeverSupportFace(BlockData data) {
        if (data instanceof Switch) {
            Switch sw = (Switch) data;
            Switch.Face face = sw.getFace();
            if (face == Switch.Face.FLOOR) {
                return BlockFace.DOWN;
            }
            if (face == Switch.Face.CEILING) {
                return BlockFace.UP;
            }
            if (face == Switch.Face.WALL) {
                BlockFace facing = sw.getFacing();
                return facing != null ? facing.getOppositeFace() : null;
            }
        }
        if (data instanceof Directional) {
            BlockFace facing = ((Directional) data).getFacing();
            return facing != null ? facing.getOppositeFace() : null;
        }
        return null;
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
            if (candidate.getType() != Material.LEVER) {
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

    public static final class RegisterResult {
        private final SignalRecord record;
        private final String[] renderedLines;
        private final LocalizedMessage error;

        private RegisterResult(SignalRecord record, String[] renderedLines, LocalizedMessage error) {
            this.record = record;
            this.renderedLines = renderedLines;
            this.error = error;
        }

        public static RegisterResult success(SignalRecord record, String[] renderedLines) {
            return new RegisterResult(record, renderedLines, null);
        }

        public static RegisterResult failure(LocalizedMessage error) {
            return new RegisterResult(null, null, error);
        }

        public boolean isSuccess() {
            return record != null;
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
