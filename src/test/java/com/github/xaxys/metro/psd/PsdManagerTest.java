package com.github.xaxys.metro.psd;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyBoolean;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import java.io.File;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.EnumSet;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicLong;
import java.util.concurrent.atomic.AtomicReference;
import java.util.logging.Handler;
import java.util.logging.LogRecord;
import java.util.logging.Logger;

import org.bukkit.ChatColor;
import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.World;
import org.bukkit.block.Block;
import org.bukkit.block.BlockFace;
import org.bukkit.block.BlockState;
import org.bukkit.block.Sign;
import org.bukkit.block.data.BlockData;
import org.bukkit.block.data.Directional;
import org.bukkit.block.data.Powerable;
import org.bukkit.block.data.Rail;
import org.bukkit.block.data.type.Switch;
import org.bukkit.entity.Entity;
import org.bukkit.entity.Minecart;
import org.bukkit.entity.Player;
import org.bukkit.event.block.Action;
import org.bukkit.event.block.BlockBreakEvent;
import org.bukkit.event.block.BlockPlaceEvent;
import org.bukkit.event.block.SignChangeEvent;
import org.bukkit.event.entity.EntityExplodeEvent;
import org.bukkit.event.player.PlayerInteractEvent;
import org.bukkit.event.vehicle.VehicleEnterEvent;
import org.bukkit.event.vehicle.VehicleMoveEvent;
import org.bukkit.inventory.EquipmentSlot;
import org.bukkit.inventory.ItemStack;
import org.bukkit.util.Vector;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import com.github.xaxys.metro.command.PermissionService;
import com.github.xaxys.metro.compat.BlockCompat;
import com.github.xaxys.metro.compat.ChatCompat;
import com.github.xaxys.metro.compat.LegacySignAccess;
import com.github.xaxys.metro.compat.ModernBlockAccess;
import com.github.xaxys.metro.compat.SignAccess;
import com.github.xaxys.metro.compat.SoundCompat;
import com.github.xaxys.metro.compat.reflect.SelectionContext;
import com.github.xaxys.metro.compat.reflect.SemanticVersion;
import com.github.xaxys.metro.config.FareConfig;
import com.github.xaxys.metro.config.LocaleConfig;
import com.github.xaxys.metro.config.MetroConfig;
import com.github.xaxys.metro.config.PsdConfig;
import com.github.xaxys.metro.fare.FareService;
import com.github.xaxys.metro.i18n.CatalogLoader;
import com.github.xaxys.metro.i18n.LocaleCatalog;
import com.github.xaxys.metro.i18n.LocaleResolver;
import com.github.xaxys.metro.i18n.LocalizedMessage;
import com.github.xaxys.metro.i18n.MessageService;
import com.github.xaxys.metro.listener.SignListener;
import com.github.xaxys.metro.listener.SignProtectListener;
import com.github.xaxys.metro.model.BlockPos;
import com.github.xaxys.metro.model.Direction;
import com.github.xaxys.metro.model.MetroPlatform;
import com.github.xaxys.metro.model.PlatformBound;
import com.github.xaxys.metro.runtime.CartService;
import com.github.xaxys.metro.runtime.SchedulerAdapter;
import com.github.xaxys.metro.service.AuditGateway;
import com.github.xaxys.metro.service.MetroService;
import com.github.xaxys.metro.service.ProtectionGateway;
import com.github.xaxys.metro.service.SignRenderer;
import com.github.xaxys.metro.service.WorldLookup;
import com.github.xaxys.metro.state.MetroRegistry;
import com.github.xaxys.metro.storage.MetroStorage;
import com.github.xaxys.metro.storage.OpenDoorRecord;
import com.github.xaxys.metro.storage.PersistenceExecutor;
import com.github.xaxys.metro.storage.StorageLogger;
import com.github.xaxys.metro.storage.StorageOp;
import com.github.xaxys.metro.storage.StorageSnapshot;

class PsdManagerTest {

    private static final UUID WORLD_ID = UUID.fromString("55555555-5555-5555-5555-555555555555");

    private World world;
    private Map<BlockPos, BlockCell> worldBlocks;
    private MetroRegistry registry;
    private AtomicReference<MetroConfig> configRef;
    private BlockCompat blockCompat;
    private SignAccess signAccess;
    private MessageService messages;
    private List<String> logs;
    private FakeScheduler scheduler;
    private InMemoryStorage storage;
    private PersistenceExecutor persistence;
    private WorldLookup worldLookup;
    private SignRenderer signRenderer;
    private MetroService metroService;
    private CartService cartService;
    private PsdManager psdManager;
    private List<String> playedSounds;

    private MetroPlatform alphaPlatform;
    private MetroPlatform betaPlatform;
    private MetroPlatform gammaPlatform;

    @BeforeEach
    void setUp() {
        world = mock(World.class);
        worldBlocks = new HashMap<BlockPos, BlockCell>();
        playedSounds = new ArrayList<String>();
        when(world.getUID()).thenReturn(WORLD_ID);
        when(world.getName()).thenReturn("world");
        when(world.isChunkLoaded(anyInt(), anyInt())).thenReturn(true);
        when(world.getBlockAt(anyInt(), anyInt(), anyInt())).thenAnswer(inv -> {
            BlockPos pos = new BlockPos(WORLD_ID, inv.getArgument(0), inv.getArgument(1), inv.getArgument(2));
            BlockCell cell = worldBlocks.get(pos);
            if (cell == null) {
                cell = new BlockCell(pos, Material.AIR, mockBlockData("minecraft:air", Material.AIR));
                worldBlocks.put(pos, cell);
            }
            return cell.block;
        });
        doAnswer(inv -> {
            playedSounds.add(inv.getArgument(1));
            return null;
        }).when(world).playSound(any(Location.class), anyString(), any(Float.class), any(Float.class));

        worldLookup = id -> WORLD_ID.equals(id) ? world : null;
        ModernBlockAccess blockAccess = new ModernBlockAccess(dataStr -> {
            Material mat = dataStr.contains("glass_pane")
                    ? Material.LIGHT_BLUE_STAINED_GLASS_PANE
                    : (dataStr.contains("glass") ? Material.GLASS : Material.STONE);
            return mockBlockData(dataStr, mat);
        });

        registry = new MetroRegistry();
        configRef = new AtomicReference<MetroConfig>(configWithPsd(true, 8, 24, 2, 10, 15));
        blockCompat = BlockCompat.createDefault(blockAccess);
        signAccess = new LegacySignAccess();
        logs = new ArrayList<String>();
        messages = createMessages(logs);
        scheduler = new FakeScheduler();
        storage = new InMemoryStorage();
        persistence = new PersistenceExecutor(storage, StorageLogger.NOOP);

        signRenderer = new SignRenderer(
                registry, worldLookup, signAccess, blockCompat, configRef::get, AuditGateway.NOOP);
        metroService = new MetroService(
                registry, persistence, signRenderer, messages, signAccess, blockCompat, worldLookup, configRef::get);

        SelectionContext ctx = SelectionContext.of(
                SemanticVersion.of(1, 20, 4), Collections.<String, String>emptyMap());
        cartService = new CartService(
                registry, configRef::get, blockCompat, new SoundCompat(), new ChatCompat(ctx),
                messages, scheduler, worldLookup, new AtomicLong(100_000L)::get);

        psdManager = new PsdManager(
                registry,
                metroService,
                cartService,
                persistence,
                signRenderer,
                signAccess,
                blockCompat,
                new SoundCompat(),
                worldLookup,
                scheduler,
                configRef::get,
                messages,
                new AtomicLong(200_000L)::get,
                UUID::randomUUID);
        cartService.addPlatformActivityListener(psdManager);
        metroService.setTripCancelHook(PsdManager.composeCancelHooks(cartService, psdManager));

        // Create a 3-station line: Alpha (x=0), Beta (x=10), Gamma (x=20)
        putRail(0, 64, 0);
        putWallSign(0, 65, 0, BlockFace.NORTH);
        metroService.createOrAttachPlatform(
                null, new BlockPos(WORLD_ID, 0, 65, 0), Direction.NORTH,
                "Line1", Integer.valueOf(0), Direction.EAST, PlatformBound.FORWARD, "Alpha");

        putRail(10, 64, 0);
        putWallSign(10, 65, 0, BlockFace.NORTH);
        metroService.createOrAttachPlatform(
                null, new BlockPos(WORLD_ID, 10, 65, 0), Direction.NORTH,
                "Line1", Integer.valueOf(1), Direction.EAST, PlatformBound.FORWARD, "Beta");

        putRail(20, 64, 0);
        putWallSign(20, 65, 0, BlockFace.NORTH);
        metroService.createOrAttachPlatform(
                null, new BlockPos(WORLD_ID, 20, 65, 0), Direction.NORTH,
                "Line1", Integer.valueOf(2), Direction.EAST, PlatformBound.BACKWARD, "Gamma");

        alphaPlatform = registry.platformAtSign(new BlockPos(WORLD_ID, 0, 65, 0));
        betaPlatform = registry.platformAtSign(new BlockPos(WORLD_ID, 10, 65, 0));
        gammaPlatform = registry.platformAtSign(new BlockPos(WORLD_ID, 20, 65, 0));
    }

    @AfterEach
    void tearDown() throws Exception {
        psdManager.shutdown();
        cartService.shutdown();
        persistence.shutdownAndClose(2000L);
    }

    @Test
    void disabledConfigRejectsGateAndSignalCreationCleanly() {
        configRef.set(configWithPsd(false, 8, 24, 2, 10, 15));
        Block gateBlock = putWallSign(0, 65, 3, BlockFace.SOUTH);
        Player admin = mockPlayer("Admin", true, true, true);
        SignChangeEvent event = new SignChangeEvent(
                gateBlock, admin, new String[] {"[Metro:gate]", "Line1", "Alpha", ""});

        psdManager.listener().onSignChange(event);
        assertTrue(event.isCancelled());
        assertEquals(0, psdManager.gateService().gateCount());
    }

    @Test
    void gateCreationDestinationSyncFareDisplayAndSpawnSlideDoorOpenAndClose() throws Exception {
        // Build 4-wide x 2-tall glass door at x=1..4, y=64..65, z=2 with pillar at (0, 65, 2) and gate sign at (0, 65, 3)
        putBlock(0, 64, 2, Material.STONE, "minecraft:stone");
        putBlock(0, 65, 2, Material.STONE, "minecraft:stone");
        Block gateSign = putWallSign(0, 65, 3, BlockFace.SOUTH);
        List<BlockPos> doorPositions = new ArrayList<BlockPos>();
        for (int x = 1; x <= 4; x++) {
            for (int y = 64; y <= 65; y++) {
                putBlock(x, y, 2, Material.LIGHT_BLUE_STAINED_GLASS_PANE,
                        "minecraft:light_blue_stained_glass_pane[east=true,west=true]");
                doorPositions.add(new BlockPos(WORLD_ID, x, y, 2));
            }
        }
        putBlock(5, 64, 2, Material.STONE, "minecraft:stone");
        putBlock(5, 65, 2, Material.STONE, "minecraft:stone");

        // Also wire a fare summary display for the gate sign
        psdManager.setFareSummaryProvider((line, origin, plat, dest) -> "$5");

        Player admin = mockPlayer("Admin", true, true, true);
        SignChangeEvent createEvent = new SignChangeEvent(
                gateSign, admin, new String[] {"[Metro:gate]", "Line1", "Alpha", ""});
        psdManager.listener().onSignChange(createEvent);

        assertFalse(createEvent.isCancelled());
        assertEquals(1, psdManager.gateService().gateCount());
        assertTrue(createEvent.getLine(2).contains("Beta"));
        assertTrue(createEvent.getLine(2).contains("$5"));
        // Copy rendered lines onto block's sign state as Bukkit does after SignChangeEvent
        copyLinesToSign(gateSign, createEvent.getLines());

        // Right-click with an item (not sneaking) -> cycles destination Beta -> Gamma on BOTH signs!
        Player rider = mockPlayer("Rider", false, false, true);
        ItemStack stick = mock(ItemStack.class);
        when(stick.getType()).thenReturn(Material.STICK);
        PlayerInteractEvent cycleEvent = new PlayerInteractEvent(
                rider, Action.RIGHT_CLICK_BLOCK, stick, gateSign, BlockFace.SOUTH, EquipmentSlot.HAND);
        psdManager.listener().onPlayerInteract(cycleEvent);

        assertTrue(cycleEvent.isCancelled());
        assertEquals(gammaPlatform.stationId(), registry.platform(alphaPlatform.id()).selectedDestStationId());
        assertTrue(signLines(gateSign)[2].contains("Gamma"));
        assertTrue(signLines(worldBlocks.get(alphaPlatform.signPos()).block)[2].contains("Gamma"));

        // Right-click empty hand -> spawns cart at Alpha rail AND slides open glass door center-outward!
        Minecart spawnedCart = mockMinecart(0, 64, 0);
        when(world.spawn(any(Location.class), org.mockito.ArgumentMatchers.eq(Minecart.class)))
                .thenReturn(spawnedCart);

        PlayerInteractEvent spawnEvent = new PlayerInteractEvent(
                rider, Action.RIGHT_CLICK_BLOCK, null, gateSign, BlockFace.SOUTH, EquipmentSlot.HAND);
        psdManager.listener().onPlayerInteract(spawnEvent);
        persistence.flush();

        assertTrue(cartService.hasWaitingCart(alphaPlatform.id()));
        assertTrue(playedSounds.contains(ScreenDoor.SOUND_DOOR_OPEN));
        // Crash-safe OpenDoorRecords were persisted for ALL 8 door blocks!
        assertEquals(8, storage.openDoors.size());
        // Wave 0 (center columns x=2,3) opened immediately; outer columns x=1,4 still glass until tick 2!
        assertEquals(Material.AIR, blockMaterial(2, 64, 2));
        assertEquals(Material.AIR, blockMaterial(3, 65, 2));
        assertEquals(Material.LIGHT_BLUE_STAINED_GLASS_PANE, blockMaterial(1, 64, 2));
        assertEquals(Material.LIGHT_BLUE_STAINED_GLASS_PANE, blockMaterial(4, 65, 2));

        // BlockPlaceEvent inside open doorway is blocked!
        Block openBlock = worldBlocks.get(new BlockPos(WORLD_ID, 2, 64, 2)).block;
        BlockPlaceEvent placeInside = new BlockPlaceEvent(
                openBlock, openBlock.getState(), openBlock, stick, rider, true, EquipmentSlot.HAND);
        psdManager.listener().onBlockPlace(placeInside);
        assertTrue(placeInside.isCancelled());

        // BlockBreakEvent on outer still-solid glass column mid-animation is ALSO cancelled (anti-dupe)!
        Block outerMidAnim = worldBlocks.get(new BlockPos(WORLD_ID, 1, 64, 2)).block;
        BlockBreakEvent breakMidAnim = new BlockBreakEvent(outerMidAnim, rider);
        psdManager.listener().onBlockBreak(breakMidAnim);
        assertTrue(breakMidAnim.isCancelled(), "Breaking open-door block mid-animation must be cancelled");

        // BlockPlaceEvent outside open doorway is NOT blocked!
        Block outside = world.getBlockAt(99, 64, 99);
        BlockPlaceEvent placeOutside = new BlockPlaceEvent(
                outside, outside.getState(), outside, stick, rider, true, EquipmentSlot.HAND);
        psdManager.listener().onBlockPlace(placeOutside);
        assertFalse(placeOutside.isCancelled());

        // Advance 2 ticks -> Wave 1 opens outer columns x=1,4!
        scheduler.advanceTicks(2L);
        for (BlockPos p : doorPositions) {
            assertEquals(Material.AIR, blockMaterial(p.x(), p.y(), p.z()));
        }

        // Trigger departure -> closes outer-to-center after closeDelayTicks (10 ticks)
        psdManager.onCartDeparted(alphaPlatform.id());
        scheduler.advanceTicks(9L);
        assertEquals(Material.AIR, blockMaterial(1, 64, 2));

        // Tick 10 -> Close Wave 0 restores outer columns x=1,4 first while center x=2,3 still open!
        scheduler.advanceTicks(1L);
        assertTrue(playedSounds.contains(ScreenDoor.SOUND_DOOR_CLOSE));
        assertEquals(Material.LIGHT_BLUE_STAINED_GLASS_PANE, blockMaterial(1, 64, 2));
        assertEquals(Material.LIGHT_BLUE_STAINED_GLASS_PANE, blockMaterial(4, 65, 2));
        assertEquals(Material.AIR, blockMaterial(2, 64, 2));
        assertEquals(Material.AIR, blockMaterial(3, 65, 2));

        // Tick 12 -> Close Wave 1 restores center columns x=2,3 and removes all OpenDoorRecords!
        scheduler.advanceTicks(2L);
        persistence.flush();
        for (BlockPos p : doorPositions) {
            assertEquals(Material.LIGHT_BLUE_STAINED_GLASS_PANE, blockMaterial(p.x(), p.y(), p.z()));
            assertFalse(psdManager.isOpenDoorPosition(p));
        }
        assertTrue(storage.openDoors.isEmpty());
    }

