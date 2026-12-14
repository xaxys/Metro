package com.github.xaxys.metro.runtime;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyDouble;
import static org.mockito.ArgumentMatchers.anyFloat;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import java.io.File;
import java.io.InputStream;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.EnumSet;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicLong;
import java.util.concurrent.atomic.AtomicReference;
import java.util.logging.Logger;

import net.md_5.bungee.api.ChatMessageType;
import net.md_5.bungee.api.chat.BaseComponent;
import org.bukkit.Chunk;
import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.World;
import org.bukkit.block.Block;
import org.bukkit.block.data.BlockData;
import org.bukkit.block.data.Rail;
import org.bukkit.block.data.type.RedstoneRail;
import org.bukkit.entity.Entity;
import org.bukkit.entity.LivingEntity;
import org.bukkit.entity.Minecart;
import org.bukkit.entity.Player;
import org.bukkit.entity.Villager;
import org.bukkit.event.vehicle.VehicleDestroyEvent;
import org.bukkit.event.vehicle.VehicleEnterEvent;
import org.bukkit.event.vehicle.VehicleEntityCollisionEvent;
import org.bukkit.event.vehicle.VehicleExitEvent;
import org.bukkit.event.vehicle.VehicleMoveEvent;
import org.bukkit.util.Vector;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import com.github.xaxys.metro.compat.BlockCompat;
import com.github.xaxys.metro.compat.ChatCompat;
import com.github.xaxys.metro.compat.SoundCompat;
import com.github.xaxys.metro.compat.reflect.SelectionContext;
import com.github.xaxys.metro.compat.reflect.SemanticVersion;
import com.github.xaxys.metro.compat.reflect.ServerEnvironment;
import com.github.xaxys.metro.compat.reflect.VersionedDispatcher;
import com.github.xaxys.metro.config.CartConfig;
import com.github.xaxys.metro.config.FareConfig;
import com.github.xaxys.metro.config.IntegrationConfig;
import com.github.xaxys.metro.config.LocaleConfig;
import com.github.xaxys.metro.config.MetroConfig;
import com.github.xaxys.metro.config.MigrationConfig;
import com.github.xaxys.metro.config.PsdConfig;
import com.github.xaxys.metro.config.SignConfig;
import com.github.xaxys.metro.config.StorageConfig;
import com.github.xaxys.metro.i18n.CatalogLoader;
import com.github.xaxys.metro.i18n.LocaleCatalog;
import com.github.xaxys.metro.i18n.LocaleResolver;
import com.github.xaxys.metro.i18n.LocalizedMessage;
import com.github.xaxys.metro.i18n.MessageService;
import com.github.xaxys.metro.model.BlockPos;
import com.github.xaxys.metro.model.Direction;
import com.github.xaxys.metro.model.LineMode;
import com.github.xaxys.metro.model.MetroLine;
import com.github.xaxys.metro.model.MetroPlatform;
import com.github.xaxys.metro.model.MetroRouter;
import com.github.xaxys.metro.model.MetroStation;
import com.github.xaxys.metro.model.PlatformBound;
import com.github.xaxys.metro.model.RailShape;
import com.github.xaxys.metro.model.RouterRule;
import com.github.xaxys.metro.service.AuditGateway;
import com.github.xaxys.metro.service.ProtectionGateway;
import com.github.xaxys.metro.state.MetroRegistry;
import com.github.xaxys.metro.state.TripSnapshot;

class CartServiceTest {

    private static final UUID WORLD_ID = UUID.fromString("33333333-3333-3333-3333-333333333333");

    private World world;
    private Map<BlockPos, Block> blocks;
    private MetroRegistry registry;
    private AtomicReference<MetroConfig> configRef;
    private FakeScheduler scheduler;
    private AtomicLong clockMillis;
    private MessageService messages;
    private List<String> actionBars;
    private CartService cartService;

    private MetroLine line;
    private MetroStation stA;
    private MetroStation stB;
    private MetroStation stC;
    private MetroPlatform platA;
    private MetroPlatform platB;
    private MetroPlatform platC1;
    private MetroPlatform platC2;

    @BeforeEach
    void setUp() {
        world = mock(World.class);
        when(world.getUID()).thenReturn(WORLD_ID);
        when(world.getName()).thenReturn("world");
        when(world.isChunkLoaded(anyInt(), anyInt())).thenReturn(true);

        blocks = new HashMap<BlockPos, Block>();
        when(world.getBlockAt(anyInt(), anyInt(), anyInt())).thenAnswer(inv -> {
            BlockPos pos = new BlockPos(WORLD_ID, inv.getArgument(0), inv.getArgument(1), inv.getArgument(2));
            Block existing = blocks.get(pos);
            return existing != null ? existing : mockBlock(pos.x(), pos.y(), pos.z(), Material.AIR, mock(BlockData.class));
        });

        registry = new MetroRegistry();
        line = new MetroLine(UUID.randomUUID(), "Blue", LineMode.NORMAL, 1.6, null);
        stA = new MetroStation(UUID.randomUUID(), line.id(), 0, "Alpha");
        stB = new MetroStation(UUID.randomUUID(), line.id(), 1, "Beta");
        stC = new MetroStation(UUID.randomUUID(), line.id(), 2, "Gamma");
        platA = new MetroPlatform(
                UUID.randomUUID(), stA.id(), 1, new BlockPos(WORLD_ID, 0, 65, 0),
                Direction.NORTH, Direction.EAST, PlatformBound.BOTH, stC.id());
        platB = new MetroPlatform(
                UUID.randomUUID(), stB.id(), 1, new BlockPos(WORLD_ID, 10, 65, 0),
                Direction.NORTH, Direction.EAST, PlatformBound.BOTH, stC.id());
        platC1 = new MetroPlatform(
                UUID.randomUUID(), stC.id(), 1, new BlockPos(WORLD_ID, 20, 65, 0),
                Direction.NORTH, Direction.EAST, PlatformBound.BOTH, stA.id());
        platC2 = new MetroPlatform(
                UUID.randomUUID(), stC.id(), 2, new BlockPos(WORLD_ID, 20, 65, 2),
                Direction.SOUTH, Direction.WEST, PlatformBound.BACKWARD, stA.id());

        registry.replaceAll(
                Collections.singletonList(line),
                Arrays.asList(stA, stB, stC),
                Arrays.asList(platA, platB, platC1, platC2),
                Collections.<MetroRouter>emptyList());

        for (int x = 0; x <= 25; x++) {
            putPoweredRail(x, 64, 0, Rail.Shape.EAST_WEST, true);
        }
        putPoweredRail(20, 64, 2, Rail.Shape.EAST_WEST, true);

        configRef = new AtomicReference<MetroConfig>(MetroConfig.defaults());
        scheduler = new FakeScheduler();
        clockMillis = new AtomicLong(100_000L);
        messages = createMessageService();

        actionBars = new ArrayList<String>();
        SelectionContext ctx = SelectionContext.of(
                SemanticVersion.of(1, 20, 4), Collections.<String, String>emptyMap());
        ChatCompat chatCompat = new ChatCompat(ctx);

        cartService = new CartService(
                registry,
                configRef::get,
                BlockCompat.createDefault(),
                new SoundCompat(),
                chatCompat,
                messages,
                scheduler,
                id -> WORLD_ID.equals(id) ? world : null,
                clockMillis::get);
        cartService.start();
    }

    @Test
    void idleWaitingCartTimesOutAndNeverLocksPlatform() {
        Player player = mockPlayer("Alice", true);
        List<String> events = new ArrayList<String>();
        cartService.addPlatformActivityListener(recordingListener(events));

        MockCart cart1 = installSpawnedCart();
        assertTrue(cartService.spawnAtPlatform(player, platA));
        assertTrue(cart1.tags.contains(CartService.CART_TAG));
        assertEquals(Collections.singletonList("waiting:" + platA.id()), events);
        assertEquals(1, registry.asyncSnapshot().activeCartCount());

        // Second spawn while waiting is rejected
        assertFalse(cartService.spawnAtPlatform(player, platA));

        // Advance 15 seconds (300 ticks): idle cart is automatically removed and platform unlocked
        scheduler.advanceTicks(15 * 20);
        assertTrue(cart1.dead);
        assertEquals(0, registry.asyncSnapshot().activeCartCount());
        assertEquals(Arrays.asList("waiting:" + platA.id(), "cleared:" + platA.id()), events);

        // Now a new cart can spawn cleanly!
        MockCart cart2 = installSpawnedCart();
        assertTrue(cartService.spawnAtPlatform(player, platA));
        assertFalse(cart2.dead);
    }

