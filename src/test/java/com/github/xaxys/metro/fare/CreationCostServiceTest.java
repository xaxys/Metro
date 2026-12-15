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
import static org.mockito.Mockito.when;

import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.HashMap;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;
import java.util.logging.Handler;
import java.util.logging.LogRecord;
import java.util.logging.Logger;

import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.OfflinePlayer;
import org.bukkit.World;
import org.bukkit.entity.Item;
import org.bukkit.entity.Player;
import org.bukkit.inventory.ItemStack;
import org.bukkit.inventory.PlayerInventory;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import com.github.xaxys.metro.command.PermissionService;
import com.github.xaxys.metro.config.CreationConfig;
import com.github.xaxys.metro.config.MetroConfig;
import com.github.xaxys.metro.i18n.CatalogLoader;
import com.github.xaxys.metro.i18n.LocaleCatalog;
import com.github.xaxys.metro.i18n.LocaleResolver;
import com.github.xaxys.metro.i18n.LocalizedMessage;
import com.github.xaxys.metro.i18n.MessageService;
import com.github.xaxys.metro.model.LineMode;
import com.github.xaxys.metro.model.MetroLine;
import com.github.xaxys.metro.model.MetroStation;
import com.github.xaxys.metro.state.MetroRegistry;

class CreationCostServiceTest {

    private static final UUID WORLD_ID = UUID.fromString("33333333-3333-3333-3333-333333333333");
    private static final UUID BUILDER_ID = UUID.fromString("00000000-0000-0000-0000-0000000000b1");

    private MetroRegistry registry;
    private AtomicReference<MetroConfig> configRef;
    private PermissionService permissions;
    private MessageService messages;
    private List<String> logs;
    private World world;

    @BeforeEach
    void setUp() {
        registry = new MetroRegistry();
        configRef = new AtomicReference<MetroConfig>(MetroConfig.defaults());
        permissions = new PermissionService();
        logs = new ArrayList<String>();
        messages = createMessages(logs);
        world = mock(World.class);
        when(world.getUID()).thenReturn(WORLD_ID);
        when(world.getName()).thenReturn("world");
    }

    @Test
    void disabledConfigAllowsWithoutTouchingEconomyInventoryOrQuotas() {
        FakeEconomy econ = new FakeEconomy(0.0);
        CreationCostService service = new CreationCostService(
                registry, configRef::get, permissions, messages, () -> econ);
        PlayerStub builder = new PlayerStub("Builder", BUILDER_ID, false, false);

        CreationCostService.ChargeDecision decision = service.checkAndCharge(
                builder.player, CreationCostService.Kind.LINE, null);
        assertTrue(decision.allowed());
        assertEquals(0, econ.withdrawCalls);
        assertTrue(builder.messages.isEmpty());
    }

    @Test
    void quotasEnforcedBeforeChargingAndBypassedOnlyByAdmin() {
        MetroLine existingLine = new MetroLine(UUID.randomUUID(), "Line1", LineMode.NORMAL, 0.4, BUILDER_ID);
        MetroStation s0 = new MetroStation(UUID.randomUUID(), existingLine.id(), 0, "S0");
        MetroStation s1 = new MetroStation(UUID.randomUUID(), existingLine.id(), 1, "S1");
        registry.replaceAll(
                Collections.singletonList(existingLine),
                Arrays.asList(s0, s1),
                Collections.emptyList(),
                Collections.emptyList());

        setCreationConfig(new CreationConfig(
                true, true, 50.0, 20.0, 10.0, "EMERALD", 2, 1, 1, 1, 2));

        FakeEconomy econ = new FakeEconomy(500.0);
        CreationCostService service = new CreationCostService(
                registry, configRef::get, permissions, messages, () -> econ);

        // Max lines reached -> denied BEFORE charging Vault!
        PlayerStub builder = new PlayerStub("Builder", BUILDER_ID, false, false);
        CreationCostService.ChargeDecision maxLines = service.checkAndCharge(
                builder.player, CreationCostService.Kind.LINE, null);
        assertFalse(maxLines.allowed());
        assertEquals("creation.limit.max-lines", maxLines.denialMessage().key());
        assertEquals(500.0, econ.balance, 1e-9);
        assertEquals(0, econ.withdrawCalls);

        // Max stations reached -> denied BEFORE charging Vault!
        CreationCostService.ChargeDecision maxStations = service.checkAndCharge(
                builder.player, CreationCostService.Kind.STATION, existingLine);
        assertFalse(maxStations.allowed());
        assertEquals("creation.limit.max-stations", maxStations.denialMessage().key());
        assertEquals(500.0, econ.balance, 1e-9);
        assertEquals(0, econ.withdrawCalls);

        // metro.create.free still respects quotas!
        PlayerStub freeBuilder = new PlayerStub("FreeBuilder", BUILDER_ID, false, true);
        assertFalse(service.checkAndCharge(freeBuilder.player, CreationCostService.Kind.LINE, null).allowed());
        assertFalse(service.checkAndCharge(
                freeBuilder.player, CreationCostService.Kind.STATION, existingLine).allowed());
        // Router has no quota -> metro.create.free bypasses router fee cleanly!
        assertTrue(service.checkAndCharge(
                freeBuilder.player, CreationCostService.Kind.ROUTER, existingLine).allowed());
        assertEquals(0, econ.withdrawCalls);

        // metro.admin bypasses both quotas and fees!
        PlayerStub admin = new PlayerStub("Admin", BUILDER_ID, true, false);
        assertTrue(service.checkAndCharge(admin.player, CreationCostService.Kind.LINE, null).allowed());
        assertTrue(service.checkAndCharge(admin.player, CreationCostService.Kind.STATION, existingLine).allowed());
        assertEquals(0, econ.withdrawCalls);
    }

