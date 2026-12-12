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
import java.util.Set;
import java.util.UUID;

import org.bukkit.command.CommandSender;
import org.bukkit.entity.Player;
import org.junit.jupiter.api.Test;

import com.github.xaxys.metro.command.PermissionService.LineAction;
import com.github.xaxys.metro.model.LineMode;
import com.github.xaxys.metro.model.MetroLine;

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
