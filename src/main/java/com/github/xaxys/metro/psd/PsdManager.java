package com.github.xaxys.metro.psd;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.function.LongSupplier;
import java.util.function.Supplier;
import java.util.logging.Level;

import org.bukkit.World;
import org.bukkit.block.Block;
import org.bukkit.block.BlockFace;

import com.github.xaxys.metro.compat.BlockCompat;
import com.github.xaxys.metro.compat.CompatLayer;
import com.github.xaxys.metro.compat.SignAccess;
import com.github.xaxys.metro.compat.SoundCompat;
import com.github.xaxys.metro.config.MetroConfig;
import com.github.xaxys.metro.i18n.MessageService;
import com.github.xaxys.metro.model.BlockPos;
import com.github.xaxys.metro.runtime.CartService;
import com.github.xaxys.metro.runtime.PlatformActivityListener;
import com.github.xaxys.metro.runtime.SchedulerAdapter;
import com.github.xaxys.metro.service.AuditGateway;
import com.github.xaxys.metro.service.MetroService;
import com.github.xaxys.metro.service.SignRenderer;
import com.github.xaxys.metro.service.TripCancelHook;
import com.github.xaxys.metro.service.WorldLookup;
import com.github.xaxys.metro.state.MetroRegistry;
import com.github.xaxys.metro.storage.PersistenceExecutor;
import com.github.xaxys.metro.storage.StorageSnapshot;

/**
 * Single facade coordinating Phase-2 platform screen doors ({@code [Metro:gate]}) and redstone
 * signals ({@code [Metro:signal]}) for clean {@code MetroPlugin} lifecycle wiring (spec 8).
 *
 * <p>Implements both {@link PlatformActivityListener} (to react to waiting, arriving, departing,
 * and cleared carts without ever triggering on passing express carts) and {@link TripCancelHook}
 * (to cascade-clean orphaned gates and signals when a bound line, station, or platform is removed).</p>
 */
public final class PsdManager implements PlatformActivityListener, TripCancelHook {

    private final MetroRegistry registry;
    private final BlockCompat blockCompat;
    private final WorldLookup worlds;
    private final ScreenDoor screenDoor;
    private final GateService gateService;
    private final SignalService signalService;
    private final DoorService doorService;
    private final PsdListener listener;
    private final MessageService messages;
    private final Map<BlockPos, BlockPos> cachedSupportBySignPos = new HashMap<BlockPos, BlockPos>();

    public PsdManager(
            MetroRegistry registry,
            MetroService metroService,
            CartService cartService,
            PersistenceExecutor persistence,
            CompatLayer compat,
            WorldLookup worlds,
            SchedulerAdapter scheduler,
            Supplier<MetroConfig> configSupplier,
            MessageService messages) {
        this(
                registry,
                metroService,
                cartService,
                persistence,
                metroService.signRenderer(),
                Objects.requireNonNull(compat, "compat").signAccess(),
                compat.blocks(),
                compat.sounds(),
                worlds,
                scheduler,
                configSupplier,
                messages,
                System::currentTimeMillis,
                UUID::randomUUID);
    }

