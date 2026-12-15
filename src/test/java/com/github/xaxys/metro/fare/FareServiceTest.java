package com.github.xaxys.metro.fare;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.InputStream;
import java.math.BigDecimal;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;
import java.util.logging.Handler;
import java.util.logging.LogRecord;
import java.util.logging.Logger;

import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.OfflinePlayer;
import org.bukkit.Server;
import org.bukkit.World;
import org.bukkit.block.Block;
import org.bukkit.block.data.Rail;
import org.bukkit.entity.Item;
import org.bukkit.entity.Minecart;
import org.bukkit.entity.Player;
import org.bukkit.inventory.ItemStack;
import org.bukkit.inventory.PlayerInventory;
import org.bukkit.plugin.PluginManager;
import org.bukkit.plugin.ServicesManager;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import com.github.xaxys.metro.compat.BlockCompat;
import com.github.xaxys.metro.compat.ChatCompat;
import com.github.xaxys.metro.compat.SoundCompat;
import com.github.xaxys.metro.compat.reflect.SelectionContext;
import com.github.xaxys.metro.compat.reflect.SemanticVersion;
import com.github.xaxys.metro.config.CartConfig;
import com.github.xaxys.metro.config.FareConfig;
import com.github.xaxys.metro.config.MetroConfig;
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
import com.github.xaxys.metro.model.MetroStation;
import com.github.xaxys.metro.model.PlatformBound;
import com.github.xaxys.metro.runtime.BoardingDecision;
import com.github.xaxys.metro.runtime.CartService;
import com.github.xaxys.metro.runtime.SchedulerAdapter;
import com.github.xaxys.metro.service.WorldLookup;
import com.github.xaxys.metro.state.MetroRegistry;

class FareServiceTest {

    private static final UUID WORLD_ID = UUID.fromString("22222222-2222-2222-2222-222222222222");

    private MetroRegistry registry;
    private MetroLine line;
    private MetroStation stationA;
    private MetroStation stationB;
    private MetroStation stationC;
    private MetroPlatform platformA;
    private AtomicReference<MetroConfig> configRef;
    private MessageService messages;
    private List<String> loggedMessages;
    private World world;

    @BeforeEach
    void setUp() {
        registry = new MetroRegistry();
        line = new MetroLine(UUID.randomUUID(), "Line1", LineMode.NORMAL, 0.4, null);
        stationA = new MetroStation(UUID.randomUUID(), line.id(), 0, "Alpha");
        stationB = new MetroStation(UUID.randomUUID(), line.id(), 1, "Beta");
        stationC = new MetroStation(UUID.randomUUID(), line.id(), 2, "Gamma");
        platformA = new MetroPlatform(
                UUID.randomUUID(),
                stationA.id(),
                1,
                new BlockPos(WORLD_ID, 10, 65, 10),
                Direction.NORTH,
                Direction.EAST,
                PlatformBound.FORWARD,
                stationC.id());
        MetroPlatform platformB = new MetroPlatform(
                UUID.randomUUID(),
                stationB.id(),
                1,
                new BlockPos(WORLD_ID, 20, 65, 10),
                Direction.NORTH,
                Direction.EAST,
                PlatformBound.FORWARD,
                null);
        MetroPlatform platformC = new MetroPlatform(
                UUID.randomUUID(),
                stationC.id(),
                1,
                new BlockPos(WORLD_ID, 30, 65, 10),
                Direction.NORTH,
                Direction.EAST,
                PlatformBound.BACKWARD,
                null);
        registry.replaceAll(
                Collections.singletonList(line),
                Arrays.asList(stationA, stationB, stationC),
                Arrays.asList(platformA, platformB, platformC),
                Collections.emptyList());

        configRef = new AtomicReference<MetroConfig>(MetroConfig.defaults());
        loggedMessages = new ArrayList<String>();
        messages = createMessages(loggedMessages);

        world = mock(World.class);
        when(world.getUID()).thenReturn(WORLD_ID);
        when(world.getName()).thenReturn("world");
        when(world.isChunkLoaded(anyInt(), anyInt())).thenReturn(true);
    }

    @Test
    void disabledFareAllowsWithoutTouchingVaultOrInventory() {
        FakeEconomy econ = new FakeEconomy(100.0);
        FareService service = new FareService(registry, configRef::get, messages, null, s -> econ);
        PlayerStub player = new PlayerStub("Alice", false);

        BoardingDecision decision = service.beforeSpawn(player.player, line, stationA, platformA, stationC);
        assertTrue(decision.allowed());
        assertEquals(100.0, econ.balance, 1e-9);
        assertTrue(player.messages.isEmpty());
        assertEquals("", service.formatFareSummary(player.player, line, stationA, platformA, stationC));
    }

    @Test
    void freePassPermissionBypassesVaultAndItemCharge() {
        setFareConfig(new FareConfig(
                true, FareConfig.FareMode.FIXED, 10.0, Collections.<String, Double>emptyMap(), true, "EMERALD", 2));
        FakeEconomy econ = new FakeEconomy(0.0);
        FareService service = new FareService(registry, configRef::get, messages, null, s -> econ);
        PlayerStub vip = new PlayerStub("VipRider", true);

        BoardingDecision decision = service.beforeSpawn(vip.player, line, stationA, platformA, stationC);
        assertTrue(decision.allowed());
        assertEquals(0.0, econ.balance, 1e-9);
        assertEquals(0, econ.withdrawCalls);
        assertEquals(1, vip.messages.size());
        assertTrue(vip.messages.get(0).contains("free pass"));
        assertEquals("", service.formatFareSummary(vip.player, line, stationA, platformA, stationC));
        // Sign summary (null player) still renders the price for general riders.
        assertEquals("$10.00", service.formatFareSummary(null, line, stationA, platformA, stationC));
    }

