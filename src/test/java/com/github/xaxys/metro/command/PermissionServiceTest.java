package com.github.xaxys.metro.command;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import java.util.Arrays;
import java.util.Collections;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicReference;

import org.bukkit.Location;
import org.bukkit.command.CommandSender;
import org.bukkit.entity.Player;
import org.junit.jupiter.api.Test;

import com.github.xaxys.metro.command.PermissionService.LineAction;
import com.github.xaxys.metro.config.FareConfig;
import com.github.xaxys.metro.config.MetroConfig;
import com.github.xaxys.metro.model.LineMode;
import com.github.xaxys.metro.model.MetroLine;
import com.github.xaxys.metro.service.ProtectionGateway;

class PermissionServiceTest {

    private static final UUID ALICE_ID = UUID.fromString("00000000-0000-0000-0000-000000000001");
    private static final UUID BOB_ID = UUID.fromString("00000000-0000-0000-0000-000000000002");

    private final PermissionService perms = new PermissionService();

    @Test
    void adminNodeGrantsAllFixedAndLineScopedPermissions() {
        Player admin = playerWithPerms(ALICE_ID, PermissionService.ADMIN);
        MetroLine line = new MetroLine(UUID.randomUUID(), "Red", LineMode.NORMAL, 0.4, BOB_ID);

        assertTrue(perms.isAdmin(admin));
        assertTrue(perms.canUse(admin));
        assertTrue(perms.canInfo(admin));
        assertTrue(perms.canInfoVerbose(admin));
        assertTrue(perms.canCreate(admin));
        assertTrue(perms.canDestroy(admin));
        assertTrue(perms.canReload(admin));
        assertTrue(perms.hasFreeFare(admin));
        for (LineAction action : LineAction.values()) {
            assertTrue(perms.hasGlobal(admin, action));
            assertTrue(perms.can(admin, action, line));
        }
    }

    @Test
    void evaluatesGlobalPerLineAndCreatorScopedCheckOrder() {
        MetroLine aliceLine = new MetroLine(UUID.randomUUID(), "Red", LineMode.NORMAL, 0.4, ALICE_ID);
        MetroLine bobLine = new MetroLine(UUID.randomUUID(), "Blue", LineMode.NORMAL, 0.4, BOB_ID);
        MetroLine legacyLine = new MetroLine(UUID.randomUUID(), "Old", LineMode.NORMAL, 0.4, null);

        // Global metro.speed grants every line
        Player speedMod = playerWithPerms(BOB_ID, "metro.speed");
        assertTrue(perms.can(speedMod, LineAction.SPEED, aliceLine));
        assertTrue(perms.can(speedMod, LineAction.SPEED, legacyLine));
        assertFalse(perms.can(speedMod, LineAction.MODE, aliceLine));

        // Per-line metro.mode.red grants only Red (case-insensitive)
        Player redMod = playerWithPerms(BOB_ID, "metro.mode.red");
        assertTrue(perms.can(redMod, LineAction.MODE, aliceLine));
        assertFalse(perms.can(redMod, LineAction.MODE, bobLine));
        assertFalse(perms.hasGlobal(redMod, LineAction.MODE));
        assertTrue(perms.canActOnAnyLine(redMod, LineAction.MODE, Arrays.asList(aliceLine, bobLine)));
        assertFalse(perms.canActOnAnyLine(redMod, LineAction.MODE, Collections.singletonList(bobLine)));

        // Creator metro.own.remove grants ONLY lines created by that player
        Player alice = playerWithPerms(ALICE_ID, "metro.own.remove");
        assertTrue(perms.can(alice, LineAction.REMOVE, aliceLine));
        assertFalse(perms.can(alice, LineAction.REMOVE, bobLine));
        assertFalse(perms.can(alice, LineAction.REMOVE, legacyLine));
        assertFalse(perms.can(alice, LineAction.SPEED, aliceLine));

        // Non-player sender (console without global) cannot satisfy metro.own.*
        CommandSender nonPlayer = senderWithPerms("metro.own.remove");
        assertFalse(perms.can(nonPlayer, LineAction.REMOVE, aliceLine));
    }