    @Test
    void crashRecoveryRestoresPersistedOpenDoorsEvenWhenPsdDisabled() throws Exception {
        // Put pillar + 2-wide glass door + gate
        putBlock(0, 65, 2, Material.STONE, "minecraft:stone");
        Block gateSign = putWallSign(0, 65, 3, BlockFace.SOUTH);
        putBlock(1, 65, 2, Material.GLASS, "minecraft:glass");
        putBlock(2, 65, 2, Material.GLASS, "minecraft:glass");

        Player admin = mockPlayer("Admin", true, true, true);
        psdManager.listener().onSignChange(new SignChangeEvent(
                gateSign, admin, new String[] {"[Metro:gate]", "Line1", "Alpha", ""}));

        // Open door, flush storage, then simulate SIGKILL (do NOT call shutdown!)
        psdManager.onCartWaiting(alphaPlatform.id());
        scheduler.advanceTicks(4L);
        persistence.flush();

        assertEquals(Material.AIR, blockMaterial(1, 65, 2));
        assertEquals(Material.AIR, blockMaterial(2, 65, 2));
        assertEquals(2, storage.openDoors.size());

        // Simulate reboot with psd.enabled = false -> persisted doors MUST STILL be restored!
        configRef.set(configWithPsd(false, 8, 24, 2, 10, 15));
        PsdManager recovered = new PsdManager(
                registry,
                metroService,
                cartService,
                persistence,
                signRenderer,
                signAccess,
                blockCompat,
                new SoundCompat(),
                worldLookup,
                scheduler,
                configRef::get,
                messages,
                new AtomicLong(300_000L)::get,
                UUID::randomUUID);
        recovered.loadFromSnapshot(storage.loadAll());
        persistence.flush();

        assertEquals(Material.GLASS, blockMaterial(1, 65, 2));
        assertEquals(Material.GLASS, blockMaterial(2, 65, 2));
        assertTrue(storage.openDoors.isEmpty());
        assertEquals(1, recovered.gateService().gateCount());
        assertTrue(logs.stream().anyMatch(m -> m.contains("Restored 2 open screen door")));
        recovered.shutdown();
    }

    @Test
    void crashAndChunkLoadRecoveryResetsStuckSignalLeversToOff() throws Exception {
        putBlock(0, 65, -2, Material.STONE, "minecraft:stone");
        Block sigSign = putWallSign(0, 65, -3, BlockFace.NORTH);
        LeverStub lever = putLever(0, 66, -2, false);

        Player admin = mockPlayer("Admin", true, true, true);
        SignChangeEvent createSig = new SignChangeEvent(
                sigSign, admin, new String[] {"[Metro:signal]", "Line1", "Alpha", ""});
        psdManager.listener().onSignChange(createSig);
        copyLinesToSign(sigSign, createSig.getLines());
        persistence.flush();

        // Simulate crash while lever was stuck ON
        psdManager.onCartWaiting(alphaPlatform.id());
        assertTrue(lever.powered.get());
        assertTrue(logs.stream().anyMatch(m -> m.contains("[Admin]") && m.contains("Created signal sign")));

        // Reboot recovery resets stuck lever in loaded chunks to OFF!
        PsdManager recovered = new PsdManager(
                registry,
                metroService,
                cartService,
                persistence,
                signRenderer,
                signAccess,
                blockCompat,
                new SoundCompat(),
                worldLookup,
                scheduler,
                configRef::get,
                messages,
                new AtomicLong(300_000L)::get,
                UUID::randomUUID);
        recovered.loadFromSnapshot(storage.loadAll());
        assertFalse(lever.powered.get(), "Startup recovery must reset stuck signal lever to OFF");

        // Also simulate chunk unloaded during crash -> chunk load resets lever to OFF!
        lever.powered.set(true);
        recovered.onChunkLoad(WORLD_ID, 0 >> 4, -3 >> 4);
        assertFalse(lever.powered.get(), "Chunk-load recovery must reset stuck signal lever to OFF");
        recovered.shutdown();
    }

    @Test
    void removingDestinationStationRefreshesRemainingGateSignsAndLogsMutations() throws Exception {
        putBlock(0, 65, 2, Material.STONE, "minecraft:stone");
        Block alphaGate = putWallSign(0, 65, 3, BlockFace.SOUTH);
        Player admin = mockPlayer("Admin", true, true, true);

        SignChangeEvent createGate = new SignChangeEvent(
                alphaGate, admin, new String[] {"[Metro:gate]", "Line1", "Alpha", ""});
        psdManager.listener().onSignChange(createGate);
        copyLinesToSign(alphaGate, createGate.getLines());
        assertTrue(signLines(alphaGate)[2].contains("Beta"));
        assertTrue(logs.stream().anyMatch(m -> m.contains("[Admin]") && m.contains("Created gate sign")));

        // Removing Beta shifts Alpha's default destination to Gamma -> Alpha's gate sign refreshes!
        metroService.removeStation(admin, "Line1", "Beta", false);
        assertTrue(signLines(alphaGate)[2].contains("Gamma"),
                "Remaining gate sign at Alpha must refresh from removed Beta to Gamma");

        // Removing Alpha's gate logs removal to console with actor attribution
        psdManager.gateService().removeGateAt(admin, new BlockPos(WORLD_ID, 0, 65, 3), true, false);
        assertTrue(logs.stream().anyMatch(m -> m.contains("[Admin]") && m.contains("Removed gate sign")));
    }

    @Test
    void signalLeverTogglesOnArrivalAndOffAfterDelayAndIgnoresPassingExpressCarts() {
        // Put [Metro:signal] at Beta (10, 65, 2) attached to support block (10, 65, 1) with vanilla LEVER at (10, 65, 0)?
        // Wait: Beta rail is at (10, 64, 0), sign at (10, 65, 0); put support at (10, 65, 2), signal sign at (10, 65, 3)
        // facing SOUTH, and vanilla LEVER on top of support block at (10, 66, 2)!
        putBlock(10, 65, 2, Material.STONE, "minecraft:stone");
        Block signalSign = putWallSign(10, 65, 3, BlockFace.SOUTH);
        LeverStub lever = putLever(10, 66, 2, false);

        Player admin = mockPlayer("Admin", true, true, true);
        SignChangeEvent createSig = new SignChangeEvent(
                signalSign, admin, new String[] {"[Metro:signal]", "Line1", "Beta", ""});
        psdManager.listener().onSignChange(createSig);
        assertFalse(createSig.isCancelled());
        assertEquals(1, psdManager.signalService().signalCount());
        assertFalse(lever.powered.get());

        // Also place a [Metro:signal] at Gamma (destination) with lever
        putBlock(20, 65, 2, Material.STONE, "minecraft:stone");
        Block gammaSignalSign = putWallSign(20, 65, 3, BlockFace.SOUTH);
        LeverStub gammaLever = putLever(20, 66, 2, false);
        psdManager.listener().onSignChange(new SignChangeEvent(
                gammaSignalSign, admin, new String[] {"[Metro:signal]", "Line1", "Gamma", ""}));

        // Spawn cart at Alpha -> Gamma, board rider, sweep past Beta (intermediate), then arrive at Gamma!
        Player rider = mockPlayer("Rider", false, false, true);
        // Set Alpha's destination to Gamma
        metroService.cycleDestination(rider, alphaPlatform.signPos());
        Minecart cart = mockMinecart(0, 64, 0);
        when(world.spawn(any(Location.class), org.mockito.ArgumentMatchers.eq(Minecart.class))).thenReturn(cart);
        assertTrue(cartService.spawnAtPlatform(rider, alphaPlatform));

        when(cart.getPassengers()).thenReturn(Collections.singletonList(rider));
        cartService.onVehicleEnter(new VehicleEnterEvent(cart, rider));

        // Move through intermediate station Beta (x=9 -> x=11): Beta signal MUST STAY OFF!
        putRail(9, 64, 0);
        putRail(11, 64, 0);
        when(cart.getVelocity()).thenReturn(new Vector(0.4, 0.0, 0.0));
        cartService.onVehicleMove(new VehicleMoveEvent(
                cart, new Location(world, 9.5, 64.0, 0.5), new Location(world, 11.5, 64.0, 0.5)));
        assertFalse(lever.powered.get(), "Passing express cart must NEVER trigger intermediate [Metro:signal]");

        // Arrive at destination station Gamma (x=19 -> x=20): Gamma signal MUST TURN ON!
        putRail(19, 64, 0);
        cartService.onVehicleMove(new VehicleMoveEvent(
                cart, new Location(world, 19.5, 64.0, 0.5), new Location(world, 20.5, 64.0, 0.5)));
        assertTrue(gammaLever.powered.get(), "Arriving cart must power destination [Metro:signal] lever ON");
        assertTrue(gammaLever.physicsApplied.get(), "Lever toggle must apply redstone physics");

        // Clear cart at Gamma -> lever stays ON during closeDelayTicks (10), then turns OFF!
        psdManager.onCartCleared(gammaPlatform.id());
        scheduler.advanceTicks(9L);
        assertTrue(gammaLever.powered.get());
        scheduler.advanceTicks(1L);
        assertFalse(gammaLever.powered.get());
    }

