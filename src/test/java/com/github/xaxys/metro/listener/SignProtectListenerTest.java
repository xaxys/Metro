package com.github.xaxys.metro.listener;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doReturn;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.spy;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.List;

import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.block.Block;
import org.bukkit.block.BlockFace;
import org.bukkit.entity.Entity;
import org.bukkit.entity.Player;
import org.bukkit.event.Event;
import org.bukkit.event.block.BlockBreakEvent;
import org.bukkit.event.block.BlockExplodeEvent;
import org.bukkit.event.block.BlockFromToEvent;
import org.bukkit.event.block.BlockPistonExtendEvent;
import org.bukkit.event.block.BlockPistonRetractEvent;
import org.bukkit.event.entity.EntityExplodeEvent;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import com.github.xaxys.metro.command.PermissionService;
import com.github.xaxys.metro.compat.BlockCompat;
import com.github.xaxys.metro.model.BlockPos;
import com.github.xaxys.metro.model.Direction;
import com.github.xaxys.metro.model.PlatformBound;
import com.github.xaxys.metro.model.RouterRule;
import com.github.xaxys.metro.service.ProtectionGateway;

class SignProtectListenerTest {

    private ListenerTestHarness harness;
    private SignProtectListener listener;

    private Block pillarBlock;
    private Block northSignBlock;
    private Block southSignBlock;
    private Block northRailBlock;
    private Block southRailBlock;
    private Block routerRailBlock;
    private Block routerSignBlock;
    private BlockPos northSignPos;
    private BlockPos southSignPos;
    private BlockPos routerSignPos;
    private Player lineOwner;

    @BeforeEach
    void setUp() {
        harness = new ListenerTestHarness();
        listener = new SignProtectListener(
                harness.metroService,
                harness.registry,
                harness.blockCompat,
                harness.configRef::get,
                harness.messages);

        // Multi-sign support pillar at (10, 65, 10) holding TWO wall signs on NORTH and SOUTH faces!
        pillarBlock = harness.putSolidBlock(10, 65, 10, Material.STONE);
        northRailBlock = harness.putRail(10, 64, 9);
        southRailBlock = harness.putRail(10, 64, 11);
        northSignBlock = harness.putWallSign(10, 65, 9, BlockFace.NORTH);
        southSignBlock = harness.putWallSign(10, 65, 11, BlockFace.SOUTH);
        northSignPos = new BlockPos(harness.worldId, 10, 65, 9);
        southSignPos = new BlockPos(harness.worldId, 10, 65, 11);

        // Router controlling rail at (20, 64, 10), incoming from WEST -> sign at (19, 62, 10) facing WEST
        routerRailBlock = harness.putRail(20, 64, 10);
        routerSignBlock = harness.putWallSign(19, 62, 10, BlockFace.WEST);
        routerSignPos = new BlockPos(harness.worldId, 19, 62, 10);

        lineOwner = harness.mockPlayer("Admin", true, true, true);
        harness.metroService.createOrAttachPlatform(
                lineOwner, northSignPos, Direction.NORTH, "Green", 0, Direction.EAST, PlatformBound.FORWARD, "Hub");
        harness.metroService.createOrAttachPlatform(
                lineOwner, southSignPos, Direction.SOUTH, "Green", 0, Direction.WEST, PlatformBound.BACKWARD, "Hub");
        harness.metroService.createRouter(
                lineOwner, routerSignPos, Direction.WEST, "Green", RouterRule.parse("0E"), RouterRule.empty());
    }

    @AfterEach
    void tearDown() {
        harness.close();
    }

    @Test
    void multiSignSupportBlockBreakIsAtomicWhenAnyAttachedSignDenied() {
        // Line owner has metro.destroy; protection gateway denies South sign (e.g. claim border cuts pillar!)
        harness.metroService.setProtectionGateway(new ProtectionGateway() {
            @Override
            public boolean allows(Player p, Action action, Location location) {
                return !(action == Action.DESTROY && location.getBlockZ() == 11);
            }

            @Override
            public boolean canEnter(Player p, Location location) {
                return true;
            }
        });

        BlockBreakEvent breakPillar = new BlockBreakEvent(pillarBlock, lineOwner);
        listener.onBlockBreak(breakPillar);

        assertTrue(breakPillar.isCancelled(), "Break must be cancelled if ANY attached Metro sign is denied");
        assertNotNull(harness.registry.platformAtSign(northSignPos),
                "North sign must NOT be partially removed when South sign check fails");
        assertNotNull(harness.registry.platformAtSign(southSignPos));
        assertNotNull(harness.registry.lineByName("Green"));
    }

