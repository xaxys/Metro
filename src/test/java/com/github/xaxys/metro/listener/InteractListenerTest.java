package com.github.xaxys.metro.listener;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import java.util.UUID;

import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.block.Block;
import org.bukkit.block.BlockFace;
import org.bukkit.entity.Player;
import org.bukkit.event.block.Action;
import org.bukkit.event.player.PlayerInteractEvent;
import org.bukkit.inventory.EquipmentSlot;
import org.bukkit.inventory.ItemStack;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import com.github.xaxys.metro.model.BlockPos;
import com.github.xaxys.metro.model.Direction;
import com.github.xaxys.metro.model.MetroPlatform;
import com.github.xaxys.metro.model.PlatformBound;
import com.github.xaxys.metro.model.RouterRule;
import com.github.xaxys.metro.service.ProtectionGateway;

class InteractListenerTest {

    private ListenerTestHarness harness;
    private InteractListener listener;
    private Block platSignA;
    private Block routerSign;
    private BlockPos platPosA;
    private UUID stBId;
    private UUID stCId;

    @BeforeEach
    void setUp() {
        harness = new ListenerTestHarness();
        listener = new InteractListener(
                harness.metroService,
                harness.cartService,
                harness.registry,
                harness.configRef::get,
                harness.messages);

        harness.putRail(0, 64, 0);
        harness.putRail(10, 64, 0);
        harness.putRail(20, 64, 0);
        platSignA = harness.putWallSign(0, 65, 0, BlockFace.NORTH);
        harness.putWallSign(10, 65, 0, BlockFace.NORTH);
        harness.putWallSign(20, 65, 0, BlockFace.NORTH);
        routerSign = harness.putWallSign(5, 62, 0, BlockFace.WEST);

        Player admin = harness.mockPlayer("Admin", true, true, true);
        platPosA = new BlockPos(harness.worldId, 0, 65, 0);
        harness.metroService.createOrAttachPlatform(
                admin, platPosA, Direction.NORTH, "Blue", 0, Direction.EAST, PlatformBound.BOTH, "Alpha");
        harness.metroService.createOrAttachPlatform(
                admin, new BlockPos(harness.worldId, 10, 65, 0), Direction.NORTH,
                "Blue", 1, Direction.EAST, PlatformBound.BOTH, "Beta");
        harness.metroService.createOrAttachPlatform(
                admin, new BlockPos(harness.worldId, 20, 65, 0), Direction.NORTH,
                "Blue", 2, Direction.EAST, PlatformBound.BOTH, "Gamma");
        harness.metroService.createRouter(
                admin, new BlockPos(harness.worldId, 5, 62, 0), Direction.WEST,
                "Blue", RouterRule.parse("2E"), RouterRule.empty());

        UUID lineId = harness.registry.lineByName("Blue").id();
        stBId = harness.registry.stationByName(lineId, "Beta").id();
        stCId = harness.registry.stationByName(lineId, "Gamma").id();
    }

    @AfterEach
    void tearDown() {
        harness.close();
    }

    @Test
    void emptyHandSpawnsCartAndCancelsInteract() {
        Player player = harness.mockPlayer("Rider", false, false, true);
        when(player.isSneaking()).thenReturn(false);
        harness.installSpawnedCart();

        PlayerInteractEvent event = new PlayerInteractEvent(
                player, Action.RIGHT_CLICK_BLOCK, null, platSignA, BlockFace.NORTH, EquipmentSlot.HAND);
        listener.onPlayerInteract(event);

        assertTrue(event.isCancelled());
        assertEquals(1, harness.cartService.activeCartCount(), "Empty hand must spawn cart");
        assertEquals(stBId, harness.registry.platformAtSign(platPosA).selectedDestStationId());
    }

    @Test
    void sneakingWithItemStillSpawnsCartPerUserRule() {
        Player player = harness.mockPlayer("Rider", false, false, true);
        when(player.isSneaking()).thenReturn(true);
        harness.installSpawnedCart();

        ItemStack stick = mockItem(Material.STICK);
        PlayerInteractEvent event = new PlayerInteractEvent(
                player, Action.RIGHT_CLICK_BLOCK, stick, platSignA, BlockFace.NORTH, EquipmentSlot.HAND);
        listener.onPlayerInteract(event);

        assertTrue(event.isCancelled());
        assertEquals(1, harness.cartService.activeCartCount(), "Sneaking + holding item MUST spawn cart");
        assertEquals(stBId, harness.registry.platformAtSign(platPosA).selectedDestStationId(),
                "Sneaking + holding item must not cycle destination");
    }

