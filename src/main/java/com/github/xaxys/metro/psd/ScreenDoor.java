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
import java.util.function.LongSupplier;
import java.util.function.Supplier;
import java.util.logging.Level;

import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.World;
import org.bukkit.block.Block;
import org.bukkit.block.BlockFace;

import com.github.xaxys.metro.compat.BlockAccess;
import com.github.xaxys.metro.compat.BlockCompat;
import com.github.xaxys.metro.compat.SoundCompat;
import com.github.xaxys.metro.config.MetroConfig;
import com.github.xaxys.metro.config.PsdConfig;
import com.github.xaxys.metro.i18n.MessageService;
import com.github.xaxys.metro.model.BlockPos;
import com.github.xaxys.metro.runtime.SchedulerAdapter;
import com.github.xaxys.metro.service.WorldLookup;
import com.github.xaxys.metro.storage.OpenDoorRecord;
import com.github.xaxys.metro.storage.PersistenceExecutor;
import com.github.xaxys.metro.storage.StorageOp;

/**
 * Manages sliding glass screen doors: center-outward opening waves, outer-to-center closing waves,
 * crash-safe {@link OpenDoorRecord} persistence before block removal, startup/chunk-load crash
 * recovery, timeout auto-close, and open-doorway anti-grief tracking (spec 8).
 */
public final class ScreenDoor {

    /** Namespaced Minecraft sound key played when a sliding screen door opens. */
    public static final String SOUND_DOOR_OPEN = "block.iron_door.open";
    /** Namespaced Minecraft sound key played when a sliding screen door closes. */
    public static final String SOUND_DOOR_CLOSE = "block.iron_door.close";

    private static final float DOOR_SOUND_VOLUME = 0.6f;
    private static final float DOOR_SOUND_PITCH = 1.2f;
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

    public enum ToggleResult {
        OPENED,
        CLOSED,
        NO_GLASS,
        TOO_LARGE
    }

    private final PersistenceExecutor persistence;
    private final BlockCompat blockCompat;
    private final SoundCompat soundCompat;
    private final WorldLookup worlds;
    private final SchedulerAdapter scheduler;
    private final Supplier<MetroConfig> configSupplier;
    private final MessageService messages;
    private final LongSupplier clockMillis;

    private final Map<UUID, DoorSession> activeSessionsByGate = new HashMap<UUID, DoorSession>();
    private final Map<UUID, UUID> sessionAliases = new HashMap<UUID, UUID>();
    private final Map<BlockPos, OpenDoorRecord> openDoorBlocks = new HashMap<BlockPos, OpenDoorRecord>();
    private final Map<BlockPos, OpenDoorRecord> pendingRestoreBlocks = new HashMap<BlockPos, OpenDoorRecord>();
    private final Map<BlockPos, UUID> claimedDoorBlocks = new HashMap<BlockPos, UUID>();

    public ScreenDoor(
            PersistenceExecutor persistence,
            BlockCompat blockCompat,
            SoundCompat soundCompat,
            WorldLookup worlds,
            SchedulerAdapter scheduler,
            Supplier<MetroConfig> configSupplier,
            MessageService messages) {
        this(
                persistence,
                blockCompat,
                soundCompat,
                worlds,
                scheduler,
                configSupplier,
                messages,
                System::currentTimeMillis);
    }

    public ScreenDoor(
            PersistenceExecutor persistence,
            BlockCompat blockCompat,
            SoundCompat soundCompat,
            WorldLookup worlds,
            SchedulerAdapter scheduler,
            Supplier<MetroConfig> configSupplier,
            MessageService messages,
            LongSupplier clockMillis) {
        this.persistence = Objects.requireNonNull(persistence, "persistence");
        this.blockCompat = Objects.requireNonNull(blockCompat, "blockCompat");
        this.soundCompat = Objects.requireNonNull(soundCompat, "soundCompat");
        this.worlds = Objects.requireNonNull(worlds, "worlds");
        this.scheduler = Objects.requireNonNull(scheduler, "scheduler");
        this.configSupplier = Objects.requireNonNull(configSupplier, "configSupplier");
        this.messages = Objects.requireNonNull(messages, "messages");
        this.clockMillis = Objects.requireNonNull(clockMillis, "clockMillis");
    }

