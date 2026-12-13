package com.github.xaxys.metro.listener;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import java.util.Collections;
import java.util.UUID;

import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.OfflinePlayer;
import org.bukkit.block.Block;
import org.bukkit.block.BlockFace;
import org.bukkit.block.Sign;
import org.bukkit.entity.Player;
import org.bukkit.event.block.SignChangeEvent;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import com.github.xaxys.metro.command.PermissionService;
import com.github.xaxys.metro.compat.SignAccess;
import com.github.xaxys.metro.config.CreationConfig;
import com.github.xaxys.metro.config.MetroConfig;
import com.github.xaxys.metro.fare.CreationCostService;
import com.github.xaxys.metro.fare.EconomyGateway;
import com.github.xaxys.metro.model.BlockPos;
import com.github.xaxys.metro.model.MetroLine;
import com.github.xaxys.metro.model.MetroPlatform;
import com.github.xaxys.metro.model.MetroRouter;
import com.github.xaxys.metro.service.ProtectionGateway;

class SignListenerTest {

    private ListenerTestHarness harness;
    private SignListener listener;
    private SignAccess signAccess;

    @BeforeEach
    void setUp() {
        harness = new ListenerTestHarness();
        signAccess = mock(SignAccess.class);
        when(signAccess.getEditedSide(any(SignChangeEvent.class))).thenReturn(SignAccess.Side.FRONT);
        when(signAccess.supportsWaxing()).thenReturn(true);
        when(signAccess.getFrontLines(any(Sign.class))).thenReturn(new String[] {"", "", "", ""});

        harness.rebuildWithSignAccess(signAccess);
        listener = new SignListener(
                harness.metroService,
                harness.registry,
                signAccess,
                harness.configRef::get,
                harness.messages,
                harness.scheduler);
    }

    @AfterEach
    void tearDown() {
        harness.close();
    }

    @Test
    void frontEditCreatesPlatformSignRendersLinesAndSchedulesWax() {
        Player player = harness.mockPlayer("Builder", true, true, true);
        harness.putRail(10, 64, 10);
        Block signBlock = harness.putWallSign(10, 65, 10, BlockFace.NORTH);

        SignChangeEvent event = new SignChangeEvent(
                signBlock, player, new String[] {"[Metro]", "Red", "0E", "Central"});
        listener.onSignChange(event);

        assertFalse(event.isCancelled());
        BlockPos pos = new BlockPos(harness.worldId, 10, 65, 10);
        MetroPlatform created = harness.registry.platformAtSign(pos);
        assertNotNull(created);
        assertTrue(event.getLine(0).contains("Metro"));
        assertTrue(event.getLine(1).contains("Red"));
        assertEquals("Central", event.getLine(3));

        // 1-tick deferred wax task executes cleanly
        harness.scheduler.advanceTicks(1);
        verify(signAccess, times(2)).setWaxed(any(Sign.class), eq(true));
    }

    @Test
    void frontEditCreatesRouterSignOnExistingLine() {
        Player player = harness.mockPlayer("Builder", true, true, true);
        harness.putRail(10, 64, 10);
        Block platSign = harness.putWallSign(10, 65, 10, BlockFace.NORTH);
        listener.onSignChange(new SignChangeEvent(
                platSign, player, new String[] {"[Metro]", "Red", "0E", "Central"}));

        Block routerSign = harness.putWallSign(15, 62, 10, BlockFace.WEST);
        SignChangeEvent event = new SignChangeEvent(
                routerSign, player, new String[] {"[Metro:router]", "Red", "0-2E", "S"});
        listener.onSignChange(event);

        assertFalse(event.isCancelled());
        MetroRouter router = harness.registry.routerAtSign(new BlockPos(harness.worldId, 15, 62, 10));
        assertNotNull(router);
        assertTrue(event.getLine(1).contains("Red"));
    }