    @Test
    void vaultChargeDeclineInsufficientAndIdempotentRefund() {
        setCreationConfig(new CreationConfig(
                true, true, 100.0, 25.0, 5.0, "EMERALD", 10, 5, 1, 0, 0));

        FakeEconomy econ = new FakeEconomy(110.0);
        CreationCostService service = new CreationCostService(
                registry, configRef::get, permissions, messages, () -> econ);
        PlayerStub builder = new PlayerStub("Builder", BUILDER_ID, false, false);
        builder.setSlot(0, mockItem(Material.EMERALD, 64, false));

        // Charge LINE ($100) -> succeeds, leaves $10
        CreationCostService.ChargeDecision lineCharge = service.checkAndCharge(
                builder.player, CreationCostService.Kind.LINE, null);
        assertTrue(lineCharge.allowed());
        assertEquals(10.0, econ.balance, 1e-9);
        assertTrue(builder.messages.get(0).contains("$100.00"));

        // Charge STATION ($25) with balance $10 -> denied, does NOT fall back to emeralds!
        CreationCostService.ChargeDecision insufficient = service.checkAndCharge(
                builder.player, CreationCostService.Kind.STATION, null);
        assertFalse(insufficient.allowed());
        assertEquals("creation.insufficient-money", insufficient.denialMessage().key());
        assertEquals(64, builder.countMaterial(Material.EMERALD));

        // Vault withdraw decline returns creation.payment-failed
        econ.failWithdraw = true;
        CreationCostService.ChargeDecision declined = service.checkAndCharge(
                builder.player, CreationCostService.Kind.ROUTER, null);
        assertFalse(declined.allowed());
        assertEquals("creation.payment-failed", declined.denialMessage().key());
        econ.failWithdraw = false;

        // Refund first decision twice -> refunds ONLY once
        lineCharge.refundOnce();
        lineCharge.refundOnce();
        assertEquals(110.0, econ.balance, 1e-9);
        assertEquals(1, econ.depositCalls);
        assertTrue(builder.messages.stream().anyMatch(m -> m.contains("Refunded creation fee")));
    }

    @Test
    void physicalItemChargeFallbackIgnoresMetaRefundsOverflowAndWarnsInvalidMaterialOnce() {
        setCreationConfig(new CreationConfig(
                true, false, 100.0, 25.0, 5.0, "EMERALD", 6, 3, 1, 0, 0));

        CreationCostService service = new CreationCostService(
                registry, configRef::get, permissions, messages, () -> null);
        PlayerStub builder = new PlayerStub("ItemBuilder", BUILDER_ID, false, false);

        // Renamed stack ignored, only 4 vanilla emeralds (< 6) -> denied
        ItemStack renamed = mockItem(Material.EMERALD, 64, true);
        builder.setSlot(0, renamed);
        builder.setSlot(1, mockItem(Material.EMERALD, 4, false));
        CreationCostService.ChargeDecision denied = service.checkAndCharge(
                builder.player, CreationCostService.Kind.LINE, null);
        assertFalse(denied.allowed());
        assertEquals("creation.insufficient-item", denied.denialMessage().key());
        assertEquals(4, builder.countMaterial(Material.EMERALD));

        // Add 3 more -> total 7 >= 6 -> succeeds, leaves 1 vanilla + untouched renamed stack
        builder.setSlot(2, mockItem(Material.EMERALD, 3, false));
        CreationCostService.ChargeDecision ok = service.checkAndCharge(
                builder.player, CreationCostService.Kind.LINE, null);
        assertTrue(ok.allowed());
        assertEquals(renamed, builder.slots[0]);
        assertNull(builder.slots[1]);
        assertEquals(1, builder.slots[2].getAmount());

        // Refund with full inventory -> drops 6 emeralds at feet, idempotent on second call
        builder.inventoryFullOnAdd = true;
        ok.refundOnce();
        ok.refundOnce();
        assertEquals(1, builder.droppedItems.size());
        assertEquals(Material.EMERALD, builder.droppedItems.get(0).getType());
        assertEquals(6, builder.droppedItems.get(0).getAmount());

        // Invalid material logs once and allows safely
        setCreationConfig(new CreationConfig(
                true, false, true, 0.0, 0.0, 0.0, "NOT_A_MATERIAL", 5, 2, 1, 0, 0));
        assertTrue(service.checkAndCharge(builder.player, CreationCostService.Kind.LINE, null).allowed());
        assertTrue(service.checkAndCharge(builder.player, CreationCostService.Kind.LINE, null).allowed());
        assertEquals(1L, logs.stream().filter(m -> m.contains("NOT_A_MATERIAL")).count());
    }

