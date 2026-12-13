package com.github.xaxys.metro.listener;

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
import org.bukkit.event.block.BlockBreakEvent;
import org.bukkit.event.block.BlockExplodeEvent;
import org.bukkit.event.block.BlockFromToEvent;
import org.bukkit.event.block.BlockPistonExtendEvent;
import org.bukkit.event.block.BlockPistonRetractEvent;
import org.bukkit.event.entity.EntityExplodeEvent;

import com.github.xaxys.metro.command.PermissionService;
import com.github.xaxys.metro.compat.BlockCompat;
import com.github.xaxys.metro.config.MetroConfig;
import com.github.xaxys.metro.i18n.MessageService;
import com.github.xaxys.metro.model.BlockPos;
import com.github.xaxys.metro.model.Direction;
import com.github.xaxys.metro.model.MetroLine;
import com.github.xaxys.metro.model.MetroPlatform;
import com.github.xaxys.metro.model.MetroRouter;
import com.github.xaxys.metro.model.MetroStation;
import com.github.xaxys.metro.service.MetroService;
import com.github.xaxys.metro.service.ProtectionGateway;
import com.github.xaxys.metro.state.MetroRegistry;

/**
 * Hardened block protection listener for Metro signs, their support blocks, and platform/router
 * rails across player breaks, explosions, pistons, and fluids.
 *
 * <p>Design guarantees:
 * <ul>
 *   <li>{@link #onBlockBreak} runs at {@link EventPriority#HIGH} (before CoreProtect
 *       {@code MONITOR}), checks the broken block AND all attached wall signs on all 4 horizontal
 *       faces, and validates {@code metro.destroy} + {@link ProtectionGateway.Action#DESTROY} for
 *       EVERY affected sign BEFORE mutating any state.</li>
 *   <li>Ignores synthetic protection probes via {@link ProtectionGateway#isSyntheticProbe}.</li>
 *   <li>Never listens to {@code BlockPhysicsEvent} and never places {@code Material.STONE}.</li>
 * </ul>
 * </p>
 */
public final class SignProtectListener implements Listener {

    /** Permission required to physically destroy Metro signs. */
    public static final String PERM_DESTROY = "metro.destroy";

    private static final Direction[] CARDINAL_DIRECTIONS = {
        Direction.NORTH,
        Direction.SOUTH,
        Direction.EAST,
        Direction.WEST
    };

    private final MetroService metroService;
    private final MetroRegistry registry;
    private final BlockCompat blockCompat;
    private final Supplier<MetroConfig> configSupplier;
    private final MessageService messages;