    public PsdManager(
            MetroRegistry registry,
            MetroService metroService,
            CartService cartService,
            PersistenceExecutor persistence,
            SignRenderer signRenderer,
            SignAccess signAccess,
            BlockCompat blockCompat,
            SoundCompat soundCompat,
            WorldLookup worlds,
            SchedulerAdapter scheduler,
            Supplier<MetroConfig> configSupplier,
            MessageService messages,
            LongSupplier clockMillis,
            Supplier<UUID> idGenerator) {
        this.registry = Objects.requireNonNull(registry, "registry");
        Objects.requireNonNull(metroService, "metroService");
        Objects.requireNonNull(cartService, "cartService");
        Objects.requireNonNull(persistence, "persistence");
        Objects.requireNonNull(signRenderer, "signRenderer");
        Objects.requireNonNull(signAccess, "signAccess");
        this.blockCompat = Objects.requireNonNull(blockCompat, "blockCompat");
        Objects.requireNonNull(soundCompat, "soundCompat");
        this.worlds = Objects.requireNonNull(worlds, "worlds");
        Objects.requireNonNull(scheduler, "scheduler");
        Objects.requireNonNull(configSupplier, "configSupplier");
        this.messages = Objects.requireNonNull(messages, "messages");

        PsdSignWriter signWriter = new PsdSignWriter(
                registry,
                worlds,
                signAccess,
                blockCompat,
                configSupplier,
                new Supplier<AuditGateway>() {
                    @Override
                    public AuditGateway get() {
                        return metroService.auditGateway();
                    }
                });

        this.screenDoor = new ScreenDoor(
                persistence,
                blockCompat,
                soundCompat,
                worlds,
                scheduler,
                configSupplier,
                messages,
                clockMillis);

        this.gateService = new GateService(
                registry,
                metroService,
                cartService,
                screenDoor,
                persistence,
                signRenderer,
                signWriter,
                blockCompat,
                configSupplier,
                messages,
                idGenerator);

        this.signalService = new SignalService(
                registry,
                metroService,
                cartService,
                persistence,
                signRenderer,
                signWriter,
                blockCompat,
                worlds,
                scheduler,
                configSupplier,
                messages,
                idGenerator);

        this.doorService = new DoorService(
                registry,
                metroService,
                screenDoor,
                persistence,
                signRenderer,
                signWriter,
                blockCompat,
                configSupplier,
                messages,
                idGenerator);

        this.gateService.setExtraPositionGuard(
                pos -> this.signalService.signalAt(pos) != null || this.doorService.doorAt(pos) != null);
        this.signalService.setExtraPositionGuard(
                pos -> this.gateService.gateAt(pos) != null || this.doorService.doorAt(pos) != null);
        this.doorService.setExtraPositionGuard(
                pos -> this.gateService.gateAt(pos) != null || this.signalService.signalAt(pos) != null);
        Runnable syncSnapshot = new Runnable() {
            @Override
            public void run() {
                publishPsdSnapshot();
            }
        };
        this.gateService.setOnPositionsChanged(syncSnapshot);
        this.signalService.setOnPositionsChanged(syncSnapshot);
        this.doorService.setOnPositionsChanged(syncSnapshot);

        this.listener = new PsdListener(
                this,
                gateService,
                signalService,
                doorService,
                screenDoor,
                signWriter,
                metroService,
                registry,
                signAccess,
                blockCompat,
                configSupplier,
                messages,
                scheduler);
    }

    public ScreenDoor screenDoor() {
        return screenDoor;
    }

    public GateService gateService() {
        return gateService;
    }

    public SignalService signalService() {
        return signalService;
    }

    public DoorService doorService() {
        return doorService;
    }

    public PsdListener listener() {
        return listener;
    }

    /** Wires optional fare display text for {@code [Metro:gate]} signs. */
    public void setFareSummaryProvider(FareSummaryProvider provider) {
        gateService.setFareSummaryProvider(provider);
    }