    /**
     * Returns {@code true} if {@code pos} belongs to a currently open, animating/closing, or
     * pending-restore screen door, used to protect active doorways against block break/place,
     * explosions, pistons, and fluid flow until the entire session reaches {@code CLOSED}.
     */
    public boolean isOpenDoorPosition(BlockPos pos) {
        if (pos == null) {
            return false;
        }
        return openDoorBlocks.containsKey(pos)
                || pendingRestoreBlocks.containsKey(pos)
                || claimedDoorBlocks.containsKey(pos);
    }

    /** Returns the number of currently open door blocks tracked in memory. */
    public int openBlockCount() {
        return openDoorBlocks.size();
    }

    /** Returns the number of active open/animating door sessions. */
    public int activeDoorCount() {
        return activeSessionsByGate.size();
    }

    /** Returns {@code true} if {@code gateId} currently has an open or animating door session. */
    public boolean isDoorActive(UUID gateId) {
        return resolveSession(gateId) != null;
    }

    /** Returns {@code true} if an active screen door session owns any block adjacent to {@code signBlock}. */
    public boolean hasAdjacentActiveSession(Block signBlock) {
        return findAdjacentActiveSession(signBlock) != null;
    }

    /**
     * Manually toggles (opens if closed/closing, closes if open/opening) the sliding glass screen
     * door adjacent to a {@code [Metro:door]} sign, coordinating cleanly with any active gate
     * session sharing the same doorway.
     */
    public ToggleResult toggleForDoor(DoorRecord door) {
        if (door == null) {
            return ToggleResult.NO_GLASS;
        }
        PsdConfig psd = currentPsdConfig();
        if (!psd.enabled()) {
            return ToggleResult.NO_GLASS;
        }

        BlockPos signPos = door.signPos();
        World world = worlds.getWorld(signPos.worldId());
        if (world == null) {
            return ToggleResult.NO_GLASS;
        }
        Optional<Block> signBlockOpt = blockCompat.getBlockIfLoaded(world, signPos.x(), signPos.y(), signPos.z());
        if (!signBlockOpt.isPresent()) {
            return ToggleResult.NO_GLASS;
        }
        Block signBlock = signBlockOpt.get();

        DoorSession existing = activeSessionsByGate.get(door.id());
        if (existing == null) {
            existing = findAdjacentActiveSession(signBlock);
        }
        if (existing != null) {
            if (existing.state == DoorState.OPEN || existing.state == DoorState.OPENING) {
                startClosingSession(existing);
                return ToggleResult.CLOSED;
            }
            reopenExistingSession(existing, psd, psd.manualDoorCloseSeconds());
            return ToggleResult.OPENED;
        }

        Set<BlockPos> excluded = new HashSet<BlockPos>(
                openDoorBlocks.size() + pendingRestoreBlocks.size() + claimedDoorBlocks.size());
        excluded.addAll(openDoorBlocks.keySet());
        excluded.addAll(pendingRestoreBlocks.keySet());
        excluded.addAll(claimedDoorBlocks.keySet());

        DoorMaterialMatcher matcher = new DoorMaterialMatcher(psd.doorMaterials());
        GlassDoorScanner.ScanResult scan = GlassDoorScanner.scan(
                signBlock,
                blockCompat,
                matcher,
                psd.maxDoorBlocks(),
                excluded);
        if (scan.status() == GlassDoorScanner.Status.TOO_LARGE) {
            return ToggleResult.TOO_LARGE;
        }
        if (scan.status() != GlassDoorScanner.Status.FOUND || scan.blocks().isEmpty()) {
            return ToggleResult.NO_GLASS;
        }

        DoorSession session = startNewSession(door.id(), null, world, scan, matcher, psd);
        return session != null ? ToggleResult.OPENED : ToggleResult.NO_GLASS;
    }