    @Test
    void multiSignSupportBlockBreakWithoutDestroyPermissionCancelsCleanly() {
        Player player = harness.mockPlayer("Guest", false, false, true);
        BlockBreakEvent breakPillar = new BlockBreakEvent(pillarBlock, player);
        listener.onBlockBreak(breakPillar);

        assertTrue(breakPillar.isCancelled());
        assertNotNull(harness.registry.platformAtSign(northSignPos));
        assertNotNull(harness.registry.platformAtSign(southSignPos));
    }

    @Test
    void multiSignSupportBlockBreakAllowedRemovesBothPlatformsStationEmptyLineAndCascadeRouter() {
        BlockBreakEvent breakPillar = new BlockBreakEvent(pillarBlock, lineOwner);
        listener.onBlockBreak(breakPillar);

        assertFalse(breakPillar.isCancelled());
        // HIGH phase performs zero state mutations until MONITOR confirms event survived HIGHEST!
        assertNotNull(harness.registry.platformAtSign(northSignPos));
        assertNotNull(harness.registry.platformAtSign(southSignPos));

        listener.onBlockBreakMonitor(breakPillar);
        assertNull(harness.registry.platformAtSign(northSignPos));
        assertNull(harness.registry.platformAtSign(southSignPos));
        assertNull(harness.registry.lineByName("Green"),
                "Removing last station via physical break must auto-delete empty line");
        assertNull(harness.registry.routerAtSign(routerSignPos),
                "Auto-deleting empty line must cascade-delete its routers");
    }

    @Test
    void highestPriorityCancellationBetweenHighAndMonitorLeavesDatabaseIntact() {
        BlockBreakEvent breakPillar = new BlockBreakEvent(pillarBlock, lineOwner);

        // HIGH passes (admin has metro.destroy and protection allows)
        listener.onBlockBreak(breakPillar);
        assertFalse(breakPillar.isCancelled());

        // Another plugin (spawn protection / anti-grief) cancels at HIGHEST before MONITOR!
        breakPillar.setCancelled(true);

        // MONITOR has ignoreCancelled=true so Bukkit does not invoke it -> DB remains 100% intact!
        assertNotNull(harness.registry.platformAtSign(northSignPos));
        assertNotNull(harness.registry.platformAtSign(southSignPos));
        assertNotNull(harness.registry.lineByName("Green"));
        assertNotNull(harness.registry.routerAtSign(routerSignPos));
    }

    @Test
    void syntheticProtectionProbeEventIsIgnored() {
        Player guest = harness.mockPlayer("Guest", false, false, true);
        BlockBreakEvent probe = new BlockBreakEvent(northSignBlock, guest);
        harness.metroService.setProtectionGateway(new ProtectionGateway() {
            @Override
            public boolean allows(Player p, Action action, Location location) {
                return true;
            }

            @Override
            public boolean canEnter(Player p, Location location) {
                return true;
            }

            @Override
            public boolean isSyntheticProbe(Event event) {
                return event == probe;
            }
        });

        listener.onBlockBreak(probe);
        assertFalse(probe.isCancelled());
        assertNotNull(harness.registry.platformAtSign(northSignPos));
    }

    @Test
    void explosionsStripMetroSignsSupportBlocksAndRailsFromBlockList() {
        Block ordinaryStone = harness.putSolidBlock(50, 64, 50, Material.STONE);
        Block underNorthRail = harness.putSolidBlock(10, 63, 9, Material.STONE);
        List<Block> entityBlocks = new ArrayList<Block>(Arrays.asList(
                northSignBlock, pillarBlock, northRailBlock, underNorthRail,
                routerSignBlock, routerRailBlock, ordinaryStone));
        EntityExplodeEvent entityExplode = new EntityExplodeEvent(
                mock(Entity.class), new Location(harness.world, 10, 65, 10), entityBlocks, 1.0f);
        listener.onEntityExplode(entityExplode);

        assertEquals(Collections.singletonList(ordinaryStone), entityExplode.blockList(),
                "EntityExplodeEvent must protect Metro signs, support blocks, and platform/router rails");

        List<Block> blockExplodeList = new ArrayList<Block>(Arrays.asList(
                southSignBlock, pillarBlock, southRailBlock, ordinaryStone));
        BlockExplodeEvent blockExplode = new BlockExplodeEvent(ordinaryStone, blockExplodeList, 1.0f);
        listener.onBlockExplode(blockExplode);

        assertEquals(Collections.singletonList(ordinaryStone), blockExplode.blockList());
    }