    @Test
    void nonPlayerMobsCannotEnterWaitingMetroCart() {
        Player player = mockPlayer("Alice", true);
        MockCart cart = installSpawnedCart();
        assertTrue(cartService.spawnAtPlatform(player, platA));

        Villager villager = mock(Villager.class);
        VehicleEnterEvent enterEvent = new VehicleEnterEvent(cart.mock, villager);
        cartService.onVehicleEnter(enterEvent);

        assertTrue(enterEvent.isCancelled(), "Non-player mob must be blocked from entering Metro cart");
        assertFalse(cartService.activeTrip(cart.id).isStarted());

        // Unstarted cart stays zeroed on move
        cart.velocity = new Vector(0.5, 0, 0);
        cartService.onVehicleMove(new VehicleMoveEvent(
                cart.mock, new Location(world, 0.5, 64, 0.5), new Location(world, 0.7, 64, 0.5)));
        assertEquals(0.0, cart.velocity.length(), 1e-9);
    }

    @Test
    void autoBoardFailureDespawnsCartRefundsGatekeeperAndNotifiesPlayer() {
        setCartConfig(new CartConfig(0.4, 2.0, 0.6, 1.2, 12, 3, 15, 40, true, CartConfig.AnnounceMode.ACTIONBAR));
        Player player = mockPlayer("Alice", true);
        AtomicInteger refundCount = new AtomicInteger(0);
        cartService.setBoardingGatekeeper((p, l, o, plat, d) -> BoardingDecision.allow(refundCount::incrementAndGet));

        List<String> activity = new ArrayList<String>();
        cartService.addPlatformActivityListener(recordingListener(activity));

        MockCart cart = installSpawnedCart();
        cart.allowAddPassenger = false; // Simulates Residence riding:false / WG deny

        assertFalse(cartService.spawnAtPlatform(player, platA));
        assertTrue(cart.dead, "Cart must be despawned immediately when addPassenger fails");
        assertEquals(1, refundCount.get(), "Refund callback must run exactly once on auto-board failure");
        assertTrue(activity.isEmpty(), "No platform activity callbacks should fire on failed auto-board");
        assertEquals(0, registry.asyncSnapshot().activeCartCount());
        verify(player).sendMessage(anyString());
    }

    @Test
    void sweptHighSpeedMoveAnnouncesIntermediateOnceAndStopsAtAnyDestinationPlatform() {
        Player player = mockPlayer("Bob", true);
        List<String> activity = new ArrayList<String>();
        cartService.addPlatformActivityListener(recordingListener(activity));

        MockCart cart = installSpawnedCart();
        assertTrue(cartService.spawnAtPlatform(player, platA));

        // Board player manually
        cart.passengers.add(player);
        VehicleEnterEvent enterEvent = new VehicleEnterEvent(cart.mock, player);
        cartService.onVehicleEnter(enterEvent);
        assertFalse(enterEvent.isCancelled());
        assertEquals(Arrays.asList("waiting:" + platA.id(), "departed:" + platA.id()), activity);

        TripSnapshot startedSnap = registry.asyncSnapshot().trip(player.getUniqueId());
        assertNotNull(startedSnap);
        assertEquals("Alpha", startedSnap.originStationName());
        assertEquals("Beta", startedSnap.nextStationName());
        assertEquals("Gamma", startedSnap.destinationStationName());

        // High-speed sweep skipping over intermediate station Beta at x=10 (from 8.2 to 11.8 in 1 tick!)
        cart.velocity = new Vector(1.6, 0.0, 0.0);
        cartService.onVehicleMove(new VehicleMoveEvent(
                cart.mock, new Location(world, 8.2, 64.0, 0.5), new Location(world, 11.8, 64.0, 0.5)));
        assertEquals(1, actionBars.size(), "Swept segment must detect and announce intermediate station Beta");
        verify(player, times(1)).playSound(any(Location.class), eq(CartService.BELL_SOUND_KEY), anyFloat(), anyFloat());

        // Staying inside Beta block on subsequent ticks must NEVER spam announcements
        cartService.onVehicleMove(new VehicleMoveEvent(
                cart.mock, new Location(world, 10.1, 64.0, 0.5), new Location(world, 10.6, 64.0, 0.5)));
        assertEquals(1, actionBars.size(), "Passing station announcement must fire only once");

        // Arriving at alternative platform P2 of destination Gamma (20, 64, 2)
        cartService.onVehicleMove(new VehicleMoveEvent(
                cart.mock, new Location(world, 19.2, 64.0, 2.5), new Location(world, 21.3, 64.0, 2.5)));
        assertEquals(2, actionBars.size(), "Arrival at destination Gamma P2 must announce once");
        assertEquals(0.0, cart.velocity.length(), 1e-9, "Arrived cart velocity must be zeroed");
        assertTrue(cartService.activeTrip(cart.id).isArrived());
        assertEquals(Arrays.asList("waiting:" + platA.id(), "departed:" + platA.id(), "arrived:" + platC2.id()),
                activity);

        // Moving again while arrived does not re-announce
        cartService.onVehicleMove(new VehicleMoveEvent(
                cart.mock, new Location(world, 20.5, 64.0, 2.5), new Location(world, 20.6, 64.0, 2.5)));
        assertEquals(2, actionBars.size());
    }

    @Test
    void unpoweredPoweredRailDoesNotAccelerateCart() {
        putPoweredRail(5, 64, 0, Rail.Shape.EAST_WEST, false); // Unpowered brake rail!
        Player player = mockPlayer("Cara", true);
        MockCart cart = installSpawnedCart();
        assertTrue(cartService.spawnAtPlatform(player, platA));

        cart.passengers.add(player);
        cartService.onVehicleEnter(new VehicleEnterEvent(cart.mock, player));

        // On powered rail at x=2 (with lookahead to x=5 unpowered brake rail -> only 2 blocks ahead < buffer 3)
        // First test on powered rail at x=12 where x=13..19 are powered (7 blocks >= buffer 3) -> accelerates > 0.4
        cart.velocity = new Vector(0.4, 0.0, 0.0);
        cartService.onVehicleMove(new VehicleMoveEvent(
                cart.mock, new Location(world, 11.8, 64.0, 0.5), new Location(world, 12.2, 64.0, 0.5)));
        assertTrue(cart.maxSpeed > 0.4, "Active powered rail with clear lookahead must accelerate");

        // Now move onto unpowered brake rail at x=5 -> MUST NOT accelerate and resets maxSpeed to 0.4!
        cart.velocity = new Vector(0.4, 0.0, 0.0);
        cartService.onVehicleMove(new VehicleMoveEvent(
                cart.mock, new Location(world, 4.8, 64.0, 0.5), new Location(world, 5.2, 64.0, 0.5)));
        assertEquals(CartConfig.DEFAULT_SPEED, cart.maxSpeed, 1e-9,
                "Unpowered POWERED_RAIL must never accelerate and must reset maxSpeed to 0.4");
        assertEquals(0.4, cart.velocity.length(), 1e-9);
    }

    @Test
    void stallWatchdogStopsBoostNotifiesOnceEjectsAndDespawns() {
        Player player = mockPlayer("Dan", true);
        MockCart cart = installSpawnedCart();
        assertTrue(cartService.spawnAtPlatform(player, platA));

        cart.passengers.add(player);
        cartService.onVehicleEnter(new VehicleEnterEvent(cart.mock, player));

        // Simulate WorldGuard entry:deny zeroing velocity so VehicleMoveEvent stops firing
        cart.velocity = new Vector(0.0, 0.0, 0.0);

        scheduler.advanceTicks(39);
        assertFalse(cart.dead, "Cart must not be despawned before stallTimeoutTicks");
        assertNotNull(cartService.activeTrip(cart.id));

        // 40th stalled tick triggers watchdog
        scheduler.advanceTicks(1);
        assertTrue(cart.dead, "Stalled cart must be despawned at stallTimeoutTicks");
        assertTrue(cart.ejected, "Rider must be ejected cleanly on stall");
        assertNull(cartService.activeTrip(cart.id));
        assertNull(registry.asyncSnapshot().trip(player.getUniqueId()));
        assertEquals(0, registry.asyncSnapshot().activeCartCount());

        // Further ticks must never re-notify
        scheduler.advanceTicks(20);
        // 1 spawn message + 1 stalled message = 2 total messages
        verify(player, times(2)).sendMessage(anyString());
    }