    public SignProtectListener(
            MetroService metroService,
            MetroRegistry registry,
            BlockCompat blockCompat,
            Supplier<MetroConfig> configSupplier,
            MessageService messages) {
        this.metroService = Objects.requireNonNull(metroService, "metroService");
        this.registry = Objects.requireNonNull(registry, "registry");
        this.blockCompat = Objects.requireNonNull(blockCompat, "blockCompat");
        this.configSupplier = Objects.requireNonNull(configSupplier, "configSupplier");
        this.messages = Objects.requireNonNull(messages, "messages");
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

        List<Block> affectedSigns = collectAffectedMetroSigns(block);
        if (affectedSigns.isEmpty()) {
            return;
        }

        // Atomic pre-check at HIGH with ZERO state mutations so HIGHEST listeners or peer
        // listeners (such as PsdListener on a shared support pillar) can still cancel cleanly.
        Player player = event.getPlayer();
        PermissionService permissions = metroService.permissionService();
        if (!permissions.canDestroy(player)) {
            event.setCancelled(true);
            messages.send(player, "common.no-permission");
            return;
        }

        for (Block signBlock : affectedSigns) {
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
        MetroPlatform platform = registry.platformAtSign(signPos);
        if (platform != null) {
            MetroStation station = registry.station(platform.stationId());
            return station != null ? registry.line(station.lineId()) : null;
        }
        MetroRouter router = registry.routerAtSign(signPos);
        if (router != null) {
            return registry.line(router.lineId());
        }
        return null;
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

        List<Block> affectedSigns = collectAffectedMetroSigns(block);
        if (affectedSigns.isEmpty()) {
            return;
        }

        // Event survived all HIGH/HIGHEST cancellation checks: commit actual removals (re-checking
        // registry in case an earlier removal auto-deleted an empty line and cascade-deleted a
        // router attached to the same pillar).
        Player player = event.getPlayer();
        for (Block signBlock : affectedSigns) {
            BlockPos signPos = toPos(signBlock);
            if (registry.platformAtSign(signPos) != null) {
                metroService.removePlatformByPos(player, signPos, true, false);
            } else if (registry.routerAtSign(signPos) != null) {
                metroService.removeRouterByPos(player, signPos);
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

    private void filterExplosionList(List<Block> blocks) {
        if (blocks == null || blocks.isEmpty()) {
            return;
        }
        Iterator<Block> it = blocks.iterator();
        while (it.hasNext()) {
            Block block = it.next();
            if (block != null && !isWorldDisabled(block.getWorld()) && isProtectedForExplosion(block)) {
                it.remove();
            }
        }
    }

    private boolean isProtectedForExplosion(Block block) {
        if (isProtectedBlock(block)) {
            return true;
        }
        Optional<Block> above = blockCompat.getRelativeIfLoaded(block, BlockFace.UP);
        return above.isPresent() && isProtectedRailBlock(above.get());
    }

    private boolean isProtectedForPiston(Block moved, BlockFace direction) {
        if (moved == null) {
            return false;
        }
        if (isProtectedBlock(moved)) {
            return true;
        }
        // Moving the block supporting a platform or router rail breaks the rail above it.
        Optional<Block> above = blockCompat.getRelativeIfLoaded(moved, BlockFace.UP);
        if (above.isPresent() && isProtectedRailBlock(above.get())) {
            return true;
        }
        // Pushing a solid block into a Metro sign or rail destroys it.
        Optional<Block> destination = blockCompat.getRelativeIfLoaded(moved, direction);
        return destination.isPresent() && isProtectedBlock(destination.get());
    }

    private List<Block> collectAffectedMetroSigns(Block brokenBlock) {
        List<Block> affected = new ArrayList<Block>();
        BlockPos brokenPos = toPos(brokenBlock);
        if (registry.isMetroSignPosition(brokenPos)) {
            affected.add(brokenBlock);
        }
        for (Block attached : blockCompat.getAttachedWallSigns(brokenBlock)) {
            if (registry.isMetroSignPosition(toPos(attached))) {
                affected.add(attached);
            }
        }
        Optional<Block> below = blockCompat.getRelativeIfLoaded(brokenBlock, BlockFace.DOWN);
        if (below.isPresent()
                && blockCompat.isCeilingHangingSign(below.get())
                && registry.isMetroSignPosition(toPos(below.get()))) {
            affected.add(below.get());
        }
        return affected;
    }

    /**
     * Returns true if {@code block} is a Metro sign, a support block for an attached Metro wall
     * or ceiling hanging sign, a platform rail, or a router-controlled rail.
     */
    boolean isProtectedBlock(Block block) {
        if (block == null || block.getWorld() == null) {
            return false;
        }
        BlockPos pos = toPos(block);
        if (registry.isMetroPosition(pos)) {
            return true;
        }
        if (isProtectedRailBlock(block, pos)) {
            return true;
        }
        for (Block attached : blockCompat.getAttachedWallSigns(block)) {
            if (registry.isMetroSignPosition(toPos(attached))) {
                return true;
            }
        }
        Optional<Block> below = blockCompat.getRelativeIfLoaded(block, BlockFace.DOWN);
        return below.isPresent()
                && blockCompat.isCeilingHangingSign(below.get())
                && registry.isMetroSignPosition(toPos(below.get()));
    }

    private boolean isProtectedRailBlock(Block block) {
        if (block == null || block.getWorld() == null) {
            return false;
        }
        return isProtectedRailBlock(block, toPos(block));
    }

    private boolean isProtectedRailBlock(Block block, BlockPos pos) {
        if (registry.platformAtRail(pos) != null) {
            return true;
        }
        if (!blockCompat.isRail(block)) {
            return false;
        }
        for (Direction dir : CARDINAL_DIRECTIONS) {
            if (registry.routerForRail(pos, dir) != null) {
                return true;
            }
        }
        return false;
    }

    private boolean isWorldDisabled(World world) {
        return world == null || currentConfig().isWorldDisabled(world.getName());
    }

    private MetroConfig currentConfig() {
        MetroConfig config = configSupplier.get();
        return config != null ? config : MetroConfig.defaults();
    }

    private static BlockPos toPos(Block block) {
        return new BlockPos(block.getWorld().getUID(), block.getX(), block.getY(), block.getZ());
    }
}