    /**
     * Loads persisted gate/signal metadata from {@code snapshot}, cleans up any orphaned bindings,
     * and restores any unclosed screen doors left over from a previous server crash.
     */
    public void loadFromSnapshot(StorageSnapshot snapshot) {
        if (snapshot == null) {
            return;
        }
        List<GateRecord> gates = new ArrayList<GateRecord>();
        List<SignalRecord> signals = new ArrayList<SignalRecord>();
        List<DoorRecord> doors = new ArrayList<DoorRecord>();

        for (Map.Entry<String, String> entry : snapshot.meta().entrySet()) {
            String key = entry.getKey();
            String value = entry.getValue();
            if (key.startsWith(GateRecord.META_PREFIX)) {
                GateRecord gate = GateRecord.fromMeta(key, value);
                if (gate != null) {
                    gates.add(gate);
                }
            } else if (key.startsWith(SignalRecord.META_PREFIX)) {
                SignalRecord signal = SignalRecord.fromMeta(key, value);
                if (signal != null) {
                    signals.add(signal);
                }
            } else if (key.startsWith(DoorRecord.META_PREFIX)) {
                DoorRecord door = DoorRecord.fromMeta(key, value);
                if (door != null) {
                    doors.add(door);
                }
            }
        }

        gateService.loadRecords(gates);
        signalService.loadRecords(signals);
        doorService.loadRecords(doors);

        // Always restore crash-interrupted open doors even if psd.enabled was later toggled off.
        screenDoor.restorePersistedOpenDoors(snapshot.openDoors());

        reconcileOrphans(false);
        // Reset any signal levers/signs in loaded chunks left stuck ON before a crash.
        signalService.refreshAllSigns(false);
    }

    /** Immediately restores all open doors and unpowers all signals (safe for {@code onDisable}). */
    public void shutdown() {
        screenDoor.shutdown();
        signalService.shutdown();
    }

    /** Returns {@code true} if {@code pos} is a registered {@code [Metro:gate]}, {@code [Metro:signal]}, or {@code [Metro:door]} sign. */
    public boolean isPsdSignPosition(BlockPos pos) {
        if (pos == null) {
            return false;
        }
        return gateService.gateAt(pos) != null
                || signalService.signalAt(pos) != null
                || doorService.doorAt(pos) != null;
    }

    /** Returns {@code true} if {@code pos} belongs to a currently open or pending-restore screen door. */
    public boolean isOpenDoorPosition(BlockPos pos) {
        return screenDoor.isOpenDoorPosition(pos);
    }

    /** Refreshes all loaded gate, signal, and manual door signs (e.g. after {@code /metro reload} or {@code /metro update}). */
    public void refreshAllSigns(boolean allowChunkLoad) {
        gateService.refreshAllSigns(allowChunkLoad);
        signalService.refreshAllSigns(allowChunkLoad);
        doorService.refreshAllSigns(allowChunkLoad);
    }

    /** Handles chunk load: restores any pending crash-recovery door blocks and refreshes loaded PSD signs. */
    public void onChunkLoad(UUID worldId, int chunkX, int chunkZ) {
        screenDoor.restorePendingDoorsInChunk(worldId, chunkX, chunkZ);
        gateService.refreshSignsInChunk(worldId, chunkX, chunkZ);
        signalService.refreshSignsInChunk(worldId, chunkX, chunkZ);
        doorService.refreshSignsInChunk(worldId, chunkX, chunkZ);
        publishPsdSnapshot();
    }

    /**
     * Reconciles PSD signs touched by an external edit (such as WorldEdit/FAWE): any registered
     * gate, signal, or manual door sign in {@code touchedPositions} whose block in a loaded chunk
     * is no longer a sign is unregistered (closing active doors / unpowering levers).
     *
     * @return number of destroyed PSD signs removed
     */
    public int reconcileDestroyedPositions(Set<BlockPos> touchedPositions) {
        if (touchedPositions == null || touchedPositions.isEmpty()) {
            return 0;
        }
        int removed = 0;
        for (BlockPos pos : touchedPositions) {
            if (pos == null) {
                continue;
            }
            boolean isGate = gateService.gateAt(pos) != null;
            boolean isSignal = !isGate && signalService.signalAt(pos) != null;
            boolean isDoor = !isGate && !isSignal && doorService.doorAt(pos) != null;
            if (!isGate && !isSignal && !isDoor) {
                continue;
            }
            World world = worlds.getWorld(pos.worldId());
            if (world == null || !blockCompat.isChunkLoadedAt(world, pos.x(), pos.z())) {
                continue;
            }
            Block block = world.getBlockAt(pos.x(), pos.y(), pos.z());
            if (blockCompat.isSign(block)) {
                continue;
            }
            if (isGate) {
                if (gateService.removeGateAt(null, pos, false, false)) {
                    removed++;
                }
            } else if (isSignal) {
                if (signalService.removeSignalAt(null, pos, false, false)) {
                    removed++;
                }
            } else {
                if (doorService.removeDoorAt(null, pos, false, false)) {
                    removed++;
                }
            }
        }
        return removed;
    }