    @Test
    void bounceBackAtConstantPoweredRailVelocityTriggersWatchdogWithoutJitter() {
        Player player = mockPlayer("Bouncer", true);
        MockCart cart = installSpawnedCart();
        cart.location = new Location(world, 5.5, 64.0, 0.5);
        assertTrue(cartService.spawnAtPlatform(player, platA));

        cart.passengers.add(player);
        cartService.onVehicleEnter(new VehicleEnterEvent(cart.mock, player));

        // Simulate WorldGuard bouncing cart back to x=5.5 every tick while powered rail keeps |v| = 0.4
        for (int t = 0; t < 40; t++) {
            cart.velocity = new Vector(0.4, 0.0, 0.0);
            scheduler.advanceTicks(1);
            if (!cart.dead) {
                // WorldGuard bounced cart back to 5.5, then next tick cart tries 5.5 -> 5.9 again
                cartService.onVehicleMove(new VehicleMoveEvent(
                        cart.mock,
                        new Location(world, 5.5, 64.0, 0.5),
                        new Location(world, 5.9, 64.0, 0.5)));
                if (t >= 2) {
                    assertEquals(0.4, cart.velocity.length(), 1e-9,
                            "After detecting bounce-back, onVehicleMove must stop boosting to prevent jitter");
                    assertEquals(CartConfig.DEFAULT_SPEED, cart.maxSpeed, 1e-9);
                }
            }
        }

        assertTrue(cart.dead, "Bounce-back cart with constant |v|=0.4 must be despawned by stall watchdog");
        assertTrue(cart.ejected, "Rider must be ejected cleanly on bounce-back stall");
        assertNull(cartService.activeTrip(cart.id));
        assertNull(registry.asyncSnapshot().trip(player.getUniqueId()));
        // 1 spawn message + 1 stalled message = 2 total messages
        verify(player, times(2)).sendMessage(anyString());
    }

    @Test
    void slowMovingCartAtMinimumSpeedDoesNotFalseTriggerStallWatchdog() {
        Player player = mockPlayer("SlowRider", true);
        MockCart cart = installSpawnedCart();
        cart.location = new Location(world, 0.5, 64.0, 0.5);
        assertTrue(cartService.spawnAtPlatform(player, platA));

        cart.passengers.add(player);
        cartService.onVehicleEnter(new VehicleEnterEvent(cart.mock, player));
        cart.velocity = new Vector(0.1, 0.0, 0.0);

        for (int t = 1; t <= 60; t++) {
            cart.location = new Location(world, 0.5 + t * 0.1, 64.0, 0.5);
            scheduler.advanceTicks(1);
        }

        assertFalse(cart.dead, "Cart moving at minimum speed 0.1 blocks/tick must NEVER false-trigger stall watchdog");
        assertNotNull(cartService.activeTrip(cart.id));
    }

    @Test
    void boundaryCanEnterDenialEndsTripCleanlyWhenEnabled() {
        MetroConfig base = MetroConfig.defaults();
        IntegrationConfig integration = new IntegrationConfig(
                true, true, false, true, "metro-use", "metro-build", true, true,
                true, true, true, true, true, true, "#metro", true, false);
        configRef.set(new MetroConfig(
                base.debug(), base.locale(), base.storage(), base.cart(), base.sign(),
                base.disabledWorlds(), base.migration(), integration, base.fare(), base.psd()));

        Player player = mockPlayer("Eve", true);
        // Allow destination (x=20), deny intermediate region block x=6
        cartService.setProtectionGateway(new ProtectionGateway() {
            @Override
            public boolean allows(Player p, Action action, Location location) {
                return true;
            }

            @Override
            public boolean canEnter(Player p, Location location) {
                return location.getBlockX() != 6;
            }
        });
        AuditGateway audit = mock(AuditGateway.class);
        cartService.setAuditGateway(audit);

        MockCart cart = installSpawnedCart();
        assertTrue(cartService.spawnAtPlatform(player, platA));
        verify(audit, times(1)).logCartSpawn(eq("Eve"), any(Location.class));
        cart.passengers.add(player);
        cartService.onVehicleEnter(new VehicleEnterEvent(cart.mock, player));

        cart.velocity = new Vector(0.4, 0.0, 0.0);
        Location lastAllowed = new Location(world, 5.8, 64.0, 0.5);
        cartService.onVehicleMove(new VehicleMoveEvent(
                cart.mock, lastAllowed, new Location(world, 6.2, 64.0, 0.5)));

        assertTrue(cart.dead);
        assertTrue(cart.ejected);
        assertNull(cartService.activeTrip(cart.id));
        assertNull(registry.asyncSnapshot().trip(player.getUniqueId()));
        org.mockito.ArgumentCaptor<Location> tpCaptor = org.mockito.ArgumentCaptor.forClass(Location.class);
        verify(player, times(1)).teleport(tpCaptor.capture());
        assertEquals(5.8, tpCaptor.getValue().getX(), 1e-6, "Rider must be teleported back to last permitted location");
        assertEquals(64.0, tpCaptor.getValue().getY(), 1e-6);
        assertEquals(0.5, tpCaptor.getValue().getZ(), 1e-6);
    }

    @Test
    void vehicleExitNeverCancelsAndSchedulesNextTickRemoval() {
        Player player = mockPlayer("Frank", true);
        List<String> activity = new ArrayList<String>();
        cartService.addPlatformActivityListener(recordingListener(activity));

        MockCart cart = installSpawnedCart();
        assertTrue(cartService.spawnAtPlatform(player, platA));
        cart.passengers.add(player);
        cartService.onVehicleEnter(new VehicleEnterEvent(cart.mock, player));

        // Arrive at Gamma P1
        cart.velocity = new Vector(0.4, 0.0, 0.0);
        cartService.onVehicleMove(new VehicleMoveEvent(
                cart.mock, new Location(world, 19.5, 64.0, 0.5), new Location(world, 20.5, 64.0, 0.5)));

        // Simulate Residence leaveVehicle() or player dismount firing VehicleExitEvent
        VehicleExitEvent exitEvent = new VehicleExitEvent(cart.mock, player);
        cartService.onVehicleExit(exitEvent);

        assertFalse(exitEvent.isCancelled(), "VehicleExitEvent must NEVER be cancelled");
        assertNull(cartService.activeTrip(cart.id));
        assertNull(registry.asyncSnapshot().trip(player.getUniqueId()));
        assertFalse(cart.dead, "Cart removal must be scheduled for next tick when plugin enabled");
        assertEquals(
                Arrays.asList("waiting:" + platA.id(), "departed:" + platA.id(),
                        "arrived:" + platC1.id(), "cleared:" + platC1.id()),
                activity);

        scheduler.advanceTicks(1);
        assertTrue(cart.dead, "Cart must be removed on next tick");
    }

    @Test
    void vehicleExitDoesNotScheduleWhenPluginDisabled() {
        Player player = mockPlayer("Grace", true);
        MockCart cart = installSpawnedCart();
        assertTrue(cartService.spawnAtPlatform(player, platA));
        cart.passengers.add(player);
        cartService.onVehicleEnter(new VehicleEnterEvent(cart.mock, player));

        scheduler.enabled = false;
        VehicleExitEvent exitEvent = new VehicleExitEvent(cart.mock, player);
        cartService.onVehicleExit(exitEvent);

        assertFalse(exitEvent.isCancelled());
        assertTrue(cart.dead, "When plugin is disabled, cart must be removed synchronously without scheduling");
    }