    /**
     * Scans and slides open the connected glass screen door for {@code gate}, persisting all
     * original {@link OpenDoorRecord}s BEFORE setting any block to air.
     *
     * @return {@code true} if a screen door was opened or kept open
     */
    public boolean openForGate(GateRecord gate) {
        if (gate == null) {
            return false;
        }
        PsdConfig psd = currentPsdConfig();
        if (!psd.enabled()) {
            return false;
        }

        DoorSession existing = resolveSession(gate.id());
        if (existing != null) {
            reopenExistingSession(existing, psd, psd.openTimeoutSeconds());
            return true;
        }

        BlockPos signPos = gate.signPos();
        World world = worlds.getWorld(signPos.worldId());
        if (world == null) {
            return false;
        }
        Optional<Block> signBlockOpt = blockCompat.getBlockIfLoaded(world, signPos.x(), signPos.y(), signPos.z());
        if (!signBlockOpt.isPresent()) {
            return false;
        }

        // If a manual [Metro:door] session currently holds this exact doorway open, keep it open
        // for the arriving/waiting cart and alias this gate so departure closes it cleanly.
        DoorSession sharedManual = findAdjacentActiveSession(signBlockOpt.get());
        if (sharedManual != null && sharedManual.platformId == null) {
            sessionAliases.put(gate.id(), sharedManual.gateId);
            reopenExistingSession(sharedManual, psd, psd.openTimeoutSeconds());
            return true;
        }

        Set<BlockPos> excluded = new HashSet<BlockPos>(
                openDoorBlocks.size() + pendingRestoreBlocks.size() + claimedDoorBlocks.size());
        excluded.addAll(openDoorBlocks.keySet());
        excluded.addAll(pendingRestoreBlocks.keySet());
        excluded.addAll(claimedDoorBlocks.keySet());

        DoorMaterialMatcher matcher = new DoorMaterialMatcher(psd.doorMaterials());
        GlassDoorScanner.ScanResult scan = GlassDoorScanner.scan(
                signBlockOpt.get(),
                blockCompat,
                matcher,
                psd.maxDoorBlocks(),
                excluded);
        if (scan.status() != GlassDoorScanner.Status.FOUND || scan.blocks().isEmpty()) {
            return false;
        }

        return startNewSession(gate.id(), gate.platformId(), world, scan, matcher, psd) != null;
    }

    private DoorSession startNewSession(
            UUID ownerId,
            UUID platformId,
            World world,
            GlassDoorScanner.ScanResult scan,
            DoorMaterialMatcher matcher,
            PsdConfig psd) {
        long now = clockMillis.getAsLong();
        Map<BlockPos, OpenDoorRecord> captured = new LinkedHashMap<BlockPos, OpenDoorRecord>(scan.blocks().size());
        List<StorageOp> putOps = new ArrayList<StorageOp>(scan.blocks().size());

        for (BlockPos pos : scan.blocks()) {
            if (claimedDoorBlocks.containsKey(pos) || openDoorBlocks.containsKey(pos)) {
                continue;
            }
            Optional<Block> blockOpt = blockCompat.getBlockIfLoaded(world, pos.x(), pos.y(), pos.z());
            if (!blockOpt.isPresent()) {
                continue;
            }
            Block block = blockOpt.get();
            if (!matcher.matches(block.getType())) {
                continue;
            }
            String serialized = blockCompat.serializeBlockState(block);
            if (serialized == null || serialized.isEmpty()) {
                continue;
            }
            OpenDoorRecord record = new OpenDoorRecord(pos, serialized, now);
            captured.put(pos, record);
            putOps.add(StorageOp.putOpenDoor(record));
        }

        if (captured.isEmpty()) {
            return null;
        }

        // Persist original block data BEFORE removing any door blocks for SIGKILL crash safety.
        persistence.submit(putOps);
        openDoorBlocks.putAll(captured);
        for (BlockPos pos : captured.keySet()) {
            claimedDoorBlocks.put(pos, ownerId);
        }

        DoorSession session = new DoorSession(
                ownerId,
                platformId,
                scan.openWaves(),
                scan.closeWaves(),
                scan.centerPos(),
                captured);
        activeSessionsByGate.put(ownerId, session);

        playDoorSound(world, scan.centerPos(), SOUND_DOOR_OPEN);
        animateOpenWaves(session, psd.openStepTicks());
        int timeoutSeconds = platformId == null ? psd.manualDoorCloseSeconds() : psd.openTimeoutSeconds();
        scheduleOpenTimeout(session, timeoutSeconds);
        return session;
    }

