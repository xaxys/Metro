package com.github.xaxys.metro.psd;

import java.util.ArrayList;
import java.util.Collection;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Objects;
import java.util.UUID;
import java.util.function.Predicate;
import java.util.function.Supplier;

import org.bukkit.World;
import org.bukkit.block.Block;
import org.bukkit.command.CommandSender;
import org.bukkit.entity.Player;

import com.github.xaxys.metro.compat.BlockCompat;
import com.github.xaxys.metro.config.MetroConfig;
import com.github.xaxys.metro.config.PsdConfig;
import com.github.xaxys.metro.i18n.LocalizedMessage;
import com.github.xaxys.metro.i18n.MessageService;
import com.github.xaxys.metro.i18n.WorldFormats;
import com.github.xaxys.metro.model.BlockPos;
import com.github.xaxys.metro.runtime.CartService;
import com.github.xaxys.metro.service.MetroService;
import com.github.xaxys.metro.service.OperationReport;
import com.github.xaxys.metro.service.ProtectionGateway;
import com.github.xaxys.metro.service.SignRenderer;
import com.github.xaxys.metro.state.MetroRegistry;
import com.github.xaxys.metro.storage.PersistenceExecutor;
import com.github.xaxys.metro.storage.StorageOp;

/**
 * Manages manual / emergency {@code [Metro:door]} signs that allow any rider with {@code metro.use}
 * to open or close an adjacent sliding glass screen door (for example from the track side if a door
 * closed before the player stepped back onto the platform).
 */
public final class DoorService {

    private final MetroRegistry registry;
    private final MetroService metroService;
    private final ScreenDoor screenDoor;
    private final PersistenceExecutor persistence;
    private final SignRenderer signRenderer;
    private final PsdSignWriter signWriter;
    private final BlockCompat blockCompat;
    private final Supplier<MetroConfig> configSupplier;
    private final MessageService messages;
    private final Supplier<UUID> idGenerator;

    private volatile Predicate<BlockPos> extraPositionGuard = pos -> false;
    private volatile Runnable onPositionsChanged = new Runnable() {
        @Override
        public void run() {
        }
    };

    private final Map<BlockPos, DoorRecord> doorsByPos = new LinkedHashMap<BlockPos, DoorRecord>();