    @Test
    void vaultChargeInsufficientFundsAndIdempotentRefund() {
        setFareConfig(new FareConfig(
                true, FareConfig.FareMode.PER_STATION, 4.0, Collections.<String, Double>emptyMap(), true, "EMERALD", 1));
        FakeEconomy econ = new FakeEconomy(10.0);
        FareService service = new FareService(registry, configRef::get, messages, null, s -> econ);
        PlayerStub rider = new PlayerStub("Bob", false);

        // 2 stops * 4.0 = $8.00 -> succeeds, leaves $2.00
        assertEquals("$8.00", service.formatFareSummary(rider.player, line, stationA, platformA, stationC));
        assertEquals("$8.00", service.formatFareSummary(rider.player, line, stationA, stationC));
        BoardingDecision decision = service.beforeSpawn(rider.player, line, stationA, platformA, stationC);
        assertTrue(decision.allowed());
        assertEquals(2.0, econ.balance, 1e-9);
        assertTrue(rider.messages.get(0).contains("$8.00"));

        // Second ride needs $8.00 but balance is $2.00 -> denied, does NOT fall back to items
        rider.setSlot(0, mockItem(Material.EMERALD, 16, false));
        BoardingDecision denied = service.beforeSpawn(rider.player, line, stationA, platformA, stationC);
        assertFalse(denied.allowed());
        assertNotNull(denied.denialMessage());
        assertEquals("fare.insufficient-money", denied.denialMessage().key());
        assertEquals("$8.00", denied.denialMessage().args()[0]);
        assertEquals(2.0, econ.balance, 1e-9);
        assertEquals(16, rider.countMaterial(Material.EMERALD));

        // Refund first decision twice -> deposits ONLY once
        decision.refundOnce();
        decision.refundOnce();
        assertEquals(10.0, econ.balance, 1e-9);
        assertEquals(1, econ.depositCalls);
        assertTrue(rider.messages.get(1).contains("Refunded fare"));
        assertTrue(rider.messages.get(1).contains("$8.00"));
    }

    @Test
    void vaultWithdrawDeclinedReturnsPaymentFailedWithoutChargingItems() {
        setFareConfig(new FareConfig(
                true, FareConfig.FareMode.FIXED, 5.0, Collections.<String, Double>emptyMap(), true, "EMERALD", 1));
        FakeEconomy econ = new FakeEconomy(50.0);
        econ.failWithdraw = true;
        FareService service = new FareService(registry, configRef::get, messages, null, s -> econ);
        PlayerStub rider = new PlayerStub("Declined", false);
        rider.setSlot(0, mockItem(Material.EMERALD, 5, false));

        BoardingDecision decision = service.beforeSpawn(rider.player, line, stationA, platformA, stationC);
        assertFalse(decision.allowed());
        assertEquals("fare.payment-failed", decision.denialMessage().key());
        assertEquals(50.0, econ.balance, 1e-9);
        assertEquals(5, rider.countMaterial(Material.EMERALD));
    }

    @Test
    void physicalItemMultiStackDeductionIgnoresCustomMetaAndRefundsWithOverflowDrop() {
        setFareConfig(new FareConfig(
                true, FareConfig.FareMode.PER_STATION, 2.0, Collections.<String, Double>emptyMap(), false, "GOLD_NUGGET", 2));
        // 2 stops * 2.0 * 2 items/unit = 8 Gold Nuggets
        FareService service = new FareService(registry, configRef::get, messages, null, s -> null);
        PlayerStub rider = new PlayerStub("Miner", false);

        // Put a custom-meta Gold Nugget stack (must be ignored!) plus two vanilla stacks totaling 7 (< 8)
        ItemStack renamed = mockItem(Material.GOLD_NUGGET, 64, true);
        rider.setSlot(0, renamed);
        rider.setSlot(1, mockItem(Material.GOLD_NUGGET, 3, false));
        rider.setSlot(2, mockItem(Material.GOLD_NUGGET, 4, false));

        assertEquals("8 Gold Nugget", service.formatFareSummary(rider.player, line, stationA, platformA, stationC));
        BoardingDecision insufficient = service.beforeSpawn(rider.player, line, stationA, platformA, stationC);
        assertFalse(insufficient.allowed());
        assertEquals("fare.insufficient-item", insufficient.denialMessage().key());
        assertEquals(Integer.valueOf(8), insufficient.denialMessage().args()[0]);
        assertEquals("Gold Nugget", insufficient.denialMessage().args()[1]);
        // Inventory untouched on denial
        assertEquals(3, rider.slots[1].getAmount());
        assertEquals(4, rider.slots[2].getAmount());

        // Add 5 more vanilla nuggets in slot 5 -> total vanilla = 3 + 4 + 5 = 12 >= 8
        rider.setSlot(5, mockItem(Material.GOLD_NUGGET, 5, false));
        BoardingDecision allowed = service.beforeSpawn(rider.player, line, stationA, platformA, stationC);
        assertTrue(allowed.allowed());
        // Renamed stack untouched; slot 1 (3) cleared, slot 2 (4) cleared, slot 5 reduced from 5 to 4
        assertEquals(renamed, rider.slots[0]);
        assertNull(rider.slots[1]);
        assertNull(rider.slots[2]);
        assertEquals(4, rider.slots[5].getAmount());
        assertTrue(rider.messages.get(0).contains("8 x Gold Nugget"));

        // Simulate full inventory on refund -> overflow drops at player's feet!
        rider.inventoryFullOnAdd = true;
        allowed.refundOnce();
        allowed.refundOnce();
        assertEquals(1, rider.droppedItems.size());
        assertEquals(Material.GOLD_NUGGET, rider.droppedItems.get(0).getType());
        assertEquals(8, rider.droppedItems.get(0).getAmount());
        assertTrue(rider.messages.get(1).contains("Refunded fare"));
        assertTrue(rider.messages.get(1).contains("8 x Gold Nugget"));
    }