    @Test
    void orphanCleanupRemovesOnlyUnoccupiedTaggedMetroCarts() {
        MockCart orphanMetro = createMockCart();
        orphanMetro.tags.add(CartService.CART_TAG);

        MockCart vanillaCart = createMockCart(); // untagged vanilla player cart!

        MockCart occupiedMetro = createMockCart();
        occupiedMetro.tags.add(CartService.CART_TAG);
        occupiedMetro.passengers.add(mockPlayer("Rider", true));

        Player waiter = mockPlayer("Waiter", true);
        MockCart trackedWaiting = installSpawnedCart();
        assertTrue(cartService.spawnAtPlatform(waiter, platA));

        Chunk chunk = mock(Chunk.class);
        when(chunk.getWorld()).thenReturn(world);
        when(chunk.getEntities()).thenReturn(new Entity[] {
                orphanMetro.mock, vanillaCart.mock, occupiedMetro.mock, trackedWaiting.mock
        });

        int removed = cartService.cleanupOrphanCartsInChunk(chunk);
        assertEquals(1, removed);
        assertTrue(orphanMetro.dead, "Unoccupied orphan metro_cart must be removed");
        assertFalse(vanillaCart.dead, "Untagged vanilla minecart must NEVER be touched");
        assertFalse(occupiedMetro.dead, "Occupied cart must not be removed");
        assertFalse(trackedWaiting.dead, "Active tracked waiting cart must not be removed");
    }

    @Test
    void destroyAndCollisionEventsPreventDupingAndMobDerailment() {
        Player player = mockPlayer("Heidi", true);
        MockCart cart = installSpawnedCart();
        assertTrue(cartService.spawnAtPlatform(player, platA));
        cart.passengers.add(player);
        cartService.onVehicleEnter(new VehicleEnterEvent(cart.mock, player));

        Villager mob = mock(Villager.class);
        VehicleEntityCollisionEvent collision = new VehicleEntityCollisionEvent(cart.mock, mob);
        cartService.onVehicleEntityCollision(collision);
        assertTrue(collision.isCancelled());
        assertTrue(collision.isCollisionCancelled());
        assertTrue(collision.isPickupCancelled());

        VehicleDestroyEvent destroy = new VehicleDestroyEvent(cart.mock, player);
        cartService.onVehicleDestroy(destroy);
        assertTrue(destroy.isCancelled(), "Metro cart destroy must cancel event to prevent item drop");
        assertTrue(cart.dead);
        assertNull(cartService.activeTrip(cart.id));
    }

    @Test
    void announceModesTitleAndNoneAndArrivalOnlyAndCancellationHooks() {
        // Test TITLE announce mode
        setCartConfig(new CartConfig(0.4, 2.0, 0.6, 1.2, 12, 3, 15, 40, false, CartConfig.AnnounceMode.TITLE));
        Player rider = mockPlayer("Ivan", true);
        MockCart cart = installSpawnedCart();
        assertTrue(cartService.spawnAtPlatform(rider, platA));
        cart.passengers.add(rider);
        cartService.onVehicleEnter(new VehicleEnterEvent(cart.mock, rider));

        cart.velocity = new Vector(0.4, 0.0, 0.0);
        cartService.onVehicleMove(new VehicleMoveEvent(
                cart.mock, new Location(world, 9.5, 64.0, 0.5), new Location(world, 10.5, 64.0, 0.5)));
        verify(rider, times(1)).sendTitle(anyString(), anyString(), anyInt(), anyInt(), anyInt());

        // Cancel trips for line cleans up cart and async snapshot
        cartService.cancelTripsForLine(line.id());
        assertTrue(cart.dead);
        assertTrue(cart.ejected);
        assertNull(registry.asyncSnapshot().trip(rider.getUniqueId()));
        assertEquals(0, registry.asyncSnapshot().activeCartCount());

        // Arrival-only platform (FORWARD at last station stC) refuses spawn cleanly
        MetroPlatform arrivalOnlyPlat = new MetroPlatform(
                UUID.randomUUID(), stC.id(), 3, new BlockPos(WORLD_ID, 22, 65, 0),
                Direction.NORTH, Direction.EAST, PlatformBound.FORWARD, null);
        registry.commit(registry.planAttachPlatform(
                stC.id(), arrivalOnlyPlat.id(), arrivalOnlyPlat.signPos(),
                arrivalOnlyPlat.signFacing(), arrivalOnlyPlat.launchDirection(), arrivalOnlyPlat.bound()));
        assertFalse(cartService.spawnAtPlatform(rider, arrivalOnlyPlat));

        // Player quit cleans up active trip
        MockCart cart2 = installSpawnedCart();
        assertTrue(cartService.spawnAtPlatform(rider, platA));
        cart2.passengers.add(rider);
        cartService.onVehicleEnter(new VehicleEnterEvent(cart2.mock, rider));
        cartService.handlePlayerQuit(rider.getUniqueId());
        assertTrue(cart2.dead);
        assertNull(registry.asyncSnapshot().trip(rider.getUniqueId()));
    }

    @Test
    void zhCnDefaultLocaleKeepsMinecartCustomNameFixedEnglishWhileLocalizingPrompts() {
        messages.update(messages.catalog(), "zh_cn");
        MetroConfig base = configRef.get();
        configRef.set(new MetroConfig(
                base.debug(), new LocaleConfig("zh_cn", true), base.storage(), base.cart(), base.sign(),
                base.disabledWorlds(), base.migration(), base.integration(), base.fare(), base.psd()));

        Player zhRider = mockPlayer("ZhRider", true);
        when(zhRider.getLocale()).thenReturn("zh_CN");
        List<String> sent = new ArrayList<String>();
        doAnswer(inv -> {
            sent.add(inv.getArgument(0));
            return null;
        }).when(zhRider).sendMessage(anyString());

        MockCart cart = installSpawnedCart();
        assertTrue(cartService.spawnAtPlatform(zhRider, platA));
        assertTrue(cart.tags.contains(CartService.CART_TAG));
        assertEquals("Alpha -> Gamma", cart.customName);

        // Player chat prompt is localized in zh_cn (different from en_us).
        String expectedZh = messages.formatPrefixed(zhRider, "runtime.cart.spawned", "Gamma");
        String enPrompt = messages.format("en_us", "runtime.cart.spawned", "Gamma");
        assertTrue(sent.contains(expectedZh));
        assertFalse(expectedZh.contains(enPrompt));
    }

    @Test
    void waitingCartRejectsHijackAndRefundsUnstartedBoardingDecisionAcrossTerminationPaths() {
        Player alice = mockPlayer("Alice", true);
        Player bob = mockPlayer("Bob", true);
        AtomicInteger refundCount = new AtomicInteger(0);
        cartService.setBoardingGatekeeper((p, l, o, plat, d) -> BoardingDecision.allow(refundCount::incrementAndGet));

        // 1. Stranger cannot hijack Alice's paid waiting cart; idle timeout refunds once.
        MockCart cart1 = installSpawnedCart();
        assertTrue(cartService.spawnAtPlatform(alice, platA));
        VehicleEnterEvent hijack = new VehicleEnterEvent(cart1.mock, bob);
        cartService.onVehicleEnter(hijack);
        assertTrue(hijack.isCancelled(), "Non-spawner must not hijack a waiting cart");
        assertFalse(cartService.activeTrip(cart1.id).isStarted());
        assertEquals(0, refundCount.get());

        scheduler.advanceTicks(15 * 20);
        assertTrue(cart1.dead);
        assertEquals(1, refundCount.get(), "Idle timeout of unboarded waiting cart must refund once");

        // 2. Destroying an unboarded waiting cart refunds once.
        MockCart cart2 = installSpawnedCart();
        assertTrue(cartService.spawnAtPlatform(alice, platA));
        cartService.onVehicleDestroy(new VehicleDestroyEvent(cart2.mock, alice));
        assertTrue(cart2.dead);
        assertEquals(2, refundCount.get(), "Destroy of unboarded waiting cart must refund once");

        // 3. Admin platform removal cancels unboarded waiting cart and refunds once.
        MockCart cart3 = installSpawnedCart();
        assertTrue(cartService.spawnAtPlatform(alice, platA));
        cartService.cancelTripsForPlatform(platA.id());
        assertTrue(cart3.dead);
        assertEquals(3, refundCount.get(), "Platform cancellation of unboarded waiting cart must refund once");

        // 4. Spawner quitting before boarding removes waiting cart and refunds once.
        MockCart cart4 = installSpawnedCart();
        assertTrue(cartService.spawnAtPlatform(alice, platA));
        cartService.handlePlayerQuit(alice.getUniqueId());
        assertTrue(cart4.dead);
        assertEquals(4, refundCount.get(), "Spawner quit before boarding must refund once");

        // 5. Plugin shutdown before boarding refunds once.
        MockCart cart5 = installSpawnedCart();
        assertTrue(cartService.spawnAtPlatform(alice, platA));
        cartService.shutdown();
        assertTrue(cart5.dead);
        assertEquals(5, refundCount.get(), "Shutdown of unboarded waiting cart must refund once");

        // 6. Once spawner actually boards, subsequent cancel/destroy must NOT refund.
        cartService.start();
        MockCart cart6 = installSpawnedCart();
        assertTrue(cartService.spawnAtPlatform(alice, platA));
        cart6.passengers.add(alice);
        VehicleEnterEvent legitBoard = new VehicleEnterEvent(cart6.mock, alice);
        cartService.onVehicleEnter(legitBoard);
        assertFalse(legitBoard.isCancelled());
        assertTrue(cartService.activeTrip(cart6.id).isStarted());
        cartService.onVehicleDestroy(new VehicleDestroyEvent(cart6.mock, alice));
        assertEquals(5, refundCount.get(), "Started trip must never refund fare after boarding");

        // 7. Free-pass waiting cart (e.g. metro.fare.free) also blocks non-spawner hijack.
        cartService.setBoardingGatekeeper((p, l, o, plat, d) -> BoardingDecision.allow());
        MockCart cart7 = installSpawnedCart();
        assertTrue(cartService.spawnAtPlatform(alice, platA));
        VehicleEnterEvent freeHijack = new VehicleEnterEvent(cart7.mock, bob);
        cartService.onVehicleEnter(freeHijack);
        assertTrue(freeHijack.isCancelled(), "Non-spawner must not hijack a free-pass waiting cart");
    }

