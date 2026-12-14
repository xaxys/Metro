package com.github.xaxys.metro.psd;

import java.util.ArrayList;
import java.util.Collection;
import java.util.Collections;
import java.util.HashMap;
import java.util.Iterator;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.UUID;
import java.util.function.Predicate;
import java.util.function.Supplier;

import org.bukkit.Material;
import org.bukkit.World;
import org.bukkit.block.Block;
import org.bukkit.command.CommandSender;
import org.bukkit.entity.Player;
import org.bukkit.inventory.ItemStack;

import com.github.xaxys.metro.compat.BlockCompat;
import com.github.xaxys.metro.config.MetroConfig;
import com.github.xaxys.metro.config.PsdConfig;
import com.github.xaxys.metro.i18n.LocalizedMessage;
import com.github.xaxys.metro.i18n.MessageService;
import com.github.xaxys.metro.i18n.WorldFormats;
import com.github.xaxys.metro.model.BlockPos;
import com.github.xaxys.metro.model.DestinationPlanner;
import com.github.xaxys.metro.model.MetroLine;
import com.github.xaxys.metro.model.MetroPlatform;
import com.github.xaxys.metro.model.MetroStation;
import com.github.xaxys.metro.runtime.CartService;
import com.github.xaxys.metro.service.MetroService;
import com.github.xaxys.metro.service.OperationReport;
import com.github.xaxys.metro.service.ProtectionGateway;
import com.github.xaxys.metro.service.SignRenderer;
import com.github.xaxys.metro.state.MetroRegistry;
import com.github.xaxys.metro.storage.PersistenceExecutor;
import com.github.xaxys.metro.storage.StorageOp;

/**
 * Manages platform-side {@code [Metro:gate]} signs: binding to nearby {@code [Metro]} platforms,
 * mirroring destination selection with optional fare display, remote cart spawning, and triggering
 * sliding glass {@link ScreenDoor} animations (spec 8).
 */
public final class GateService {

    private final MetroRegistry registry;
    private final MetroService metroService;
    private final CartService cartService;
    private final ScreenDoor screenDoor;
    private final PersistenceExecutor persistence;
    private final SignRenderer signRenderer;
    private final PsdSignWriter signWriter;
    private final BlockCompat blockCompat;
    private final Supplier<MetroConfig> configSupplier;
    private final MessageService messages;
    private final Supplier<UUID> idGenerator;

    private volatile FareSummaryProvider fareSummaryProvider = FareSummaryProvider.NONE;
    private volatile Predicate<BlockPos> extraPositionGuard = pos -> false;
    private volatile Runnable onPositionsChanged = new Runnable() {
        @Override
        public void run() {
        }
    };

    private final Map<BlockPos, GateRecord> gatesByPos = new LinkedHashMap<BlockPos, GateRecord>();
    private final Map<UUID, List<GateRecord>> gatesByPlatform = new HashMap<UUID, List<GateRecord>>();
    private final Set<BlockPos> pendingOrphanSignClears = new LinkedHashSet<BlockPos>();

    GateService(
            MetroRegistry registry,
            MetroService metroService,
            CartService cartService,
            ScreenDoor screenDoor,
            PersistenceExecutor persistence,
            SignRenderer signRenderer,
            PsdSignWriter signWriter,
            BlockCompat blockCompat,
            Supplier<MetroConfig> configSupplier,
            MessageService messages,
            Supplier<UUID> idGenerator) {
        this.registry = Objects.requireNonNull(registry, "registry");
        this.metroService = Objects.requireNonNull(metroService, "metroService");
        this.cartService = Objects.requireNonNull(cartService, "cartService");
        this.screenDoor = Objects.requireNonNull(screenDoor, "screenDoor");
        this.persistence = Objects.requireNonNull(persistence, "persistence");
        this.signRenderer = Objects.requireNonNull(signRenderer, "signRenderer");
        this.signWriter = Objects.requireNonNull(signWriter, "signWriter");
        this.blockCompat = Objects.requireNonNull(blockCompat, "blockCompat");
        this.configSupplier = Objects.requireNonNull(configSupplier, "configSupplier");
        this.messages = Objects.requireNonNull(messages, "messages");
        this.idGenerator = Objects.requireNonNull(idGenerator, "idGenerator");
    }