    @Test
    void editingBackOfExistingMetroSignIsCancelled() {
        Player player = harness.mockPlayer("Builder", true, true, true);
        harness.putRail(10, 64, 10);
        Block signBlock = harness.putWallSign(10, 65, 10, BlockFace.NORTH);
        listener.onSignChange(new SignChangeEvent(
                signBlock, player, new String[] {"[Metro]", "Red", "0E", "Central"}));

        when(signAccess.getEditedSide(any(SignChangeEvent.class))).thenReturn(SignAccess.Side.BACK);
        SignChangeEvent backEdit = new SignChangeEvent(
                signBlock, player, new String[] {"Graffiti", "", "", ""});
        listener.onSignChange(backEdit);

        assertTrue(backEdit.isCancelled(), "Editing BACK of an existing Metro sign must be cancelled");
    }

    @Test
    void backSideCannotCreateNewMetroSign() {
        Player player = harness.mockPlayer("Builder", true, true, true);
        harness.putRail(10, 64, 10);
        Block signBlock = harness.putWallSign(10, 65, 10, BlockFace.NORTH);

        when(signAccess.getEditedSide(any(SignChangeEvent.class))).thenReturn(SignAccess.Side.BACK);
        SignChangeEvent backCreate = new SignChangeEvent(
                signBlock, player, new String[] {"[Metro]", "Red", "0E", "Central"});
        listener.onSignChange(backCreate);

        assertFalse(backCreate.isCancelled());
        assertNull(harness.registry.platformAtSign(new BlockPos(harness.worldId, 10, 65, 10)));
    }

    @Test
    void unauthorizedCreationWithoutPermissionOrProtectionIsCancelled() {
        harness.putRail(10, 64, 10);
        Block signBlock = harness.putWallSign(10, 65, 10, BlockFace.NORTH);

        Player noPerm = harness.mockPlayer("Guest", false, true, true);
        SignChangeEvent ev1 = new SignChangeEvent(
                signBlock, noPerm, new String[] {"[Metro]", "Red", "0E", "Central"});
        listener.onSignChange(ev1);
        assertTrue(ev1.isCancelled(), "Unauthorized creation without metro.create must be cancelled");
        assertNull(harness.registry.platformAtSign(new BlockPos(harness.worldId, 10, 65, 10)));

        Player builder = harness.mockPlayer("Builder", true, true, true);
        harness.metroService.setProtectionGateway(new ProtectionGateway() {
            @Override
            public boolean allows(Player p, Action action, Location location) {
                return action != Action.CREATE;
            }

            @Override
            public boolean canEnter(Player p, Location location) {
                return true;
            }
        });
        SignChangeEvent ev2 = new SignChangeEvent(
                signBlock, builder, new String[] {"[Metro]", "Red", "0E", "Central"});
        listener.onSignChange(ev2);
        assertTrue(ev2.isCancelled(), "Protection CREATE deny must cancel sign creation");
        assertNull(harness.registry.platformAtSign(new BlockPos(harness.worldId, 10, 65, 10)));
    }

    @Test
    void disabledWorldSkipsSignChange() {
        harness.disableWorld("world");
        Player player = harness.mockPlayer("Builder", true, true, true);
        harness.putRail(10, 64, 10);
        Block signBlock = harness.putWallSign(10, 65, 10, BlockFace.NORTH);

        SignChangeEvent ev = new SignChangeEvent(
                signBlock, player, new String[] {"[Metro]", "Red", "0E", "Central"});
        listener.onSignChange(ev);

        assertFalse(ev.isCancelled());
        assertNull(harness.registry.platformAtSign(new BlockPos(harness.worldId, 10, 65, 10)));
    }