    @Test
    void vaultAbsentDoesNotTouchServicesManagerAndFallsBackToItemWhenItemEnabled() {
        setFareConfig(new FareConfig(
                true, FareConfig.FareMode.FIXED, 2.0, Collections.<String, Double>emptyMap(),
                true, true, "EMERALD", 1, FareConfig.RevenueMode.SERVER, false, 0.0, 0.0));

        Server server = mock(Server.class);
        PluginManager pm = mock(PluginManager.class);
        when(server.getPluginManager()).thenReturn(pm);
        when(pm.isPluginEnabled("Vault")).thenReturn(false);

        FareService service = new FareService(registry, configRef::get, messages, server);
        service.refreshVaultHook();
        assertFalse(service.isVaultActive());
        assertFalse(service.isVaultAvailable());
        verify(server, never()).getServicesManager();

        PlayerStub rider = new PlayerStub("NoVault", false);
        rider.setSlot(0, mockItem(Material.EMERALD, 3, false));

        BoardingDecision decision = service.beforeSpawn(rider.player, line, stationA, platformA, stationC);
        assertTrue(decision.allowed());
        assertEquals(1, rider.countMaterial(Material.EMERALD));

        decision.refundOnce();
        assertEquals(3, rider.countMaterial(Material.EMERALD));
    }

    @Test
    void vaultLinkageErrorDuringLoadFallsBackCleanlyToItemWhenItemEnabled() {
        setFareConfig(new FareConfig(
                true, FareConfig.FareMode.FIXED, 3.0, Collections.<String, Double>emptyMap(),
                true, true, "EMERALD", 1, FareConfig.RevenueMode.SERVER, false, 0.0, 0.0));

        // Simulate Vault plugin enabled while net.milkbowl.vault.economy.Economy is absent on test classpath
        Server server = mock(Server.class);
        PluginManager pm = mock(PluginManager.class);
        ServicesManager services = mock(ServicesManager.class);
        when(server.getPluginManager()).thenReturn(pm);
        when(server.getServicesManager()).thenReturn(services);
        when(pm.isPluginEnabled("Vault")).thenReturn(true);

        FareService defaultLoaderService = new FareService(registry, configRef::get, messages, server);
        PlayerStub rider = new PlayerStub("LinkageUser", false);
        rider.setSlot(0, mockItem(Material.EMERALD, 4, false));

        BoardingDecision decision = defaultLoaderService.beforeSpawn(rider.player, line, stationA, platformA, stationC);
        assertTrue(decision.allowed());
        assertFalse(defaultLoaderService.isVaultActive());
        assertEquals(1, rider.countMaterial(Material.EMERALD));
        assertTrue(loggedMessages.stream().anyMatch(m -> m.contains("Disabled integration hook Vault")));
    }

    @Test
    void invalidItemMaterialLogsOnceAndAllowsSafely() {
        setFareConfig(new FareConfig(
                true, FareConfig.FareMode.FIXED, 2.0, Collections.<String, Double>emptyMap(), false, "NOT_A_REAL_ITEM", 1));
        FareService service = new FareService(registry, configRef::get, messages, null, s -> null);
        PlayerStub rider = new PlayerStub("TypoAdmin", false);

        assertTrue(service.beforeSpawn(rider.player, line, stationA, platformA, stationC).allowed());
        assertTrue(service.beforeSpawn(rider.player, line, stationA, platformA, stationC).allowed());
        long warnCount = loggedMessages.stream()
                .filter(m -> m.contains("NOT_A_REAL_ITEM"))
                .count();
        assertEquals(1L, warnCount);
        assertEquals("", service.formatFareSummary(rider.player, line, stationA, stationC));
    }

    @Test
    void vaultRuntimeLinkageErrorDisablesHookOnceAndFallsBackToItemWhenItemEnabled() {
        setFareConfig(new FareConfig(
                true, FareConfig.FareMode.FIXED, 2.0, Collections.<String, Double>emptyMap(),
                true, true, "EMERALD", 1, FareConfig.RevenueMode.SERVER, false, 0.0, 0.0));

        AtomicInteger loadAttempts = new AtomicInteger();
        EconomyGateway brokenEconomy = new EconomyGateway() {
            @Override
            public boolean isAvailable() {
                return true;
            }

            @Override
            public double getBalance(OfflinePlayer player) {
                throw new NoSuchMethodError("net.milkbowl.vault.economy.Economy.getBalance");
            }

            @Override
            public boolean withdraw(OfflinePlayer player, double amount) {
                return false;
            }

            @Override
            public boolean deposit(OfflinePlayer player, double amount) {
                return false;
            }

            @Override
            public String format(double amount) {
                return String.format("$%1$.2f", Double.valueOf(amount));
            }
        };

        FareService service = new FareService(registry, configRef::get, messages, null, s -> {
            loadAttempts.incrementAndGet();
            return brokenEconomy;
        });

        PlayerStub rider = new PlayerStub("FallbackRider", false);
        rider.setSlot(0, mockItem(Material.EMERALD, 5, false));

        BoardingDecision first = service.beforeSpawn(rider.player, line, stationA, platformA, stationC);
        assertTrue(first.allowed());
        assertEquals(3, rider.countMaterial(Material.EMERALD));
        assertFalse(service.isVaultActive());

        // Subsequent boarding should NOT retry the permanently failed Vault loader
        BoardingDecision second = service.beforeSpawn(rider.player, line, stationA, platformA, stationC);
        assertTrue(second.allowed());
        assertEquals(1, rider.countMaterial(Material.EMERALD));
        assertEquals(1, loadAttempts.get());
    }