    @Test
    void breakProtectionEnforcesDestroyPermAndProtectionGateway() {
        putBlock(0, 65, 2, Material.STONE, "minecraft:stone");
        Block gateSign = putWallSign(0, 65, 3, BlockFace.SOUTH);
        Player admin = mockPlayer("Admin", true, true, true);
        psdManager.listener().onSignChange(new SignChangeEvent(
                gateSign, admin, new String[] {"[Metro:gate]", "Line1", "Alpha", ""}));

        // Breaking support pillar without metro.destroy -> cancelled!
        Player griefer = mockPlayer("Griefer", false, false, true);
        BlockBreakEvent deniedPerm = new BlockBreakEvent(
                worldBlocks.get(new BlockPos(WORLD_ID, 0, 65, 2)).block, griefer);
        psdManager.listener().onBlockBreak(deniedPerm);
        assertTrue(deniedPerm.isCancelled());
        assertEquals(1, psdManager.gateService().gateCount());

        // Breaking with metro.destroy but ProtectionGateway denies DESTROY -> cancelled!
        metroService.setProtectionGateway(new ProtectionGateway() {
            @Override
            public boolean allows(Player player, Action action, Location location) {
                return action != Action.DESTROY;
            }

            @Override
            public boolean canEnter(Player player, Location location) {
                return true;
            }
        });
        BlockBreakEvent deniedRegion = new BlockBreakEvent(gateSign, admin);
        psdManager.listener().onBlockBreak(deniedRegion);
        assertTrue(deniedRegion.isCancelled());
        assertEquals(1, psdManager.gateService().gateCount());

        // Allow DESTROY -> HIGH pre-check does not mutate; MONITOR commits gate removal!
        metroService.setProtectionGateway(ProtectionGateway.ALLOW_ALL);
        BlockBreakEvent allowed = new BlockBreakEvent(gateSign, admin);
        psdManager.listener().onBlockBreak(allowed);
        assertFalse(allowed.isCancelled());
        assertEquals(1, psdManager.gateService().gateCount(), "HIGH handler must not mutate state before MONITOR");
        psdManager.listener().onBlockBreakMonitor(allowed);
        assertEquals(0, psdManager.gateService().gateCount());
    }

    @Test
    void removingPlatformCascadeCleansOrphanedGatesAndSignals() throws Exception {
        putBlock(0, 65, 2, Material.STONE, "minecraft:stone");
        Block gateSign = putWallSign(0, 65, 3, BlockFace.SOUTH);
        putBlock(1, 65, 2, Material.GLASS, "minecraft:glass");
        putBlock(0, 65, -2, Material.STONE, "minecraft:stone");
        Block sigSign = putWallSign(0, 65, -3, BlockFace.NORTH);
        LeverStub lever = putLever(0, 66, -2, false);

        Player admin = mockPlayer("Admin", true, true, true);
        SignChangeEvent gateEvt = new SignChangeEvent(
                gateSign, admin, new String[] {"[Metro:gate]", "Line1", "Alpha", ""});
        psdManager.listener().onSignChange(gateEvt);
        copyLinesToSign(gateSign, gateEvt.getLines());

        SignChangeEvent sigEvt = new SignChangeEvent(
                sigSign, admin, new String[] {"[Metro:signal]", "Line1", "Alpha", ""});
        psdManager.listener().onSignChange(sigEvt);
        copyLinesToSign(sigSign, sigEvt.getLines());

        // Open gate door & activate lever before deleting station Alpha
        psdManager.onCartWaiting(alphaPlatform.id());
        assertEquals(Material.AIR, blockMaterial(1, 65, 2));
        assertTrue(lever.powered.get());

        // Remove station Alpha via MetroService -> cascade hook cleans up gate & signal!
        metroService.removeStation(admin, "Line1", "Alpha", false);
        persistence.flush();

        assertEquals(0, psdManager.gateService().gateCount());
        assertEquals(0, psdManager.signalService().signalCount());
        assertEquals(Material.GLASS, blockMaterial(1, 65, 2));
        assertFalse(lever.powered.get());
        assertEquals("", signLines(gateSign)[0]);
        assertEquals("", signLines(sigSign)[0]);
        assertTrue(storage.meta.isEmpty());
        assertTrue(storage.openDoors.isEmpty());
    }

    @Test
    void explicitBoundAndTagBindingRadiusLimitOversizedRejectionAndReopenMidClose() throws Exception {
        // Attach a second (BACKWARD, P2) platform to Beta at (10, 65, 4)
        putRail(10, 64, 4);
        putWallSign(10, 65, 4, BlockFace.SOUTH);
        metroService.createOrAttachPlatform(
                null, new BlockPos(WORLD_ID, 10, 65, 4), Direction.SOUTH,
                "Line1", Integer.valueOf(1), Direction.WEST, PlatformBound.BACKWARD, "Beta");
        MetroPlatform betaP2 = registry.platformAtSign(new BlockPos(WORLD_ID, 10, 65, 4));

        Player admin = mockPlayer("Admin", true, true, true);

        // Out-of-radius gate sign (20 blocks away > radius 8) -> rejected!
        Block farGate = putWallSign(10, 65, 25, BlockFace.SOUTH);
        SignChangeEvent farEvt = new SignChangeEvent(
                farGate, admin, new String[] {"[Metro:gate]", "Line1", "Beta", ""});
        psdManager.listener().onSignChange(farEvt);
        assertEquals(0, psdManager.gateService().gateCount());
        assertTrue(farEvt.getLine(0).contains("Wrong Metro Format"));

        // Explicit "-" binds to betaP2 even when closer to betaPlatform (P1 at z=0)
        Block minusGate = putWallSign(10, 65, 1, BlockFace.SOUTH);
        psdManager.listener().onSignChange(new SignChangeEvent(
                minusGate, admin, new String[] {"[Metro:gate]", "Line1", "Beta", "-"}));
        assertEquals(betaP2.id(), psdManager.gateService().gateAt(new BlockPos(WORLD_ID, 10, 65, 1)).platformId());

        // Explicit "P1" binds to betaPlatform even when closer to betaP2
        Block p1Gate = putWallSign(10, 65, 3, BlockFace.SOUTH);
        psdManager.listener().onSignChange(new SignChangeEvent(
                p1Gate, admin, new String[] {"[Metro:gate]", "Line1", "Beta", "P1"}));
        assertEquals(betaPlatform.id(), psdManager.gateService().gateAt(new BlockPos(WORLD_ID, 10, 65, 3)).platformId());

        // Oversized glass door (> 24 blocks) rejects gate creation cleanly
        putBlock(0, 65, 2, Material.STONE, "minecraft:stone");
        Block bigGate = putWallSign(0, 65, 3, BlockFace.SOUTH);
        for (int x = 1; x <= 7; x++) {
            for (int y = 64; y <= 67; y++) {
                putBlock(x, y, 2, Material.GLASS, "minecraft:glass");
            }
        }
        SignChangeEvent bigEvt = new SignChangeEvent(
                bigGate, admin, new String[] {"[Metro:gate]", "Line1", "Alpha", ""});
        psdManager.listener().onSignChange(bigEvt);
        assertTrue(bigEvt.getLine(0).contains("Wrong Metro Format"));
        assertEquals(2, psdManager.gateService().gateCount());

        // Reopen mid-close & open-timeout auto-close on a 4-wide x 1-tall door
        configRef.set(configWithPsd(true, 8, 24, 2, 4, 2)); // closeDelay=4 ticks, openTimeout=2s (40 ticks)
        putBlock(20, 65, 2, Material.STONE, "minecraft:stone");
        Block gammaGate = putWallSign(20, 65, 3, BlockFace.SOUTH);
        for (int x = 21; x <= 24; x++) {
            putBlock(x, 65, 2, Material.GLASS, "minecraft:glass");
        }
        psdManager.listener().onSignChange(new SignChangeEvent(
                gammaGate, admin, new String[] {"[Metro:gate]", "Line1", "Gamma", ""}));

        psdManager.onCartArrived(gammaPlatform.id());
        scheduler.advanceTicks(2L);
        // Start closing: delay 4 ticks -> outer cols 21 & 24 restored, center 22 & 23 still AIR
        psdManager.onCartCleared(gammaPlatform.id());
        scheduler.advanceTicks(4L);
        assertEquals(Material.GLASS, blockMaterial(21, 65, 2));
        assertEquals(Material.AIR, blockMaterial(22, 65, 2));

        // Another cart arrives mid-close! Re-opens all 4 blocks cleanly without losing BlockData!
        psdManager.onCartArrived(gammaPlatform.id());
        scheduler.advanceTicks(2L);
        for (int x = 21; x <= 24; x++) {
            assertEquals(Material.AIR, blockMaterial(x, 65, 2));
        }

        // Safety openTimeout (2 seconds = 40 ticks + 2 ticks closing waves) auto-closes the door!
        scheduler.advanceTicks(42L);
        persistence.flush();
        for (int x = 21; x <= 24; x++) {
            assertEquals(Material.GLASS, blockMaterial(x, 65, 2));
        }
        assertTrue(storage.openDoors.isEmpty());
    }

    @Test
    void zhCnDefaultLocaleKeepsGateSignalAndErrorSignsFixedEnglishWhileLocalizingPrompts() {
        messages.update(messages.catalog(), "zh_cn");
        MetroConfig base = configRef.get();
        LocaleConfig zhLocale = new LocaleConfig("zh_cn", true);
        FareConfig itemFare = new FareConfig(
                true, FareConfig.FareMode.FIXED, 2.0,
                Collections.<String, Double>emptyMap(), false, "GOLD_NUGGET", 1);
        configRef.set(new MetroConfig(
                base.debug(), zhLocale, base.storage(), base.cart(), base.sign(),
                base.disabledWorlds(), base.migration(), base.integration(), itemFare, base.psd()));

        FareService fareService = new FareService(registry, configRef::get, messages, null, s -> null);
        psdManager.setFareSummaryProvider((line, origin, plat, dest) ->
                fareService.formatFareSummary(null, line, origin, plat, dest));

        Player zhAdmin = mockPlayer("ZhAdmin", true, true, true);
        when(zhAdmin.getLocale()).thenReturn("zh_CN");
        List<String> adminChat = new ArrayList<String>();
        doAnswer(inv -> {
            adminChat.add(inv.getArgument(0));
            return null;
        }).when(zhAdmin).sendMessage(anyString());

        // 1. Active gate sign with item fare must stay fixed English
        Block gateSign = putWallSign(0, 65, 3, BlockFace.SOUTH);
        SignChangeEvent gateEvt = new SignChangeEvent(
                gateSign, zhAdmin, new String[] {"[Metro:gate]", "Line1", "Alpha", ""});
        psdManager.listener().onSignChange(gateEvt);
        assertFalse(gateEvt.isCancelled());
        assertEquals(ChatColor.translateAlternateColorCodes('&', "&a[&3&lMetro&a]"), gateEvt.getLine(0));
        assertEquals(ChatColor.translateAlternateColorCodes('&', "Line1 &7[P1+]"), gateEvt.getLine(1));
        assertEquals(
                ChatColor.translateAlternateColorCodes('&', "&8> &5Beta &6(2 Gold Nugget)&8<"),
                gateEvt.getLine(2));
        assertEquals("Alpha", gateEvt.getLine(3));

        // 2. Arrival-only gate sign must render fixed English [Arrival Only]
        putRail(20, 64, 4);
        putWallSign(20, 65, 4, BlockFace.SOUTH);
        metroService.createOrAttachPlatform(
                null, new BlockPos(WORLD_ID, 20, 65, 4), Direction.SOUTH,
                "Line1", Integer.valueOf(2), Direction.EAST, PlatformBound.FORWARD, "Gamma");
        Block arrivalGate = putWallSign(20, 65, 5, BlockFace.SOUTH);
        SignChangeEvent arrivalGateEvt = new SignChangeEvent(
                arrivalGate, zhAdmin, new String[] {"[Metro:gate]", "Line1", "Gamma", "+"});
        psdManager.listener().onSignChange(arrivalGateEvt);
        assertFalse(arrivalGateEvt.isCancelled());
        assertEquals(ChatColor.translateAlternateColorCodes('&', "&7[Arrival Only]"), arrivalGateEvt.getLine(2));

        // 3. Signal sign must render fixed English [OFF] and [ON]
        putBlock(0, 65, 2, Material.STONE, "minecraft:stone");
        Block sigSign = putWallSign(0, 65, 1, BlockFace.SOUTH);
        putLever(0, 65, 0, false);
        SignChangeEvent sigEvt = new SignChangeEvent(
                sigSign, zhAdmin, new String[] {"[Metro:signal]", "Line1", "Alpha", ""});
        psdManager.listener().onSignChange(sigEvt);
        assertFalse(sigEvt.isCancelled());
        assertEquals(ChatColor.translateAlternateColorCodes('&', "&a[&3&lMetro&a]"), sigEvt.getLine(0));
        assertEquals("Line1", sigEvt.getLine(1));
        assertEquals(ChatColor.translateAlternateColorCodes('&', "Alpha &7[P1+]"), sigEvt.getLine(2));
        assertEquals(ChatColor.translateAlternateColorCodes('&', "&7[OFF]"), sigEvt.getLine(3));
        copyLinesToSign(sigSign, sigEvt.getLines());

        psdManager.onCartWaiting(alphaPlatform.id());
        assertEquals(ChatColor.translateAlternateColorCodes('&', "&a[ON]"), signLines(sigSign)[3]);

        // 4. Error sign must stay fixed English [Wrong Metro Format]
        Block badGate = putWallSign(0, 65, 25, BlockFace.SOUTH);
        SignChangeEvent badEvt = new SignChangeEvent(
                badGate, zhAdmin, new String[] {"[Metro:gate]", "Line1", "Alpha", ""});
        psdManager.listener().onSignChange(badEvt);
        assertEquals(ChatColor.translateAlternateColorCodes('&', "[&4Wrong Metro Format&r]"), badEvt.getLine(0));

        // 5. Meanwhile player prompt messages ARE localized in zh_cn
        String expectedZhCreated = messages.formatPrefixed(zhAdmin, "psd.gate.created", "Line1", "Alpha", "P1+");
        String enCreated = messages.format("en_us", "psd.gate.created", "Line1", "Alpha", "P1+");
        assertTrue(adminChat.contains(expectedZhCreated));
        assertFalse(expectedZhCreated.contains(enCreated));
    }