    @Test
    void waitingAndArrivedCartsStayStationaryCancelPlayerCollisionsAndSnapOnOvershoot() {
        Player alice = mockPlayer("Alice", true);
        Player bystander = mockPlayer("Bystander", true);
        MockCart cart = installSpawnedCart();
        assertTrue(cartService.spawnAtPlatform(alice, platA));

        assertEquals(0.0, cart.maxSpeed, 1e-9, "Waiting cart maxSpeed must be 0.0 to prevent powered-rail creep");
        assertEquals(0.0, cart.velocity.length(), 1e-9);

        // Player pushing a waiting cart must be cancelled completely.
        VehicleEntityCollisionEvent waitBump = new VehicleEntityCollisionEvent(cart.mock, bystander);
        cartService.onVehicleEntityCollision(waitBump);
        assertTrue(waitBump.isCancelled());
        assertTrue(waitBump.isCollisionCancelled());
        assertTrue(waitBump.isPickupCancelled());

        // Boarding restores configured defaultSpeed.
        cart.passengers.add(alice);
        cartService.onVehicleEnter(new VehicleEnterEvent(cart.mock, alice));
        assertEquals(configRef.get().cart().defaultSpeed(), cart.maxSpeed, 1e-9);

        // Fast cart overshoots Gamma P1 rail (20, 64, 0) from x=19.2 to x=21.8 in one tick.
        cart.location = new Location(world, 21.8, 64.0, 0.5);
        cart.velocity = new Vector(2.0, 0.0, 0.0);
        cartService.onVehicleMove(new VehicleMoveEvent(
                cart.mock, new Location(world, 19.2, 64.0, 0.5), new Location(world, 21.8, 64.0, 0.5)));

        assertTrue(cartService.activeTrip(cart.id).isArrived());
        assertEquals(0.0, cart.maxSpeed, 1e-9, "Arrived cart maxSpeed must be 0.0");
        assertEquals(0.0, cart.velocity.length(), 1e-9, "Arrived cart velocity must be zeroed");
        assertEquals(20.5, cart.location.getX(), 1e-6, "Overshot arrival must snap cart X to platform rail center");
        assertEquals(64.0625, cart.location.getY(), 1e-6, "Overshot arrival must snap cart Y to platform rail");
        assertEquals(0.5, cart.location.getZ(), 1e-6, "Overshot arrival must snap cart Z to platform rail center");

        // Player pushing an arrived cart must also be cancelled.
        VehicleEntityCollisionEvent arrivedBump = new VehicleEntityCollisionEvent(cart.mock, bystander);
        cartService.onVehicleEntityCollision(arrivedBump);
        assertTrue(arrivedBump.isCancelled());
        assertTrue(arrivedBump.isCollisionCancelled());
        assertTrue(arrivedBump.isPickupCancelled());
    }

    @Test
    void arrivalSnapHandlesSpigotOccupiedTeleportRejectionAndRemountDenialCleanly() {
        // 1. Live Spigot/Paper CraftEntity#teleport rejects occupied minecarts (returns false while passengers != empty).
        Player alice = mockPlayer("Alice", true);
        List<String> activity = new ArrayList<String>();
        cartService.addPlatformActivityListener(recordingListener(activity));

        MockCart cart = installSpawnedCart();
        cart.allowOccupiedTeleport = false;
        cart.dispatchVehicleEvents = true;
        assertTrue(cartService.spawnAtPlatform(alice, platA));
        cart.passengers.add(alice);
        cartService.onVehicleEnter(new VehicleEnterEvent(cart.mock, alice));

        // Fast overshoot past Gamma P1 (20, 64, 0)
        cart.location = new Location(world, 21.8, 64.0, 0.5);
        cart.velocity = new Vector(2.0, 0.0, 0.0);
        cartService.onVehicleMove(new VehicleMoveEvent(
                cart.mock, new Location(world, 19.2, 64.0, 0.5), new Location(world, 21.8, 64.0, 0.5)));

        assertTrue(cartService.activeTrip(cart.id) != null, "Temporary snap eject must NOT end the arrived trip");
        assertTrue(cartService.activeTrip(cart.id).isArrived());
        assertFalse(cartService.activeTrip(cart.id).isEnded());
        assertFalse(cartService.activeTrip(cart.id).isSnapping());
        assertEquals(20.5, cart.location.getX(), 1e-6, "Cart must snap to rail center after temporary eject");
        assertEquals(64.0625, cart.location.getY(), 1e-6);
        assertEquals(0.5, cart.location.getZ(), 1e-6);
        assertTrue(cart.passengers.contains(alice), "Rider must be re-mounted onto the snapped cart");
        verify(alice, times(1)).teleport(any(Location.class));
        assertEquals(
                Arrays.asList("waiting:" + platA.id(), "departed:" + platA.id(), "arrived:" + platC1.id()),
                activity);

        // 2. If another plugin denies re-mounting during arrival snap, clean up arrived cart gracefully.
        cartService.cancelTripsForLine(line.id());
        activity.clear();
        Player bob = mockPlayer("Bob", true);
        MockCart cart2 = installSpawnedCart();
        cart2.allowOccupiedTeleport = false;
        cart2.dispatchVehicleEvents = true;
        assertTrue(cartService.spawnAtPlatform(bob, platA));
        cart2.passengers.add(bob);
        cartService.onVehicleEnter(new VehicleEnterEvent(cart2.mock, bob));
        cart2.allowAddPassenger = false; // Protection plugin denies re-mount on arrival snap

        cart2.location = new Location(world, 21.8, 64.0, 0.5);
        cart2.velocity = new Vector(2.0, 0.0, 0.0);
        cartService.onVehicleMove(new VehicleMoveEvent(
                cart2.mock, new Location(world, 19.2, 64.0, 0.5), new Location(world, 21.8, 64.0, 0.5)));

        assertEquals(20.5, cart2.location.getX(), 1e-6);
        assertNull(cartService.activeTrip(cart2.id), "Empty cart after rejected re-mount must clean up trip state");
        assertEquals(
                Arrays.asList("waiting:" + platA.id(), "departed:" + platA.id(),
                        "arrived:" + platC1.id(), "cleared:" + platC1.id()),
                activity);
        scheduler.advanceTicks(1);
        assertTrue(cart2.dead, "Empty cart after rejected re-mount must be removed on next tick");
    }