    @Test
    void collisionSafetyWhenLinesAreNamedCreateDestroyOwnOrVerbose() {
        MetroLine createLine = new MetroLine(UUID.randomUUID(), "create", LineMode.NORMAL, 0.4, BOB_ID);
        MetroLine destroyLine = new MetroLine(UUID.randomUUID(), "destroy", LineMode.NORMAL, 0.4, BOB_ID);
        MetroLine ownLine = new MetroLine(UUID.randomUUID(), "own", LineMode.NORMAL, 0.4, BOB_ID);
        MetroLine verboseLine = new MetroLine(UUID.randomUUID(), "verbose", LineMode.NORMAL, 0.4, BOB_ID);

        // metro.create MUST NOT grant remove/speed/mode/update on line named "create"
        Player builder = playerWithPerms(ALICE_ID, PermissionService.CREATE);
        assertTrue(perms.canCreate(builder));
        for (LineAction action : LineAction.values()) {
            assertFalse(perms.can(builder, action, createLine));
        }

        // metro.remove.create grants ONLY remove on line "create", NOT metro.create!
        Player removeCreateLine = playerWithPerms(ALICE_ID, "metro.remove.create");
        assertTrue(perms.can(removeCreateLine, LineAction.REMOVE, createLine));
        assertFalse(perms.canCreate(removeCreateLine));
        assertFalse(perms.can(removeCreateLine, LineAction.SPEED, createLine));

        // metro.destroy MUST NOT grant remove on line named "destroy"
        Player breaker = playerWithPerms(ALICE_ID, PermissionService.DESTROY);
        assertTrue(perms.canDestroy(breaker));
        assertFalse(perms.can(breaker, LineAction.REMOVE, destroyLine));

        // metro.own.speed MUST NOT grant speed on someone else's line named "own"
        Player ownSpeedUser = playerWithPerms(ALICE_ID, "metro.own.speed");
        assertFalse(perms.can(ownSpeedUser, LineAction.SPEED, ownLine));

        // metro.speed.own grants speed on line "own" WITHOUT granting metro.own.speed on Alice's other lines
        MetroLine aliceOther = new MetroLine(UUID.randomUUID(), "Main", LineMode.NORMAL, 0.4, ALICE_ID);
        Player lineOwnSpeed = playerWithPerms(ALICE_ID, "metro.speed.own");
        assertTrue(perms.can(lineOwnSpeed, LineAction.SPEED, ownLine));
        assertFalse(perms.can(lineOwnSpeed, LineAction.SPEED, aliceOther));

        // metro.info.verbose MUST NOT grant update on line named "verbose"
        Player inspector = playerWithPerms(ALICE_ID, PermissionService.INFO, PermissionService.INFO_VERBOSE);
        assertTrue(perms.canInfoVerbose(inspector));
        assertFalse(perms.can(inspector, LineAction.UPDATE, verboseLine));
    }

    @Test
    void rejectsPermissionInjectionThroughInvalidLineNames() {
        assertEquals("metro.speed.line1", LineAction.SPEED.lineNode("Line1"));
        assertNull(LineAction.REMOVE.lineNode("bad.name"));
        assertNull(LineAction.REMOVE.lineNode("*"));
        assertNull(LineAction.REMOVE.lineNode("two words"));
        assertNull(LineAction.REMOVE.lineNode(""));

        Player player = playerWithPerms(ALICE_ID, "metro.remove.*");
        assertFalse(perms.hasPerLineNode(player, LineAction.REMOVE, "*"));
        assertFalse(perms.hasPerLineNode(player, LineAction.REMOVE, "a.b"));
    }

