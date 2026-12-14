package com.github.xaxys.metro.psd;

import java.util.ArrayList;
import java.util.Iterator;
import java.util.List;
import java.util.Objects;
import java.util.Optional;
import java.util.function.Supplier;

import org.bukkit.Location;
import org.bukkit.World;
import org.bukkit.block.Block;
import org.bukkit.block.BlockFace;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.event.block.Action;
import org.bukkit.event.block.BlockBreakEvent;
import org.bukkit.event.block.BlockExplodeEvent;
import org.bukkit.event.block.BlockFromToEvent;
import org.bukkit.event.block.BlockPistonExtendEvent;
import org.bukkit.event.block.BlockPistonRetractEvent;
import org.bukkit.event.block.BlockPlaceEvent;
import org.bukkit.event.block.BlockRedstoneEvent;
import org.bukkit.event.block.SignChangeEvent;
import org.bukkit.event.entity.EntityExplodeEvent;
import org.bukkit.event.player.PlayerInteractEvent;
import org.bukkit.event.world.ChunkLoadEvent;
import org.bukkit.inventory.EquipmentSlot;

import com.github.xaxys.metro.command.PermissionService;
import com.github.xaxys.metro.compat.BlockCompat;
import com.github.xaxys.metro.compat.SignAccess;
import com.github.xaxys.metro.config.MetroConfig;
import com.github.xaxys.metro.i18n.MessageService;
import com.github.xaxys.metro.model.BlockPos;
import com.github.xaxys.metro.model.MetroLine;
import com.github.xaxys.metro.model.MetroPlatform;
import com.github.xaxys.metro.model.MetroStation;
import com.github.xaxys.metro.runtime.SchedulerAdapter;
import com.github.xaxys.metro.service.MetroService;
import com.github.xaxys.metro.service.ProtectionGateway;
import com.github.xaxys.metro.service.SignRenderer;
import com.github.xaxys.metro.state.MetroRegistry;

/**
 * Self-contained Bukkit event listener for {@code [Metro:gate]} sliding glass screen doors and
 * {@code [Metro:signal]} redstone levers (spec 8).
 *
 * <p>Guarantees zero interference with classic rail-above {@code [Metro]} signs and near-zero
 * overhead when {@code psd.enabled} is {@code false}.</p>
 */
public final class PsdListener implements Listener {

    private final PsdManager manager;
    private final GateService gateService;
    private final SignalService signalService;
    private final DoorService doorService;
    private final ScreenDoor screenDoor;
    private final PsdSignWriter signWriter;
    private final MetroService metroService;
    private final MetroRegistry registry;
    private final SignAccess signAccess;
    private final BlockCompat blockCompat;
    private final Supplier<MetroConfig> configSupplier;
    private final MessageService messages;
    private final SchedulerAdapter scheduler;

    PsdListener(
            PsdManager manager,
            GateService gateService,
            SignalService signalService,
            DoorService doorService,
            ScreenDoor screenDoor,
            PsdSignWriter signWriter,
            MetroService metroService,
            MetroRegistry registry,
            SignAccess signAccess,
            BlockCompat blockCompat,
            Supplier<MetroConfig> configSupplier,
            MessageService messages,
            SchedulerAdapter scheduler) {
        this.manager = Objects.requireNonNull(manager, "manager");
        this.gateService = Objects.requireNonNull(gateService, "gateService");
        this.signalService = Objects.requireNonNull(signalService, "signalService");
        this.doorService = Objects.requireNonNull(doorService, "doorService");
        this.screenDoor = Objects.requireNonNull(screenDoor, "screenDoor");
        this.signWriter = Objects.requireNonNull(signWriter, "signWriter");
        this.metroService = Objects.requireNonNull(metroService, "metroService");
        this.registry = Objects.requireNonNull(registry, "registry");
        this.signAccess = Objects.requireNonNull(signAccess, "signAccess");
        this.blockCompat = Objects.requireNonNull(blockCompat, "blockCompat");
        this.configSupplier = Objects.requireNonNull(configSupplier, "configSupplier");
        this.messages = Objects.requireNonNull(messages, "messages");
        this.scheduler = Objects.requireNonNull(scheduler, "scheduler");
    }