    /**
     * Schedules closing the active screen door for {@code gateId} after {@code psd.close-delay-ticks}.
     */
    public void scheduleCloseForGate(final UUID gateId) {
        if (gateId == null) {
            return;
        }
        final DoorSession session = resolveSession(gateId);
        if (session == null || session.state == DoorState.CLOSING || session.state == DoorState.CLOSED) {
            return;
        }
        final UUID sessionKey = session.gateId;
        session.cancelCloseDelay();
        int delayTicks = currentPsdConfig().closeDelayTicks();
        if (delayTicks <= 0 || !scheduler.isEnabled()) {
            startClosingSession(session);
            return;
        }
        session.closeDelayHandle = scheduler.runLater(delayTicks, new Runnable() {
            @Override
            public void run() {
                DoorSession live = activeSessionsByGate.get(sessionKey);
                if (live == session && live.state != DoorState.CLOSING && live.state != DoorState.CLOSED) {
                    startClosingSession(live);
                }
            }
        });
    }

    /**
     * Immediately restores all blocks of {@code gateId}'s active door (used when breaking a gate
     * sign, removing its bound platform, or shutting down).
     */
    public void closeImmediatelyForGate(UUID gateId, boolean allowChunkLoad) {
        if (gateId == null) {
            return;
        }
        sessionAliases.remove(gateId);
        DoorSession session = activeSessionsByGate.remove(gateId);
        if (session == null) {
            return;
        }
        clearAliasesTo(gateId);
        session.cancelAllTasks();
        session.state = DoorState.CLOSED;
        releaseClaimedBlocks(session);
        restoreRecords(session.records.values(), allowChunkLoad);
    }

    /**
     * Restores every persisted {@link OpenDoorRecord} loaded from storage on plugin startup so a
     * server crash while doors were open never leaves permanent holes. Runs even when
     * {@code psd.enabled} is currently {@code false}.
     *
     * @return number of door blocks immediately restored in loaded worlds
     */
    public int restorePersistedOpenDoors(Collection<OpenDoorRecord> persistedRecords) {
        if (persistedRecords == null || persistedRecords.isEmpty()) {
            return 0;
        }
        int restored = restoreRecords(persistedRecords, true);
        if (restored > 0) {
            messages.log(Level.INFO, "psd.doors-restored", Integer.valueOf(restored));
        }
        return restored;
    }

    /**
     * Restores any pending door blocks whose world or chunk had not loaded yet when restoration was
     * first requested.
     *
     * @return number of blocks restored in this chunk
     */
    public int restorePendingDoorsInChunk(UUID worldId, int chunkX, int chunkZ) {
        if (worldId == null || pendingRestoreBlocks.isEmpty()) {
            return 0;
        }
        List<OpenDoorRecord> due = new ArrayList<OpenDoorRecord>();
        Iterator<Map.Entry<BlockPos, OpenDoorRecord>> it = pendingRestoreBlocks.entrySet().iterator();
        while (it.hasNext()) {
            Map.Entry<BlockPos, OpenDoorRecord> entry = it.next();
            BlockPos pos = entry.getKey();
            if (worldId.equals(pos.worldId()) && (pos.x() >> 4) == chunkX && (pos.z() >> 4) == chunkZ) {
                due.add(entry.getValue());
                it.remove();
            }
        }
        if (due.isEmpty()) {
            return 0;
        }
        return restoreRecords(due, false);
    }