    @Test
    void franchiseAuthorizationPathsManagersResidenceDelegationAndManageableLines() {
        UUID charlieId = UUID.fromString("00000000-0000-0000-0000-000000000003");
        UUID daveId = UUID.fromString("00000000-0000-0000-0000-000000000004");
        Location redAnchor = mock(Location.class);
        Location blueAnchor = mock(Location.class);

        MetroLine red = new MetroLine(
                UUID.randomUUID(), "Red", LineMode.NORMAL, 0.4, ALICE_ID,
                Collections.singleton(BOB_ID), null);
        MetroLine blue = new MetroLine(UUID.randomUUID(), "Blue", LineMode.NORMAL, 0.4, daveId);
        List<MetroLine> allLines = Arrays.asList(red, blue);

        ProtectionGateway resGateway = new ProtectionGateway() {
            @Override
            public boolean allows(Player player, Action action, Location location) {
                return true;
            }

            @Override
            public boolean canEnter(Player player, Location location) {
                return true;
            }

            @Override
            public boolean hasLineAdminDelegation(Player player, Location anchorLocation) {
                return charlieId.equals(player.getUniqueId()) && anchorLocation == redAnchor;
            }
        };

        AtomicReference<MetroConfig> cfgRef = new AtomicReference<MetroConfig>(MetroConfig.defaults());
        PermissionService franchisePerms = new PermissionService(
                () -> resGateway,
                line -> line.id().equals(red.id()) ? redAnchor : blueAnchor,
                cfgRef::get,
                () -> allLines);

        // 1. Admin and metro.line.edit.any
        Player editorAny = playerWithPerms(daveId, PermissionService.LINE_EDIT_ANY, PermissionService.CREATE_FREE);
        assertTrue(franchisePerms.canEditLine(editorAny, red));
        assertTrue(franchisePerms.canManageLine(editorAny, red));
        assertTrue(franchisePerms.hasFreeCreation(editorAny));
        assertEquals(2, franchisePerms.getManageableLines(editorAny).size());
        assertTrue(franchisePerms.canManageAnyLine(editorAny));

        // 2. Per-line metro.edit.<line> grants edit and line-scoped actions on Red only
        Player perLineEditor = playerWithPerms(UUID.randomUUID(), "metro.edit.red");
        assertTrue(franchisePerms.canEditLine(perLineEditor, red));
        assertTrue(franchisePerms.canActOnLine(perLineEditor, LineAction.SPEED, red));
        assertTrue(franchisePerms.canConfigureFare(perLineEditor, red));
        assertTrue(franchisePerms.canManageTrust(perLineEditor, red));
        assertFalse(franchisePerms.canEditLine(perLineEditor, blue));
        assertEquals(Collections.singletonList(red), franchisePerms.getManageableLines(perLineEditor));

        // 3. Creator can edit own line and manage trust/speed/mode with metro.own.*
        Player alice = playerWithPerms(ALICE_ID, "metro.own.speed", PermissionService.OWN_TRUST);
        assertTrue(franchisePerms.canEditLine(alice, red));
        assertFalse(franchisePerms.canEditLine(alice, blue));
        assertTrue(franchisePerms.canActOnLine(alice, LineAction.SPEED, red));
        assertTrue(franchisePerms.canManageTrust(alice, red));
        assertFalse(franchisePerms.canManageTrust(alice, blue));
        assertEquals(Collections.singletonList(red), franchisePerms.getManageableLines(alice));

        // 4. Manager works with ZERO Residence dependency, but CANNOT escalate into TRUST!
        PermissionService noResPerms = new PermissionService(
                () -> ProtectionGateway.ALLOW_ALL, line -> null, cfgRef::get, () -> allLines);
        Player bob = playerWithPerms(BOB_ID, "metro.own.speed", PermissionService.OWN_TRUST);
        assertTrue(noResPerms.canEditLine(bob, red));
        assertTrue(noResPerms.canActOnLine(bob, LineAction.SPEED, red));
        assertFalse(noResPerms.canManageTrust(bob, red), "Manager must not escalate into trust management");
        assertEquals(Collections.singletonList(red), noResPerms.getManageableLines(bob));

        // 5. Residence metro-admin delegation grants edit + metro.own.* actions on Red only
        Player charlie = playerWithPerms(charlieId, "metro.own.mode", PermissionService.OWN_TRUST);
        assertTrue(franchisePerms.hasResidenceDelegation(charlie, red));
        assertFalse(franchisePerms.hasResidenceDelegation(charlie, blue));
        assertTrue(franchisePerms.canEditLine(charlie, red));
        assertTrue(franchisePerms.canActOnLine(charlie, LineAction.MODE, red));
        assertTrue(franchisePerms.canManageTrust(charlie, red));
        assertFalse(franchisePerms.canEditLine(charlie, blue));

        // Stranger has zero authority over Red
        Player stranger = playerWithPerms(UUID.randomUUID(), PermissionService.CREATE, PermissionService.DESTROY);
        assertFalse(franchisePerms.canEditLine(stranger, red));
        assertFalse(franchisePerms.canManageLine(stranger, red));
        assertFalse(franchisePerms.canManageAnyLine(stranger));
        assertTrue(franchisePerms.getManageableLines(stranger).isEmpty());
    }