    @EventHandler(priority = EventPriority.HIGH, ignoreCancelled = true)
    public void onSignChange(SignChangeEvent event) {
        Block block = event.getBlock();
        if (block == null) {
            return;
        }
        World world = block.getWorld();
        if (world == null || currentConfig().isWorldDisabled(world.getName())) {
            return;
        }

        final BlockPos signPos = toPos(block);
        Player player = event.getPlayer();

        // Protect any already-registered [Metro:gate] / [Metro:signal] sign from front or back edits.
        if (manager.isPsdSignPosition(signPos)) {
            event.setCancelled(true);
            messages.send(player, "runtime.sign.edit-protected");
            return;
        }

        if (signAccess.getEditedSide(event) != SignAccess.Side.FRONT) {
            return;
        }

        String[] lines = event.getLines();
        PsdSignParser.Kind kind = PsdSignParser.detectKind(lines);
        if (kind == PsdSignParser.Kind.NONE) {
            return;
        }

        PermissionService permissions = metroService.permissionService();
        if (!permissions.canCreate(player)) {
            event.setCancelled(true);
            messages.send(player, "common.no-permission");
            return;
        }

        if (!currentConfig().psd().enabled()) {
            event.setCancelled(true);
            messages.send(player, "psd.disabled");
            return;
        }

        if (!metroService.protectionGateway().allows(player, ProtectionGateway.Action.CREATE, block.getLocation())) {
            event.setCancelled(true);
            messages.send(player, "integration.protection.denied-create");
            return;
        }

        SignRenderer renderer = metroService.signRenderer();
        if (!renderer.isAllowedSignBlock(block)) {
            event.setCancelled(true);
            messages.send(player, "service.sign.unsupported-type");
            return;
        }

        PsdSignParser.ParseResult parsed = PsdSignParser.parse(lines);
        if (!parsed.isSuccess()) {
            applyLines(event, renderer.renderErrorLines());
            messages.send(player, parsed.error());
            return;
        }

        if (parsed.value().hasLineName()) {
            MetroLine existingLine = registry.lineByName(parsed.value().lineName());
            if (existingLine != null && !permissions.canEditLine(player, existingLine)) {
                event.setCancelled(true);
                messages.send(player, "service.line.not-owner", existingLine.name());
                return;
            }
        }

        if (kind == PsdSignParser.Kind.GATE) {
            GateService.RegisterResult res = gateService.registerGate(player, block, parsed.value());
            if (!res.isSuccess()) {
                if (res.cancelEvent()) {
                    event.setCancelled(true);
                } else {
                    applyLines(event, renderer.renderErrorLines());
                }
                messages.send(player, res.error());
                return;
            }
            applyLines(event, res.renderedLines());
            scheduleWax(signPos);
        } else if (kind == PsdSignParser.Kind.SIGNAL) {
            SignalService.RegisterResult res = signalService.registerSignal(player, block, parsed.value());
            if (!res.isSuccess()) {
                if (res.cancelEvent()) {
                    event.setCancelled(true);
                } else {
                    applyLines(event, renderer.renderErrorLines());
                }
                messages.send(player, res.error());
                return;
            }
            applyLines(event, res.renderedLines());
            scheduleWax(signPos);
        } else {
            DoorService.RegisterResult res = doorService.registerDoor(player, block);
            if (!res.isSuccess()) {
                applyLines(event, renderer.renderErrorLines());
                messages.send(player, res.error());
                return;
            }
            applyLines(event, res.renderedLines());
            scheduleWax(signPos);
        }
    }

    @EventHandler(priority = EventPriority.HIGH, ignoreCancelled = true)
    public void onPlayerInteract(PlayerInteractEvent event) {
        if (event.getAction() != Action.RIGHT_CLICK_BLOCK) {
            return;
        }
        Block clicked = event.getClickedBlock();
        if (clicked == null) {
            return;
        }
        World world = clicked.getWorld();
        if (world == null || currentConfig().isWorldDisabled(world.getName())) {
            return;
        }
        BlockPos pos = toPos(clicked);

        // Always prevent MC 1.20+ edit screens and off-hand dye/wax/block actions on registered PSD signs.
        if (signalService.signalAt(pos) != null) {
            event.setCancelled(true);
            return;
        }

        if (doorService.doorAt(pos) != null) {
            event.setCancelled(true);
            if (event.getHand() != EquipmentSlot.HAND) {
                return;
            }
            if (!currentConfig().psd().enabled()) {
                return;
            }
            doorService.handleInteract(event.getPlayer(), clicked);
            return;
        }

        if (gateService.gateAt(pos) == null) {
            return;
        }

        event.setCancelled(true);
        if (event.getHand() != EquipmentSlot.HAND) {
            return;
        }
        if (!currentConfig().psd().enabled()) {
            return;
        }
        gateService.handleInteract(event.getPlayer(), clicked, event.getItem());
    }