    @Test
    void standingSignChecksPermissionFirstAndUsesUnsupportedTypeKeyWhenAuthorized() {
        harness.putRail(12, 64, 12);
        Block standingSign = harness.putSolidBlock(12, 65, 12, Material.SIGN);

        // Unauthorized player on standing sign must receive common.no-permission, not unsupported-type
        Player guest = harness.mockPlayer("Guest", false, false, true);
        String expectedNoPerm = harness.messages.formatPrefixed(guest, "common.no-permission");
        SignChangeEvent guestEvent = new SignChangeEvent(
                standingSign, guest, new String[] {"[Metro]", "Red", "0E", "Central"});
        listener.onSignChange(guestEvent);
        assertTrue(guestEvent.isCancelled());
        verify(guest).sendMessage(eq(expectedNoPerm));

        // Authorized player on standing sign must receive service.sign.unsupported-type
        Player builder = harness.mockPlayer("Builder", true, true, true);
        String expectedUnsupported = harness.messages.formatPrefixed(builder, "service.sign.unsupported-type");
        SignChangeEvent builderEvent = new SignChangeEvent(
                standingSign, builder, new String[] {"[Metro]", "Red", "0E", "Central"});
        listener.onSignChange(builderEvent);
        assertTrue(builderEvent.isCancelled());
        verify(builder).sendMessage(eq(expectedUnsupported));
        assertNull(harness.registry.platformAtSign(new BlockPos(harness.worldId, 12, 65, 12)));
    }

    @Test
    void externalPsdSignPositionGuardPreventsOverlappingMetroSignCreation() {
        Player builder = harness.mockPlayer("Builder", true, true, true);
        harness.putRail(25, 64, 25);
        Block psdOccupied = harness.putWallSign(25, 65, 25, BlockFace.NORTH);
        BlockPos psdPos = new BlockPos(harness.worldId, 25, 65, 25);

        SignListener guarded = new SignListener(
                harness.metroService,
                harness.registry,
                signAccess,
                harness.configRef::get,
                harness.messages,
                harness.scheduler,
                pos -> psdPos.equals(pos));

        SignChangeEvent event = new SignChangeEvent(
                psdOccupied, builder, new String[] {"[Metro]", "Red", "0E", "Overlap"});
        guarded.onSignChange(event);

        assertTrue(event.isCancelled(), "SignListener must cancel edits on registered PSD sign positions");
        assertNull(harness.registry.platformAtSign(psdPos),
                "Overlapping Metro platform must not be registered on a PSD sign position");
    }