    /**
     * Immediately restores all currently open screen doors synchronously (called on {@code onDisable}).
     */
    public void shutdown() {
        List<DoorSession> snapshot = new ArrayList<DoorSession>(activeSessionsByGate.values());
        activeSessionsByGate.clear();
        sessionAliases.clear();
        claimedDoorBlocks.clear();
        for (DoorSession session : snapshot) {
            session.cancelAllTasks();
            session.state = DoorState.CLOSED;
            restoreRecords(session.records.values(), true);
        }
        if (!openDoorBlocks.isEmpty()) {
            List<OpenDoorRecord> stragglers = new ArrayList<OpenDoorRecord>(openDoorBlocks.values());
            restoreRecords(stragglers, true);
        }
    }

    private DoorSession resolveSession(UUID id) {
        if (id == null) {
            return null;
        }
        DoorSession direct = activeSessionsByGate.get(id);
        if (direct != null) {
            return direct;
        }
        UUID aliasTarget = sessionAliases.get(id);
        if (aliasTarget != null) {
            DoorSession aliased = activeSessionsByGate.get(aliasTarget);
            if (aliased != null) {
                return aliased;
            }
            sessionAliases.remove(id);
        }
        return null;
    }

    private void clearAliasesTo(UUID targetId) {
        if (sessionAliases.isEmpty() || targetId == null) {
            return;
        }
        Iterator<Map.Entry<UUID, UUID>> it = sessionAliases.entrySet().iterator();
        while (it.hasNext()) {
            if (targetId.equals(it.next().getValue())) {
                it.remove();
            }
        }
    }

    private DoorSession findAdjacentActiveSession(Block signBlock) {
        if (signBlock == null || signBlock.getWorld() == null || claimedDoorBlocks.isEmpty()) {
            return null;
        }
        Optional<Block> supportOpt = blockCompat.getWallSignSupportBlock(signBlock);
        if (!supportOpt.isPresent() && blockCompat.isCeilingHangingSign(signBlock)) {
            supportOpt = blockCompat.getRelativeIfLoaded(signBlock, BlockFace.UP);
        }
        if (supportOpt.isPresent()) {
            Block support = supportOpt.get();
            DoorSession hit = findClaimedNeighborSession(support, SIX_FACES);
            if (hit != null) {
                return hit;
            }
            Optional<Block> belowSupport = blockCompat.getRelativeIfLoaded(support, BlockFace.DOWN);
            if (belowSupport.isPresent()) {
                hit = findClaimedNeighborSession(belowSupport.get(), HORIZONTAL_FACES);
                if (hit != null) {
                    return hit;
                }
            }
        }
        return findClaimedNeighborSession(signBlock, SIX_FACES);
    }

    private DoorSession findClaimedNeighborSession(Block origin, BlockFace[] faces) {
        UUID worldId = origin.getWorld().getUID();
        for (int i = 0; i < faces.length; i++) {
            BlockFace f = faces[i];
            BlockPos pos = new BlockPos(
                    worldId,
                    origin.getX() + f.getModX(),
                    origin.getY() + f.getModY(),
                    origin.getZ() + f.getModZ());
            UUID ownerId = claimedDoorBlocks.get(pos);
            if (ownerId != null) {
                DoorSession session = activeSessionsByGate.get(ownerId);
                if (session != null) {
                    return session;
                }
            }
        }
        return null;
    }