    @Test
    void accelerationBoostFromSlowToHighSpeedSwitchesUpcomingCurvedRouterInSameTick() {
        // Configure fast line (3.5 blocks/tick) with short adjust/buffer so lookahead boosts immediately.
        setCartConfig(new CartConfig(0.4, 4.0, 0.6, 1.2, 4, 2, 15, 40, false, CartConfig.AnnounceMode.ACTIONBAR));
        registry.commit(registry.planSetLineSpeed(line.id(), 3.5, 4.0));

        // Router at x=6 (distance 3 from x=3) has sign at (5, 62, 0) facing WEST, rule "2E" (EAST_WEST for Gamma=2).
        // Its rail block at (6, 64, 0) is currently left CURVED (NORTH_WEST) from a previous train!
        registry.commit(registry.planCreateRouter(
                UUID.randomUUID(), line.id(), new BlockPos(WORLD_ID, 5, 62, 0), Direction.WEST,
                Arrays.asList(RouterRule.parse("2E"), RouterRule.empty())));
        AtomicReference<Rail.Shape> routerRailShape = putSwitchableRail(6, 64, 0, Rail.Shape.NORTH_WEST);

        Player rider = mockPlayer("Flash", true);
        MockCart cart = installSpawnedCart();
        assertTrue(cartService.spawnAtPlatform(rider, platA));
        cart.passengers.add(rider);
        cartService.onVehicleEnter(new VehicleEnterEvent(cart.mock, rider));

        // Cart enters powered rail at x=3 moving slowly at 0.4 (pre-boost switch lookahead = 2 -> only reaches x=5).
        // Step 5 predicts straight-through at x=6 and boosts velocity from 0.4 -> 3.5; post-boost pass MUST switch x=6!
        cart.maxSpeed = 0.4;
        cart.velocity = new Vector(0.4, 0.0, 0.0);
        cartService.onVehicleMove(new VehicleMoveEvent(
                cart.mock, new Location(world, 2.8, 64.0, 0.5), new Location(world, 3.2, 64.0, 0.5)));

        assertEquals(3.5, cart.maxSpeed, 1e-9, "Cart must boost to 3.5 on clear straightaway");
        assertEquals(Rail.Shape.EAST_WEST, routerRailShape.get(),
                "Curved router at distance 3 must be switched in the SAME tick after boosting 0.4 -> 3.5");
    }

    @Test
    void subBlockFastExitAndIncrementalLookaheadMatchFullScanAndDetectMidRunBrakeRail() {
        // Count world.getBlockAt lookups cleanly to verify sub-block fast-exit & O(1) frontier cache!
        AtomicInteger blockLookupCount = new AtomicInteger(0);
        when(world.getBlockAt(anyInt(), anyInt(), anyInt())).thenAnswer(inv -> {
            blockLookupCount.incrementAndGet();
            BlockPos pos = new BlockPos(WORLD_ID, inv.getArgument(0), inv.getArgument(1), inv.getArgument(2));
            Block existing = blocks.get(pos);
            return existing != null ? existing : mockBlock(pos.x(), pos.y(), pos.z(), Material.AIR, mock(BlockData.class));
        });

        Player rider = mockPlayer("Speedy", true);
        MockCart cart = installSpawnedCart();
        assertTrue(cartService.spawnAtPlatform(rider, platA));
        cart.passengers.add(rider);
        cartService.onVehicleEnter(new VehicleEnterEvent(cart.mock, rider));

        // 1. Enter x=2 -> initial full scan runs and populates straightaway lookahead cache
        cart.velocity = new Vector(0.4, 0.0, 0.0);
        cartService.onVehicleMove(new VehicleMoveEvent(
                cart.mock, new Location(world, 1.8, 64.0, 0.5), new Location(world, 2.2, 64.0, 0.5)));
        double expectedAt2 = CartPhysics.computeTargetSpeed(
                CartPhysics.computeReadOnlyLookahead(
                        world, new BlockPos(WORLD_ID, 2, 64, 0), RailShape.EAST_WEST, Direction.EAST,
                        line.id(), stC.id(), stC.index(), 15, registry, BlockCompat.createDefault()),
                line.speed(), Direction.EAST, configRef.get().cart());
        assertEquals(expectedAt2, cart.maxSpeed, 1e-9);

        // 2. Three sub-block micro-moves inside x=2 must issue ZERO world.getBlockAt calls!
        blockLookupCount.set(0);
        cartService.onVehicleMove(new VehicleMoveEvent(
                cart.mock, new Location(world, 2.2, 64.0, 0.5), new Location(world, 2.45, 64.0, 0.5)));
        cartService.onVehicleMove(new VehicleMoveEvent(
                cart.mock, new Location(world, 2.45, 64.0, 0.5), new Location(world, 2.7, 64.0, 0.5)));
        cartService.onVehicleMove(new VehicleMoveEvent(
                cart.mock, new Location(world, 2.7, 64.0, 0.5), new Location(world, 2.9, 64.0, 0.5)));
        assertEquals(0, blockLookupCount.get(),
                "Sub-block micro-moves inside an already-processed block must perform ZERO block lookups");

        // 3. Advance block-by-block from x=3 to x=18: verify exact speed parity & O(1) lookup savings!
        int incrementalLookupsTotal = 0;
        for (int x = 3; x <= 18; x++) {
            blockLookupCount.set(0);
            cartService.onVehicleMove(new VehicleMoveEvent(
                    cart.mock,
                    new Location(world, x - 0.1, 64.0, 0.5),
                    new Location(world, x + 0.1, 64.0, 0.5)));
            incrementalLookupsTotal += blockLookupCount.get();

            int referenceLookahead = CartPhysics.computeReadOnlyLookahead(
                    world, new BlockPos(WORLD_ID, x, 64, 0), RailShape.EAST_WEST, Direction.EAST,
                    line.id(), stC.id(), stC.index(), 15, registry, BlockCompat.createDefault());
            double expectedSpeed = CartPhysics.computeTargetSpeed(
                    referenceLookahead, line.speed(), Direction.EAST, configRef.get().cart());
            assertEquals(expectedSpeed, cart.maxSpeed, 1e-9,
                    "Incremental lookahead speed must match full scan exactly at x=" + x);
        }
        // Full scan over x=3..18 would inspect 16 current blocks + ~153 lookahead blocks (~169 lookups);
        // contiguous braking band (bufferLength=3) + 1 frontier probe inspects <= 85 total!
        assertTrue(incrementalLookupsTotal <= 85,
                "Incremental lookahead should drastically reduce block lookups, got " + incrementalLookupsTotal);
        // Intermediate station Beta at x=10 must still have announced once with bell sound!
        assertEquals(1, actionBars.size(), "Intermediate station Beta must announce once");
        verify(rider, times(1)).playSound(any(Location.class), eq(CartService.BELL_SOUND_KEY), anyFloat(), anyFloat());

        // 4. Mid-run obstacle at d=2 (inside bufferLength=3) at steps=1 must be caught immediately!
        cartService.cancelTripsForLine(line.id());
        MockCart cart2 = installSpawnedCart();
        assertTrue(cartService.spawnAtPlatform(rider, platA));
        cart2.passengers.add(rider);
        cartService.onVehicleEnter(new VehicleEnterEvent(cart2.mock, rider));
        cart2.velocity = new Vector(0.4, 0.0, 0.0);
        cartService.onVehicleMove(new VehicleMoveEvent(
                cart2.mock, new Location(world, 2.8, 64.0, 0.5), new Location(world, 3.2, 64.0, 0.5)));
        assertEquals(line.speed(), cart2.maxSpeed, 1e-9);

        // Flip OFF powered rail at x=6 (d=2 from x=4, interior of bufferLength=3)
        putPoweredRail(6, 64, 0, Rail.Shape.EAST_WEST, false);
        cartService.onVehicleMove(new VehicleMoveEvent(
                cart2.mock, new Location(world, 3.8, 64.0, 0.5), new Location(world, 4.2, 64.0, 0.5)));
        assertEquals(CartConfig.DEFAULT_SPEED, cart2.maxSpeed, 1e-9,
                "Mid-run unpowered brake rail at d=2 inside bufferLength must decelerate immediately");

        // 5. High-speed steps=2 (speed=2.0) moving x=0 -> 2 -> 4 with mid-run brake rail at x=6!
        putPoweredRail(6, 64, 0, Rail.Shape.EAST_WEST, true);
        registry.commit(registry.planSetLineSpeed(line.id(), 2.0, 2.0));
        cartService.cancelTripsForLine(line.id());
        MockCart cart3 = installSpawnedCart();
        assertTrue(cartService.spawnAtPlatform(rider, platA));
        cart3.passengers.add(rider);
        cartService.onVehicleEnter(new VehicleEnterEvent(cart3.mock, rider));
        cart3.velocity = new Vector(2.0, 0.0, 0.0);
        // Prime cache at x=0 (lookahead sees 1..15)
        cartService.onVehicleMove(new VehicleMoveEvent(
                cart3.mock, new Location(world, 0.1, 64.0, 0.5), new Location(world, 0.5, 64.0, 0.5)));
        assertEquals(2.0, cart3.maxSpeed, 1e-9);

        // Advance steps=2 to x=2 while x=6 is still powered
        cartService.onVehicleMove(new VehicleMoveEvent(
                cart3.mock, new Location(world, 0.5, 64.0, 0.5), new Location(world, 2.5, 64.0, 0.5)));
        assertEquals(2.0, cart3.maxSpeed, 1e-9);

        // Now flip OFF powered rail at x=6 (d=2 from x=4) and advance steps=2 from x=2 -> x=4!
        putPoweredRail(6, 64, 0, Rail.Shape.EAST_WEST, false);
        cartService.onVehicleMove(new VehicleMoveEvent(
                cart3.mock, new Location(world, 2.5, 64.0, 0.5), new Location(world, 4.5, 64.0, 0.5)));
        assertEquals(CartConfig.DEFAULT_SPEED, cart3.maxSpeed, 1e-9,
                "steps=2 move x=2->4 must catch mid-run brake rail at x=6 via contiguous braking band");
    }