    @Test
    void ownerPricingFlagNegationAndFareFreeLineCollisionSafety() {
        MetroLine aliceLine = new MetroLine(
                UUID.randomUUID(), "Express", LineMode.NORMAL, 0.4, ALICE_ID,
                Collections.singleton(BOB_ID), null);
        MetroLine freeNamedLine = new MetroLine(UUID.randomUUID(), "free", LineMode.NORMAL, 0.4, BOB_ID);

        AtomicReference<MetroConfig> cfgRef = new AtomicReference<MetroConfig>(MetroConfig.defaults());
        PermissionService p = new PermissionService(null, null, cfgRef::get, null);

        // Collision safety: metro.fare.free MUST NOT grant fare management on a line named "free"!
        assertNull(LineAction.FARE.lineNode("free"));
        assertNull(LineAction.FARE.lineNode("FREE"));
        Player vipRider = playerWithPerms(ALICE_ID, PermissionService.FARE_FREE);
        assertTrue(p.hasFreeFare(vipRider));
        assertFalse(p.canConfigureFare(vipRider, freeNamedLine));

        // allow-owner-pricing=false: creator/manager needs metro.own.fare
        Player aliceNoPerm = playerWithPerms(ALICE_ID);
        Player aliceWithOwnFare = playerWithPerms(ALICE_ID, PermissionService.OWN_FARE);
        assertFalse(p.canConfigureFare(aliceNoPerm, aliceLine));
        assertTrue(p.canConfigureFare(aliceWithOwnFare, aliceLine));

        // allow-owner-pricing=true: creator and manager can set fares without metro.own.fare
        MetroConfig base = MetroConfig.defaults();
        FareConfig ownerPricingOn = new FareConfig(
                true, FareConfig.FareMode.FIXED, 5.0, Collections.<String, Double>emptyMap(),
                true, "EMERALD", 1, FareConfig.RevenueMode.CREATOR, true, 1.0, 20.0);
        cfgRef.set(new MetroConfig(
                base.debug(), base.locale(), base.storage(), base.cart(), base.sign(),
                base.disabledWorlds(), base.migration(), base.integration(), ownerPricingOn,
                base.psd(), base.creation()));

        Player bobManager = playerWithPerms(BOB_ID);
        assertTrue(p.canConfigureFare(aliceNoPerm, aliceLine));
        assertTrue(p.canConfigureFare(bobManager, aliceLine));
        assertFalse(p.canConfigureFare(aliceNoPerm, freeNamedLine));

        // Explicit negative node (-metro.own.fare) overrides allow-owner-pricing=true!
        Player negatedAlice = playerWithPerms(ALICE_ID);
        when(negatedAlice.isPermissionSet(PermissionService.OWN_FARE)).thenReturn(true);
        assertFalse(p.canConfigureFare(negatedAlice, aliceLine));
    }