    @Test
    void closingWaveProtectsOuterBlocksAgainstBreakPlaceExplodeOverlapAndReopenDupe() throws Exception {
        // Attach a second platform P2 at Alpha so a second gate on the opposite pillar can contend for the same glass.
        putRail(2, 64, 0);
        putWallSign(2, 65, 0, BlockFace.NORTH);
        metroService.createOrAttachPlatform(
                null, new BlockPos(WORLD_ID, 2, 65, 0), Direction.NORTH,
                "Line1", Integer.valueOf(0), Direction.EAST, PlatformBound.FORWARD, "Alpha");
        MetroPlatform alphaP2 = registry.platformAtSign(new BlockPos(WORLD_ID, 2, 65, 0));

        putBlock(0, 65, 2, Material.STONE, "minecraft:stone");
        Block gate1 = putWallSign(0, 65, 3, BlockFace.SOUTH);
        for (int x = 1; x <= 4; x++) {
            putBlock(x, 65, 2, Material.GLASS, "minecraft:glass");
        }
        putBlock(5, 65, 2, Material.STONE, "minecraft:stone");
        Block gate2 = putWallSign(5, 65, 3, BlockFace.SOUTH);

        Player admin = mockPlayer("Admin", true, true, true);
        psdManager.listener().onSignChange(new SignChangeEvent(
                gate1, admin, new String[] {"[Metro:gate]", "Line1", "Alpha", "P1"}));
        psdManager.listener().onSignChange(new SignChangeEvent(
                gate2, admin, new String[] {"[Metro:gate]", "Line1", "Alpha", "P2"}));

        // Open gate1 fully, then depart -> close delay 10 ticks -> Wave 0 restores outer blocks x=1,4 while x=2,3 AIR
        psdManager.onCartWaiting(alphaPlatform.id());
        scheduler.advanceTicks(2L);
        psdManager.onCartDeparted(alphaPlatform.id());
        scheduler.advanceTicks(10L);
        assertEquals(Material.GLASS, blockMaterial(1, 65, 2));
        assertEquals(Material.GLASS, blockMaterial(4, 65, 2));
        assertEquals(Material.AIR, blockMaterial(2, 65, 2));

        // Outer restored block (1, 65, 2) MUST STILL be protected until the ENTIRE session reaches CLOSED!
        BlockPos outerPos = new BlockPos(WORLD_ID, 1, 65, 2);
        Block outerBlock = worldBlocks.get(outerPos).block;
        assertTrue(psdManager.isOpenDoorPosition(outerPos), "Restored Wave 0 block must stay claimed until CLOSED");

        Player rider = mockPlayer("Rider", false, false, true);
        BlockBreakEvent breakOuter = new BlockBreakEvent(outerBlock, rider);
        psdManager.listener().onBlockBreak(breakOuter);
        assertTrue(breakOuter.isCancelled(), "Breaking Wave 0 restored glass mid-close must be blocked (anti-dupe)");

        BlockPlaceEvent placeOuter = new BlockPlaceEvent(
                outerBlock, outerBlock.getState(), outerBlock, mock(ItemStack.class), rider, true, EquipmentSlot.HAND);
        psdManager.listener().onBlockPlace(placeOuter);
        assertTrue(placeOuter.isCancelled(), "Placing onto Wave 0 claimed block mid-close must be blocked");

        List<Block> explodeBlocks = new ArrayList<Block>(Collections.singletonList(outerBlock));
        EntityExplodeEvent explodeOuter = new EntityExplodeEvent(
                mock(Entity.class), new Location(world, 1, 65, 2), explodeBlocks, 1.0f);
        psdManager.listener().onEntityExplode(explodeOuter);
        assertTrue(explodeBlocks.isEmpty(), "Explosion must strip claimed Wave 0 block from blockList");

        // Second gate sharing the same glass wall must NOT overlap/claim gate1's still-closing blocks!
        psdManager.onCartWaiting(alphaP2.id());
        assertEquals(Material.GLASS, blockMaterial(1, 65, 2), "Contending gate2 must not steal gate1's closing blocks");
        assertEquals(Material.GLASS, blockMaterial(4, 65, 2));

        // Reopening gate1 mid-close cleanly reopens all 4 blocks without losing persisted records
        psdManager.onCartWaiting(alphaPlatform.id());
        scheduler.advanceTicks(2L);
        persistence.flush();
        for (int x = 1; x <= 4; x++) {
            assertEquals(Material.AIR, blockMaterial(x, 65, 2));
            assertTrue(psdManager.isOpenDoorPosition(new BlockPos(WORLD_ID, x, 65, 2)));
        }
        assertEquals(4, storage.openDoors.size());

        // Full close releases all claims
        psdManager.onCartDeparted(alphaPlatform.id());
        scheduler.advanceTicks(12L);
        persistence.flush();
        for (int x = 1; x <= 4; x++) {
            assertEquals(Material.GLASS, blockMaterial(x, 65, 2));
            assertFalse(psdManager.isOpenDoorPosition(new BlockPos(WORLD_ID, x, 65, 2)));
        }
        assertTrue(storage.openDoors.isEmpty());
    }

    @Test
    void sharedSupportPillarChecksBothMetroAndPsdPermissionsAndRespectsHighestCancel() {
        // alphaPlatform sign is at (0, 65, 0) facing NORTH -> its support pillar is (0, 65, 1)!
        // Place a PSD gate sign on the SOUTH face of that SAME pillar: (0, 65, 2) facing SOUTH!
        Block sharedPillar = putBlock(0, 65, 1, Material.STONE, "minecraft:stone");
        Block gateSign = putWallSign(0, 65, 2, BlockFace.SOUTH);
        Player admin = mockPlayer("Admin", true, true, true);
        psdManager.listener().onSignChange(new SignChangeEvent(
                gateSign, admin, new String[] {"[Metro:gate]", "Line1", "Alpha", ""}));

        SignProtectListener metroProtect = new SignProtectListener(
                metroService, registry, blockCompat, configRef::get, messages);

        // 1. ProtectionGateway allows breaking platform sign (0,65,0) & pillar (0,65,1) but DENIES gate sign (0,65,2).
        metroService.setProtectionGateway(new ProtectionGateway() {
            @Override
            public boolean allows(Player player, Action action, Location location) {
                return !(action == Action.DESTROY
                        && location.getBlockX() == 0 && location.getBlockY() == 65 && location.getBlockZ() == 2);
            }

            @Override
            public boolean canEnter(Player player, Location location) {
                return true;
            }
        });

        BlockBreakEvent deniedByPsd = new BlockBreakEvent(sharedPillar, admin);
        metroProtect.onBlockBreak(deniedByPsd);
        assertFalse(deniedByPsd.isCancelled());
        psdManager.listener().onBlockBreak(deniedByPsd);
        assertTrue(deniedByPsd.isCancelled(), "PsdListener HIGH check must cancel shared pillar break");
        // Neither MONITOR runs when cancelled -> BOTH platform and gate remain intact!
        assertTrue(registry.platform(alphaPlatform.id()) != null, "Platform must stay intact when PsdListener cancels");
        assertEquals(1, psdManager.gateService().gateCount());

        // 2. Allow all, run both HIGH handlers, then simulate a HIGHEST listener cancelling the event.
        metroService.setProtectionGateway(ProtectionGateway.ALLOW_ALL);
        BlockBreakEvent cancelledByHighest = new BlockBreakEvent(sharedPillar, admin);
        metroProtect.onBlockBreak(cancelledByHighest);
        psdManager.listener().onBlockBreak(cancelledByHighest);
        assertFalse(cancelledByHighest.isCancelled());
        cancelledByHighest.setCancelled(true);
        assertTrue(registry.platform(alphaPlatform.id()) != null);
        assertEquals(1, psdManager.gateService().gateCount());

        // 3. Uncancelled break -> HIGH then MONITOR removes both platform and gate cleanly.
        BlockBreakEvent allowed = new BlockBreakEvent(sharedPillar, admin);
        metroProtect.onBlockBreak(allowed);
        psdManager.listener().onBlockBreak(allowed);
        assertFalse(allowed.isCancelled());
        metroProtect.onBlockBreakMonitor(allowed);
        psdManager.listener().onBlockBreakMonitor(allowed);
        assertTrue(registry.platform(alphaPlatform.id()) == null);
        assertEquals(0, psdManager.gateService().gateCount());
    }

    @Test
    void gateAndSignalRejectOverlappingPositionsAndCancelOffHandInteract() {
        putBlock(0, 65, 2, Material.STONE, "minecraft:stone");
        Block gateSign = putWallSign(0, 65, 3, BlockFace.SOUTH);
        putBlock(0, 65, -2, Material.STONE, "minecraft:stone");
        Block sigSign = putWallSign(0, 65, -3, BlockFace.NORTH);

        Player admin = mockPlayer("Admin", true, true, true);
        psdManager.listener().onSignChange(new SignChangeEvent(
                gateSign, admin, new String[] {"[Metro:gate]", "Line1", "Alpha", ""}));
        psdManager.listener().onSignChange(new SignChangeEvent(
                sigSign, admin, new String[] {"[Metro:signal]", "Line1", "Alpha", ""}));
        assertEquals(1, psdManager.gateService().gateCount());
        assertEquals(1, psdManager.signalService().signalCount());

        // Overlapping registrations at the opposite sign's coordinates must be rejected!
        SignChangeEvent signalOnGate = new SignChangeEvent(
                gateSign, admin, new String[] {"[Metro:signal]", "Line1", "Alpha", ""});
        psdManager.listener().onSignChange(signalOnGate);
        assertEquals(1, psdManager.signalService().signalCount(), "Signal must not overwrite existing gate position");

        SignChangeEvent gateOnSignal = new SignChangeEvent(
                sigSign, admin, new String[] {"[Metro:gate]", "Line1", "Alpha", ""});
        psdManager.listener().onSignChange(gateOnSignal);
        assertEquals(1, psdManager.gateService().gateCount(), "Gate must not overwrite existing signal position");

        // Off-hand right-click on gate or signal sign MUST cancel without spawning or cycling!
        Player rider = mockPlayer("Rider", false, false, true);
        PlayerInteractEvent offHandGate = new PlayerInteractEvent(
                rider, Action.RIGHT_CLICK_BLOCK, null, gateSign, BlockFace.SOUTH, EquipmentSlot.OFF_HAND);
        psdManager.listener().onPlayerInteract(offHandGate);
        assertTrue(offHandGate.isCancelled(), "OFF_HAND right-click on gate sign must be cancelled");
        assertFalse(cartService.hasWaitingCart(alphaPlatform.id()), "OFF_HAND click must not spawn cart");

        PlayerInteractEvent offHandSignal = new PlayerInteractEvent(
                rider, Action.RIGHT_CLICK_BLOCK, null, sigSign, BlockFace.NORTH, EquipmentSlot.OFF_HAND);
        psdManager.listener().onPlayerInteract(offHandSignal);
        assertTrue(offHandSignal.isCancelled(), "OFF_HAND right-click on signal sign must be cancelled");

        // Off-hand click on unrelated block is not cancelled.
        Block unrelated = putBlock(50, 65, 50, Material.STONE, "minecraft:stone");
        PlayerInteractEvent offHandOther = new PlayerInteractEvent(
                rider, Action.RIGHT_CLICK_BLOCK, null, unrelated, BlockFace.UP, EquipmentSlot.OFF_HAND);
        psdManager.listener().onPlayerInteract(offHandOther);
        assertFalse(offHandOther.isCancelled());
    }

    @Test
    void wallSwitchLeverNotifiesSupportBlockAndCeilingHangingSignalFindsUpSupportLever() {
        // Wall-mounted Switch lever at (10, 65, 1) facing NORTH -> attached support block is SOUTH = (10, 65, 2)
        Block supportBlock = putBlock(10, 65, 2, Material.STONE, "minecraft:stone");
        AtomicInteger supportUpdates = new AtomicInteger(0);
        BlockState supportState = mock(BlockState.class);
        when(supportState.update(true, true)).thenAnswer(inv -> {
            supportUpdates.incrementAndGet();
            return true;
        });
        when(supportBlock.getState()).thenReturn(supportState);
        doAnswer(inv -> {
            if (((Boolean) inv.getArgument(1)).booleanValue()) {
                supportUpdates.incrementAndGet();
            }
            return null;
        }).when(supportBlock).setBlockData(any(BlockData.class), anyBoolean());

        Block sigSign = putWallSign(10, 65, 3, BlockFace.SOUTH);
        WallSwitchLeverStub wallLever = putWallSwitchLever(10, 65, 1, BlockFace.NORTH, false);

        Player admin = mockPlayer("Admin", true, true, true);
        psdManager.listener().onSignChange(new SignChangeEvent(
                sigSign, admin, new String[] {"[Metro:signal]", "Line1", "Beta", ""}));

        psdManager.onCartWaiting(betaPlatform.id());
        assertTrue(wallLever.powered.get());
        assertTrue(supportUpdates.get() >= 1, "Toggling wall lever must trigger physics update on its support wall block");

        // Ceiling-hanging signal sign at (20, 65, 5) with ceiling beam at (20, 66, 5) and lever ON TOP at (20, 67, 5)
        Block ceilingSign = putBlock(20, 65, 5, Material.SIGN, "minecraft:oak_hanging_sign");
        putBlock(20, 66, 5, Material.STONE, "minecraft:stone");
        putLever(20, 67, 5, false);
        List<Block> foundLevers = psdManager.signalService().findAdjacentLevers(ceilingSign, true);
        assertEquals(1, foundLevers.size(), "Ceiling hanging signal must find lever adjacent to BlockFace.UP support");
        assertEquals(67, foundLevers.get(0).getY());
    }