    @Test
    void creationUseVaultAndUseItemSwitchesBehaveIndependently() {
        PlayerStub builder = new PlayerStub("SwitchBuilder", BUILDER_ID, false, false);
        builder.setSlot(0, mockItem(Material.EMERALD, 10, false));

        // useVault=true, useItem=false, Vault ABSENT -> must NOT fall back to charging emeralds!
        setCreationConfig(new CreationConfig(
                true, true, false, 50.0, 20.0, 5.0, "EMERALD", 4, 2, 1, 0, 0));
        CreationCostService noVault = new CreationCostService(
                registry, configRef::get, permissions, messages, () -> null);
        assertTrue(noVault.checkAndCharge(builder.player, CreationCostService.Kind.LINE, null).allowed());
        assertEquals(10, builder.countMaterial(Material.EMERALD), "Must not charge emeralds when creation.use-item=false");

        // useVault=false, useItem=true, Vault PRESENT -> must skip Vault and charge emeralds!
        FakeEconomy econ = new FakeEconomy(500.0);
        setCreationConfig(new CreationConfig(
                true, false, true, 50.0, 20.0, 5.0, "EMERALD", 4, 2, 1, 0, 0));
        CreationCostService itemOnly = new CreationCostService(
                registry, configRef::get, permissions, messages, () -> econ);
        assertTrue(itemOnly.checkAndCharge(builder.player, CreationCostService.Kind.LINE, null).allowed());
        assertEquals(500.0, econ.balance, 1e-9);
        assertEquals(0, econ.withdrawCalls);
        assertEquals(6, builder.countMaterial(Material.EMERALD));
    }

    @Test
    void creationCostServiceHasZeroVaultBytecodeReferences() throws Exception {
        String resource = CreationCostService.class.getName().replace('.', '/') + ".class";
        byte[] bytes;
        try (InputStream in = CreationCostService.class.getClassLoader().getResourceAsStream(resource)) {
            assertNotNull(in);
            ByteArrayOutputStream out = new ByteArrayOutputStream();
            byte[] buf = new byte[4096];
            int read;
            while ((read = in.read(buf)) >= 0) {
                out.write(buf, 0, read);
            }
            bytes = out.toByteArray();
        }
        String asciiView = new String(bytes, StandardCharsets.ISO_8859_1);
        assertFalse(asciiView.contains("net/milkbowl/vault"), "CreationCostService must not reference Vault types");
    }

    private void setCreationConfig(CreationConfig creation) {
        MetroConfig base = configRef.get();
        configRef.set(new MetroConfig(
                base.debug(), base.locale(), base.storage(), base.cart(), base.sign(),
                base.disabledWorlds(), base.migration(), base.integration(), base.fare(),
                base.psd(), creation));
    }

    private static MessageService createMessages(List<String> logSink) {
        CatalogLoader loader = new CatalogLoader(
                new File("unused"), path -> CreationCostServiceTest.class.getClassLoader().getResourceAsStream(path));
        LocaleCatalog catalog = LocaleCatalog.of(loader.loadJarDefaults(new ArrayList<LocalizedMessage>()));
        Logger logger = Logger.getLogger("creation-cost-test-" + UUID.randomUUID());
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

        FakeEconomy(double initialBalance) {
            this.balance = initialBalance;
        }

        @Override
        public boolean isAvailable() {
            return true;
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

        PlayerStub(String name, UUID uuid, boolean admin, boolean freeCreate) {
            player = mock(Player.class);
            inventory = mock(PlayerInventory.class);
            when(player.getUniqueId()).thenReturn(uuid);
            when(player.getName()).thenReturn(name);
            when(player.getLocale()).thenReturn("en_us");
            when(player.hasPermission(PermissionService.ADMIN)).thenReturn(admin);
            when(player.hasPermission(PermissionService.CREATE_FREE)).thenReturn(freeCreate);
            when(player.getInventory()).thenReturn(inventory);
            when(player.getWorld()).thenReturn(world);
            when(player.getLocation()).thenReturn(new Location(world, 0.5, 65.0, 0.5));
            doAnswer(inv -> {
                messages.add(inv.getArgument(0));
                return null;
            }).when(player).sendMessage(anyString());

            when(inventory.getStorageContents()).thenAnswer(inv -> slots.clone());
            doAnswer(inv -> {
                slots[((Integer) inv.getArgument(0)).intValue()] = inv.getArgument(1);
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
}