    private void reopenExistingSession(DoorSession session, PsdConfig psd, int timeoutSeconds) {
        session.cancelCloseDelay();
        session.cancelCloseWaves();
        session.cancelOpenTimeout();

        // If the door was mid-close, re-persist any already-restored blocks and set them back to air.
        if (session.state == DoorState.CLOSING) {
            session.state = DoorState.OPENING;
            World world = worlds.getWorld(session.centerPos.worldId());
            List<StorageOp> rePutOps = new ArrayList<StorageOp>();
            for (OpenDoorRecord record : session.records.values()) {
                if (!openDoorBlocks.containsKey(record.pos())) {
                    pendingRestoreBlocks.remove(record.pos());
                    openDoorBlocks.put(record.pos(), record);
                    rePutOps.add(StorageOp.putOpenDoor(record));
                }
            }
            if (!rePutOps.isEmpty()) {
                persistence.submit(rePutOps);
            }
            if (world != null) {
                playDoorSound(world, session.centerPos, SOUND_DOOR_OPEN);
            }
            animateOpenWaves(session, psd.openStepTicks());
        }
        scheduleOpenTimeout(session, timeoutSeconds);
    }

    private void animateOpenWaves(final DoorSession session, int stepTicks) {
        session.cancelOpenWaves();
        session.state = DoorState.OPENING;
        int effectiveStep = Math.max(1, stepTicks);
        final int waveCount = session.openWaves.size();
        for (int i = 0; i < waveCount; i++) {
            final int waveIndex = i;
            final List<BlockPos> wave = session.openWaves.get(i);
            if (i == 0 || !scheduler.isEnabled()) {
                applyOpenWave(session, wave, waveIndex == waveCount - 1);
            } else {
                long delay = (long) i * (long) effectiveStep;
                SchedulerAdapter.ScheduledHandle handle = scheduler.runLater(delay, new Runnable() {
                    @Override
                    public void run() {
                        if (activeSessionsByGate.get(session.gateId) == session
                                && session.state == DoorState.OPENING) {
                            applyOpenWave(session, wave, waveIndex == waveCount - 1);
                        }
                    }
                });
                session.openWaveHandles.add(handle);
            }
        }
    }

    private void applyOpenWave(DoorSession session, List<BlockPos> wave, boolean lastWave) {
        World world = worlds.getWorld(session.centerPos.worldId());
        if (world != null) {
            for (BlockPos pos : wave) {
                if (!session.records.containsKey(pos)) {
                    continue;
                }
                Optional<Block> blockOpt = blockCompat.getBlockIfLoaded(world, pos.x(), pos.y(), pos.z());
                if (blockOpt.isPresent()) {
                    blockOpt.get().setType(Material.AIR, false);
                }
            }
        }
        if (lastWave && session.state == DoorState.OPENING) {
            session.state = DoorState.OPEN;
        }
    }

    private void scheduleOpenTimeout(final DoorSession session, int timeoutSeconds) {
        session.cancelOpenTimeout();
        if (!scheduler.isEnabled()) {
            return;
        }
        long timeoutTicks = Math.max(1L, timeoutSeconds) * 20L;
        session.openTimeoutHandle = scheduler.runLater(timeoutTicks, new Runnable() {
            @Override
            public void run() {
                DoorSession live = activeSessionsByGate.get(session.gateId);
                if (live == session && live.state != DoorState.CLOSING && live.state != DoorState.CLOSED) {
                    startClosingSession(live);
                }
            }
        });
    }