    @Test
    void pistonsAndFluidsAreCancelledWhenAffectingMetroSignsSupportBlocksOrRails() {
        Block piston = harness.putSolidBlock(9, 65, 10, Material.PISTON);

        // Piston pushing the support pillar directly
        BlockPistonExtendEvent pushPillar = new BlockPistonExtendEvent(
                piston, Collections.singletonList(pillarBlock), BlockFace.EAST);
        listener.onPistonExtend(pushPillar);
        assertTrue(pushPillar.isCancelled());

        // Piston pushing a block underneath the platform rail (which would drop the rail)
        Block underRail = harness.putSolidBlock(10, 63, 9, Material.STONE);
        BlockPistonExtendEvent pushUnderRail = new BlockPistonExtendEvent(
                harness.putSolidBlock(9, 63, 9, Material.PISTON),
                Collections.singletonList(underRail), BlockFace.EAST);
        listener.onPistonExtend(pushUnderRail);
        assertTrue(pushUnderRail.isCancelled());

        // Piston retracting support pillar
        BlockPistonRetractEvent retractPillar = new BlockPistonRetractEvent(
                piston, Collections.singletonList(pillarBlock), BlockFace.WEST);
        listener.onPistonRetract(retractPillar);
        assertTrue(retractPillar.isCancelled());

        // Fluid flowing into platform rail, router rail, or sign is cancelled
        Block waterSource = harness.putSolidBlock(10, 64, 8, Material.WATER);
        BlockFromToEvent floodPlatformRail = new BlockFromToEvent(waterSource, northRailBlock);
        listener.onBlockFromTo(floodPlatformRail);
        assertTrue(floodPlatformRail.isCancelled());

        BlockFromToEvent floodRouterRail = new BlockFromToEvent(waterSource, routerRailBlock);
        listener.onBlockFromTo(floodRouterRail);
        assertTrue(floodRouterRail.isCancelled());

        BlockFromToEvent floodSign = new BlockFromToEvent(waterSource, northSignBlock);
        listener.onBlockFromTo(floodSign);
        assertTrue(floodSign.isCancelled());

        // Ordinary air block is NOT blocked
        Block ordinaryAir = harness.putSolidBlock(30, 64, 30, Material.AIR);
        BlockFromToEvent normalFlow = new BlockFromToEvent(waterSource, ordinaryAir);
        listener.onBlockFromTo(normalFlow);
        assertFalse(normalFlow.isCancelled());
    }

    @Test
    void ceilingHangingSignSupportBlockAboveIsProtectedAcrossBreakExplosionAndPiston() {
        // Place ceiling block at (30, 66, 30), ceiling hanging sign at (30, 65, 30), rail at (30, 64, 30)
        Block ceilingSupport = harness.putSolidBlock(30, 66, 30, Material.STONE);
        Block hangingSign = harness.putSolidBlock(30, 65, 30, Material.WALL_SIGN);
        harness.putRail(30, 64, 30);
        BlockPos hangingPos = new BlockPos(harness.worldId, 30, 65, 30);

        BlockCompat spiedBlocks = spy(BlockCompat.createDefault());
        doReturn(true).when(spiedBlocks).isCeilingHangingSign(hangingSign);
        SignProtectListener hangingListener = new SignProtectListener(
                harness.metroService,
                harness.registry,
                spiedBlocks,
                harness.configRef::get,
                harness.messages);

        harness.metroService.createOrAttachPlatform(
                lineOwner, hangingPos, null, "Green", 1, Direction.EAST, PlatformBound.BOTH, "Ceiling");
        assertNotNull(harness.registry.platformAtSign(hangingPos));

        // 1. Break ceiling support without metro.destroy -> cancelled!
        Player guest = harness.mockPlayer("Guest", false, false, true);
        BlockBreakEvent deniedBreak = new BlockBreakEvent(ceilingSupport, guest);
        hangingListener.onBlockBreak(deniedBreak);
        assertTrue(deniedBreak.isCancelled(), "Breaking block above ceiling hanging Metro sign must require metro.destroy");
        assertNotNull(harness.registry.platformAtSign(hangingPos));

        // 2. Explosion hitting ceiling support -> stripped from blockList()!
        Block ordinary = harness.putSolidBlock(40, 66, 40, Material.STONE);
        List<Block> explodeBlocks = new ArrayList<Block>(Arrays.asList(ceilingSupport, ordinary));
        EntityExplodeEvent explode = new EntityExplodeEvent(
                mock(Entity.class), new Location(harness.world, 30, 66, 30), explodeBlocks, 1.0f);
        hangingListener.onEntityExplode(explode);
        assertEquals(Collections.singletonList(ordinary), explode.blockList(),
                "Explosion must not destroy support block above ceiling hanging Metro sign");

        // 3. Piston pushing ceiling support -> cancelled!
        Block piston = harness.putSolidBlock(29, 66, 30, Material.PISTON);
        BlockPistonExtendEvent pushCeiling = new BlockPistonExtendEvent(
                piston, Collections.singletonList(ceilingSupport), BlockFace.EAST);
        hangingListener.onPistonExtend(pushCeiling);
        assertTrue(pushCeiling.isCancelled(), "Piston must not move support block above ceiling hanging Metro sign");

        // 4. Break ceiling support with metro.destroy + protection allowed -> removes hanging platform cleanly!
        BlockBreakEvent allowedBreak = new BlockBreakEvent(ceilingSupport, lineOwner);
        hangingListener.onBlockBreak(allowedBreak);
        assertFalse(allowedBreak.isCancelled());
        hangingListener.onBlockBreakMonitor(allowedBreak);
        assertNull(harness.registry.platformAtSign(hangingPos));
    }