    @Test
    void transferCreatorPermissionExcludesManagersAndResidenceCoAdminsAndRestrictsServerTransfer() {
        UUID charlieId = UUID.randomUUID();
        MetroLine aliceLine = new MetroLine(
                UUID.randomUUID(), "Express", LineMode.NORMAL, 0.4, ALICE_ID,
                Collections.singleton(BOB_ID), null);
        MetroLine serverLine = new MetroLine(
                UUID.randomUUID(), "PublicExpress", LineMode.NORMAL, 0.4, null,
                Collections.singleton(BOB_ID), null);
        PermissionService p = new PermissionService(
                () -> new com.github.xaxys.metro.service.ProtectionGateway() {
                    @Override
                    public boolean allows(Player player, Action action, org.bukkit.Location loc) {
                        return true;
                    }

                    @Override
                    public boolean canEnter(Player player, org.bukkit.Location loc) {
                        return true;
                    }

                    @Override
                    public boolean hasLineAdminDelegation(Player player, org.bukkit.Location loc) {
                        return charlieId.equals(player.getUniqueId());
                    }
                },
                line -> mock(org.bukkit.Location.class),
                MetroConfig::defaults,
                null);

        Player admin = playerWithPerms(UUID.randomUUID(), PermissionService.ADMIN);
        Player globalOwner = playerWithPerms(UUID.randomUUID(), PermissionService.OWNER);
        Player perLineOwner = playerWithPerms(UUID.randomUUID(), "metro.owner.express");
        Player perLineEdit = playerWithPerms(UUID.randomUUID(), "metro.edit.express");
        Player creatorWithOwn = playerWithPerms(ALICE_ID, PermissionService.OWN_OWNER);
        Player creatorWithoutOwn = playerWithPerms(ALICE_ID);
        Player managerWithOwn = playerWithPerms(BOB_ID, PermissionService.OWN_OWNER);
        Player residenceCoAdmin = playerWithPerms(charlieId, PermissionService.OWN_OWNER);

        assertTrue(p.canTransferCreator(admin, aliceLine));
        assertTrue(p.canTransferCreator(globalOwner, aliceLine));
        assertTrue(p.canTransferCreator(perLineOwner, aliceLine));
        assertTrue(p.canTransferCreator(perLineEdit, aliceLine));
        assertTrue(p.canTransferCreator(creatorWithOwn, aliceLine));
        assertFalse(p.canTransferCreator(creatorWithoutOwn, aliceLine));
        assertFalse(p.canTransferCreator(managerWithOwn, aliceLine), "Trusted managers must never hijack creator");
        assertFalse(p.canTransferCreator(residenceCoAdmin, aliceLine), "Residence co-admins must never hijack creator");

        // Transferring to/from Server (public) is restricted to OP/admin/per-line owner/edit (NOT ordinary metro.own.owner)
        assertTrue(p.canTransferToServer(admin, aliceLine));
        assertTrue(p.canTransferToServer(globalOwner, aliceLine));
        assertTrue(p.canTransferToServer(perLineOwner, aliceLine));
        assertTrue(p.canTransferToServer(perLineEdit, aliceLine));
        assertFalse(p.canTransferToServer(creatorWithOwn, aliceLine), "Non-OP creator cannot convert line into server line");
        assertFalse(p.canTransferToServer(managerWithOwn, aliceLine));
        assertFalse(p.canTransferToServer(residenceCoAdmin, aliceLine));

        // Server line can only be reassigned by OP/admin/per-line owner/edit
        assertTrue(p.canTransferCreator(admin, serverLine));
        assertTrue(p.canTransferCreator(globalOwner, serverLine));
        assertFalse(p.canTransferCreator(creatorWithOwn, serverLine));
        assertFalse(p.canTransferCreator(managerWithOwn, serverLine));
    }

    private static Player playerWithPerms(UUID id, String... nodes) {
        final Set<String> granted = new HashSet<String>(Arrays.asList(nodes));
        Player player = mock(Player.class);
        when(player.getUniqueId()).thenReturn(id);
        when(player.hasPermission(anyString())).thenAnswer(inv -> {
            String node = inv.getArgument(0);
            return granted.contains(node);
        });
        return player;
    }

    private static CommandSender senderWithPerms(String... nodes) {
        final Set<String> granted = new HashSet<String>(Arrays.asList(nodes));
        CommandSender sender = mock(CommandSender.class);
        when(sender.hasPermission(anyString())).thenAnswer(inv -> {
            String node = inv.getArgument(0);
            return granted.contains(node);
        });
        return sender;
    }
}