    @Test
    void independentVaultAndItemSwitchesNeverFallbackUnexpectedly() {
        PlayerStub rider = new PlayerStub("SwitchRider", false);
        rider.setSlot(0, mockItem(Material.EMERALD, 10, false));

        // 1. useVault=true, useItem=false, Vault ABSENT -> MUST NOT fall back to physical items!
        setFareConfig(new FareConfig(
                true, FareConfig.FareMode.FIXED, 3.0, Collections.<String, Double>emptyMap(),
                true, false, "EMERALD", 1, FareConfig.RevenueMode.SERVER, false, 0.0, 0.0));
        FareService noVaultSvc = new FareService(registry, configRef::get, messages, null, s -> null);
        assertEquals("", noVaultSvc.formatFareSummary(null, line, stationA, platformA, stationC));
        BoardingDecision d1 = noVaultSvc.beforeSpawn(rider.player, line, stationA, platformA, stationC);
        assertTrue(d1.allowed());
        assertEquals(10, rider.countMaterial(Material.EMERALD), "Must not touch emeralds when use-item=false");
        // Second call still allows free and logs no-payment-method warning only ONCE
        assertTrue(noVaultSvc.beforeSpawn(rider.player, line, stationA, platformA, stationC).allowed());
        assertEquals(1L, loggedMessages.stream().filter(m -> m.contains("fare.use-item")).count());

        // 2. useVault=false, useItem=true, Vault PRESENT -> skips Vault completely and charges items!
        setFareConfig(new FareConfig(
                true, FareConfig.FareMode.FIXED, 3.0, Collections.<String, Double>emptyMap(),
                false, true, "EMERALD", 1, FareConfig.RevenueMode.SERVER, false, 0.0, 0.0));
        FakeEconomy econ = new FakeEconomy(100.0);
        FareService itemOnlySvc = new FareService(registry, configRef::get, messages, null, s -> econ);
        assertTrue(itemOnlySvc.isVaultAvailable());
        assertFalse(itemOnlySvc.isVaultActive());
        assertEquals("3 Emerald", itemOnlySvc.formatFareSummary(null, line, stationA, platformA, stationC));
        BoardingDecision d2 = itemOnlySvc.beforeSpawn(rider.player, line, stationA, platformA, stationC);
        assertTrue(d2.allowed());
        assertEquals(100.0, econ.balance, 1e-9, "Must not touch Vault when use-vault=false");
        assertEquals(0, econ.withdrawCalls);
        assertEquals(7, rider.countMaterial(Material.EMERALD));

        // 3. useVault=true, useItem=true, Vault PRESENT -> Vault takes priority over items!
        setFareConfig(new FareConfig(
                true, FareConfig.FareMode.FIXED, 4.0, Collections.<String, Double>emptyMap(),
                true, true, "EMERALD", 1, FareConfig.RevenueMode.SERVER, false, 0.0, 0.0));
        assertEquals("$4.00", itemOnlySvc.formatFareSummary(null, line, stationA, platformA, stationC));
        BoardingDecision d3 = itemOnlySvc.beforeSpawn(rider.player, line, stationA, platformA, stationC);
        assertTrue(d3.allowed());
        assertEquals(96.0, econ.balance, 1e-9);
        assertEquals(7, rider.countMaterial(Material.EMERALD), "Vault priority must leave items untouched");

        // 4. useVault=false, useItem=false, Vault PRESENT -> neither Vault nor items charged
        setFareConfig(new FareConfig(
                true, FareConfig.FareMode.FIXED, 4.0, Collections.<String, Double>emptyMap(),
                false, false, "EMERALD", 1, FareConfig.RevenueMode.SERVER, false, 0.0, 0.0));
        assertEquals("", itemOnlySvc.formatFareSummary(null, line, stationA, platformA, stationC));
        BoardingDecision d4 = itemOnlySvc.beforeSpawn(rider.player, line, stationA, platformA, stationC);
        assertTrue(d4.allowed());
        assertEquals(96.0, econ.balance, 1e-9);
        assertEquals(7, rider.countMaterial(Material.EMERALD));
    }

    @Test
    void cartServiceAutoBoardFailureAutomaticallyRefundsFare() {
        MetroConfig base = MetroConfig.defaults();
        CartConfig autoBoardCart = new CartConfig(
                base.cart().defaultSpeed(),
                base.cart().maxSpeed(),
                base.cart().ascendingMaxSpeed(),
                base.cart().descendingMaxSpeed(),
                base.cart().adjustLength(),
                base.cart().bufferLength(),
                base.cart().idleTimeoutSeconds(),
                base.cart().stallTimeoutTicks(),
                true,
                base.cart().announceMode());
        FareConfig paidFare = new FareConfig(
                true, FareConfig.FareMode.FIXED, 6.0, Collections.<String, Double>emptyMap(), true, "EMERALD", 1);
        configRef.set(new MetroConfig(
                base.debug(), base.locale(), base.storage(), autoBoardCart, base.sign(),
                base.disabledWorlds(), base.migration(), base.integration(), paidFare, base.psd()));

        // Rail under platformA (10, 64, 10)
        Block railBlock = mock(Block.class);
        when(railBlock.getType()).thenReturn(Material.RAIL);
        when(railBlock.getWorld()).thenReturn(world);
        when(railBlock.getX()).thenReturn(10);
        when(railBlock.getY()).thenReturn(64);
        when(railBlock.getZ()).thenReturn(10);
        Rail railData = mock(Rail.class);
        when(railData.getShape()).thenReturn(Rail.Shape.EAST_WEST);
        when(railBlock.getBlockData()).thenReturn(railData);
        when(world.getBlockAt(10, 64, 10)).thenReturn(railBlock);

        // Cart rejects addPassenger (e.g. Residence riding:false)
        Minecart cart = mock(Minecart.class);
        when(cart.getUniqueId()).thenReturn(UUID.randomUUID());
        when(cart.isValid()).thenReturn(true);
        when(cart.isDead()).thenReturn(false);
        when(cart.addPassenger(any())).thenReturn(false);
        when(world.spawn(any(Location.class), org.mockito.ArgumentMatchers.eq(Minecart.class))).thenReturn(cart);

        FakeEconomy econ = new FakeEconomy(20.0);
        FareService fareService = new FareService(registry, configRef::get, messages, null, s -> econ);

        SelectionContext ctx = SelectionContext.of(
                SemanticVersion.of(1, 20, 4), Collections.<String, String>emptyMap());
        CartService cartService = new CartService(
                registry,
                configRef::get,
                BlockCompat.createDefault(),
                new SoundCompat(),
                new ChatCompat(ctx),
                messages,
                new NoopScheduler(),
                (WorldLookup) id -> WORLD_ID.equals(id) ? world : null,
                () -> 100_000L);
        cartService.setBoardingGatekeeper(fareService);

        PlayerStub rider = new PlayerStub("BlockedRider", false);
        boolean spawned = cartService.spawnAtPlatform(rider.player, platformA);

        assertFalse(spawned);
        assertEquals(20.0, econ.balance, 1e-9);
        assertEquals(1, econ.withdrawCalls);
        assertEquals(1, econ.depositCalls);
        assertTrue(rider.messages.stream().anyMatch(m -> m.contains("Refunded fare")));
    }