    private void startClosingSession(final DoorSession session) {
        session.cancelOpenWaves();
        session.cancelCloseDelay();
        session.cancelOpenTimeout();
        session.cancelCloseWaves();
        session.state = DoorState.CLOSING;

        World world = worlds.getWorld(session.centerPos.worldId());
        if (world != null) {
            playDoorSound(world, session.centerPos, SOUND_DOOR_CLOSE);
        }

        int stepTicks = Math.max(1, currentPsdConfig().openStepTicks());
        final int waveCount = session.closeWaves.size();
        if (waveCount == 0) {
            if (activeSessionsByGate.get(session.gateId) == session) {
                session.cancelAllTasks();
                session.state = DoorState.CLOSED;
                activeSessionsByGate.remove(session.gateId);
                clearAliasesTo(session.gateId);
                releaseClaimedBlocks(session);
            }
            return;
        }
        for (int i = 0; i < waveCount; i++) {
            final int waveIndex = i;
            final List<BlockPos> wave = session.closeWaves.get(i);
            if (i == 0 || !scheduler.isEnabled()) {
                applyCloseWave(session, wave, waveIndex == waveCount - 1);
            } else {
                long delay = (long) i * (long) stepTicks;
                SchedulerAdapter.ScheduledHandle handle = scheduler.runLater(delay, new Runnable() {
                    @Override
                    public void run() {
                        if (activeSessionsByGate.get(session.gateId) == session
                                && session.state == DoorState.CLOSING) {
                            applyCloseWave(session, wave, waveIndex == waveCount - 1);
                        }
                    }
                });
                session.closeWaveHandles.add(handle);
            }
        }
    }

    private void applyCloseWave(DoorSession session, List<BlockPos> wave, boolean lastWave) {
        List<OpenDoorRecord> waveRecords = new ArrayList<OpenDoorRecord>(wave.size());
        for (BlockPos pos : wave) {
            OpenDoorRecord record = session.records.get(pos);
            if (record != null) {
                waveRecords.add(record);
            }
        }
        restoreRecords(waveRecords, false);
        if (lastWave && activeSessionsByGate.get(session.gateId) == session) {
            session.cancelAllTasks();
            session.state = DoorState.CLOSED;
            activeSessionsByGate.remove(session.gateId);
            clearAliasesTo(session.gateId);
            releaseClaimedBlocks(session);
        }
    }

    private void releaseClaimedBlocks(DoorSession session) {
        for (BlockPos pos : session.records.keySet()) {
            claimedDoorBlocks.remove(pos, session.gateId);
        }
    }

    private int restoreRecords(Collection<OpenDoorRecord> records, boolean allowChunkLoad) {
        if (records == null || records.isEmpty()) {
            return 0;
        }
        List<StorageOp> deleteOps = new ArrayList<StorageOp>(records.size());
        Set<BlockPos> processed = new HashSet<BlockPos>();
        int restored = 0;

        for (OpenDoorRecord record : records) {
            if (record == null || !processed.add(record.pos())) {
                continue;
            }
            BlockPos pos = record.pos();
            World world = worlds.getWorld(pos.worldId());
            if (world == null || (!allowChunkLoad && !blockCompat.isChunkLoadedAt(world, pos.x(), pos.z()))) {
                openDoorBlocks.remove(pos);
                pendingRestoreBlocks.put(pos, record);
                continue;
            }

            Block block = world.getBlockAt(pos.x(), pos.y(), pos.z());
            restoreBlockData(block, record);
            openDoorBlocks.remove(pos);
            pendingRestoreBlocks.remove(pos);
            deleteOps.add(StorageOp.deleteOpenDoor(pos));
            restored++;
        }

        if (!deleteOps.isEmpty()) {
            persistence.submit(deleteOps);
        }
        return restored;
    }

    private void restoreBlockData(Block block, OpenDoorRecord record) {
        try {
            if (blockCompat.restoreBlockState(block, record.blockData())) {
                return;
            }
        } catch (RuntimeException ex) {
            BlockPos pos = record.pos();
            messages.log(
                    Level.WARNING,
                    ex,
                    "psd.door-restore-failed",
                    worlds.worldName(pos.worldId()),
                    Integer.valueOf(pos.x()),
                    Integer.valueOf(pos.y()),
                    Integer.valueOf(pos.z()),
                    record.blockData());
        }
        Material fallback = extractMaterialFallback(record.blockData());
        if (fallback != null && fallback.isBlock()) {
            block.setType(fallback, false);
        }
    }