    @Test
    void diagonalZigzagRailAcceleratesToLineSpeedAndEasesBeforeExit() {
        // Build a 19-step SE diagonal zigzag track of regular RAIL (no powered rails) from (30,64,30) to (49,64,49)
        // followed by a straight EAST_WEST exit rail at (50,64,49).
        for (int k = 0; k <= 19; k++) {
            putSwitchableRail(30 + k, 64, 30 + k, Rail.Shape.NORTH_EAST);
            putSwitchableRail(31 + k, 64, 30 + k, Rail.Shape.SOUTH_WEST);
        }
        putPoweredRail(50, 64, 49, Rail.Shape.EAST_WEST, true);

        Player rider = mockPlayer("DiagRider", true);
        MockCart cart = installSpawnedCart();
        assertTrue(cartService.spawnAtPlatform(rider, platA));
        cart.passengers.add(rider);
        cartService.onVehicleEnter(new VehicleEnterEvent(cart.mock, rider));

        // 1. Entering the long diagonal at (30,64,30) [NORTH_EAST] from North with vanilla cardinal SOUTH velocity
        //    (simulating OldMinecartBehavior block-boundary velocity reset) -> MUST accelerate along 45-deg SE chord!
        cart.velocity = new Vector(0.0, 0.0, 0.4);
        cartService.onVehicleMove(new VehicleMoveEvent(
                cart.mock, new Location(world, 30.5, 64.0, 29.9), new Location(world, 30.5, 64.0, 30.1)));
        assertEquals(1.6, cart.maxSpeed, 1e-6, "Cardinal entry onto diagonal zigzag rail must accelerate to line speed");
        assertEquals(1.6, cart.velocity.length(), 1e-6, "Cart velocity must be scaled to line speed on diagonal rail");
        assertEquals(1.6 / Math.sqrt(2.0), cart.velocity.getX(), 1e-6, "Diagonal velocity X must align with SE chord");
        assertEquals(1.6 / Math.sqrt(2.0), cart.velocity.getZ(), 1e-6, "Diagonal velocity Z must align with SE chord");

        // 1b. Crossing into complementary (31,64,30) [SOUTH_WEST] with vanilla cardinal EAST velocity also holds 1.6 SE!
        cart.velocity = new Vector(0.4, 0.0, 0.0);
        cartService.onVehicleMove(new VehicleMoveEvent(
                cart.mock, new Location(world, 30.9, 64.0, 30.5), new Location(world, 31.1, 64.0, 30.5)));
        assertEquals(1.6, cart.maxSpeed, 1e-6);
        assertEquals(1.6, cart.velocity.length(), 1e-6);
        assertEquals(1.6 / Math.sqrt(2.0), cart.velocity.getX(), 1e-6);
        assertEquals(1.6 / Math.sqrt(2.0), cart.velocity.getZ(), 1e-6);

        // 2. Advancing diagonally onto (31,64,31) [NORTH_EAST] hits incremental diagonal cache and holds speed 1.6.
        cartService.onVehicleMove(new VehicleMoveEvent(
                cart.mock, new Location(world, 30.6, 64.0, 30.6), new Location(world, 31.6, 64.0, 31.6)));
        assertEquals(1.6, cart.maxSpeed, 1e-6);
        assertEquals(1.6, cart.velocity.length(), 1e-6);

        // 3. Approaching exit at (42,64,42): 7 diagonal steps left (3 buffer + 4 adjust -> 0.4 + 1.2*(4/12) = 0.8).
        cartService.onVehicleMove(new VehicleMoveEvent(
                cart.mock, new Location(world, 41.6, 64.0, 41.6), new Location(world, 42.6, 64.0, 42.6)));
        assertEquals(0.8, cart.maxSpeed, 1e-6, "Diagonal rail must ease down smoothly before exit");
        assertEquals(0.8, cart.velocity.length(), 1e-6);

        // 4. Inside final buffer at (48,64,48) (only 1 diagonal step left < buffer 3): brakes back to 0.4.
        cartService.onVehicleMove(new VehicleMoveEvent(
                cart.mock, new Location(world, 47.6, 64.0, 47.6), new Location(world, 48.6, 64.0, 48.6)));
        assertEquals(CartConfig.DEFAULT_SPEED, cart.maxSpeed, 1e-6, "Diagonal exit buffer must clamp maxSpeed to 0.4");
        assertEquals(CartConfig.DEFAULT_SPEED, cart.velocity.length(), 1e-6, "Overspeed cart must brake to 0.4 before exit");

        // 5. A single 90-degree curve at (60,64,60) -> (61,64,60) [EAST_WEST] at slow speed 0.25 must NOT be pushed!
        putSwitchableRail(60, 64, 60, Rail.Shape.NORTH_EAST);
        putPoweredRail(61, 64, 60, Rail.Shape.EAST_WEST, false);
        cart.velocity = new Vector(0.18, 0.0, 0.18);
        double slowSpeed = cart.velocity.length();
        cartService.onVehicleMove(new VehicleMoveEvent(
                cart.mock, new Location(world, 60.1, 64.0, 60.1), new Location(world, 60.5, 64.0, 60.5)));
        assertEquals(CartConfig.DEFAULT_SPEED, cart.maxSpeed, 1e-6);
        assertEquals(slowSpeed, cart.velocity.length(), 1e-6,
                "Slow cart on single 90-degree curve must not be artificially boosted");
    }

    private void setCartConfig(CartConfig cartConfig) {
        MetroConfig base = configRef.get();
        configRef.set(new MetroConfig(
                base.debug(), base.locale(), base.storage(), cartConfig, base.sign(),
                base.disabledWorlds(), base.migration(), base.integration(), base.fare(), base.psd()));
    }

    private PlatformActivityListener recordingListener(final List<String> sink) {
        return new PlatformActivityListener() {
            @Override
            public void onCartWaiting(UUID platformId) {
                sink.add("waiting:" + platformId);
            }

            @Override
            public void onCartDeparted(UUID platformId) {
                sink.add("departed:" + platformId);
            }

            @Override
            public void onCartArrived(UUID platformId) {
                sink.add("arrived:" + platformId);
            }

            @Override
            public void onCartCleared(UUID platformId) {
                sink.add("cleared:" + platformId);
            }
        };
    }

    private Player mockPlayer(String name, boolean hasUsePerm) {
        Player player = mock(Player.class);
        Player.Spigot spigot = mock(Player.Spigot.class);
        doAnswer(inv -> {
            ChatMessageType type = inv.getArgument(0);
            if (type == ChatMessageType.ACTION_BAR) {
                Object raw = inv.getRawArguments()[1];
                if (raw instanceof BaseComponent[]) {
                    actionBars.add(BaseComponent.toLegacyText((BaseComponent[]) raw));
                } else if (raw instanceof BaseComponent) {
                    actionBars.add(((BaseComponent) raw).toLegacyText());
                }
            }
            return null;
        }).when(spigot).sendMessage(any(ChatMessageType.class), any(BaseComponent[].class));
        UUID id = UUID.randomUUID();
        when(player.getUniqueId()).thenReturn(id);
        when(player.getName()).thenReturn(name);
        when(player.getLocale()).thenReturn("en_us");
        when(player.hasPermission(CartService.PERM_USE)).thenReturn(hasUsePerm);
        when(player.getLocation()).thenReturn(new Location(world, 0.5, 64.0, 0.5));
        when(player.spigot()).thenReturn(spigot);
        return player;
    }