    @Test
    void adminRemovalClearsUnloadedOrphanPhysicalBreakDefersUntilChunkLoadAndRefreshSignalsForLine()
            throws Exception {
        // Place gate & signal at Alpha in chunk (0, 0), and signal at Gamma in chunk (1, 0)
        putBlock(0, 65, 2, Material.STONE, "minecraft:stone");
        Block alphaGate = putWallSign(0, 65, 3, BlockFace.SOUTH);
        putBlock(0, 65, -2, Material.STONE, "minecraft:stone");
        Block alphaSig = putWallSign(0, 65, -3, BlockFace.NORTH);
        LeverStub alphaLever = putLever(0, 66, -2, false);

        putBlock(20, 65, 2, Material.STONE, "minecraft:stone");
        Block gammaSig = putWallSign(20, 65, 3, BlockFace.SOUTH);

        Player admin = mockPlayer("Admin", true, true, true);
        SignChangeEvent gateEvt = new SignChangeEvent(
                alphaGate, admin, new String[] {"[Metro:gate]", "Line1", "Alpha", ""});
        psdManager.listener().onSignChange(gateEvt);
        copyLinesToSign(alphaGate, gateEvt.getLines());

        SignChangeEvent alphaSigEvt = new SignChangeEvent(
                alphaSig, admin, new String[] {"[Metro:signal]", "Line1", "Alpha", ""});
        psdManager.listener().onSignChange(alphaSigEvt);
        copyLinesToSign(alphaSig, alphaSigEvt.getLines());

        SignChangeEvent gammaSigEvt = new SignChangeEvent(
                gammaSig, admin, new String[] {"[Metro:signal]", "Line1", "Gamma", ""});
        psdManager.listener().onSignChange(gammaSigEvt);
        copyLinesToSign(gammaSig, gammaSigEvt.getLines());

        // 1. refreshSignalsForLine re-renders Gamma signal sign on /metro update <line>!
        copyLinesToSign(gammaSig, new String[] {"Stale", "Stale", "Stale", "Stale"});
        psdManager.signalService().refreshSignalsForLine(registry.lineByName("Line1").id(), true);
        assertEquals("Line1", signLines(gammaSig)[1], "refreshSignalsForLine must re-render signal signs on line update");
        assertTrue(signLines(gammaSig)[2].contains("Gamma"));

        // 2. Physical break (allowChunkLoad=false) when signal chunk (0, -1) is unloaded defers clear until onChunkLoad!
        psdManager.onCartWaiting(alphaPlatform.id());
        assertTrue(alphaLever.powered.get());
        when(world.isChunkLoaded(0, -1)).thenReturn(false);
        metroService.removePlatformByPos(admin, alphaPlatform.signPos());
        assertEquals(1, psdManager.signalService().signalCount(), "Alpha signal removed; Gamma signal remains");
        assertTrue(alphaLever.powered.get(), "Unloaded orphan lever clear must defer when allowChunkLoad=false");

        // Chunk loads -> deferred orphan clear runs!
        when(world.isChunkLoaded(0, -1)).thenReturn(true);
        psdManager.onChunkLoad(WORLD_ID, 0, -1);
        assertFalse(alphaLever.powered.get(), "Deferred orphan lever must unpower on chunk load");
        assertEquals("", signLines(alphaSig)[0], "Deferred orphan signal sign must clear on chunk load");

        // 3. Admin remove (allowChunkLoad=true) clears unloaded orphan signal immediately!
        when(world.isChunkLoaded(1, 0)).thenReturn(false);
        metroService.removeStation(admin, "Line1", "Gamma", false);
        assertEquals(0, psdManager.signalService().signalCount());
        assertEquals("", signLines(gammaSig)[0], "Admin removal with allowChunkLoad=true must clear unloaded orphan sign");
    }

    @Test
    void psdPositionsPublishedToRegistrySnapshotAndWorldEditReconcileRemovesDestroyedGateAndSignal() {
        putBlock(0, 65, 2, Material.STONE, "minecraft:stone");
        Block gateSign = putWallSign(0, 65, 3, BlockFace.SOUTH);
        putBlock(0, 65, -2, Material.STONE, "minecraft:stone");
        Block sigSign = putWallSign(0, 65, -3, BlockFace.NORTH);

        Player admin = mockPlayer("Admin", true, true, true);
        psdManager.listener().onSignChange(new SignChangeEvent(
                gateSign, admin, new String[] {"[Metro:gate]", "Line1", "Alpha", ""}));
        psdManager.listener().onSignChange(new SignChangeEvent(
                sigSign, admin, new String[] {"[Metro:signal]", "Line1", "Alpha", ""}));

        BlockPos gatePos = new BlockPos(WORLD_ID, 0, 65, 3);
        BlockPos gateSupport = new BlockPos(WORLD_ID, 0, 65, 2);
        BlockPos sigPos = new BlockPos(WORLD_ID, 0, 65, -3);
        BlockPos sigSupport = new BlockPos(WORLD_ID, 0, 65, -2);

        assertTrue(registry.asyncSnapshot().isTrackedSignPosition(WORLD_ID, gatePos.x(), gatePos.y(), gatePos.z()));
        assertTrue(registry.asyncSnapshot().isTrackedSignPosition(WORLD_ID, sigPos.x(), sigPos.y(), sigPos.z()));
        assertTrue(registry.asyncSnapshot().isTrackedProtectedPosition(
                WORLD_ID, gateSupport.x(), gateSupport.y(), gateSupport.z()));
        assertTrue(registry.asyncSnapshot().isTrackedProtectedPosition(
                WORLD_ID, sigSupport.x(), sigSupport.y(), sigSupport.z()));

        // Simulate WorldEdit //set air wiping gateSign & sigSign, then reconcile callback
        gateSign.setType(Material.AIR, false);
        sigSign.setType(Material.AIR, false);
        Set<BlockPos> touched = new HashSet<BlockPos>(Arrays.asList(gatePos, sigPos));
        psdManager.reconcileDestroyedPositions(touched);

        assertEquals(0, psdManager.gateService().gateCount());
        assertEquals(0, psdManager.signalService().signalCount());
        assertFalse(registry.asyncSnapshot().isTrackedSignPosition(WORLD_ID, gatePos.x(), gatePos.y(), gatePos.z()));
        assertFalse(registry.asyncSnapshot().isTrackedSignPosition(WORLD_ID, sigPos.x(), sigPos.y(), sigPos.z()));
    }

    @Test
    void antiHijackGuardsGateAndSignalSignCreationAndBreak() {
        Player owner = mockPlayer("Owner", true, true, true, false);
        Player manager = mockPlayer("Manager", true, true, true, false);
        Player stranger = mockPlayer("Stranger", true, true, true, false);

        // Create a player-owned line "PrivateLine" at (30, 65, 0)
        putRail(30, 64, 0);
        putWallSign(30, 65, 0, BlockFace.NORTH);
        metroService.createOrAttachPlatform(
                owner, new BlockPos(WORLD_ID, 30, 65, 0), Direction.NORTH,
                "PrivateLine", Integer.valueOf(0), Direction.EAST, PlatformBound.FORWARD, "Origin");

        putBlock(30, 65, 2, Material.STONE, "minecraft:stone");
        Block gateSign = putWallSign(30, 65, 3, BlockFace.SOUTH);
        putBlock(30, 65, -2, Material.STONE, "minecraft:stone");
        Block sigSign = putWallSign(30, 65, -3, BlockFace.NORTH);
        putLever(30, 66, -2, false);

        List<String> strangerMsgs = new ArrayList<String>();
        doAnswer(inv -> {
            strangerMsgs.add(inv.getArgument(0));
            return null;
        }).when(stranger).sendMessage(anyString());

        // 1. Stranger with metro.create cannot place [Metro:gate] or [Metro:signal] on PrivateLine
        SignChangeEvent hijackGate = new SignChangeEvent(
                gateSign, stranger, new String[] {"[Metro:gate]", "PrivateLine", "Origin", ""});
        psdManager.listener().onSignChange(hijackGate);
        assertTrue(hijackGate.isCancelled());
        assertEquals(0, psdManager.gateService().gateCount());

        SignChangeEvent hijackSig = new SignChangeEvent(
                sigSign, stranger, new String[] {"[Metro:signal]", "PrivateLine", "Origin", ""});
        psdManager.listener().onSignChange(hijackSig);
        assertTrue(hijackSig.isCancelled());
        assertEquals(0, psdManager.signalService().signalCount());

        String expectedNotOwner = messages.formatPrefixed(stranger, "service.line.not-owner", "PrivateLine");
        assertEquals(2, strangerMsgs.size());
        assertEquals(expectedNotOwner, strangerMsgs.get(0));
        assertEquals(expectedNotOwner, strangerMsgs.get(1));

        // 2. Owner CAN place [Metro:gate], trusted manager CAN place [Metro:signal]
        SignChangeEvent ownerGate = new SignChangeEvent(
                gateSign, owner, new String[] {"[Metro:gate]", "PrivateLine", "Origin", ""});
        psdManager.listener().onSignChange(ownerGate);
        assertFalse(ownerGate.isCancelled());
        assertEquals(1, psdManager.gateService().gateCount());

        metroService.addLineManager(owner, "PrivateLine", manager.getUniqueId(), "Manager");
        SignChangeEvent mgrSig = new SignChangeEvent(
                sigSign, manager, new String[] {"[Metro:signal]", "PrivateLine", "Origin", ""});
        psdManager.listener().onSignChange(mgrSig);
        assertFalse(mgrSig.isCancelled());
        assertEquals(1, psdManager.signalService().signalCount());

        // 3. Stranger with metro.destroy CANNOT break gate or signal on PrivateLine
        BlockBreakEvent strangerBreakGate = new BlockBreakEvent(gateSign, stranger);
        psdManager.listener().onBlockBreak(strangerBreakGate);
        assertTrue(strangerBreakGate.isCancelled());

        BlockBreakEvent strangerBreakSig = new BlockBreakEvent(sigSign, stranger);
        psdManager.listener().onBlockBreak(strangerBreakSig);
        assertTrue(strangerBreakSig.isCancelled());

        // 4. Trusted manager with metro.destroy CAN break gate & signal
        BlockBreakEvent mgrBreakGate = new BlockBreakEvent(gateSign, manager);
        psdManager.listener().onBlockBreak(mgrBreakGate);
        assertFalse(mgrBreakGate.isCancelled());
        psdManager.listener().onBlockBreakMonitor(mgrBreakGate);
        assertEquals(0, psdManager.gateService().gateCount());
    }