    @Test
    void fareServiceClassHasZeroVaultBytecodeReferences() throws Exception {
        String resource = FareService.class.getName().replace('.', '/') + ".class";
        byte[] bytes;
        try (InputStream in = FareService.class.getClassLoader().getResourceAsStream(resource)) {
            assertNotNull(in, "FareService.class must be readable");
            ByteArrayOutputStream out = new ByteArrayOutputStream();
            byte[] buf = new byte[4096];
            int read;
            while ((read = in.read(buf)) >= 0) {
                out.write(buf, 0, read);
            }
            bytes = out.toByteArray();
        }
        String asciiView = new String(bytes, StandardCharsets.ISO_8859_1);
        assertFalse(asciiView.contains("net/milkbowl/vault"), "FareService must not reference Vault types");
    }

    @Test
    void zhCnDefaultLocaleKeepsItemFareSummaryFixedEnglishWhileLocalizingChatNotices() {
        messages.update(messages.catalog(), "zh_cn");
        setFareConfig(new FareConfig(
                true, FareConfig.FareMode.PER_STATION, 2.0, Collections.<String, Double>emptyMap(), false, "GOLD_NUGGET", 2));
        FareService service = new FareService(registry, configRef::get, messages, null, s -> null);
        PlayerStub zhRider = new PlayerStub("ZhMiner", false);
        when(zhRider.player.getLocale()).thenReturn("zh_CN");
        zhRider.setSlot(0, mockItem(Material.GOLD_NUGGET, 16, false));

        // Sign fare summary stays fixed English regardless of zh_cn default or player locale
        assertEquals("8 Gold Nugget", service.formatFareSummary(null, line, stationA, platformA, stationC));
        assertEquals("8 Gold Nugget", service.formatFareSummary(zhRider.player, line, stationA, platformA, stationC));

        // Player chat notice IS localized in zh_cn
        BoardingDecision decision = service.beforeSpawn(zhRider.player, line, stationA, platformA, stationC);
        assertTrue(decision.allowed());
        String expectedZh = messages.formatPrefixed(
                zhRider.player, "fare.charged-item", Integer.valueOf(8), "Gold Nugget");
        String enCharged = messages.format("en_us", "fare.charged-item", Integer.valueOf(8), "Gold Nugget");
        assertTrue(zhRider.messages.contains(expectedZh));
        assertFalse(expectedZh.contains(enCharged));
    }