    /** Publishes current PSD sign and support-block positions into {@link MetroRegistry#asyncSnapshot()}. */
    public void publishPsdSnapshot() {
        Map<UUID, Set<Long>> signPositions = new HashMap<UUID, Set<Long>>();
        Map<UUID, Set<Long>> supportPositions = new HashMap<UUID, Set<Long>>();
        Set<BlockPos> liveSignPos = new HashSet<BlockPos>();

        for (GateRecord gate : gateService.allGates()) {
            recordPsdPosition(gate.signPos(), liveSignPos, signPositions, supportPositions);
        }
        for (SignalRecord signal : signalService.allSignals()) {
            recordPsdPosition(signal.signPos(), liveSignPos, signPositions, supportPositions);
        }
        for (DoorRecord door : doorService.allDoors()) {
            recordPsdPosition(door.signPos(), liveSignPos, signPositions, supportPositions);
        }
        cachedSupportBySignPos.keySet().retainAll(liveSignPos);
        registry.asyncSnapshot().publishExternalPositions(signPositions, supportPositions);
    }

    private void recordPsdPosition(
            BlockPos signPos,
            Set<BlockPos> liveSignPos,
            Map<UUID, Set<Long>> signPositions,
            Map<UUID, Set<Long>> supportPositions) {
        if (signPos == null) {
            return;
        }
        liveSignPos.add(signPos);
        addPacked(signPositions, signPos);
        BlockPos supportPos = resolveOrCachedSupportPos(signPos);
        if (supportPos != null) {
            addPacked(supportPositions, supportPos);
        }
    }

    private BlockPos resolveOrCachedSupportPos(BlockPos signPos) {
        World world = worlds.getWorld(signPos.worldId());
        if (world != null && blockCompat.isChunkLoadedAt(world, signPos.x(), signPos.z())) {
            Block signBlock = world.getBlockAt(signPos.x(), signPos.y(), signPos.z());
            Optional<Block> supportOpt = blockCompat.getWallSignSupportBlock(signBlock);
            if (!supportOpt.isPresent() && blockCompat.isCeilingHangingSign(signBlock)) {
                supportOpt = blockCompat.getRelativeIfLoaded(signBlock, BlockFace.UP);
            }
            if (supportOpt.isPresent()) {
                Block s = supportOpt.get();
                BlockPos resolved = new BlockPos(signPos.worldId(), s.getX(), s.getY(), s.getZ());
                cachedSupportBySignPos.put(signPos, resolved);
                return resolved;
            }
        }
        return cachedSupportBySignPos.get(signPos);
    }

    private static void addPacked(Map<UUID, Set<Long>> byWorld, BlockPos pos) {
        UUID worldId = pos.worldId();
        Set<Long> set = byWorld.get(worldId);
        if (set == null) {
            set = new HashSet<Long>();
            byWorld.put(worldId, set);
        }
        set.add(Long.valueOf(pos.packed()));
    }

    /**
     * Unregisters any gates and signals whose bound platform has been removed, closing open doors,
     * unpowering levers, deleting metadata, and clearing their signs.
     *
     * @return total number of orphaned gates and signals removed
     */
    public int reconcileOrphans(boolean allowChunkLoad) {
        int cleanedGates = gateService.cleanupOrphans(allowChunkLoad);
        int cleanedSignals = signalService.cleanupOrphans(allowChunkLoad);
        if (cleanedGates > 0 || cleanedSignals > 0) {
            messages.log(
                    Level.INFO,
                    "psd.orphans-cleaned",
                    Integer.valueOf(cleanedGates),
                    Integer.valueOf(cleanedSignals));
        }
        return cleanedGates + cleanedSignals;
    }