    DoorService(
            MetroRegistry registry,
            MetroService metroService,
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
        this.screenDoor = Objects.requireNonNull(screenDoor, "screenDoor");
        this.persistence = Objects.requireNonNull(persistence, "persistence");
        this.signRenderer = Objects.requireNonNull(signRenderer, "signRenderer");
        this.signWriter = Objects.requireNonNull(signWriter, "signWriter");
        this.blockCompat = Objects.requireNonNull(blockCompat, "blockCompat");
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

    public Collection<DoorRecord> allDoors() {
        return Collections.unmodifiableCollection(doorsByPos.values());
    }

    void loadRecords(Collection<DoorRecord> records) {
        doorsByPos.clear();
        if (records != null) {
            for (DoorRecord record : records) {
                if (record != null) {
                    doorsByPos.put(record.signPos(), record);
                }
            }
        }
        onPositionsChanged.run();
    }

    public DoorRecord doorAt(BlockPos pos) {
        return pos == null ? null : doorsByPos.get(pos);
    }

    public int doorCount() {
        return doorsByPos.size();
    }

    /**
     * Registers a new {@code [Metro:door]} manual screen door sign at {@code signBlock}, validating
     * that a matching glass/bar door panel (or currently active screen door session) is adjacent and
     * within {@code max-door-blocks}.
     */
    public RegisterResult registerDoor(CommandSender actor, Block signBlock) {
        Objects.requireNonNull(signBlock, "signBlock");

        PsdConfig psd = currentPsdConfig();
        if (!psd.enabled()) {
            return RegisterResult.failure(LocalizedMessage.of("psd.disabled"));
        }

        World world = signBlock.getWorld();
        if (world == null) {
            return RegisterResult.failure(LocalizedMessage.of("service.sign.invalid-format"));
        }
        BlockPos signPos = new BlockPos(world.getUID(), signBlock.getX(), signBlock.getY(), signBlock.getZ());
        if (doorsByPos.containsKey(signPos)
                || extraPositionGuard.test(signPos)
                || registry.isMetroSignPosition(signPos)) {
            return RegisterResult.failure(LocalizedMessage.of("service.sign.duplicate-position"));
        }

        if (!screenDoor.hasAdjacentActiveSession(signBlock)) {
            DoorMaterialMatcher matcher = new DoorMaterialMatcher(psd.doorMaterials());
            GlassDoorScanner.ScanResult scan = GlassDoorScanner.scan(
                    signBlock, blockCompat, matcher, psd.maxDoorBlocks(), Collections.<BlockPos>emptySet());
            if (scan.status() == GlassDoorScanner.Status.TOO_LARGE) {
                return RegisterResult.failure(
                        LocalizedMessage.of("psd.gate.door-too-large", Integer.valueOf(psd.maxDoorBlocks())));
            }
            if (scan.status() != GlassDoorScanner.Status.FOUND || scan.blocks().isEmpty()) {
                return RegisterResult.failure(LocalizedMessage.of("psd.door.no-glass"));
            }
        }

        DoorRecord record = new DoorRecord(idGenerator.get(), signPos);
        doorsByPos.put(signPos, record);
        onPositionsChanged.run();
        persistence.submit(Collections.singletonList(StorageOp.putMeta(record.toMetaKey(), record.toMetaValue())));

        String[] lines = renderDoorLines();
        OperationReport.success("psd.door.created")
                .build()
                .emit(messages, actor, resolveActorName(actor), false);
        return RegisterResult.success(record, lines);
    }

    /** Handles a player main-hand right-click on a registered {@code [Metro:door]} sign. */
    public boolean handleInteract(Player player, Block clickedBlock) {
        if (player == null || clickedBlock == null || !currentPsdConfig().enabled()) {
            return false;
        }
        World world = clickedBlock.getWorld();
        if (world == null) {
            return false;
        }
        BlockPos signPos = new BlockPos(world.getUID(), clickedBlock.getX(), clickedBlock.getY(), clickedBlock.getZ());
        DoorRecord door = doorsByPos.get(signPos);
        if (door == null) {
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

        ScreenDoor.ToggleResult result = screenDoor.toggleForDoor(door);
        if (result == ScreenDoor.ToggleResult.TOO_LARGE) {
            messages.send(player, "psd.gate.door-too-large", Integer.valueOf(currentPsdConfig().maxDoorBlocks()));
            return false;
        }
        if (result == ScreenDoor.ToggleResult.NO_GLASS) {
            messages.send(player, "psd.door.no-glass");
            return false;
        }
        return true;
    }

    /** Removes the manual door sign at {@code signPos} and restores any open door immediately. */
    public boolean removeDoorAt(CommandSender actor, BlockPos signPos, boolean clearSign, boolean allowChunkLoad) {
        if (signPos == null) {
            return false;
        }
        DoorRecord removed = doorsByPos.remove(signPos);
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

        OperationReport.success("psd.door.removed")
                .build()
                .emit(messages, actor, resolveActorName(actor), false);
        return true;
    }

    /** Re-renders all registered {@code [Metro:door]} signs. */
    public void refreshAllSigns(boolean allowChunkLoad) {
        String[] lines = renderDoorLines();
        for (DoorRecord door : new ArrayList<DoorRecord>(doorsByPos.values())) {
            signWriter.writeSign(door.signPos(), lines, null, allowChunkLoad);
        }
    }

    /** Re-renders registered {@code [Metro:door]} signs in a newly loaded chunk. */
    public void refreshSignsInChunk(UUID worldId, int chunkX, int chunkZ) {
        if (worldId == null || doorsByPos.isEmpty()) {
            return;
        }
        String[] lines = renderDoorLines();
        for (DoorRecord door : new ArrayList<DoorRecord>(doorsByPos.values())) {
            BlockPos pos = door.signPos();
            if (worldId.equals(pos.worldId()) && (pos.x() >> 4) == chunkX && (pos.z() >> 4) == chunkZ) {
                signWriter.writeSign(pos, lines, null, false);
            }
        }
    }

    /** Formats the 4 front lines of a {@code [Metro:door]} sign using fixed-English templates. */
    public String[] renderDoorLines() {
        return new String[] {
                WorldFormats.doorTitle(),
                WorldFormats.doorHeader(),
                WorldFormats.doorHint(),
                WorldFormats.doorAction()
        };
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
        private final DoorRecord record;
        private final String[] renderedLines;
        private final LocalizedMessage error;

        private RegisterResult(DoorRecord record, String[] renderedLines, LocalizedMessage error) {
            this.record = record;
            this.renderedLines = renderedLines;
            this.error = error;
        }

        public static RegisterResult success(DoorRecord record, String[] renderedLines) {
            return new RegisterResult(record, renderedLines, null);
        }

        public static RegisterResult failure(LocalizedMessage error) {
            return new RegisterResult(null, null, error);
        }

        public boolean isSuccess() {
            return record != null;
        }

        public DoorRecord record() {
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