    @Test
    void creatorRevenueModePaysFullRevenueNotifiesOnlineClawsBackOnRefundAndWaivesSelfRide() {
        UUID creatorId = UUID.fromString("00000000-0000-0000-0000-000000000c01");
        MetroLine ownedLine = new MetroLine(
                line.id(), "Line1", LineMode.NORMAL, 0.4, creatorId,
                Collections.<UUID>emptySet(), new BigDecimal("7.5"));
        registry.replaceAll(
                Collections.singletonList(ownedLine),
                Arrays.asList(stationA, stationB, stationC),
                registry.allPlatforms(),
                Collections.emptyList());

        setFareConfig(new FareConfig(
                true, FareConfig.FareMode.FIXED, 2.0, Collections.<String, Double>emptyMap(),
                true, "EMERALD", 1, FareConfig.RevenueMode.CREATOR, true, 0.0, 0.0));

        PlayerStub creatorOnline = new PlayerStub("Owner", false, creatorId);
        when(creatorOnline.player.isOnline()).thenReturn(true);
        when(creatorOnline.player.getPlayer()).thenReturn(creatorOnline.player);

        PlayerStub rider = new PlayerStub("Rider", false);
        PerPlayerEconomy econ = new PerPlayerEconomy();
        econ.setBalance(rider.player.getUniqueId(), 20.0);
        econ.setBalance(creatorId, 100.0);

        FareService service = new FareService(
                registry, configRef::get, messages, null, s -> econ,
                id -> creatorId.equals(id) ? creatorOnline.player : null);

        // 1. Line fareOverride ($7.50) applies and 100% (no tax!) goes to online creator
        assertEquals("$7.50", service.formatFareSummary(null, ownedLine, stationA, platformA, stationC));
        BoardingDecision decision = service.beforeSpawn(rider.player, ownedLine, stationA, platformA, stationC);
        assertTrue(decision.allowed());
        assertEquals(12.5, econ.balanceOf(rider.player.getUniqueId()), 1e-9);
        assertEquals(107.5, econ.balanceOf(creatorId), 1e-9);
        assertTrue(creatorOnline.messages.stream().anyMatch(m -> m.contains("$7.50") && m.contains("Line1")));

        // 2. refundOnce() claws back 100% from creator and refunds 100% to rider (idempotent!)
        decision.refundOnce();
        decision.refundOnce();
        assertEquals(20.0, econ.balanceOf(rider.player.getUniqueId()), 1e-9);
        assertEquals(100.0, econ.balanceOf(creatorId), 1e-9);

        // 3. Creator riding own private line under CREATOR mode -> waived cleanly with zero Vault churn!
        int txBefore = econ.txCount;
        assertEquals("", service.formatFareSummary(creatorOnline.player, ownedLine, stationA, platformA, stationC));
        BoardingDecision selfRide = service.beforeSpawn(
                creatorOnline.player, ownedLine, stationA, platformA, stationC);
        assertTrue(selfRide.allowed());
        assertEquals(txBefore, econ.txCount, "Self-ride on own creator-revenue line must avoid redundant Vault tx");
        assertEquals(100.0, econ.balanceOf(creatorId), 1e-9);
        assertTrue(creatorOnline.messages.stream().anyMatch(m -> m.contains("you own this line")));

        // 4. Offline creator still receives 100% full payout without throwing
        OfflinePlayer offlineCreator = mock(OfflinePlayer.class);
        when(offlineCreator.getUniqueId()).thenReturn(creatorId);
        when(offlineCreator.isOnline()).thenReturn(false);
        FareService offlineSvc = new FareService(
                registry, configRef::get, messages, null, s -> econ,
                id -> creatorId.equals(id) ? offlineCreator : null);
        assertTrue(offlineSvc.beforeSpawn(rider.player, ownedLine, stationA, platformA, stationC).allowed());
        assertEquals(12.5, econ.balanceOf(rider.player.getUniqueId()), 1e-9);
        assertEquals(107.5, econ.balanceOf(creatorId), 1e-9);

        // 5. Server/creatorless line (creatorUuid == null) keeps revenue on server (old creator receives $0 and pays normally!)
        MetroLine serverOwned = ownedLine.withCreator(null);
        assertTrue(serverOwned.isServerLine());
        registry.replaceAll(
                Collections.singletonList(serverOwned),
                Arrays.asList(stationA, stationB, stationC),
                registry.allPlatforms(),
                Collections.emptyList());
        assertTrue(service.beforeSpawn(rider.player, serverOwned, stationA, platformA, stationC).allowed());
        assertEquals(5.0, econ.balanceOf(rider.player.getUniqueId()), 1e-9);
        assertEquals(107.5, econ.balanceOf(creatorId), 1e-9, "Server line must not pay previous creator");
        assertTrue(service.beforeSpawn(creatorOnline.player, serverOwned, stationA, platformA, stationC).allowed());
        assertEquals(100.0, econ.balanceOf(creatorId), 1e-9, "Server line charges everyone normally");

        // 6. SERVER revenue mode keeps revenue on server even on player-owned line
        setFareConfig(new FareConfig(
                true, FareConfig.FareMode.FIXED, 2.0, Collections.<String, Double>emptyMap(),
                true, "EMERALD", 1, FareConfig.RevenueMode.SERVER, false, 0.0, 0.0));
        econ.setBalance(rider.player.getUniqueId(), 20.0);
        assertTrue(service.beforeSpawn(rider.player, ownedLine, stationA, platformA, stationC).allowed());
        assertEquals(12.5, econ.balanceOf(rider.player.getUniqueId()), 1e-9);
        assertEquals(100.0, econ.balanceOf(creatorId), 1e-9);

        // 7. Transferring creator from server -> player redirects CREATOR revenue to new creator,
        //    and transferring back to server (null) returns revenue to server!
        UUID newCreatorId = UUID.fromString("00000000-0000-0000-0000-000000000c99");
        PlayerStub newCreator = new PlayerStub("NewOwner", false, newCreatorId);
        when(newCreator.player.isOnline()).thenReturn(true);
        when(newCreator.player.getPlayer()).thenReturn(newCreator.player);
        econ.setBalance(newCreatorId, 50.0);
        econ.setBalance(rider.player.getUniqueId(), 30.0);

        setFareConfig(new FareConfig(
                true, FareConfig.FareMode.FIXED, 2.0, Collections.<String, Double>emptyMap(),
                true, false, "EMERALD", 1, FareConfig.RevenueMode.CREATOR, true, 0.0, 0.0));
        MetroLine assignedFromServer = serverOwned.withCreator(newCreatorId);
        FareService transferSvc = new FareService(
                registry, configRef::get, messages, null, s -> econ,
                id -> newCreatorId.equals(id) ? newCreator.player : (creatorId.equals(id) ? creatorOnline.player : null));
        assertTrue(transferSvc.beforeSpawn(rider.player, assignedFromServer, stationA, platformA, stationC).allowed());
        assertEquals(22.5, econ.balanceOf(rider.player.getUniqueId()), 1e-9);
        assertEquals(57.5, econ.balanceOf(newCreatorId), 1e-9, "Assigned player creator must receive fare revenue");
        assertEquals(100.0, econ.balanceOf(creatorId), 1e-9, "Old creator must receive nothing after transfer");

        MetroLine backToServer = assignedFromServer.withCreator(null);
        assertTrue(transferSvc.beforeSpawn(rider.player, backToServer, stationA, platformA, stationC).allowed());
        assertEquals(15.0, econ.balanceOf(rider.player.getUniqueId()), 1e-9);
        assertEquals(57.5, econ.balanceOf(newCreatorId), 1e-9, "Server line revenue must ALWAYS stay with server");
    }