    @Test
    void nonSneakingWithItemCyclesDestinationForward() {
        Player player = harness.mockPlayer("Rider", false, false, true);
        when(player.isSneaking()).thenReturn(false);

        ItemStack stick = mockItem(Material.STICK);
        PlayerInteractEvent event = new PlayerInteractEvent(
                player, Action.RIGHT_CLICK_BLOCK, stick, platSignA, BlockFace.NORTH, EquipmentSlot.HAND);
        listener.onPlayerInteract(event);

        assertTrue(event.isCancelled());
        assertEquals(0, harness.cartService.activeCartCount(), "Non-sneaking + item must NOT spawn cart");
        MetroPlatform updated = harness.registry.platformAtSign(platPosA);
        assertEquals(stCId, updated.selectedDestStationId(), "Destination must cycle forward from Beta to Gamma");
    }

    @Test
    void routerSignRightClickCancelsToPreventEditScreen() {
        Player player = harness.mockPlayer("Rider", false, false, true);
        PlayerInteractEvent event = new PlayerInteractEvent(
                player, Action.RIGHT_CLICK_BLOCK, null, routerSign, BlockFace.WEST, EquipmentSlot.HAND);
        listener.onPlayerInteract(event);

        assertTrue(event.isCancelled(), "Right-clicking a registered router sign must cancel 1.20+ edit GUI");
        assertEquals(0, harness.cartService.activeCartCount());
    }

    @Test
    void offHandAndDeniedProtectionOrPermissionDoNotSpawnOrCycle() {
        Player player = harness.mockPlayer("Rider", false, false, true);
        // Off-hand right-click on registered platform or router sign MUST cancel (prevents off-hand
        // dye/glow-ink/block placement) without spawning or cycling!
        PlayerInteractEvent offHandPlat = new PlayerInteractEvent(
                player, Action.RIGHT_CLICK_BLOCK, mockItem(Material.STICK), platSignA, BlockFace.NORTH, EquipmentSlot.OFF_HAND);
        listener.onPlayerInteract(offHandPlat);
        assertTrue(offHandPlat.isCancelled(), "Off-hand click on registered platform sign must be cancelled");
        assertEquals(0, harness.cartService.activeCartCount());
        assertEquals(stBId, harness.registry.platformAtSign(platPosA).selectedDestStationId(),
                "Off-hand click must not cycle destination");

        PlayerInteractEvent offHandRouter = new PlayerInteractEvent(
                player, Action.RIGHT_CLICK_BLOCK, mockItem(Material.STICK), routerSign, BlockFace.WEST, EquipmentSlot.OFF_HAND);
        listener.onPlayerInteract(offHandRouter);
        assertTrue(offHandRouter.isCancelled(), "Off-hand click on registered router sign must be cancelled");

        // Off-hand click on an ordinary non-Metro block MUST NOT be cancelled
        Block ordinary = harness.putSolidBlock(99, 65, 99, Material.STONE);
        PlayerInteractEvent offHandOrdinary = new PlayerInteractEvent(
                player, Action.RIGHT_CLICK_BLOCK, mockItem(Material.STICK), ordinary, BlockFace.NORTH, EquipmentSlot.OFF_HAND);
        listener.onPlayerInteract(offHandOrdinary);
        assertFalse(offHandOrdinary.isCancelled(), "Off-hand click on non-Metro block must not be cancelled");

        // Protection USE deny
        harness.metroService.setProtectionGateway(new ProtectionGateway() {
            @Override
            public boolean allows(Player p, Action action, Location location) {
                return action != Action.USE;
            }

            @Override
            public boolean canEnter(Player p, Location location) {
                return true;
            }
        });
        PlayerInteractEvent denied = new PlayerInteractEvent(
                player, Action.RIGHT_CLICK_BLOCK, null, platSignA, BlockFace.NORTH, EquipmentSlot.HAND);
        listener.onPlayerInteract(denied);
        assertTrue(denied.isCancelled());
        assertEquals(0, harness.cartService.activeCartCount());
    }

    private static ItemStack mockItem(Material material) {
        ItemStack stack = mock(ItemStack.class);
        when(stack.getType()).thenReturn(material);
        return stack;
    }
}
