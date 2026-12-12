package com.github.xaxys.metro.psd;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.UUID;
import java.util.function.LongSupplier;
import java.util.function.Supplier;
import java.util.logging.Level;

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

    private final ScreenDoor screenDoor;
    private final GateService gateService;
    private final SignalService signalService;
    private final PsdListener listener;
    private final MessageService messages;

    public PsdManager(
            MetroRegistry registry,
            MetroService metroService,
            CartService cartService,
            PersistenceExecutor persistence,
            CompatLayer compat,
            WorldLookup worlds,
            BlockDataParser blockDataParser,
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
                blockDataParser,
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
            BlockDataParser blockDataParser,
            SchedulerAdapter scheduler,
            Supplier<MetroConfig> configSupplier,
            MessageService messages,
            LongSupplier clockMillis,
            Supplier<UUID> idGenerator) {
        Objects.requireNonNull(registry, "registry");
        Objects.requireNonNull(metroService, "metroService");
        Objects.requireNonNull(cartService, "cartService");
        Objects.requireNonNull(persistence, "persistence");
        Objects.requireNonNull(signRenderer, "signRenderer");
        Objects.requireNonNull(signAccess, "signAccess");
        Objects.requireNonNull(blockCompat, "blockCompat");
        Objects.requireNonNull(soundCompat, "soundCompat");
        Objects.requireNonNull(worlds, "worlds");
        Objects.requireNonNull(blockDataParser, "blockDataParser");
        Objects.requireNonNull(scheduler, "scheduler");
        Objects.requireNonNull(configSupplier, "configSupplier");
        this.messages = Objects.requireNonNull(messages, "messages");

        PsdSignWriter signWriter = new PsdSignWriter(
                registry,
                worlds,
                signAccess,
                blockCompat,
                messages,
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
                blockDataParser,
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

        this.listener = new PsdListener(
                this,
                gateService,
                signalService,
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
            }
        }

        gateService.loadRecords(gates);
        signalService.loadRecords(signals);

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

    /** Returns {@code true} if {@code pos} is a registered {@code [Metro:gate]} or {@code [Metro:signal]} sign. */
    public boolean isPsdSignPosition(BlockPos pos) {
        if (pos == null) {
            return false;
        }
        return gateService.gateAt(pos) != null || signalService.signalAt(pos) != null;
    }

    /** Returns {@code true} if {@code pos} belongs to a currently open or pending-restore screen door. */
    public boolean isOpenDoorPosition(BlockPos pos) {
        return screenDoor.isOpenDoorPosition(pos);
    }

    /** Refreshes all loaded gate and signal signs (e.g. after {@code /metro reload} or {@code /metro update}). */
    public void refreshAllSigns(boolean allowChunkLoad) {
        gateService.refreshAllSigns(allowChunkLoad);
        signalService.refreshAllSigns(allowChunkLoad);
    }

    /** Handles chunk load: restores any pending crash-recovery door blocks and refreshes loaded PSD signs. */
    public void onChunkLoad(UUID worldId, int chunkX, int chunkZ) {
        screenDoor.restorePendingDoorsInChunk(worldId, chunkX, chunkZ);
        gateService.refreshSignsInChunk(worldId, chunkX, chunkZ);
        signalService.refreshSignsInChunk(worldId, chunkX, chunkZ);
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
        reconcileOrphans(false);
        gateService.refreshAllSigns(false);
    }

    @Override
    public void cancelTripsForStation(UUID stationId) {
        reconcileOrphans(false);
        gateService.refreshAllSigns(false);
    }

    @Override
    public void cancelTripsForPlatform(UUID platformId) {
        reconcileOrphans(false);
        gateService.refreshAllSigns(false);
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
            public void cancelTripsForStation(UUID stationId) {
                a.cancelTripsForStation(stationId);
                b.cancelTripsForStation(stationId);
            }

            @Override
            public void cancelTripsForPlatform(UUID platformId) {
                a.cancelTripsForPlatform(platformId);
                b.cancelTripsForPlatform(platformId);
            }
        };
    }
}