    @Test
    void refundOnceRefundsRiderBeforeBestEffortCreatorClawbackEvenIfClawbackBreaksProvider() {
        UUID creatorId = UUID.fromString("00000000-0000-0000-0000-000000000c02");
        MetroLine ownedLine = new MetroLine(
                line.id(), "Line1", LineMode.NORMAL, 0.4, creatorId,
                Collections.<UUID>emptySet(), new BigDecimal("5"));
        registry.replaceAll(
                Collections.singletonList(ownedLine),
                Arrays.asList(stationA, stationB, stationC),
                registry.allPlatforms(),
                Collections.emptyList());

        setFareConfig(new FareConfig(
                true, FareConfig.FareMode.FIXED, 5.0, Collections.<String, Double>emptyMap(),
                true, "EMERALD", 1, FareConfig.RevenueMode.CREATOR, false, 0.0, 0.0));

        OfflinePlayer offlineCreator = mock(OfflinePlayer.class);
        when(offlineCreator.getUniqueId()).thenReturn(creatorId);
        when(offlineCreator.isOnline()).thenReturn(false);
        PlayerStub rider = new PlayerStub("Rider", false);

        final List<String> callOrder = new ArrayList<String>();
        final Map<UUID, Double> balances = new HashMap<UUID, Double>();
        balances.put(rider.player.getUniqueId(), Double.valueOf(20.0));
        balances.put(creatorId, Double.valueOf(10.0));
        final boolean[] providerBroken = {false};

        EconomyGateway flakyClawbackEcon = new EconomyGateway() {
            @Override
            public boolean isAvailable() {
                return !providerBroken[0];
            }

            @Override
            public double getBalance(OfflinePlayer p) {
                return balances.getOrDefault(p.getUniqueId(), Double.valueOf(0.0)).doubleValue();
            }

            @Override
            public boolean withdraw(OfflinePlayer p, double amount) {
                if (providerBroken[0]) {
                    return false;
                }
                if (creatorId.equals(p.getUniqueId())) {
                    callOrder.add("withdraw:creator");
                    providerBroken[0] = true;
                    throw new RuntimeException("offline creator withdraw exploded");
                }
                callOrder.add("withdraw:rider");
                double cur = getBalance(p);
                balances.put(p.getUniqueId(), Double.valueOf(cur - amount));
                return true;
            }

            @Override
            public boolean deposit(OfflinePlayer p, double amount) {
                if (providerBroken[0]) {
                    return false;
                }
                callOrder.add(creatorId.equals(p.getUniqueId()) ? "deposit:creator" : "deposit:rider");
                double cur = getBalance(p);
                balances.put(p.getUniqueId(), Double.valueOf(cur + amount));
                return true;
            }

            @Override
            public String format(double amount) {
                return String.format("$%1$.2f", Double.valueOf(amount));
            }
        };

        FareService service = new FareService(
                registry, configRef::get, messages, null, s -> flakyClawbackEcon,
                id -> creatorId.equals(id) ? offlineCreator : null);

        BoardingDecision decision = service.beforeSpawn(rider.player, ownedLine, stationA, platformA, stationC);
        assertTrue(decision.allowed());
        assertEquals(15.0, balances.get(rider.player.getUniqueId()).doubleValue(), 1e-9);
        assertEquals(15.0, balances.get(creatorId).doubleValue(), 1e-9);

        callOrder.clear();
        decision.refundOnce();
        // Rider refund MUST run BEFORE creator clawback so provider failure on clawback cannot block rider refund!
        assertEquals(Arrays.asList("deposit:rider", "withdraw:creator"), callOrder);
        assertEquals(20.0, balances.get(rider.player.getUniqueId()).doubleValue(), 1e-9);
        assertTrue(rider.messages.stream().anyMatch(m -> m.contains("Refunded fare")));

        // If rider deposit itself fails, creator MUST NOT be clawed back!
        final List<String> failedRefundOrder = new ArrayList<String>();
        EconomyGateway failRiderRefundEcon = new EconomyGateway() {
            @Override
            public boolean isAvailable() {
                return true;
            }

            @Override
            public double getBalance(OfflinePlayer p) {
                return 20.0;
            }

            @Override
            public boolean withdraw(OfflinePlayer p, double amount) {
                failedRefundOrder.add(creatorId.equals(p.getUniqueId()) ? "withdraw:creator" : "withdraw:rider");
                return true;
            }

            @Override
            public boolean deposit(OfflinePlayer p, double amount) {
                if (creatorId.equals(p.getUniqueId())) {
                    failedRefundOrder.add("deposit:creator");
                    return true;
                }
                failedRefundOrder.add("deposit:rider");
                return false;
            }

            @Override
            public String format(double amount) {
                return String.format("$%1$.2f", Double.valueOf(amount));
            }
        };
        FareService service2 = new FareService(
                registry, configRef::get, messages, null, s -> failRiderRefundEcon,
                id -> creatorId.equals(id) ? offlineCreator : null);
        BoardingDecision decision2 = service2.beforeSpawn(rider.player, ownedLine, stationA, platformA, stationC);
        assertTrue(decision2.allowed());
        failedRefundOrder.clear();
        decision2.refundOnce();
        assertEquals(Collections.singletonList("deposit:rider"), failedRefundOrder,
                "Creator must not be clawed back when rider refund fails");
    }

    private static final class PerPlayerEconomy implements EconomyGateway {
        final Map<UUID, Double> balances = new HashMap<UUID, Double>();
        int txCount;

        void setBalance(UUID id, double value) {
            balances.put(id, Double.valueOf(value));
        }

        double balanceOf(UUID id) {
            Double v = balances.get(id);
            return v == null ? 0.0 : v.doubleValue();
        }

        @Override
        public boolean isAvailable() {
            return true;
        }

        @Override
        public double getBalance(OfflinePlayer player) {
            return balanceOf(player.getUniqueId());
        }

        @Override
        public boolean withdraw(OfflinePlayer player, double amount) {
            txCount++;
            double cur = balanceOf(player.getUniqueId());
            if (cur < amount) {
                return false;
            }
            balances.put(player.getUniqueId(), Double.valueOf(cur - amount));
            return true;
        }

        @Override
        public boolean deposit(OfflinePlayer player, double amount) {
            txCount++;
            double cur = balanceOf(player.getUniqueId());
            balances.put(player.getUniqueId(), Double.valueOf(cur + amount));
            return true;
        }

        @Override
        public String format(double amount) {
            return String.format("$%1$.2f", Double.valueOf(amount));
        }
    }

    private void setFareConfig(FareConfig fare) {
        MetroConfig base = configRef.get();
        configRef.set(new MetroConfig(
                base.debug(), base.locale(), base.storage(), base.cart(), base.sign(),
                base.disabledWorlds(), base.migration(), base.integration(), fare, base.psd()));
    }