    @Test
    void zeroConfigGateAndSignalAutoBindNearestPlatformRejectEquidistantTiesAndPreserveOwnershipGuard() {
        Player admin = mockPlayer("Admin", true, true, true);
        List<String> adminChat = new ArrayList<String>();
        doAnswer(inv -> {
            adminChat.add(inv.getArgument(0));
            return null;
        }).when(admin).sendMessage(anyString());

        // 1. Single-line [Metro:gate] and [Metro:signal] near Alpha (0,65,0) bind automatically!
        Block autoGate = putWallSign(0, 65, 3, BlockFace.SOUTH);
        SignChangeEvent autoGateEvt = new SignChangeEvent(
                autoGate, admin, new String[] {"[Metro:gate]", "", "", ""});
        psdManager.listener().onSignChange(autoGateEvt);
        assertFalse(autoGateEvt.isCancelled());
        assertEquals(alphaPlatform.id(),
                psdManager.gateService().gateAt(new BlockPos(WORLD_ID, 0, 65, 3)).platformId());
        assertTrue(autoGateEvt.getLine(1).contains("Line1"));
        assertEquals("Alpha", autoGateEvt.getLine(3));

        Block autoSig = putWallSign(0, 65, -3, BlockFace.NORTH);
        SignChangeEvent autoSigEvt = new SignChangeEvent(
                autoSig, admin, new String[] {"[Metro:signal]", "", "", ""});
        psdManager.listener().onSignChange(autoSigEvt);
        assertFalse(autoSigEvt.isCancelled());
        assertEquals(alphaPlatform.id(),
                psdManager.signalService().signalAt(new BlockPos(WORLD_ID, 0, 65, -3)).platformId());

        // 2. Two platforms at Beta: P1 (+) at (10,65,0) and P2 (-) at (10,65,4)
        putRail(10, 64, 4);
        putWallSign(10, 65, 4, BlockFace.SOUTH);
        metroService.createOrAttachPlatform(
                null, new BlockPos(WORLD_ID, 10, 65, 4), Direction.SOUTH,
                "Line1", Integer.valueOf(1), Direction.WEST, PlatformBound.BACKWARD, "Beta");
        MetroPlatform betaP2 = registry.platformAtSign(new BlockPos(WORLD_ID, 10, 65, 4));

        // Strictly closer to betaP2 (z=3 -> dist 1 vs dist 3) -> single-line [Metro:gate] binds to betaP2
        // AND sends a hint noting 1 other candidate platform also exists within search radius!
        adminChat.clear();
        Block nearP2Gate = putWallSign(10, 65, 3, BlockFace.SOUTH);
        SignChangeEvent nearP2Evt = new SignChangeEvent(
                nearP2Gate, admin, new String[] {"[Metro:gate]", "", "", ""});
        psdManager.listener().onSignChange(nearP2Evt);
        assertFalse(nearP2Evt.isCancelled());
        assertEquals(betaP2.id(),
                psdManager.gateService().gateAt(new BlockPos(WORLD_ID, 10, 65, 3)).platformId());
        assertTrue(adminChat.stream().anyMatch(m -> m.contains("1 other platform(s)")),
                "Auto-binding with another platform in range must hint lines 2-4 disambiguation");

        // Exact equidistant midpoint (10,65,2 -> dist 2 to both P1 and P2) -> ambiguous!
        adminChat.clear();
        Block tieGate = putWallSign(10, 65, 2, BlockFace.SOUTH);
        SignChangeEvent tieEvt = new SignChangeEvent(
                tieGate, admin, new String[] {"[Metro:gate]", "", "", ""});
        psdManager.listener().onSignChange(tieEvt);
        assertTrue(tieEvt.getLine(0).contains("Wrong Metro Format"));
        assertEquals(null, psdManager.gateService().gateAt(new BlockPos(WORLD_ID, 10, 65, 2)));
        assertTrue(adminChat.stream().anyMatch(m -> m.contains("Multiple equidistant platforms")));

        // Refining line 4 to "-" resolves the equidistant tie cleanly!
        SignChangeEvent disambigEvt = new SignChangeEvent(
                tieGate, admin, new String[] {"[Metro:gate]", "", "", "-"});
        psdManager.listener().onSignChange(disambigEvt);
        assertFalse(disambigEvt.isCancelled());
        assertEquals(betaP2.id(),
                psdManager.gateService().gateAt(new BlockPos(WORLD_ID, 10, 65, 2)).platformId());

        // 3. Out-of-radius 1-line [Metro:gate] reports no nearby platform.
        adminChat.clear();
        Block lonelyGate = putWallSign(100, 65, 100, BlockFace.SOUTH);
        SignChangeEvent lonelyEvt = new SignChangeEvent(
                lonelyGate, admin, new String[] {"[Metro:gate]", "", "", ""});
        psdManager.listener().onSignChange(lonelyEvt);
        assertTrue(lonelyEvt.getLine(0).contains("Wrong Metro Format"));
        assertTrue(adminChat.stream().anyMatch(m -> m.contains("No Metro platform found")));

        // 4. Anti-hijack guard still blocks a stranger placing a 1-line [Metro:gate] near a private line!
        Player owner = mockPlayer("Owner", true, true, true, false);
        Player stranger = mockPlayer("Stranger", true, true, true, false);
        putRail(40, 64, 0);
        putWallSign(40, 65, 0, BlockFace.NORTH);
        metroService.createOrAttachPlatform(
                owner, new BlockPos(WORLD_ID, 40, 65, 0), Direction.NORTH,
                "PrivAuto", Integer.valueOf(0), Direction.EAST, PlatformBound.BOTH, "Home");

        Block privGate = putWallSign(40, 65, 2, BlockFace.SOUTH);
        SignChangeEvent strangerAutoEvt = new SignChangeEvent(
                privGate, stranger, new String[] {"[Metro:gate]", "", "", ""});
        psdManager.listener().onSignChange(strangerAutoEvt);
        assertTrue(strangerAutoEvt.isCancelled(), "Stranger must not hijack private line via 1-line [Metro:gate]");
        assertEquals(null, psdManager.gateService().gateAt(new BlockPos(WORLD_ID, 40, 65, 2)));

        // Owner CAN place a 1-line [Metro:gate] on their own line!
        SignChangeEvent ownerAutoEvt = new SignChangeEvent(
                privGate, owner, new String[] {"[Metro:gate]", "", "", ""});
        psdManager.listener().onSignChange(ownerAutoEvt);
        assertFalse(ownerAutoEvt.isCancelled());
        assertTrue(psdManager.gateService().gateAt(new BlockPos(WORLD_ID, 40, 65, 2)) != null);
    }

    @Test
    void manualDoorSignTogglesOpenCloseAutoClosesAndCoordinatesWithGateOnOppositeSide() throws Exception {
        // Doorframe pillar at (0, 65, 2): [Metro:gate] on SOUTH (platform side, z=3),
        // [Metro:door] on NORTH (track side, z=1), and 4-wide glass door at x=1..4, y=65, z=2.
        putBlock(0, 65, 2, Material.STONE, "minecraft:stone");
        Block gateSign = putWallSign(0, 65, 3, BlockFace.SOUTH);
        Block doorSign = putWallSign(0, 65, 1, BlockFace.NORTH);
        for (int x = 1; x <= 4; x++) {
            putBlock(x, 65, 2, Material.GLASS, "minecraft:glass");
        }

        Player admin = mockPlayer("Admin", true, true, true);
        // Reject [Metro:door] when no adjacent glass exists
        Block orphanDoorSign = putWallSign(50, 65, 50, BlockFace.NORTH);
        SignChangeEvent noGlassEvt = new SignChangeEvent(
                orphanDoorSign, admin, new String[] {"[Metro:door]", "", "", ""});
        psdManager.listener().onSignChange(noGlassEvt);
        assertTrue(noGlassEvt.getLine(0).contains("Wrong Metro Format"));
        assertEquals(0, psdManager.doorService().doorCount());

        // Create [Metro:gate] (1-line auto-bind!) and track-side [Metro:door]
        psdManager.listener().onSignChange(new SignChangeEvent(
                gateSign, admin, new String[] {"[Metro:gate]", "", "", ""}));
        SignChangeEvent doorCreateEvt = new SignChangeEvent(
                doorSign, admin, new String[] {"[Metro:door]", "", "", ""});
        psdManager.listener().onSignChange(doorCreateEvt);
        assertFalse(doorCreateEvt.isCancelled());
        assertEquals(1, psdManager.doorService().doorCount());
        assertTrue(doorCreateEvt.getLine(1).contains("[Door]"));
        assertTrue(doorCreateEvt.getLine(3).contains("Open / Close"));

        // 1. Trapped rider right-clicks [Metro:door] on track side -> door slides open!
        Player rider = mockPlayer("Rider", false, false, true);
        PlayerInteractEvent openClick = new PlayerInteractEvent(
                rider, Action.RIGHT_CLICK_BLOCK, null, doorSign, BlockFace.NORTH, EquipmentSlot.HAND);
        psdManager.listener().onPlayerInteract(openClick);
        assertTrue(openClick.isCancelled());
        scheduler.advanceTicks(2L);
        persistence.flush();
        for (int x = 1; x <= 4; x++) {
            assertEquals(Material.AIR, blockMaterial(x, 65, 2));
        }
        assertEquals(4, storage.openDoors.size());

        // 2. Clicking [Metro:door] again while OPEN closes it immediately!
        PlayerInteractEvent closeClick = new PlayerInteractEvent(
                rider, Action.RIGHT_CLICK_BLOCK, null, doorSign, BlockFace.NORTH, EquipmentSlot.HAND);
        psdManager.listener().onPlayerInteract(closeClick);
        scheduler.advanceTicks(2L);
        persistence.flush();
        for (int x = 1; x <= 4; x++) {
            assertEquals(Material.GLASS, blockMaterial(x, 65, 2));
        }
        assertTrue(storage.openDoors.isEmpty());

        // 3. Open manually via [Metro:door], do not click again -> auto-closes on psd.manual-door-close-seconds (default 5s = 100 ticks)!
        psdManager.listener().onPlayerInteract(new PlayerInteractEvent(
                rider, Action.RIGHT_CLICK_BLOCK, null, doorSign, BlockFace.NORTH, EquipmentSlot.HAND));
        scheduler.advanceTicks(2L);
        assertEquals(Material.AIR, blockMaterial(1, 65, 2));
        scheduler.advanceTicks(90L);
        assertEquals(Material.AIR, blockMaterial(1, 65, 2), "Door must remain open until psd.manual-door-close-seconds");
        scheduler.advanceTicks(12L);
        assertEquals(Material.GLASS, blockMaterial(1, 65, 2));
        assertEquals(Material.GLASS, blockMaterial(2, 65, 2));

        // 3b. Custom psd.manual-door-close-seconds (e.g. 20s > open-timeout-seconds 15s) is honored independently!
        configRef.set(configWithPsd(true, 8, 24, 2, 10, 15, 20));
        psdManager.listener().onPlayerInteract(new PlayerInteractEvent(
                rider, Action.RIGHT_CLICK_BLOCK, null, doorSign, BlockFace.NORTH, EquipmentSlot.HAND));
        scheduler.advanceTicks(2L);
        assertEquals(Material.AIR, blockMaterial(1, 65, 2));
        scheduler.advanceTicks(310L); // Past 15s gate timeout (300 ticks), still below 20s manual close (400 ticks)
        assertEquals(Material.AIR, blockMaterial(1, 65, 2),
                "Custom manual-door-close-seconds must not be cut short by open-timeout-seconds");
        scheduler.advanceTicks(92L);
        assertEquals(Material.GLASS, blockMaterial(1, 65, 2));
        assertEquals(Material.GLASS, blockMaterial(2, 65, 2));
        configRef.set(configWithPsd(true, 8, 24, 2, 10, 15));

        // 4. Open via [Metro:door] (5s timer), then a cart arrives at [Metro:gate] -> gate takes over timeout (15s), stays open past 5s, closes after departure!
        psdManager.listener().onPlayerInteract(new PlayerInteractEvent(
                rider, Action.RIGHT_CLICK_BLOCK, null, doorSign, BlockFace.NORTH, EquipmentSlot.HAND));
        scheduler.advanceTicks(2L);
        psdManager.onCartArrived(alphaPlatform.id());
        scheduler.advanceTicks(120L); // Past 5s manual close timer; gate takeover keeps door open!
        assertEquals(Material.AIR, blockMaterial(1, 65, 2));
        // Cart departs -> closes cleanly after closeDelayTicks (10) + waves (2)!
        psdManager.onCartDeparted(alphaPlatform.id());
        scheduler.advanceTicks(12L);
        for (int x = 1; x <= 4; x++) {
            assertEquals(Material.GLASS, blockMaterial(x, 65, 2));
        }

        // 5. Gate opens door; clicking [Metro:door] can manually close the gate-opened door too!
        psdManager.onCartWaiting(alphaPlatform.id());
        scheduler.advanceTicks(2L);
        assertEquals(Material.AIR, blockMaterial(2, 65, 2));
        psdManager.listener().onPlayerInteract(new PlayerInteractEvent(
                rider, Action.RIGHT_CLICK_BLOCK, null, doorSign, BlockFace.NORTH, EquipmentSlot.HAND));
        scheduler.advanceTicks(2L);
        assertEquals(Material.GLASS, blockMaterial(2, 65, 2));
    }