    private MockCart installSpawnedCart() {
        MockCart cart = createMockCart();
        when(world.spawn(any(Location.class), eq(Minecart.class))).thenReturn(cart.mock);
        return cart;
    }

    private MockCart createMockCart() {
        MockCart holder = new MockCart();
        holder.location = new Location(world, 0.5, 64.0, 0.5);
        Minecart cart = mock(Minecart.class);
        holder.mock = cart;
        when(cart.getUniqueId()).thenReturn(holder.id);
        when(cart.getWorld()).thenReturn(world);
        when(cart.getLocation()).thenAnswer(inv -> holder.location.clone());
        when(cart.getScoreboardTags()).thenReturn(holder.tags);
        when(cart.addScoreboardTag(anyString())).thenAnswer(inv -> holder.tags.add(inv.getArgument(0)));
        when(cart.getCustomName()).thenAnswer(inv -> holder.customName);
        doAnswer(inv -> {
            holder.customName = inv.getArgument(0);
            return null;
        }).when(cart).setCustomName(anyString());
        when(cart.getPassengers()).thenAnswer(inv -> new ArrayList<Entity>(holder.passengers));
        when(cart.addPassenger(any(Entity.class))).thenAnswer(inv -> {
            if (!holder.allowAddPassenger) {
                return false;
            }
            Entity passenger = inv.getArgument(0);
            if (holder.dispatchVehicleEvents) {
                VehicleEnterEvent enterEvent = new VehicleEnterEvent(cart, passenger);
                cartService.onVehicleEnter(enterEvent);
                if (enterEvent.isCancelled()) {
                    return false;
                }
            }
            holder.passengers.add(passenger);
            return true;
        });
        when(cart.eject()).thenAnswer(inv -> {
            holder.ejected = true;
            List<Entity> prev = new ArrayList<Entity>(holder.passengers);
            holder.passengers.clear();
            if (holder.dispatchVehicleEvents) {
                for (Entity p : prev) {
                    if (p instanceof LivingEntity) {
                        cartService.onVehicleExit(new VehicleExitEvent(cart, (LivingEntity) p));
                    }
                }
            }
            return true;
        });
        when(cart.isDead()).thenAnswer(inv -> holder.dead);
        when(cart.isValid()).thenAnswer(inv -> !holder.dead);
        doAnswer(inv -> {
            holder.dead = true;
            return null;
        }).when(cart).remove();
        when(cart.getVelocity()).thenAnswer(inv -> holder.velocity.clone());
        doAnswer(inv -> {
            holder.velocity = ((Vector) inv.getArgument(0)).clone();
            return null;
        }).when(cart).setVelocity(any(Vector.class));
        when(cart.getMaxSpeed()).thenAnswer(inv -> holder.maxSpeed);
        doAnswer(inv -> {
            holder.maxSpeed = inv.getArgument(0);
            return null;
        }).when(cart).setMaxSpeed(anyDouble());
        when(cart.teleport(any(Location.class))).thenAnswer(inv -> {
            if (!holder.allowOccupiedTeleport && !holder.passengers.isEmpty()) {
                return false;
            }
            holder.location = ((Location) inv.getArgument(0)).clone();
            return true;
        });
        return holder;
    }

    private AtomicReference<Rail.Shape> putSwitchableRail(int x, int y, int z, Rail.Shape initialShape) {
        final AtomicReference<Rail.Shape> shapeRef = new AtomicReference<Rail.Shape>(initialShape);
        Rail data = mock(Rail.class);
        when(data.getShape()).thenAnswer(inv -> shapeRef.get());
        when(data.getShapes()).thenReturn(EnumSet.allOf(Rail.Shape.class));
        doAnswer(inv -> {
            shapeRef.set(inv.getArgument(0));
            return null;
        }).when(data).setShape(any(Rail.Shape.class));
        blocks.put(new BlockPos(WORLD_ID, x, y, z), mockBlock(x, y, z, Material.RAIL, data));
        return shapeRef;
    }

    private void putPoweredRail(int x, int y, int z, Rail.Shape shape, boolean powered) {
        RedstoneRail data = mock(RedstoneRail.class);
        when(data.getShape()).thenReturn(shape);
        when(data.getShapes()).thenReturn(EnumSet.of(Rail.Shape.EAST_WEST, Rail.Shape.NORTH_SOUTH));
        when(data.isPowered()).thenReturn(powered);
        blocks.put(new BlockPos(WORLD_ID, x, y, z), mockBlock(x, y, z, Material.POWERED_RAIL, data));
    }

    private Block mockBlock(int x, int y, int z, Material type, BlockData data) {
        Block block = mock(Block.class);
        when(block.getWorld()).thenReturn(world);
        when(block.getX()).thenReturn(x);
        when(block.getY()).thenReturn(y);
        when(block.getZ()).thenReturn(z);
        when(block.getType()).thenReturn(type);
        when(block.getBlockData()).thenReturn(data);
        return block;
    }

    private static MessageService createMessageService() {
        CatalogLoader loader = new CatalogLoader(new File("unused"),
                path -> CartServiceTest.class.getClassLoader().getResourceAsStream(path));
        List<LocalizedMessage> issues = new ArrayList<LocalizedMessage>();
        LocaleCatalog catalog = LocaleCatalog.of(loader.loadJarDefaults(issues));
        Logger logger = Logger.getLogger("cart-service-test");
        logger.setUseParentHandlers(false);
        return new MessageService(catalog, "en_us", new LocaleResolver(), logger);
    }

    private static final class MockCart {
        final UUID id = UUID.randomUUID();
        final Set<String> tags = new HashSet<String>();
        final List<Entity> passengers = new ArrayList<Entity>();
        Minecart mock;
        Location location;
        String customName;
        Vector velocity = new Vector(0, 0, 0);
        double maxSpeed = 0.4;
        boolean dead;
        boolean ejected;
        boolean allowAddPassenger = true;
        boolean allowOccupiedTeleport = true;
        boolean dispatchVehicleEvents;
    }

    private static final class FakeScheduler implements SchedulerAdapter {
        boolean enabled = true;
        long tick;
        final List<ScheduledEntry> tasks = new ArrayList<ScheduledEntry>();

        @Override
        public boolean isEnabled() {
            return enabled;
        }

        @Override
        public ScheduledHandle runLater(long delayTicks, Runnable task) {
            if (!enabled) {
                return ScheduledHandle.NO_OP;
            }
            ScheduledEntry entry = new ScheduledEntry(tick + Math.max(0L, delayTicks), 0L, task);
            tasks.add(entry);
            return entry;
        }

        @Override
        public ScheduledHandle runRepeating(long delayTicks, long periodTicks, Runnable task) {
            if (!enabled) {
                return ScheduledHandle.NO_OP;
            }
            ScheduledEntry entry = new ScheduledEntry(tick + Math.max(0L, delayTicks), Math.max(1L, periodTicks), task);
            tasks.add(entry);
            return entry;
        }

        void advanceTicks(int count) {
            for (int i = 0; i < count; i++) {
                tick++;
                List<ScheduledEntry> snapshot = new ArrayList<ScheduledEntry>(tasks);
                for (ScheduledEntry entry : snapshot) {
                    if (entry.cancelled) {
                        tasks.remove(entry);
                        continue;
                    }
                    if (entry.nextRunTick <= tick) {
                        entry.task.run();
                        if (entry.periodTicks > 0L && !entry.cancelled) {
                            entry.nextRunTick = tick + entry.periodTicks;
                        } else {
                            tasks.remove(entry);
                        }
                    }
                }
            }
        }

        private static final class ScheduledEntry implements ScheduledHandle {
            long nextRunTick;
            final long periodTicks;
            final Runnable task;
            boolean cancelled;

            ScheduledEntry(long nextRunTick, long periodTicks, Runnable task) {
                this.nextRunTick = nextRunTick;
                this.periodTicks = periodTicks;
                this.task = task;
            }

            @Override
            public void cancel() {
                this.cancelled = true;
            }
        }
    }
}