    private static MessageService createMessages(List<String> logSink) {
        CatalogLoader loader = new CatalogLoader(
                new File("unused"), path -> FareServiceTest.class.getClassLoader().getResourceAsStream(path));
        LocaleCatalog catalog = LocaleCatalog.of(loader.loadJarDefaults(new ArrayList<LocalizedMessage>()));
        Logger logger = Logger.getLogger("fare-service-test-" + UUID.randomUUID());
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

    private static final class FakeEconomy implements EconomyGateway {
        double balance;
        int withdrawCalls;
        int depositCalls;
        boolean failWithdraw;
        boolean available = true;

        FakeEconomy(double initialBalance) {
            this.balance = initialBalance;
        }

        @Override
        public boolean isAvailable() {
            return available;
        }

        @Override
        public double getBalance(OfflinePlayer player) {
            return balance;
        }

        @Override
        public boolean withdraw(OfflinePlayer player, double amount) {
            withdrawCalls++;
            if (failWithdraw || balance < amount) {
                return false;
            }
            balance -= amount;
            return true;
        }

        @Override
        public boolean deposit(OfflinePlayer player, double amount) {
            depositCalls++;
            balance += amount;
            return true;
        }

        @Override
        public String format(double amount) {
            return String.format("$%1$.2f", Double.valueOf(amount));
        }
    }

    private final class PlayerStub {
        final Player player;
        final PlayerInventory inventory;
        final ItemStack[] slots = new ItemStack[36];
        final List<String> messages = new ArrayList<String>();
        final List<ItemStack> droppedItems = new ArrayList<ItemStack>();
        boolean inventoryFullOnAdd;

        PlayerStub(String name, boolean freePass) {
            this(name, freePass, UUID.randomUUID());
        }

        PlayerStub(String name, boolean freePass, UUID uuid) {
            player = mock(Player.class);
            inventory = mock(PlayerInventory.class);
            when(player.getUniqueId()).thenReturn(uuid);
            when(player.getName()).thenReturn(name);
            when(player.getLocale()).thenReturn("en_us");
            when(player.hasPermission(FareService.PERM_FARE_FREE)).thenReturn(freePass);
            when(player.getInventory()).thenReturn(inventory);
            when(player.getWorld()).thenReturn(world);
            when(player.getLocation()).thenReturn(new Location(world, 10.5, 65.0, 10.5));
            doAnswer(inv -> {
                messages.add(inv.getArgument(0));
                return null;
            }).when(player).sendMessage(anyString());

            when(inventory.getStorageContents()).thenAnswer(inv -> slots.clone());
            doAnswer(inv -> {
                int idx = inv.getArgument(0);
                ItemStack stack = inv.getArgument(1);
                slots[idx] = stack;
                return null;
            }).when(inventory).setItem(anyInt(), any());
            when(inventory.addItem(any(ItemStack[].class))).thenAnswer(inv -> {
                Object[] rawArgs = inv.getArguments();
                HashMap<Integer, ItemStack> overflow = new HashMap<Integer, ItemStack>();
                for (int k = 0; k < rawArgs.length; k++) {
                    if (!(rawArgs[k] instanceof ItemStack)) {
                        continue;
                    }
                    ItemStack stack = (ItemStack) rawArgs[k];
                    if (inventoryFullOnAdd) {
                        overflow.put(Integer.valueOf(k), mockItem(stack.getType(), stack.getAmount(), false));
                        continue;
                    }
                    int rem = stack.getAmount();
                    for (int i = 0; i < slots.length && rem > 0; i++) {
                        if (slots[i] == null) {
                            slots[i] = mockItem(stack.getType(), rem, false);
                            rem = 0;
                        } else if (slots[i].getType() == stack.getType() && !slots[i].hasItemMeta()) {
                            int space = Math.max(0, stack.getType().getMaxStackSize() - slots[i].getAmount());
                            int add = Math.min(space, rem);
                            if (add > 0) {
                                slots[i].setAmount(slots[i].getAmount() + add);
                                rem -= add;
                            }
                        }
                    }
                    if (rem > 0) {
                        overflow.put(Integer.valueOf(k), mockItem(stack.getType(), rem, false));
                    }
                }
                return overflow;
            });

            when(world.dropItemNaturally(any(Location.class), any(ItemStack.class))).thenAnswer(inv -> {
                ItemStack dropped = inv.getArgument(1);
                droppedItems.add(mockItem(dropped.getType(), dropped.getAmount(), false));
                return mock(Item.class);
            });
        }

        void setSlot(int idx, ItemStack stack) {
            slots[idx] = stack;
        }

        int countMaterial(Material material) {
            int sum = 0;
            for (ItemStack s : slots) {
                if (s != null && s.getType() == material && !s.hasItemMeta()) {
                    sum += s.getAmount();
                }
            }
            return sum;
        }
    }

    private static ItemStack mockItem(Material material, int initialAmount, boolean hasMeta) {
        ItemStack stack = mock(ItemStack.class);
        AtomicInteger amount = new AtomicInteger(initialAmount);
        when(stack.getType()).thenReturn(material);
        when(stack.getAmount()).thenAnswer(inv -> Integer.valueOf(amount.get()));
        when(stack.hasItemMeta()).thenReturn(hasMeta);
        doAnswer(inv -> {
            amount.set(((Integer) inv.getArgument(0)).intValue());
            return null;
        }).when(stack).setAmount(anyInt());
        return stack;
    }

    private static final class NoopScheduler implements SchedulerAdapter {
        @Override
        public boolean isEnabled() {
            return true;
        }

        @Override
        public ScheduledHandle runLater(long delayTicks, Runnable task) {
            return ScheduledHandle.NO_OP;
        }

        @Override
        public ScheduledHandle runRepeating(long delayTicks, long periodTicks, Runnable task) {
            return ScheduledHandle.NO_OP;
        }
    }
}