    @Test
    void signalSimulatesPoweredSupportBlockForLampsTorchesWireAndRepeatersWithRedstoneEventGuard() {
        Player admin = mockPlayer("Admin", true, true, true);

        // Support block at (5, 65, 2) is ITSELF a Redstone Lamp, shared by Alpha (SOUTH sign at z=3)
        // and Beta (WEST sign at x=4) to also verify multi-signal ref-counting!
        AtomicBoolean supportLampLit = new AtomicBoolean(false);
        org.bukkit.block.data.Lightable supportLampData = mock(org.bukkit.block.data.Lightable.class);
        when(supportLampData.getMaterial()).thenReturn(Material.REDSTONE_LAMP);
        when(supportLampData.isLit()).thenAnswer(inv -> Boolean.valueOf(supportLampLit.get()));
        doAnswer(inv -> {
            supportLampLit.set(((Boolean) inv.getArgument(0)).booleanValue());
            return null;
        }).when(supportLampData).setLit(anyBoolean());
        BlockPos supportPos = new BlockPos(WORLD_ID, 5, 65, 2);
        BlockCell supportCell = new BlockCell(supportPos, Material.REDSTONE_LAMP, supportLampData);
        worldBlocks.put(supportPos, supportCell);

        // Adjacent Redstone Lamp below at (5, 64, 2)
        AtomicBoolean belowLampLit = new AtomicBoolean(false);
        org.bukkit.block.data.Lightable belowLampData = mock(org.bukkit.block.data.Lightable.class);
        when(belowLampData.getMaterial()).thenReturn(Material.REDSTONE_LAMP);
        when(belowLampData.isLit()).thenAnswer(inv -> Boolean.valueOf(belowLampLit.get()));
        doAnswer(inv -> {
            belowLampLit.set(((Boolean) inv.getArgument(0)).booleanValue());
            return null;
        }).when(belowLampData).setLit(anyBoolean());
        BlockPos belowLampPos = new BlockPos(WORLD_ID, 5, 64, 2);
        worldBlocks.put(belowLampPos, new BlockCell(belowLampPos, Material.REDSTONE_LAMP, belowLampData));

        // Redstone Wire on top at (5, 66, 2)
        AtomicInteger wirePower = new AtomicInteger(0);
        org.bukkit.block.data.AnaloguePowerable wireData = mock(org.bukkit.block.data.AnaloguePowerable.class);
        when(wireData.getMaterial()).thenReturn(Material.REDSTONE_WIRE);
        when(wireData.getMaximumPower()).thenReturn(15);
        when(wireData.getPower()).thenAnswer(inv -> Integer.valueOf(wirePower.get()));
        doAnswer(inv -> {
            wirePower.set(((Integer) inv.getArgument(0)).intValue());
            return null;
        }).when(wireData).setPower(anyInt());
        BlockPos wirePos = new BlockPos(WORLD_ID, 5, 66, 2);
        BlockCell wireCell = new BlockCell(wirePos, Material.REDSTONE_WIRE, wireData);
        worldBlocks.put(wirePos, wireCell);

        // Redstone Wall Torch attached to EAST face of support at (6, 65, 2) (facing EAST)
        AtomicBoolean torchLit = new AtomicBoolean(true);
        org.bukkit.block.data.type.RedstoneWallTorch torchData = mock(org.bukkit.block.data.type.RedstoneWallTorch.class);
        when(torchData.getMaterial()).thenReturn(Material.REDSTONE_WALL_TORCH);
        when(torchData.getFacing()).thenReturn(BlockFace.EAST);
        when(torchData.isLit()).thenAnswer(inv -> Boolean.valueOf(torchLit.get()));
        doAnswer(inv -> {
            torchLit.set(((Boolean) inv.getArgument(0)).booleanValue());
            return null;
        }).when(torchData).setLit(anyBoolean());
        BlockPos torchPos = new BlockPos(WORLD_ID, 6, 65, 2);
        BlockCell torchCell = new BlockCell(torchPos, Material.REDSTONE_WALL_TORCH, torchData);
        worldBlocks.put(torchPos, torchCell);

        // Outgoing Repeater on NORTH face of support at (5, 65, 1): input is SOUTH (toward support)
        AtomicBoolean repeaterPowered = new AtomicBoolean(false);
        org.bukkit.block.data.type.Repeater repeaterData = mock(org.bukkit.block.data.type.Repeater.class);
        when(repeaterData.getMaterial()).thenReturn(Material.REPEATER);
        when(repeaterData.getFacing()).thenReturn(BlockFace.SOUTH);
        when(repeaterData.isLocked()).thenReturn(false);
        when(repeaterData.isPowered()).thenAnswer(inv -> Boolean.valueOf(repeaterPowered.get()));
        doAnswer(inv -> {
            repeaterPowered.set(((Boolean) inv.getArgument(0)).booleanValue());
            return null;
        }).when(repeaterData).setPowered(anyBoolean());
        BlockPos repeaterPos = new BlockPos(WORLD_ID, 5, 65, 1);
        BlockCell repeaterCell = new BlockCell(repeaterPos, Material.REPEATER, repeaterData);
        worldBlocks.put(repeaterPos, repeaterCell);

        // Register two signals on the shared support lamp: Alpha (SOUTH) & Beta (WEST)
        Block sigAlpha = putWallSign(5, 65, 3, BlockFace.SOUTH);
        Block sigBeta = putWallSign(4, 65, 2, BlockFace.WEST);
        psdManager.listener().onSignChange(new SignChangeEvent(
                sigAlpha, admin, new String[] {"[Metro:signal]", "Line1", "Alpha", ""}));
        psdManager.listener().onSignChange(new SignChangeEvent(
                sigBeta, admin, new String[] {"[Metro:signal]", "Line1", "Beta", ""}));

        // 1. Activate Alpha -> lamps light, wire=15, torch inverts OFF, repeater powers ON!
        psdManager.onCartWaiting(alphaPlatform.id());
        assertTrue(supportLampLit.get(), "Support REDSTONE_LAMP must light up");
        assertTrue(belowLampLit.get(), "Adjacent REDSTONE_LAMP must light up");
        assertEquals(15, wirePower.get(), "Adjacent REDSTONE_WIRE must power to 15");
        assertFalse(torchLit.get(), "Attached REDSTONE_WALL_TORCH must invert OFF");
        assertTrue(repeaterPowered.get(), "Outgoing REPEATER must power ON");

        // 2. Vanilla BlockRedstoneEvent trying to revert them MUST be overridden while signal is ON!
        org.bukkit.event.block.BlockRedstoneEvent lampDecay =
                new org.bukkit.event.block.BlockRedstoneEvent(supportCell.block, 15, 0);
        psdManager.listener().onBlockRedstone(lampDecay);
        assertEquals(15, lampDecay.getNewCurrent(), "Active signal lamp must stay lit on BlockRedstoneEvent");

        org.bukkit.event.block.BlockRedstoneEvent wireDecay =
                new org.bukkit.event.block.BlockRedstoneEvent(wireCell.block, 15, 0);
        psdManager.listener().onBlockRedstone(wireDecay);
        assertEquals(15, wireDecay.getNewCurrent(), "Active signal wire must stay at 15 on BlockRedstoneEvent");

        org.bukkit.event.block.BlockRedstoneEvent torchRelight =
                new org.bukkit.event.block.BlockRedstoneEvent(torchCell.block, 0, 15);
        psdManager.listener().onBlockRedstone(torchRelight);
        assertEquals(0, torchRelight.getNewCurrent(), "Active signal inverted torch must stay OFF on BlockRedstoneEvent");

        org.bukkit.event.block.BlockRedstoneEvent repDecay =
                new org.bukkit.event.block.BlockRedstoneEvent(repeaterCell.block, 15, 0);
        psdManager.listener().onBlockRedstone(repDecay);
        assertEquals(15, repDecay.getNewCurrent(), "Active signal repeater must stay ON on BlockRedstoneEvent");

        // 3. Also activate Beta, then clear Alpha -> Beta keeps everything active (ref-count)!
        psdManager.onCartWaiting(betaPlatform.id());
        psdManager.onCartCleared(alphaPlatform.id());
        scheduler.advanceTicks(10L);
        assertTrue(supportLampLit.get());
        assertEquals(15, wirePower.get());
        assertFalse(torchLit.get());
        assertTrue(repeaterPowered.get());

        // 4. Clear Beta -> everything restores cleanly and BlockRedstoneEvent is no longer overridden!
        psdManager.onCartCleared(betaPlatform.id());
        scheduler.advanceTicks(10L);
        assertFalse(supportLampLit.get());
        assertFalse(belowLampLit.get());
        assertEquals(0, wirePower.get());
        assertTrue(torchLit.get());
        assertFalse(repeaterPowered.get());
        assertFalse(psdManager.signalService().hasActiveForcedOutputs());

        org.bukkit.event.block.BlockRedstoneEvent afterOff =
                new org.bukkit.event.block.BlockRedstoneEvent(supportCell.block, 15, 0);
        psdManager.listener().onBlockRedstone(afterOff);
        assertEquals(0, afterOff.getNewCurrent());
    }

    @Test
    void signalSimulatesComparatorPoweredRailDoorNoteBlockDispenserAndHopperWithRisingEdgeOnce() {
        Player admin = mockPlayer("Admin", true, true, true);

        // Support block at (10, 65, 2) with [Metro:signal] on SOUTH face (10, 65, 3) bound to Beta
        putBlock(10, 65, 2, Material.STONE, "minecraft:stone");
        Block sigBeta = putWallSign(10, 65, 3, BlockFace.SOUTH);

        // 1. Outgoing Comparator on NORTH face (10, 65, 1) facing SOUTH (toward support)
        AtomicBoolean compPowered = new AtomicBoolean(false);
        org.bukkit.block.data.type.Comparator compData = mock(org.bukkit.block.data.type.Comparator.class);
        when(compData.getMaterial()).thenReturn(Material.COMPARATOR);
        when(compData.getFacing()).thenReturn(BlockFace.SOUTH);
        when(compData.isPowered()).thenAnswer(inv -> Boolean.valueOf(compPowered.get()));
        doAnswer(inv -> {
            compPowered.set(((Boolean) inv.getArgument(0)).booleanValue());
            return null;
        }).when(compData).setPowered(anyBoolean());
        BlockPos compPos = new BlockPos(WORLD_ID, 10, 65, 1);
        BlockCell compCell = new BlockCell(compPos, Material.COMPARATOR, compData);
        worldBlocks.put(compPos, compCell);

        // 2. Powered Rail on top (10, 66, 2)
        AtomicBoolean railPowered = new AtomicBoolean(false);
        org.bukkit.block.data.type.RedstoneRail railData = mock(org.bukkit.block.data.type.RedstoneRail.class);
        when(railData.getMaterial()).thenReturn(Material.POWERED_RAIL);
        when(railData.isPowered()).thenAnswer(inv -> Boolean.valueOf(railPowered.get()));
        doAnswer(inv -> {
            railPowered.set(((Boolean) inv.getArgument(0)).booleanValue());
            return null;
        }).when(railData).setPowered(anyBoolean());
        BlockPos railPos = new BlockPos(WORLD_ID, 10, 66, 2);
        worldBlocks.put(railPos, new BlockCell(railPos, Material.POWERED_RAIL, railData));

        // 3. Two-block Iron Door on EAST face: BOTTOM (11, 65, 2) & TOP (11, 66, 2)
        AtomicBoolean doorBottomOpen = new AtomicBoolean(false);
        AtomicBoolean doorBottomPowered = new AtomicBoolean(false);
        org.bukkit.block.data.type.Door bottomDoor = mock(org.bukkit.block.data.type.Door.class);
        when(bottomDoor.getMaterial()).thenReturn(Material.IRON_DOOR);
        when(bottomDoor.getHalf()).thenReturn(org.bukkit.block.data.Bisected.Half.BOTTOM);
        when(bottomDoor.isOpen()).thenAnswer(inv -> Boolean.valueOf(doorBottomOpen.get()));
        when(bottomDoor.isPowered()).thenAnswer(inv -> Boolean.valueOf(doorBottomPowered.get()));
        doAnswer(inv -> {
            doorBottomOpen.set(((Boolean) inv.getArgument(0)).booleanValue());
            return null;
        }).when(bottomDoor).setOpen(anyBoolean());
        doAnswer(inv -> {
            doorBottomPowered.set(((Boolean) inv.getArgument(0)).booleanValue());
            return null;
        }).when(bottomDoor).setPowered(anyBoolean());
        BlockPos doorBottomPos = new BlockPos(WORLD_ID, 11, 65, 2);
        worldBlocks.put(doorBottomPos, new BlockCell(doorBottomPos, Material.IRON_DOOR, bottomDoor));

        AtomicBoolean doorTopOpen = new AtomicBoolean(false);
        AtomicBoolean doorTopPowered = new AtomicBoolean(false);
        org.bukkit.block.data.type.Door topDoor = mock(org.bukkit.block.data.type.Door.class);
        when(topDoor.getMaterial()).thenReturn(Material.IRON_DOOR);
        when(topDoor.getHalf()).thenReturn(org.bukkit.block.data.Bisected.Half.TOP);
        when(topDoor.isOpen()).thenAnswer(inv -> Boolean.valueOf(doorTopOpen.get()));
        when(topDoor.isPowered()).thenAnswer(inv -> Boolean.valueOf(doorTopPowered.get()));
        doAnswer(inv -> {
            doorTopOpen.set(((Boolean) inv.getArgument(0)).booleanValue());
            return null;
        }).when(topDoor).setOpen(anyBoolean());
        doAnswer(inv -> {
            doorTopPowered.set(((Boolean) inv.getArgument(0)).booleanValue());
            return null;
        }).when(topDoor).setPowered(anyBoolean());
        BlockPos doorTopPos = new BlockPos(WORLD_ID, 11, 66, 2);
        BlockCell doorTopCell = new BlockCell(doorTopPos, Material.IRON_DOOR, topDoor);
        worldBlocks.put(doorTopPos, doorTopCell);

        // 4. Dispenser on WEST face (9, 65, 2) -> edge-triggered once
        AtomicInteger dispenseCalls = new AtomicInteger(0);
        org.bukkit.block.Dispenser dispState = mock(org.bukkit.block.Dispenser.class);
        when(dispState.dispense()).thenAnswer(inv -> {
            dispenseCalls.incrementAndGet();
            return true;
        });
        Block dispBlock = putBlock(9, 65, 2, Material.DISPENSER, "minecraft:dispenser");
        when(dispBlock.getState()).thenReturn(dispState);

        // 5. Hopper below (10, 64, 2) -> locked (enabled=false) while ON
        AtomicBoolean hopperEnabled = new AtomicBoolean(true);
        org.bukkit.block.data.type.Hopper hopperData = mock(org.bukkit.block.data.type.Hopper.class);
        when(hopperData.getMaterial()).thenReturn(Material.HOPPER);
        when(hopperData.isEnabled()).thenAnswer(inv -> Boolean.valueOf(hopperEnabled.get()));
        doAnswer(inv -> {
            hopperEnabled.set(((Boolean) inv.getArgument(0)).booleanValue());
            return null;
        }).when(hopperData).setEnabled(anyBoolean());
        BlockPos hopperPos = new BlockPos(WORLD_ID, 10, 64, 2);
        worldBlocks.put(hopperPos, new BlockCell(hopperPos, Material.HOPPER, hopperData));

        psdManager.listener().onSignChange(new SignChangeEvent(
                sigBeta, admin, new String[] {"[Metro:signal]", "Line1", "Beta", ""}));

        // Activate Beta -> all components respond; duplicate activation must NOT re-fire rising-edge dispenser!
        psdManager.onCartWaiting(betaPlatform.id());
        psdManager.onCartArrived(betaPlatform.id());
        assertTrue(compPowered.get(), "Outgoing COMPARATOR must power ON");
        assertTrue(railPowered.get(), "Adjacent POWERED_RAIL must power ON");
        assertTrue(doorBottomOpen.get() && doorTopOpen.get(), "Both halves of adjacent IRON_DOOR must open");
        assertEquals(1, dispenseCalls.get(), "Dispenser must fire exactly once on rising edge");
        assertFalse(hopperEnabled.get(), "Adjacent HOPPER must be locked while signal is ON");

        // BlockRedstoneEvent guards hold Comparator and top Door half active!
        org.bukkit.event.block.BlockRedstoneEvent compDecay =
                new org.bukkit.event.block.BlockRedstoneEvent(compCell.block, 15, 0);
        psdManager.listener().onBlockRedstone(compDecay);
        assertEquals(15, compDecay.getNewCurrent());

        org.bukkit.event.block.BlockRedstoneEvent topDoorDecay =
                new org.bukkit.event.block.BlockRedstoneEvent(doorTopCell.block, 15, 0);
        psdManager.listener().onBlockRedstone(topDoorDecay);
        assertEquals(15, topDoorDecay.getNewCurrent());

        // Deactivate Beta -> everything restores cleanly!
        psdManager.onCartCleared(betaPlatform.id());
        scheduler.advanceTicks(10L);
        assertFalse(compPowered.get());
        assertFalse(railPowered.get());
        assertFalse(doorBottomOpen.get() || doorTopOpen.get());
        assertTrue(hopperEnabled.get());
        assertFalse(psdManager.signalService().hasActiveForcedOutputs());
    }