    public void setFareSummaryProvider(FareSummaryProvider provider) {
        this.fareSummaryProvider = provider == null ? FareSummaryProvider.NONE : provider;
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

    public Collection<GateRecord> allGates() {
        return Collections.unmodifiableCollection(gatesByPos.values());
    }

    void loadRecords(Collection<GateRecord> records) {
        gatesByPos.clear();
        gatesByPlatform.clear();
        pendingOrphanSignClears.clear();
        if (records != null) {
            for (GateRecord record : records) {
                if (record != null) {
                    indexRecord(record);
                }
            }
        }
        onPositionsChanged.run();
    }

    public GateRecord gateAt(BlockPos pos) {
        return pos == null ? null : gatesByPos.get(pos);
    }

    public List<GateRecord> gatesForPlatform(UUID platformId) {
        if (platformId == null) {
            return Collections.emptyList();
        }
        List<GateRecord> list = gatesByPlatform.get(platformId);
        return list == null ? Collections.<GateRecord>emptyList() : Collections.unmodifiableList(list);
    }

    public boolean hasGatesForPlatform(UUID platformId) {
        if (platformId == null) {
            return false;
        }
        List<GateRecord> list = gatesByPlatform.get(platformId);
        return list != null && !list.isEmpty();
    }

    public int gateCount() {
        return gatesByPos.size();
    }

    /**
     * Registers a new {@code [Metro:gate]} sign at {@code signBlock}, validating platform proximity
     * and checking that any adjacent connected glass panel does not exceed {@code max-door-blocks}.
     */
    public RegisterResult registerGate(CommandSender actor, Block signBlock, PsdSignParser.ParsedPsdSign parsed) {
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
        if (gatesByPos.containsKey(signPos)
                || extraPositionGuard.test(signPos)
                || registry.isMetroSignPosition(signPos)) {
            return RegisterResult.failure(LocalizedMessage.of("service.sign.duplicate-position"));
        }

        int radius = psd.gateSearchRadius();
        PsdSignWriter.PlatformResolution resolved = signWriter.resolveTargetPlatform(
                signPos, parsed, radius, metroService, "psd.gate");
        if (!resolved.isSuccess()) {
            return RegisterResult.failure(resolved.error());
        }
        MetroLine line = resolved.line();
        MetroStation station = resolved.station();
        MetroPlatform platform = resolved.platform();

        if (actor instanceof Player && !metroService.permissionService().canEditLine(actor, line)) {
            return RegisterResult.cancelledFailure(LocalizedMessage.of("service.line.not-owner", line.name()));
        }

        DoorMaterialMatcher matcher = new DoorMaterialMatcher(psd.doorMaterials());
        GlassDoorScanner.ScanResult scan = GlassDoorScanner.scan(
                signBlock, blockCompat, matcher, psd.maxDoorBlocks(), Collections.<BlockPos>emptySet());
        if (scan.status() == GlassDoorScanner.Status.TOO_LARGE) {
            return RegisterResult.failure(
                    LocalizedMessage.of("psd.gate.door-too-large", Integer.valueOf(psd.maxDoorBlocks())));
        }

        GateRecord record = new GateRecord(idGenerator.get(), platform.id(), signPos);
        pendingOrphanSignClears.remove(signPos);
        indexRecord(record);
        onPositionsChanged.run();
        persistence.submit(Collections.singletonList(StorageOp.putMeta(record.toMetaKey(), record.toMetaValue())));

        String[] lines = renderGateLines(line, station, platform);
        String badge = signWriter.formatPlatformBadge(platform);
        OperationReport.success("psd.gate.created", line.name(), station.name(), badge)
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

    /**
     * Handles a player main-hand right-click on a registered {@code [Metro:gate]} sign.
     *
     * <p>Holding a non-air item while NOT sneaking cycles the bound platform's destination and
     * refreshes both the {@code [Metro]} and {@code [Metro:gate]} signs; empty hand OR sneaking
     * spawns a cart at the bound rail platform (running fare checks and opening the sliding glass
     * screen door via {@link com.github.xaxys.metro.runtime.PlatformActivityListener}).</p>
     */
    public boolean handleInteract(Player player, Block clickedBlock, ItemStack heldItem) {
        if (player == null || clickedBlock == null || !currentPsdConfig().enabled()) {
            return false;
        }
        World world = clickedBlock.getWorld();
        if (world == null) {
            return false;
        }
        BlockPos signPos = new BlockPos(world.getUID(), clickedBlock.getX(), clickedBlock.getY(), clickedBlock.getZ());
        GateRecord gate = gatesByPos.get(signPos);
        if (gate == null) {
            return false;
        }

        if (!player.hasPermission(CartService.PERM_USE)) {
            messages.send(player, "common.no-permission");
            return false;
        }
        if (!metroService.protectionGateway().allows(player, ProtectionGateway.Action.USE, clickedBlock.getLocation())) {
            messages.send(player, "integration.protection.denied-use");
            return false;
        }

        MetroPlatform platform = registry.platform(gate.platformId());
        if (platform == null) {
            cleanupOrphans(false);
            return false;
        }

        boolean emptyHand = heldItem == null || heldItem.getType() == Material.AIR;
        if (emptyHand || player.isSneaking()) {
            return cartService.spawnAtPlatform(player, platform);
        }

        metroService.cycleDestination(player, platform.signPos());
        refreshGatesForPlatform(platform.id(), player.getName(), false);
        return true;
    }

    /** Opens all sliding glass screen doors linked to {@code platformId}. */
    public void openDoorsForPlatform(UUID platformId) {
        if (platformId == null || !currentPsdConfig().enabled()) {
            return;
        }
        List<GateRecord> gates = gatesByPlatform.get(platformId);
        if (gates == null || gates.isEmpty()) {
            return;
        }
        for (GateRecord gate : new ArrayList<GateRecord>(gates)) {
            screenDoor.openForGate(gate);
        }
    }

    /** Schedules closing all sliding glass screen doors linked to {@code platformId}. */
    public void scheduleCloseDoorsForPlatform(UUID platformId) {
        if (platformId == null) {
            return;
        }
        List<GateRecord> gates = gatesByPlatform.get(platformId);
        if (gates == null || gates.isEmpty()) {
            return;
        }
        for (GateRecord gate : new ArrayList<GateRecord>(gates)) {
            screenDoor.scheduleCloseForGate(gate.id());
        }
    }

    /** Removes the gate sign registered at {@code signPos} and restores any open door immediately. */
    public boolean removeGateAt(CommandSender actor, BlockPos signPos, boolean clearSign, boolean allowChunkLoad) {
        if (signPos == null) {
            return false;
        }
        GateRecord removed = unindexRecord(signPos);
        if (removed == null) {
            return false;
        }
        onPositionsChanged.run();
        screenDoor.closeImmediatelyForGate(removed.id(), allowChunkLoad);
        persistence.submit(Collections.singletonList(StorageOp.deleteMeta(removed.toMetaKey())));

        if (clearSign) {
            String actorName = actor != null ? actor.getName() : null;
            signRenderer.clearSign(signPos, actorName, allowChunkLoad);
        }

        MetroPlatform plat = registry.platform(removed.platformId());
        MetroStation station = plat != null ? registry.station(plat.stationId()) : null;
        MetroLine line = station != null ? registry.line(station.lineId()) : null;
        OperationReport.success(
                "psd.gate.removed",
                line != null ? line.name() : "-",
                station != null ? station.name() : "-")
                .build()
                .emit(messages, actor, resolveActorName(actor), false);
        return true;
    }

    /**
     * Unregisters any gate whose bound platform no longer exists in {@link MetroRegistry},
     * restores its door immediately, deletes its storage metadata, and clears/unwaxes its sign.
     *
     * @return number of orphaned gates cleaned up
     */
    public int cleanupOrphans(boolean allowChunkLoad) {
        if (gatesByPos.isEmpty()) {
            return 0;
        }
        List<GateRecord> orphans = new ArrayList<GateRecord>();
        for (GateRecord record : gatesByPos.values()) {
            if (registry.platform(record.platformId()) == null) {
                orphans.add(record);
            }
        }
        if (orphans.isEmpty()) {
            return 0;
        }
        List<StorageOp> deleteOps = new ArrayList<StorageOp>(orphans.size());
        for (GateRecord orphan : orphans) {
            unindexRecord(orphan.signPos());
            screenDoor.closeImmediatelyForGate(orphan.id(), allowChunkLoad);
            deleteOps.add(StorageOp.deleteMeta(orphan.toMetaKey()));
            SignRenderer.RenderStatus status = signRenderer.clearSign(orphan.signPos(), null, allowChunkLoad);
            if (status == SignRenderer.RenderStatus.SKIPPED_UNLOADED) {
                pendingOrphanSignClears.add(orphan.signPos());
            }
        }
        onPositionsChanged.run();
        persistence.submit(deleteOps);
        return orphans.size();
    }

    /** Re-renders all {@code [Metro:gate]} signs linked to {@code platformId}. */
    public void refreshGatesForPlatform(UUID platformId, String actor, boolean allowChunkLoad) {
        if (platformId == null) {
            return;
        }
        List<GateRecord> gates = gatesByPlatform.get(platformId);
        if (gates == null || gates.isEmpty()) {
            return;
        }
        for (GateRecord gate : new ArrayList<GateRecord>(gates)) {
            refreshGateSign(gate, actor, allowChunkLoad);
        }
    }

    /** Re-renders all registered {@code [Metro:gate]} signs belonging to {@code lineId}. */
    public void refreshGatesForLine(UUID lineId, boolean allowChunkLoad) {
        if (lineId == null || gatesByPos.isEmpty()) {
            return;
        }
        for (GateRecord gate : new ArrayList<GateRecord>(gatesByPos.values())) {
            MetroPlatform platform = registry.platform(gate.platformId());
            if (platform == null) {
                continue;
            }
            MetroStation station = registry.station(platform.stationId());
            if (station != null && lineId.equals(station.lineId())) {
                refreshGateSign(gate, null, allowChunkLoad);
            }
        }
    }

    /** Re-renders all registered {@code [Metro:gate]} signs. */
    public void refreshAllSigns(boolean allowChunkLoad) {
        for (GateRecord gate : new ArrayList<GateRecord>(gatesByPos.values())) {
            refreshGateSign(gate, null, allowChunkLoad);
        }
    }

    /** Re-renders registered {@code [Metro:gate]} signs and clears any deferred orphan signs in a newly loaded chunk. */
    public void refreshSignsInChunk(UUID worldId, int chunkX, int chunkZ) {
        if (worldId == null) {
            return;
        }
        if (!pendingOrphanSignClears.isEmpty()) {
            Iterator<BlockPos> it = pendingOrphanSignClears.iterator();
            while (it.hasNext()) {
                BlockPos pos = it.next();
                if (worldId.equals(pos.worldId()) && (pos.x() >> 4) == chunkX && (pos.z() >> 4) == chunkZ) {
                    if (gatesByPos.containsKey(pos)
                            || extraPositionGuard.test(pos)
                            || registry.isMetroSignPosition(pos)) {
                        it.remove();
                        continue;
                    }
                    SignRenderer.RenderStatus status = signRenderer.clearSign(pos, null, false);
                    if (status != SignRenderer.RenderStatus.SKIPPED_UNLOADED) {
                        it.remove();
                    }
                }
            }
        }
        if (gatesByPos.isEmpty()) {
            return;
        }
        for (GateRecord gate : new ArrayList<GateRecord>(gatesByPos.values())) {
            BlockPos pos = gate.signPos();
            if (worldId.equals(pos.worldId()) && (pos.x() >> 4) == chunkX && (pos.z() >> 4) == chunkZ) {
                refreshGateSign(gate, null, false);
            }
        }
    }

    /** Formats the 4 front lines of a {@code [Metro:gate]} sign using fixed-English templates. */
    public String[] renderGateLines(MetroLine line, MetroStation station, MetroPlatform platform) {
        List<MetroStation> lineStations = registry.stations(line.id());
        String line0 = WorldFormats.gateTitle();
        String line1 = WorldFormats.gateLineHeader(line.name(), signWriter.formatPlatformBadge(platform));

        MetroStation dest = DestinationPlanner.resolveDestination(
                line.mode(),
                platform.bound(),
                lineStations,
                station.index(),
                platform.selectedDestStationId());
        String line2;
        if (dest == null) {
            line2 = WorldFormats.gateArrivalOnly();
        } else {
            String fareText = fareSummaryProvider.formatForSign(line, station, platform, dest);
            if (fareText != null && !fareText.isEmpty()) {
                line2 = WorldFormats.gateDestinationFare(dest.name(), fareText);
            } else {
                line2 = WorldFormats.gateDestination(dest.name());
            }
        }
        String line3 = WorldFormats.gateStation(station.name());
        return new String[] {line0, line1, line2, line3};
    }

    private void refreshGateSign(GateRecord gate, String actor, boolean allowChunkLoad) {
        MetroPlatform platform = registry.platform(gate.platformId());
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
        String[] lines = renderGateLines(line, station, platform);
        signWriter.writeSign(gate.signPos(), lines, actor, allowChunkLoad);
    }

    private void indexRecord(GateRecord record) {
        gatesByPos.put(record.signPos(), record);
        List<GateRecord> list = gatesByPlatform.get(record.platformId());
        if (list == null) {
            list = new ArrayList<GateRecord>();
            gatesByPlatform.put(record.platformId(), list);
        }
        list.add(record);
    }

    private GateRecord unindexRecord(BlockPos pos) {
        GateRecord removed = gatesByPos.remove(pos);
        if (removed == null) {
            return null;
        }
        List<GateRecord> list = gatesByPlatform.get(removed.platformId());
        if (list != null) {
            list.remove(removed);
            if (list.isEmpty()) {
                gatesByPlatform.remove(removed.platformId());
            }
        }
        return removed;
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
        private final GateRecord record;
        private final String[] renderedLines;
        private final LocalizedMessage error;
        private final boolean cancelEvent;

        private RegisterResult(
                GateRecord record,
                String[] renderedLines,
                LocalizedMessage error,
                boolean cancelEvent) {
            this.record = record;
            this.renderedLines = renderedLines;
            this.error = error;
            this.cancelEvent = cancelEvent;
        }

        public static RegisterResult success(GateRecord record, String[] renderedLines) {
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

        public GateRecord record() {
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
