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
import org.bukkit.block.Block;
import org.bukkit.block.BlockFace;
import org.bukkit.block.Sign;
import org.bukkit.entity.Player;
import org.bukkit.event.block.SignChangeEvent;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import com.github.xaxys.metro.compat.SignAccess;
import com.github.xaxys.metro.config.MetroConfig;
import com.github.xaxys.metro.model.BlockPos;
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
}