    private MetroConfig configWithPsd(
            boolean enabled, int radius, int maxBlocks, int stepTicks, int closeDelay, int openTimeout) {
        return configWithPsd(
                enabled, radius, maxBlocks, stepTicks, closeDelay, openTimeout,
                PsdConfig.DEFAULT_MANUAL_DOOR_CLOSE_SECONDS);
    }

    private MetroConfig configWithPsd(
            boolean enabled,
            int radius,
            int maxBlocks,
            int stepTicks,
            int closeDelay,
            int openTimeout,
            int manualDoorCloseSeconds) {
        MetroConfig base = MetroConfig.defaults();
        PsdConfig psd = new PsdConfig(
                enabled, radius, radius, maxBlocks, stepTicks, closeDelay, openTimeout,
                manualDoorCloseSeconds, PsdConfig.DEFAULT_DOOR_MATERIALS);
        return new MetroConfig(
                base.debug(), base.locale(), base.storage(), base.cart(), base.sign(),
                base.disabledWorlds(), base.migration(), base.integration(), base.fare(), psd);
    }

    private Player mockPlayer(String name, boolean createPerm, boolean destroyPerm, boolean usePerm) {
        return mockPlayer(name, createPerm, destroyPerm, usePerm, createPerm && destroyPerm);
    }

    private Player mockPlayer(
            String name,
            boolean createPerm,
            boolean destroyPerm,
            boolean usePerm,
            boolean editAnyPerm) {
        Player p = mock(Player.class);
        when(p.getUniqueId()).thenReturn(UUID.randomUUID());
        when(p.getName()).thenReturn(name);
        when(p.getLocale()).thenReturn("en_us");
        when(p.hasPermission(SignListener.PERM_CREATE)).thenReturn(createPerm);
        when(p.hasPermission(SignProtectListener.PERM_DESTROY)).thenReturn(destroyPerm);
        when(p.hasPermission(CartService.PERM_USE)).thenReturn(usePerm);
        when(p.hasPermission(PermissionService.LINE_EDIT_ANY)).thenReturn(editAnyPerm);
        when(p.getLocation()).thenReturn(new Location(world, 0.5, 65.0, 0.5));
        when(p.spigot()).thenReturn(mock(Player.Spigot.class));
        return p;
    }

    private Minecart mockMinecart(int x, int y, int z) {
        Minecart cart = mock(Minecart.class);
        when(cart.getUniqueId()).thenReturn(UUID.randomUUID());
        when(cart.getWorld()).thenReturn(world);
        when(cart.getLocation()).thenReturn(new Location(world, x + 0.5, y + 0.0625, z + 0.5));
        when(cart.isValid()).thenReturn(true);
        when(cart.isDead()).thenReturn(false);
        when(cart.getPassengers()).thenReturn(Collections.emptyList());
        when(cart.getScoreboardTags()).thenReturn(Collections.singleton(CartService.CART_TAG));
        return cart;
    }

    private Block putRail(int x, int y, int z) {
        Rail rail = mock(Rail.class);
        when(rail.getShape()).thenReturn(Rail.Shape.EAST_WEST);
        when(rail.getShapes()).thenReturn(EnumSet.allOf(Rail.Shape.class));
        when(rail.getMaterial()).thenReturn(Material.RAIL);
        when(rail.getAsString()).thenReturn("minecraft:rail[shape=east_west]");
        BlockPos pos = new BlockPos(WORLD_ID, x, y, z);
        BlockCell cell = new BlockCell(pos, Material.RAIL, rail);
        worldBlocks.put(pos, cell);
        return cell.block;
    }

    private Block putBlock(int x, int y, int z, Material material, String dataStr) {
        BlockPos pos = new BlockPos(WORLD_ID, x, y, z);
        BlockCell cell = new BlockCell(pos, material, mockBlockData(dataStr, material));
        worldBlocks.put(pos, cell);
        return cell.block;
    }

    private LeverStub putLever(int x, int y, int z, boolean initiallyPowered) {
        BlockPos pos = new BlockPos(WORLD_ID, x, y, z);
        LeverStub stub = new LeverStub(initiallyPowered);
        BlockCell cell = new BlockCell(pos, Material.LEVER, stub.data);
        doAnswer(inv -> {
            BlockData updated = inv.getArgument(0);
            boolean physics = inv.getArgument(1);
            cell.data = updated;
            if (physics) {
                stub.physicsApplied.set(true);
            }
            return null;
        }).when(cell.block).setBlockData(any(BlockData.class), anyBoolean());
        worldBlocks.put(pos, cell);
        return stub;
    }

    private WallSwitchLeverStub putWallSwitchLever(int x, int y, int z, BlockFace facing, boolean initiallyPowered) {
        BlockPos pos = new BlockPos(WORLD_ID, x, y, z);
        WallSwitchLeverStub stub = new WallSwitchLeverStub(facing, initiallyPowered);
        BlockCell cell = new BlockCell(pos, Material.LEVER, stub.data);
        worldBlocks.put(pos, cell);
        return stub;
    }

    private Block putWallSign(int x, int y, int z, BlockFace facing) {
        Directional data = mock(Directional.class);
        when(data.getFacing()).thenReturn(facing);
        Material wallSignMat = blockCompat.wallSignMaterials().iterator().next();
        when(data.getMaterial()).thenReturn(wallSignMat);
        when(data.getAsString()).thenReturn("minecraft:wall_sign");

        BlockPos pos = new BlockPos(WORLD_ID, x, y, z);
        BlockCell cell = new BlockCell(pos, wallSignMat, data);
        String[] lines = new String[] {"", "", "", ""};
        Sign signState = mock(Sign.class);
        when(signState.getBlock()).thenReturn(cell.block);
        when(signState.getLocation()).thenReturn(new Location(world, x, y, z));
        when(signState.getLines()).thenAnswer(inv -> lines.clone());
        when(signState.getLine(anyInt())).thenAnswer(inv -> lines[((Integer) inv.getArgument(0)).intValue()]);
        doAnswer(inv -> {
            lines[((Integer) inv.getArgument(0)).intValue()] = inv.getArgument(1);
            return null;
        }).when(signState).setLine(anyInt(), anyString());
        when(signState.update()).thenReturn(true);
        cell.signState = signState;
        when(cell.block.getState()).thenReturn(signState);
        worldBlocks.put(pos, cell);
        return cell.block;
    }

    private static void copyLinesToSign(Block signBlock, String[] lines) {
        Sign sign = (Sign) signBlock.getState();
        for (int i = 0; i < 4 && i < lines.length; i++) {
            sign.setLine(i, lines[i]);
        }
    }

    private static String[] signLines(Block signBlock) {
        return ((Sign) signBlock.getState()).getLines();
    }

    private Material blockMaterial(int x, int y, int z) {
        return world.getBlockAt(x, y, z).getType();
    }

    private static BlockData mockBlockData(String asString, Material material) {
        BlockData data = mock(BlockData.class);
        when(data.getAsString()).thenReturn(asString);
        when(data.getMaterial()).thenReturn(material);
        return data;
    }

    private static MessageService createMessages(List<String> logSink) {
        CatalogLoader loader = new CatalogLoader(
                new File("unused"), path -> PsdManagerTest.class.getClassLoader().getResourceAsStream(path));
        LocaleCatalog catalog = LocaleCatalog.of(loader.loadJarDefaults(new ArrayList<LocalizedMessage>()));
        Logger logger = Logger.getLogger("psd-manager-test-" + UUID.randomUUID());
        logger.setUseParentHandlers(false);
        logger.addHandler(new Handler() {
            @Override
            public void publish(LogRecord record) {
                logSink.add(record.getLevel().getName() + ":" + record.getMessage());
            }

            @Override
            public void flush() {
            }

            @Override
            public void close() {
            }
        });
        return new MessageService(catalog, "en_us", new LocaleResolver(), logger);
    }

    private final class BlockCell {
        final BlockPos pos;
        final Block block;
        Material type;
        BlockData data;
        Sign signState;

        BlockCell(BlockPos pos, Material type, BlockData data) {
            this.pos = pos;
            this.type = type;
            this.data = data;
            this.block = mock(Block.class);
            when(block.getWorld()).thenReturn(world);
            when(block.getX()).thenReturn(pos.x());
            when(block.getY()).thenReturn(pos.y());
            when(block.getZ()).thenReturn(pos.z());
            when(block.getLocation()).thenReturn(new Location(world, pos.x(), pos.y(), pos.z()));
            when(block.getType()).thenAnswer(inv -> this.type);
            when(block.getBlockData()).thenAnswer(inv -> this.data);
            when(block.getState()).thenAnswer(inv -> this.signState != null ? this.signState : mock(BlockState.class));
            doAnswer(inv -> {
                Material next = inv.getArgument(0);
                this.type = next;
                this.data = mockBlockData("minecraft:" + next.name().toLowerCase(), next);
                return null;
            }).when(block).setType(any(Material.class), anyBoolean());
            doAnswer(inv -> {
                BlockData next = inv.getArgument(0);
                this.data = next;
                if (next != null && next.getMaterial() != null) {
                    this.type = next.getMaterial();
                }
                return null;
            }).when(block).setBlockData(any(BlockData.class), anyBoolean());
        }
    }

    private static final class LeverStub {
        final AtomicBoolean powered;
        final AtomicBoolean physicsApplied = new AtomicBoolean(false);
        final Powerable data;

        LeverStub(boolean initiallyPowered) {
            this.powered = new AtomicBoolean(initiallyPowered);
            this.data = mock(Powerable.class);
            when(data.getMaterial()).thenReturn(Material.LEVER);
            when(data.isPowered()).thenAnswer(inv -> Boolean.valueOf(powered.get()));
            doAnswer(inv -> {
                powered.set(((Boolean) inv.getArgument(0)).booleanValue());
                return null;
            }).when(data).setPowered(anyBoolean());
        }
    }

    private static final class WallSwitchLeverStub {
        final AtomicBoolean powered;
        final Switch data;

        WallSwitchLeverStub(BlockFace facing, boolean initiallyPowered) {
            this.powered = new AtomicBoolean(initiallyPowered);
            this.data = mock(Switch.class);
            when(data.getMaterial()).thenReturn(Material.LEVER);
            when(data.getFace()).thenReturn(Switch.Face.WALL);
            when(data.getFacing()).thenReturn(facing);
            when(data.isPowered()).thenAnswer(inv -> Boolean.valueOf(powered.get()));
            doAnswer(inv -> {
                powered.set(((Boolean) inv.getArgument(0)).booleanValue());
                return null;
            }).when(data).setPowered(anyBoolean());
        }
    }

    private static final class InMemoryStorage implements MetroStorage {
        final Map<BlockPos, OpenDoorRecord> openDoors = new LinkedHashMap<BlockPos, OpenDoorRecord>();
        final Map<String, String> meta = new LinkedHashMap<String, String>();

        @Override
        public String backendName() {
            return "memory-psd-test";
        }

        @Override
        public synchronized StorageSnapshot loadAll() {
            return new StorageSnapshot(
                    Collections.emptyList(),
                    Collections.emptyList(),
                    Collections.emptyList(),
                    Collections.emptyList(),
                    new ArrayList<OpenDoorRecord>(openDoors.values()),
                    new LinkedHashMap<String, String>(meta));
        }

        @Override
        public synchronized void apply(List<StorageOp> ops) {
            for (StorageOp op : ops) {
                switch (op.kind()) {
                    case PUT_OPEN_DOOR:
                        openDoors.put(op.openDoor().pos(), op.openDoor());
                        break;
                    case DELETE_OPEN_DOOR:
                        openDoors.remove(op.doorPos());
                        break;
                    case PUT_META:
                        meta.put(op.metaKey(), op.metaValue());
                        break;
                    case DELETE_META:
                        meta.remove(op.metaKey());
                        break;
                    default:
                        break;
                }
            }
        }

        @Override
        public void close() {
        }
    }

    private static final class FakeScheduler implements SchedulerAdapter {
        private long nowTick;
        private final List<TaskEntry> tasks = new ArrayList<TaskEntry>();

        @Override
        public boolean isEnabled() {
            return true;
        }

        @Override
        public ScheduledHandle runLater(long delayTicks, Runnable task) {
            TaskEntry entry = new TaskEntry(nowTick + Math.max(0L, delayTicks), task);
            tasks.add(entry);
            return () -> entry.cancelled = true;
        }

        @Override
        public ScheduledHandle runRepeating(long delayTicks, long periodTicks, Runnable task) {
            return ScheduledHandle.NO_OP;
        }

        void advanceTicks(long ticks) {
            for (long step = 0L; step < ticks; step++) {
                nowTick++;
                List<TaskEntry> due = new ArrayList<TaskEntry>();
                for (int i = 0; i < tasks.size(); i++) {
                    TaskEntry e = tasks.get(i);
                    if (!e.cancelled && e.runAt <= nowTick) {
                        due.add(e);
                    }
                }
                tasks.removeAll(due);
                for (TaskEntry e : due) {
                    if (!e.cancelled) {
                        e.task.run();
                    }
                }
            }
        }

        private static final class TaskEntry {
            final long runAt;
            final Runnable task;
            boolean cancelled;

            TaskEntry(long runAt, Runnable task) {
                this.runAt = runAt;
                this.task = task;
            }
        }
    }
}