    /**
     * Synchronizes linked {@code [Metro:gate]} signs when a rider cycles destination directly on a
     * classic rail-above {@code [Metro]} sign.
     */
    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = false)
    public void onPlatformSignInteractMonitor(PlayerInteractEvent event) {
        if (!currentConfig().psd().enabled()) {
            return;
        }
        if (event.getHand() != EquipmentSlot.HAND || event.getAction() != Action.RIGHT_CLICK_BLOCK) {
            return;
        }
        Block clicked = event.getClickedBlock();
        if (clicked == null) {
            return;
        }
        World world = clicked.getWorld();
        if (world == null || currentConfig().isWorldDisabled(world.getName())) {
            return;
        }
        MetroPlatform platform = registry.platformAtSign(toPos(clicked));
        if (platform != null && gateService.hasGatesForPlatform(platform.id())) {
            gateService.refreshGatesForPlatform(platform.id(), event.getPlayer().getName(), false);
        }
    }

    @EventHandler(priority = EventPriority.HIGH, ignoreCancelled = true)
    public void onBlockPlace(BlockPlaceEvent event) {
        Block placed = event.getBlockPlaced();
        if (placed == null || placed.getWorld() == null) {
            return;
        }
        if (screenDoor.isOpenDoorPosition(toPos(placed))) {
            event.setCancelled(true);
            messages.send(event.getPlayer(), "psd.gate.place-blocked");
        }
    }

    /**
     * Refreshes loaded {@code [Metro:gate]} signs on the same line when a new {@code [Metro]}
     * platform sign is created (so destination lists or arrival-only indicators stay current).
     */
    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    public void onPlatformSignCreatedMonitor(SignChangeEvent event) {
        if (!currentConfig().psd().enabled()) {
            return;
        }
        Block block = event.getBlock();
        if (block == null) {
            return;
        }
        World world = block.getWorld();
        if (world == null || currentConfig().isWorldDisabled(world.getName())) {
            return;
        }
        MetroPlatform platform = registry.platformAtSign(toPos(block));
        if (platform == null) {
            return;
        }
        MetroStation station = registry.station(platform.stationId());
        if (station != null) {
            gateService.refreshGatesForLine(station.lineId(), false);
        }
    }

    @EventHandler(priority = EventPriority.HIGH, ignoreCancelled = true)
    public void onBlockBreak(BlockBreakEvent event) {
        ProtectionGateway protection = metroService.protectionGateway();
        if (protection.isSyntheticProbe(event)) {
            return;
        }
        Block block = event.getBlock();
        if (block == null) {
            return;
        }
        World world = block.getWorld();
        if (world == null || currentConfig().isWorldDisabled(world.getName())) {
            return;
        }

        // Prevent breaking blocks belonging to an actively opening/open/closing screen door
        // (closes item-duplication window across the entire session lifetime).
        if (screenDoor.isOpenDoorPosition(toPos(block))) {
            event.setCancelled(true);
            return;
        }

        List<Block> affected = collectAffectedPsdSigns(block);
        if (affected.isEmpty()) {
            return;
        }

        // Validate permissions & region protection at HIGH with ZERO state mutations so HIGHEST
        // listeners or SignProtectListener on a shared support pillar can still cancel cleanly.
        Player player = event.getPlayer();
        PermissionService permissions = metroService.permissionService();
        if (!permissions.canDestroy(player)) {
            event.setCancelled(true);
            messages.send(player, "common.no-permission");
            return;
        }

        for (Block signBlock : affected) {
            MetroLine owningLine = resolveOwningLine(toPos(signBlock));
            if (owningLine != null && !permissions.canEditLine(player, owningLine)) {
                event.setCancelled(true);
                messages.send(player, "service.line.not-owner", owningLine.name());
                return;
            }
            if (!protection.allows(player, ProtectionGateway.Action.DESTROY, signBlock.getLocation())) {
                event.setCancelled(true);
                messages.send(player, "integration.protection.denied-destroy");
                return;
            }
        }
    }

    private MetroLine resolveOwningLine(BlockPos signPos) {
        GateRecord gate = gateService.gateAt(signPos);
        if (gate != null) {
            return resolveLineForPlatform(gate.platformId());
        }
        SignalRecord signal = signalService.signalAt(signPos);
        if (signal != null) {
            return resolveLineForPlatform(signal.platformId());
        }
        return null;
    }

    private MetroLine resolveLineForPlatform(java.util.UUID platformId) {
        MetroPlatform platform = registry.platform(platformId);
        if (platform == null) {
            return null;
        }
        MetroStation station = registry.station(platform.stationId());
        return station != null ? registry.line(station.lineId()) : null;
    }

    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    public void onBlockBreakMonitor(BlockBreakEvent event) {
        ProtectionGateway protection = metroService.protectionGateway();
        if (protection.isSyntheticProbe(event)) {
            return;
        }
        Block block = event.getBlock();
        if (block == null) {
            return;
        }
        World world = block.getWorld();
        if (world == null || currentConfig().isWorldDisabled(world.getName())) {
            return;
        }

        List<Block> affected = collectAffectedPsdSigns(block);
        if (affected.isEmpty()) {
            return;
        }

        Player player = event.getPlayer();
        for (Block signBlock : affected) {
            BlockPos pos = toPos(signBlock);
            if (gateService.gateAt(pos) != null) {
                gateService.removeGateAt(player, pos, false, false);
            } else if (signalService.signalAt(pos) != null) {
                signalService.removeSignalAt(player, pos, false, false);
            } else if (doorService.doorAt(pos) != null) {
                doorService.removeDoorAt(player, pos, false, false);
            }
        }
    }

    @EventHandler(priority = EventPriority.HIGH, ignoreCancelled = true)
    public void onEntityExplode(EntityExplodeEvent event) {
        Location loc = event.getLocation();
        World world = loc != null ? loc.getWorld() : null;
        if (world != null && currentConfig().isWorldDisabled(world.getName())) {
            return;
        }
        filterExplosionList(event.blockList());
    }

    @EventHandler(priority = EventPriority.HIGH, ignoreCancelled = true)
    public void onBlockExplode(BlockExplodeEvent event) {
        Block source = event.getBlock();
        World world = source != null ? source.getWorld() : null;
        if (world != null && currentConfig().isWorldDisabled(world.getName())) {
            return;
        }
        filterExplosionList(event.blockList());
    }

    @EventHandler(priority = EventPriority.HIGH, ignoreCancelled = true)
    public void onPistonExtend(BlockPistonExtendEvent event) {
        Block piston = event.getBlock();
        if (piston == null || isWorldDisabled(piston.getWorld())) {
            return;
        }
        BlockFace direction = event.getDirection();
        Optional<Block> headTarget = blockCompat.getRelativeIfLoaded(piston, direction);
        if (headTarget.isPresent() && isProtectedBlock(headTarget.get())) {
            event.setCancelled(true);
            return;
        }
        for (Block moved : event.getBlocks()) {
            if (isProtectedForPiston(moved, direction)) {
                event.setCancelled(true);
                return;
            }
        }
    }

    @EventHandler(priority = EventPriority.HIGH, ignoreCancelled = true)
    public void onPistonRetract(BlockPistonRetractEvent event) {
        Block piston = event.getBlock();
        if (piston == null || isWorldDisabled(piston.getWorld())) {
            return;
        }
        BlockFace direction = event.getDirection();
        for (Block moved : event.getBlocks()) {
            if (isProtectedForPiston(moved, direction)) {
                event.setCancelled(true);
                return;
            }
        }
    }

    @EventHandler(priority = EventPriority.HIGH, ignoreCancelled = true)
    public void onBlockFromTo(BlockFromToEvent event) {
        Block toBlock = event.getToBlock();
        if (toBlock == null || isWorldDisabled(toBlock.getWorld())) {
            return;
        }
        if (isProtectedBlock(toBlock)) {
            event.setCancelled(true);
        }
    }

    @EventHandler(priority = EventPriority.HIGH)
    public void onBlockRedstone(BlockRedstoneEvent event) {
        if (!signalService.hasActiveForcedOutputs()) {
            return;
        }
        Block block = event.getBlock();
        if (block == null || block.getWorld() == null) {
            return;
        }
        int forced = signalService.forcedCurrentAt(toPos(block));
        if (forced >= 0) {
            event.setNewCurrent(forced);
            if (forced > 0) {
                blockCompat.reinforceComparatorOutput(block, forced);
            }
        }
    }

    @EventHandler(priority = EventPriority.MONITOR)
    public void onChunkLoad(ChunkLoadEvent event) {
        if (event.getChunk() == null || event.getChunk().getWorld() == null) {
            return;
        }
        World world = event.getChunk().getWorld();
        manager.onChunkLoad(world.getUID(), event.getChunk().getX(), event.getChunk().getZ());
    }

    private void filterExplosionList(List<Block> blocks) {
        if (blocks == null || blocks.isEmpty()) {
            return;
        }
        Iterator<Block> it = blocks.iterator();
        while (it.hasNext()) {
            Block block = it.next();
            if (block != null && !isWorldDisabled(block.getWorld()) && isProtectedBlock(block)) {
                it.remove();
            }
        }
    }

    private boolean isProtectedForPiston(Block moved, BlockFace direction) {
        if (moved == null) {
            return false;
        }
        if (isProtectedBlock(moved)) {
            return true;
        }
        Optional<Block> destination = blockCompat.getRelativeIfLoaded(moved, direction);
        return destination.isPresent() && isProtectedBlock(destination.get());
    }

    private boolean isProtectedBlock(Block block) {
        if (block == null || block.getWorld() == null) {
            return false;
        }
        BlockPos pos = toPos(block);
        if (manager.isPsdSignPosition(pos) || screenDoor.isOpenDoorPosition(pos)) {
            return true;
        }
        for (Block attached : blockCompat.getAttachedWallSigns(block)) {
            if (manager.isPsdSignPosition(toPos(attached))) {
                return true;
            }
        }
        Optional<Block> below = blockCompat.getRelativeIfLoaded(block, BlockFace.DOWN);
        return below.isPresent()
                && blockCompat.isCeilingHangingSign(below.get())
                && manager.isPsdSignPosition(toPos(below.get()));
    }

    private List<Block> collectAffectedPsdSigns(Block brokenBlock) {
        List<Block> affected = new ArrayList<Block>();
        if (manager.isPsdSignPosition(toPos(brokenBlock))) {
            affected.add(brokenBlock);
        }
        for (Block attached : blockCompat.getAttachedWallSigns(brokenBlock)) {
            if (manager.isPsdSignPosition(toPos(attached))) {
                affected.add(attached);
            }
        }
        Optional<Block> below = blockCompat.getRelativeIfLoaded(brokenBlock, BlockFace.DOWN);
        if (below.isPresent()
                && blockCompat.isCeilingHangingSign(below.get())
                && manager.isPsdSignPosition(toPos(below.get()))) {
            affected.add(below.get());
        }
        return affected;
    }

    private void scheduleWax(final BlockPos signPos) {
        if (!signAccess.supportsWaxing() || !currentConfig().sign().waxSigns()) {
            return;
        }
        if (scheduler.isEnabled()) {
            scheduler.runLater(1L, new Runnable() {
                @Override
                public void run() {
                    if (manager.isPsdSignPosition(signPos)) {
                        signWriter.ensureWaxed(signPos);
                    }
                }
            });
        }
    }

    private static void applyLines(SignChangeEvent event, String[] lines) {
        if (lines == null) {
            return;
        }
        for (int i = 0; i < SignAccess.LINE_COUNT; i++) {
            String line = i < lines.length && lines[i] != null ? lines[i] : "";
            event.setLine(i, line);
        }
    }

    private boolean isWorldDisabled(World world) {
        return world == null || currentConfig().isWorldDisabled(world.getName());
    }

    private MetroConfig currentConfig() {
        MetroConfig cfg = configSupplier.get();
        return cfg != null ? cfg : MetroConfig.defaults();
    }

    private static BlockPos toPos(Block block) {
        return new BlockPos(block.getWorld().getUID(), block.getX(), block.getY(), block.getZ());
    }
}