    // -------------------------------------------------------------------------
    // PlatformActivityListener
    // -------------------------------------------------------------------------

    @Override
    public void onCartWaiting(UUID platformId) {
        gateService.openDoorsForPlatform(platformId);
        signalService.activatePlatform(platformId);
    }

    @Override
    public void onCartArrived(UUID platformId) {
        gateService.openDoorsForPlatform(platformId);
        signalService.activatePlatform(platformId);
    }

    @Override
    public void onCartDeparted(UUID platformId) {
        gateService.scheduleCloseDoorsForPlatform(platformId);
        signalService.scheduleDeactivatePlatform(platformId);
    }

    @Override
    public void onCartCleared(UUID platformId) {
        gateService.scheduleCloseDoorsForPlatform(platformId);
        signalService.scheduleDeactivatePlatform(platformId);
    }

    // -------------------------------------------------------------------------
    // TripCancelHook (cascade cleanup when a line, station, or platform is removed)
    // -------------------------------------------------------------------------

    @Override
    public void cancelTripsForLine(UUID lineId) {
        cancelTripsForLine(lineId, false);
    }

    @Override
    public void cancelTripsForLine(UUID lineId, boolean allowChunkLoad) {
        reconcileOrphans(allowChunkLoad);
        gateService.refreshAllSigns(allowChunkLoad);
    }

    @Override
    public void cancelTripsForStation(UUID stationId) {
        cancelTripsForStation(stationId, false);
    }

    @Override
    public void cancelTripsForStation(UUID stationId, boolean allowChunkLoad) {
        reconcileOrphans(allowChunkLoad);
        gateService.refreshAllSigns(allowChunkLoad);
    }

    @Override
    public void cancelTripsForPlatform(UUID platformId) {
        cancelTripsForPlatform(platformId, false);
    }

    @Override
    public void cancelTripsForPlatform(UUID platformId, boolean allowChunkLoad) {
        reconcileOrphans(allowChunkLoad);
        gateService.refreshAllSigns(allowChunkLoad);
    }

    /**
     * Composes two {@link TripCancelHook} instances (for example {@link CartService} and
     * {@link PsdManager}) so domain removals notify both cleanly.
     */
    public static TripCancelHook composeCancelHooks(final TripCancelHook first, final TripCancelHook second) {
        final TripCancelHook a = first == null ? TripCancelHook.NOOP : first;
        final TripCancelHook b = second == null ? TripCancelHook.NOOP : second;
        return new TripCancelHook() {
            @Override
            public void cancelTripsForLine(UUID lineId) {
                a.cancelTripsForLine(lineId);
                b.cancelTripsForLine(lineId);
            }

            @Override
            public void cancelTripsForLine(UUID lineId, boolean allowChunkLoad) {
                a.cancelTripsForLine(lineId, allowChunkLoad);
                b.cancelTripsForLine(lineId, allowChunkLoad);
            }

            @Override
            public void cancelTripsForStation(UUID stationId) {
                a.cancelTripsForStation(stationId);
                b.cancelTripsForStation(stationId);
            }

            @Override
            public void cancelTripsForStation(UUID stationId, boolean allowChunkLoad) {
                a.cancelTripsForStation(stationId, allowChunkLoad);
                b.cancelTripsForStation(stationId, allowChunkLoad);
            }

            @Override
            public void cancelTripsForPlatform(UUID platformId) {
                a.cancelTripsForPlatform(platformId);
                b.cancelTripsForPlatform(platformId);
            }

            @Override
            public void cancelTripsForPlatform(UUID platformId, boolean allowChunkLoad) {
                a.cancelTripsForPlatform(platformId, allowChunkLoad);
                b.cancelTripsForPlatform(platformId, allowChunkLoad);
            }
        };
    }
}