    private static Material extractMaterialFallback(String blockData) {
        if (blockData == null || blockData.isEmpty()) {
            return null;
        }
        String name = blockData;
        if (name.startsWith(BlockAccess.LEGACY_STATE_PREFIX)) {
            name = name.substring(BlockAccess.LEGACY_STATE_PREFIX.length());
            int lastColon = name.lastIndexOf(':');
            if (lastColon >= 0) {
                name = name.substring(0, lastColon);
            }
            return BlockCompat.resolveMaterial(name.trim());
        }
        int bracket = name.indexOf('[');
        if (bracket >= 0) {
            name = name.substring(0, bracket);
        }
        int colon = name.indexOf(':');
        if (colon >= 0) {
            name = name.substring(colon + 1);
        }
        return BlockCompat.resolveMaterial(name.trim());
    }

    private void playDoorSound(World world, BlockPos centerPos, String soundKey) {
        if (world == null || centerPos == null) {
            return;
        }
        Location loc = new Location(world, centerPos.x() + 0.5, centerPos.y() + 0.5, centerPos.z() + 0.5);
        soundCompat.playSound(loc, soundKey, DOOR_SOUND_VOLUME, DOOR_SOUND_PITCH);
    }

    private PsdConfig currentPsdConfig() {
        MetroConfig cfg = configSupplier.get();
        return cfg != null ? cfg.psd() : PsdConfig.defaults();
    }

    private enum DoorState {
        OPENING,
        OPEN,
        CLOSING,
        CLOSED
    }

    private static final class DoorSession {
        final UUID gateId;
        final UUID platformId;
        final List<List<BlockPos>> openWaves;
        final List<List<BlockPos>> closeWaves;
        final BlockPos centerPos;
        final Map<BlockPos, OpenDoorRecord> records;
        final List<SchedulerAdapter.ScheduledHandle> openWaveHandles = new ArrayList<SchedulerAdapter.ScheduledHandle>();
        final List<SchedulerAdapter.ScheduledHandle> closeWaveHandles = new ArrayList<SchedulerAdapter.ScheduledHandle>();
        SchedulerAdapter.ScheduledHandle closeDelayHandle = SchedulerAdapter.ScheduledHandle.NO_OP;
        SchedulerAdapter.ScheduledHandle openTimeoutHandle = SchedulerAdapter.ScheduledHandle.NO_OP;
        DoorState state = DoorState.OPENING;

        DoorSession(
                UUID gateId,
                UUID platformId,
                List<List<BlockPos>> openWaves,
                List<List<BlockPos>> closeWaves,
                BlockPos centerPos,
                Map<BlockPos, OpenDoorRecord> records) {
            this.gateId = gateId;
            this.platformId = platformId;
            this.openWaves = openWaves;
            this.closeWaves = closeWaves;
            this.centerPos = centerPos;
            this.records = Collections.unmodifiableMap(new LinkedHashMap<BlockPos, OpenDoorRecord>(records));
        }

        void cancelOpenWaves() {
            for (SchedulerAdapter.ScheduledHandle h : openWaveHandles) {
                h.cancel();
            }
            openWaveHandles.clear();
        }

        void cancelCloseWaves() {
            for (SchedulerAdapter.ScheduledHandle h : closeWaveHandles) {
                h.cancel();
            }
            closeWaveHandles.clear();
        }

        void cancelCloseDelay() {
            if (closeDelayHandle != null) {
                closeDelayHandle.cancel();
                closeDelayHandle = SchedulerAdapter.ScheduledHandle.NO_OP;
            }
        }

        void cancelOpenTimeout() {
            if (openTimeoutHandle != null) {
                openTimeoutHandle.cancel();
                openTimeoutHandle = SchedulerAdapter.ScheduledHandle.NO_OP;
            }
        }

        void cancelAllTasks() {
            cancelOpenWaves();
            cancelCloseWaves();
            cancelCloseDelay();
            cancelOpenTimeout();
        }
    }
}