    @Test
    void antiHijackOnBreakDeniesNonOwnerWithDestroyPermAndAllowsManagerDelegatedAndEditAny() {
        // Stranger has metro.destroy but does NOT own Green -> denied on direct sign and shared pillar!
        Player stranger = harness.mockPlayer("Stranger", true, true, true);
        String expectedDenied = harness.messages.formatPrefixed(stranger, "service.line.not-owner", "Green");

        BlockBreakEvent breakSign = new BlockBreakEvent(northSignBlock, stranger);
        listener.onBlockBreak(breakSign);
        assertTrue(breakSign.isCancelled());
        verify(stranger).sendMessage(eq(expectedDenied));
        assertNotNull(harness.registry.platformAtSign(northSignPos));

        BlockBreakEvent breakPillar = new BlockBreakEvent(pillarBlock, stranger);
        listener.onBlockBreak(breakPillar);
        assertTrue(breakPillar.isCancelled());
        assertNotNull(harness.registry.platformAtSign(southSignPos));

        // Trusted manager with metro.destroy CAN pass HIGH check on Green
        Player manager = harness.mockPlayer("Manager", true, true, true);
        harness.metroService.addLineManager(lineOwner, "Green", manager.getUniqueId(), "Manager");
        BlockBreakEvent managerBreak = new BlockBreakEvent(routerSignBlock, manager);
        listener.onBlockBreak(managerBreak);
        assertFalse(managerBreak.isCancelled());

        // Residence delegated admin with metro.destroy CAN pass HIGH check on Green
        Player resAdmin = harness.mockPlayer("ResAdmin", true, true, true);
        harness.metroService.setProtectionGateway(new ProtectionGateway() {
            @Override
            public boolean allows(Player p, Action action, Location location) {
                return true;
            }

            @Override
            public boolean canEnter(Player p, Location location) {
                return true;
            }

            @Override
            public boolean hasLineAdminDelegation(Player p, Location anchorLocation) {
                return resAdmin.getUniqueId().equals(p.getUniqueId()) && anchorLocation != null;
            }
        });
        BlockBreakEvent resBreak = new BlockBreakEvent(northSignBlock, resAdmin);
        listener.onBlockBreak(resBreak);
        assertFalse(resBreak.isCancelled());
        harness.metroService.setProtectionGateway(ProtectionGateway.ALLOW_ALL);

        // Player with metro.destroy + metro.line.edit.any CAN break any line's signs
        Player staff = harness.mockPlayer("Staff", false, true, true);
        when(staff.hasPermission(PermissionService.LINE_EDIT_ANY)).thenReturn(true);
        BlockBreakEvent staffBreak = new BlockBreakEvent(northSignBlock, staff);
        listener.onBlockBreak(staffBreak);
        assertFalse(staffBreak.isCancelled());
    }
}