    @Test
    void antiHijackGuardsExistingLineForPlatformAndRouterSignsAcrossAllAuthPaths() {
        Player owner = harness.mockPlayer("Owner", true, true, true);
        Player stranger = harness.mockPlayer("Stranger", true, true, true);
        Player manager = harness.mockPlayer("Manager", true, true, true);
        Player resAdmin = harness.mockPlayer("ResAdmin", true, true, true);
        Player editNodeUser = harness.mockPlayer("EditNode", true, true, true);
        when(editNodeUser.hasPermission("metro.edit.red")).thenReturn(true);

        // Owner creates line Red at (10, 65, 10) -> anchor location is (10, 65, 10)
        harness.putRail(10, 64, 10);
        Block originSign = harness.putWallSign(10, 65, 10, BlockFace.NORTH);
        listener.onSignChange(new SignChangeEvent(
                originSign, owner, new String[] {"[Metro]", "Red", "0E", "Central"}));
        MetroLine red = harness.registry.lineByName("Red");
        assertNotNull(red);

        // Stranger tries to attach a station on Red -> cancelled with service.line.not-owner!
        harness.putRail(20, 64, 10);
        Block hijackPlat = harness.putWallSign(20, 65, 10, BlockFace.NORTH);
        String expectedDenied = harness.messages.formatPrefixed(stranger, "service.line.not-owner", "Red");
        SignChangeEvent hijackPlatEvt = new SignChangeEvent(
                hijackPlat, stranger, new String[] {"[Metro]", "Red", "1E", "Hijack"});
        listener.onSignChange(hijackPlatEvt);
        assertTrue(hijackPlatEvt.isCancelled());
        verify(stranger).sendMessage(eq(expectedDenied));
        assertNull(harness.registry.platformAtSign(new BlockPos(harness.worldId, 20, 65, 10)));

        // Stranger tries to place a router on Red -> cancelled with service.line.not-owner!
        Block hijackRouter = harness.putWallSign(15, 62, 10, BlockFace.WEST);
        SignChangeEvent hijackRouterEvt = new SignChangeEvent(
                hijackRouter, stranger, new String[] {"[Metro:router]", "Red", "0E", "S"});
        listener.onSignChange(hijackRouterEvt);
        assertTrue(hijackRouterEvt.isCancelled());
        verify(stranger, times(2)).sendMessage(eq(expectedDenied));
        assertNull(harness.registry.routerAtSign(new BlockPos(harness.worldId, 15, 62, 10)));

        // Trusted manager (zero Residence) CAN add station on Red
        harness.metroService.addLineManager(owner, "Red", manager.getUniqueId(), "Manager");
        SignChangeEvent mgrEvt = new SignChangeEvent(
                hijackPlat, manager, new String[] {"[Metro]", "Red", "1E", "East"});
        listener.onSignChange(mgrEvt);
        assertFalse(mgrEvt.isCancelled());
        assertNotNull(harness.registry.platformAtSign(new BlockPos(harness.worldId, 20, 65, 10)));

        // Residence delegation on anchor (10, 65, 10) allows ResAdmin to add router on Red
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
                return resAdmin.getUniqueId().equals(p.getUniqueId())
                        && anchorLocation != null
                        && anchorLocation.getBlockX() == 10
                        && anchorLocation.getBlockY() == 65
                        && anchorLocation.getBlockZ() == 10;
            }
        });
        SignChangeEvent resEvt = new SignChangeEvent(
                hijackRouter, resAdmin, new String[] {"[Metro:router]", "Red", "0E", "S"});
        listener.onSignChange(resEvt);
        assertFalse(resEvt.isCancelled());
        assertNotNull(harness.registry.routerAtSign(new BlockPos(harness.worldId, 15, 62, 10)));

        // Per-line metro.edit.red allows attaching another station
        harness.putRail(30, 64, 10);
        Block editNodeSign = harness.putWallSign(30, 65, 10, BlockFace.NORTH);
        SignChangeEvent editNodeEvt = new SignChangeEvent(
                editNodeSign, editNodeUser, new String[] {"[Metro]", "Red", "2W", "West"});
        listener.onSignChange(editNodeEvt);
        assertFalse(editNodeEvt.isCancelled());
        assertNotNull(harness.registry.platformAtSign(new BlockPos(harness.worldId, 30, 65, 10)));
    }

    @Test
    void creationCostChargesLineStationRouterSkipsAttachAndRefundsOnServiceFailure() {
        MetroConfig base = harness.configRef.get();
        CreationConfig creationCfg = new CreationConfig(
                true, true, 100.0, 40.0, 15.0, "EMERALD", 0, 0, 0, 1, 2);
        harness.configRef.set(new MetroConfig(
                base.debug(), base.locale(), base.storage(), base.cart(), base.sign(),
                base.disabledWorlds(), base.migration(), base.integration(), base.fare(),
                base.psd(), creationCfg));

        final double[] balance = {200.0};
        EconomyGateway econ = new EconomyGateway() {
            @Override
            public boolean isAvailable() {
                return true;
            }

            @Override
            public double getBalance(OfflinePlayer p) {
                return balance[0];
            }

            @Override
            public boolean withdraw(OfflinePlayer p, double amount) {
                if (balance[0] < amount) {
                    return false;
                }
                balance[0] -= amount;
                return true;
            }

            @Override
            public boolean deposit(OfflinePlayer p, double amount) {
                balance[0] += amount;
                return true;
            }

            @Override
            public String format(double amount) {
                return String.format("$%1$.2f", Double.valueOf(amount));
            }
        };

        CreationCostService costService = new CreationCostService(
                harness.registry,
                harness.configRef::get,
                harness.metroService.permissionService(),
                harness.messages,
                () -> econ);
        SignListener paidListener = new SignListener(
                harness.metroService,
                harness.registry,
                signAccess,
                harness.configRef::get,
                harness.messages,
                harness.scheduler,
                null,
                costService);

        Player builder = harness.mockPlayer("FranchiseOwner", true, true, true);

        // 1. Create new line Red -> charges $100 (balance: 200 -> 100)
        harness.putRail(10, 64, 10);
        Block s0 = harness.putWallSign(10, 65, 10, BlockFace.NORTH);
        SignChangeEvent createLine = new SignChangeEvent(s0, builder, new String[] {"[Metro]", "Red", "0E", "Alpha"});
        paidListener.onSignChange(createLine);
        assertFalse(createLine.isCancelled());
        assertEquals(100.0, balance[0], 1e-9);

        // 2. Attach second platform to EXISTING station Alpha -> FREE (balance stays 100!)
        harness.putRail(10, 64, 12);
        Block s0p2 = harness.putWallSign(10, 65, 12, BlockFace.SOUTH);
        SignChangeEvent attachPlat = new SignChangeEvent(s0p2, builder, new String[] {"[Metro]", "Red", "0W", "Alpha"});
        paidListener.onSignChange(attachPlat);
        assertFalse(attachPlat.isCancelled());
        assertEquals(100.0, balance[0], 1e-9);

        // 3. Failed station creation (no rail under sign!) -> automatically refunds $40 (balance stays 100!)
        Block missingRailSign = harness.putWallSign(18, 65, 10, BlockFace.NORTH);
        SignChangeEvent failedStation = new SignChangeEvent(
                missingRailSign, builder, new String[] {"[Metro]", "Red", "1E", "NoRail"});
        paidListener.onSignChange(failedStation);
        assertEquals(100.0, balance[0], 1e-9, "Failed station sign creation must refund creation fee");
        assertNull(harness.registry.platformAtSign(new BlockPos(harness.worldId, 18, 65, 10)));

        // 4. Valid new station Beta -> charges $40 (balance: 100 -> 60)
        harness.putRail(20, 64, 10);
        Block s1 = harness.putWallSign(20, 65, 10, BlockFace.NORTH);
        paidListener.onSignChange(new SignChangeEvent(s1, builder, new String[] {"[Metro]", "Red", "1E", "Beta"}));
        assertEquals(60.0, balance[0], 1e-9);

        // 5. Third station exceeds max-stations-per-line=2 -> denied BEFORE charging (balance stays 60!)
        harness.putRail(30, 64, 10);
        Block s2 = harness.putWallSign(30, 65, 10, BlockFace.NORTH);
        SignChangeEvent quotaStation = new SignChangeEvent(
                s2, builder, new String[] {"[Metro]", "Red", "2E", "Gamma"});
        paidListener.onSignChange(quotaStation);
        assertTrue(quotaStation.isCancelled());
        assertEquals(60.0, balance[0], 1e-9);

        // 6. Router on Red -> charges $15 (balance: 60 -> 45)
        Block routerSign = harness.putWallSign(15, 62, 10, BlockFace.WEST);
        SignChangeEvent routerEvt = new SignChangeEvent(
                routerSign, builder, new String[] {"[Metro:router]", "Red", "0E", "S"});
        paidListener.onSignChange(routerEvt);
        assertFalse(routerEvt.isCancelled());
        assertEquals(45.0, balance[0], 1e-9);

        // 7. Second new line exceeds max-lines-per-player=1 -> denied BEFORE charging (balance stays 45!)
        harness.putRail(40, 64, 40);
        Block secondLine = harness.putWallSign(40, 65, 40, BlockFace.NORTH);
        SignChangeEvent quotaLine = new SignChangeEvent(
                secondLine, builder, new String[] {"[Metro]", "Blue", "0E", "Start"});
        paidListener.onSignChange(quotaLine);
        assertTrue(quotaLine.isCancelled());
        assertEquals(45.0, balance[0], 1e-9);
    }
}
