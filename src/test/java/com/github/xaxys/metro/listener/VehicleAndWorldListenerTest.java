package com.github.xaxys.metro.listener;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import java.lang.reflect.Method;
import java.util.Collections;
import java.util.HashSet;
import java.util.Set;
import java.util.UUID;

import org.bukkit.Chunk;
import org.bukkit.block.BlockFace;
import org.bukkit.entity.Entity;
import org.bukkit.entity.Minecart;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.block.BlockBreakEvent;
import org.bukkit.event.block.BlockPhysicsEvent;
import org.bukkit.event.player.PlayerLocaleChangeEvent;
import org.bukkit.event.player.PlayerQuitEvent;
import org.bukkit.event.vehicle.VehicleEnterEvent;
import org.bukkit.event.vehicle.VehicleExitEvent;
import org.bukkit.event.world.ChunkLoadEvent;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import com.github.xaxys.metro.compat.PlayerLocaleChangeListener;
import com.github.xaxys.metro.model.BlockPos;
import com.github.xaxys.metro.model.Direction;
import com.github.xaxys.metro.model.PlatformBound;
import com.github.xaxys.metro.runtime.CartService;

class VehicleAndWorldListenerTest {

    private ListenerTestHarness harness;
    private VehicleListener vehicleListener;
    private WorldListener worldListener;

    @BeforeEach
    void setUp() {
        harness = new ListenerTestHarness();
        vehicleListener = new VehicleListener(harness.cartService);
        worldListener = new WorldListener(
                harness.metroService,
                harness.cartService,
                harness.localeResolver,
                harness.configRef::get);
    }

    @AfterEach
    void tearDown() {
        harness.close();
    }

    @Test
    void chunkLoadReconcilesAndCleansOrphanMetroCartsWithoutTouchingVanillaCarts() {
        Minecart orphanMetro = mock(Minecart.class);
        UUID orphanId = UUID.randomUUID();
        Set<String> orphanTags = new HashSet<String>(Collections.singletonList(CartService.CART_TAG));
        when(orphanMetro.getUniqueId()).thenReturn(orphanId);
        when(orphanMetro.getScoreboardTags()).thenReturn(orphanTags);
        when(orphanMetro.getPassengers()).thenReturn(Collections.<Entity>emptyList());

        Minecart vanillaCart = mock(Minecart.class);
        when(vanillaCart.getUniqueId()).thenReturn(UUID.randomUUID());
        when(vanillaCart.getScoreboardTags()).thenReturn(Collections.<String>emptySet());
        when(vanillaCart.getPassengers()).thenReturn(Collections.<Entity>emptyList());

        Chunk chunk = mock(Chunk.class);
        when(chunk.getWorld()).thenReturn(harness.world);
        when(chunk.getX()).thenReturn(0);
        when(chunk.getZ()).thenReturn(0);
        when(chunk.getEntities()).thenReturn(new Entity[] {orphanMetro, vanillaCart});

        worldListener.onChunkLoad(new ChunkLoadEvent(chunk, false));

        org.mockito.Mockito.verify(orphanMetro).remove();
        org.mockito.Mockito.verify(vanillaCart, org.mockito.Mockito.never()).remove();
    }

    @Test
    void playerLocaleChangeAndQuitUpdateResolverAndCleanActiveCartTrip() {
        Player player = harness.mockPlayer("Rider", true, true, true);
        harness.putRail(0, 64, 0);
        harness.putRail(10, 64, 0);
        harness.putWallSign(0, 65, 0, BlockFace.NORTH);
        harness.putWallSign(10, 65, 0, BlockFace.NORTH);

        BlockPos posA = new BlockPos(harness.worldId, 0, 65, 0);
        harness.metroService.createOrAttachPlatform(
                player, posA, Direction.NORTH, "Yellow", 0, Direction.EAST, PlatformBound.BOTH, "One");
        harness.metroService.createOrAttachPlatform(
                player, new BlockPos(harness.worldId, 10, 65, 0), Direction.NORTH,
                "Yellow", 1, Direction.EAST, PlatformBound.BOTH, "Two");

        // Locale change cached via isolated PlayerLocaleChangeListener
        PlayerLocaleChangeListener localeListener = new PlayerLocaleChangeListener(harness.localeResolver::remember);
        localeListener.onPlayerLocaleChange(new PlayerLocaleChangeEvent(player, "zh_CN"));
        assertEquals("zh_cn", harness.localeResolver.localeOf(player));

        // Spawn and enter via VehicleListener
        ListenerTestHarness.MockCart cart = harness.installSpawnedCart();
        assertTrue(harness.cartService.spawnAtPlatform(player, posA));
        cart.passengers.add(player);
        vehicleListener.onVehicleEnter(new VehicleEnterEvent(cart.mock, player));
        assertTrue(harness.registry.asyncSnapshot().isInMetro(player.getUniqueId()));

        // Quit forgets locale and cleans up trip + cart
        worldListener.onPlayerQuit(new PlayerQuitEvent(player, "left"));
        assertEquals("en_us", harness.localeResolver.localeOf(player));
        assertFalse(harness.registry.asyncSnapshot().isInMetro(player.getUniqueId()));
        assertTrue(cart.dead);
        assertNull(harness.cartService.activeTrip(cart.id));
    }

    @Test
    void criticalEventPrioritiesAndNoBlockPhysicsHackEnforced() throws NoSuchMethodException {
        Method exitMethod = VehicleListener.class.getMethod("onVehicleExit", VehicleExitEvent.class);
        EventHandler exitHandler = exitMethod.getAnnotation(EventHandler.class);
        assertEquals(EventPriority.MONITOR, exitHandler.priority(),
                "VehicleExitEvent must run at MONITOR so Residence leaveVehicle works cleanly");

        Method breakMethod = SignProtectListener.class.getMethod("onBlockBreak", BlockBreakEvent.class);
        EventHandler breakHandler = breakMethod.getAnnotation(EventHandler.class);
        assertEquals(EventPriority.HIGH, breakHandler.priority(),
                "BlockBreakEvent must run at HIGH (before CoreProtect MONITOR)");
        assertTrue(breakHandler.ignoreCancelled());

        // Verify ZERO BlockPhysicsEvent listeners exist on SignProtectListener
        for (Method m : SignProtectListener.class.getDeclaredMethods()) {
            for (Class<?> param : m.getParameterTypes()) {
                assertFalse(BlockPhysicsEvent.class.isAssignableFrom(param),
                        "BlockPhysicsEvent stone-refill hack must NEVER exist");
            }
        }
    }
}
