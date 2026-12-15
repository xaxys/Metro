package com.github.xaxys.metro.ui;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import java.io.File;
import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;
import java.util.logging.Logger;

import org.bukkit.ChatColor;
import org.bukkit.Material;
import org.bukkit.World;
import org.bukkit.block.Block;
import org.bukkit.block.BlockFace;
import org.bukkit.block.Sign;
import org.bukkit.block.data.type.WallSign;
import org.bukkit.command.Command;
import org.bukkit.command.CommandSender;
import org.bukkit.entity.Player;
import org.bukkit.plugin.Plugin;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import com.github.xaxys.metro.command.CommandContext;
import com.github.xaxys.metro.command.MetroCommand;
import com.github.xaxys.metro.command.PermissionService;
import com.github.xaxys.metro.compat.BlockCompat;
import com.github.xaxys.metro.compat.CompatReport;
import com.github.xaxys.metro.compat.LegacySignAccess;
import com.github.xaxys.metro.compat.SignAccess;
import com.github.xaxys.metro.compat.reflect.SelectionContext;
import com.github.xaxys.metro.compat.reflect.SemanticVersion;
import com.github.xaxys.metro.compat.reflect.VersionedDispatcher;
import com.github.xaxys.metro.config.ConfigService;
import com.github.xaxys.metro.config.FareConfig;
import com.github.xaxys.metro.config.GuiConfig;
import com.github.xaxys.metro.config.MetroConfig;
import com.github.xaxys.metro.i18n.CatalogLoader;
import com.github.xaxys.metro.i18n.LocaleCatalog;
import com.github.xaxys.metro.i18n.LocaleResolver;
import com.github.xaxys.metro.i18n.LocalizedMessage;
import com.github.xaxys.metro.i18n.MessageService;
import com.github.xaxys.metro.model.BlockPos;
import com.github.xaxys.metro.model.Direction;
import com.github.xaxys.metro.model.LineMode;
import com.github.xaxys.metro.model.PlatformBound;
import com.github.xaxys.metro.service.AuditGateway;
import com.github.xaxys.metro.service.MetroService;
import com.github.xaxys.metro.service.SignRenderer;
import com.github.xaxys.metro.service.WorldLookup;
import com.github.xaxys.metro.state.MetroRegistry;
import com.github.xaxys.metro.storage.MetroStorage;
import com.github.xaxys.metro.storage.PersistenceExecutor;
import com.github.xaxys.metro.storage.StorageLogger;
import com.github.xaxys.metro.storage.StorageOp;
import com.github.xaxys.metro.storage.StorageSnapshot;
import com.github.xaxys.metro.ui.chest.ChestGuiBackend;

class MetroPanelControllerTest {

    private static final UUID WORLD_ID = UUID.fromString("00000000-0000-0000-0000-000000000808");
    private static final UUID ADMIN_ID = UUID.fromString("00000000-0000-0000-0000-000000000111");
    private static final UUID OWNER_ID = UUID.fromString("00000000-0000-0000-0000-000000000222");
    private static final UUID GUEST_ID = UUID.fromString("00000000-0000-0000-0000-000000000333");
    private static final UUID NOBODY_ID = UUID.fromString("00000000-0000-0000-0000-000000000444");
    private static final UUID OFFLINE_ID = UUID.fromString("00000000-0000-0000-0000-000000000555");

    private MetroRegistry registry;
    private PersistenceExecutor persistence;
    private MetroService metroService;
    private PermissionService permissions;
    private MessageService messages;
    private AtomicReference<MetroConfig> configRef;
    private ConfigService configService;
    private StubPlayers playerLookup;
    private RecordingBackend recordingBackend;
    private MetroPanelController controller;
    private MetroCommand command;
    private Command bukkitCmd;
    private World world;
    private Map<BlockPos, Block> blocks;
    private List<UUID> fareRefreshes;

    @BeforeEach
    void setUp() {
        registry = new MetroRegistry();
        persistence = new PersistenceExecutor(noopStorage(), StorageLogger.NOOP);

        blocks = new HashMap<BlockPos, Block>();
        world = mock(World.class);
        when(world.getUID()).thenReturn(WORLD_ID);
        when(world.getName()).thenReturn("world");
        when(world.isChunkLoaded(anyInt(), anyInt())).thenReturn(true);
        when(world.getBlockAt(anyInt(), anyInt(), anyInt())).thenAnswer(inv -> {
            BlockPos p = new BlockPos(WORLD_ID, inv.getArgument(0), inv.getArgument(1), inv.getArgument(2));
            Block b = blocks.get(p);
            if (b == null) {
                b = mock(Block.class);
                when(b.getType()).thenReturn(Material.AIR);
                blocks.put(p, b);
            }
            return b;
        });

        WorldLookup lookup = id -> WORLD_ID.equals(id) ? world : null;
        messages = createMessages();
        MetroConfig base = MetroConfig.defaults();
        FareConfig boundedFare = new FareConfig(
                true, FareConfig.FareMode.FIXED, 5.0, Collections.<String, Double>emptyMap(),
                true, "EMERALD", 1, FareConfig.RevenueMode.CREATOR, true, 2.0, 20.0);
        configRef = new AtomicReference<MetroConfig>(new MetroConfig(
                base.debug(), base.locale(), base.storage(), base.cart(), base.sign(),
                base.disabledWorlds(), base.migration(), base.integration(), boundedFare,
                base.psd(), base.creation(), new GuiConfig(true, GuiConfig.Mode.AUTO)));

        SignAccess signAccess = new LegacySignAccess();
        BlockCompat blockCompat = BlockCompat.createDefault();
        SignRenderer renderer = new SignRenderer(
                registry, lookup, signAccess, blockCompat, configRef::get, AuditGateway.NOOP);
        metroService = new MetroService(
                registry, persistence, renderer, messages, signAccess, blockCompat, lookup, configRef::get);
        permissions = metroService.permissionService();
        playerLookup = new StubPlayers();
        fareRefreshes = new ArrayList<UUID>();

        ChestGuiBackend dummyChest = new ChestGuiBackend(
                messages,
                (h, s, t) -> mock(org.bukkit.inventory.Inventory.class),
                (m, n, l) -> new org.bukkit.inventory.ItemStack(m, 1));
        recordingBackend = new RecordingBackend();
        VersionedDispatcher<MetroGuiBackend> customDispatcher = VersionedDispatcher
                .<MetroGuiBackend>builder(MetroGuiBackend.DISPATCHER_NAME)
                .fallback("recording", () -> recordingBackend)
                .build();

        configService = new ConfigService(configRef::get, configRef::set, null, null, messages);
        controller = new MetroPanelController(
                registry,
                metroService,
                permissions,
                messages,
                configRef::get,
                playerLookup,
                SelectionContext.of(SemanticVersion.of(1, 21, 8), Collections.<String, String>emptyMap()),
                dummyChest,
                customDispatcher,
                null,
                fareRefreshes::add,
                configService,
                () -> true);

        CommandContext ctx = new CommandContext(
                registry,
                metroService,
                messages,
                permissions,
                lookup,
                configRef::get,
                () -> CompatReport.builder().put("binding.gui-backend", controller.activeBackendId()).build(),
                () -> "sqlite",
                Collections::emptyMap,
                actor -> {},
                () -> false,
                b -> {},
                null,
                fareRefreshes::add,
                playerLookup,
                controller,
                configService);
        command = new MetroCommand(ctx);
        bukkitCmd = mock(Command.class);
    }

    @AfterEach
    void tearDown() throws Exception {
        persistence.shutdownAndClose(5000L);
    }

    @Test
    void routesMetroRootAdminAndHelpAcrossPlayersConsoleAndDisabledGui() {
        TestPlayer admin = new TestPlayer("Admin", ADMIN_ID, PermissionService.ADMIN);
        TestPlayer owner = new TestPlayer("Owner", OWNER_ID, PermissionService.INFO);
        TestPlayer guest = new TestPlayer("Guest", GUEST_ID, PermissionService.INFO);
        TestPlayer nobody = new TestPlayer("Nobody", NOBODY_ID);
        List<String> consoleMsgs = new ArrayList<String>();
        CommandSender console = mock(CommandSender.class);
        when(console.hasPermission(anyString())).thenReturn(true);
        org.mockito.Mockito.doAnswer(inv -> {
            consoleMsgs.add(ChatColor.stripColor(inv.getArgument(0)));
            return null;
        }).when(console).sendMessage(anyString());

        seedLine(owner.player, "Red");

        // /metro (0 args): Admin -> manageable browser; Owner -> manageable browser; Guest -> All Lines; Nobody -> denied
        command.onCommand(admin.player, bukkitCmd, "metro", new String[0]);
        assertNotNull(recordingBackend.lastBrowser);
        assertTrue(recordingBackend.lastBrowser.manageableOnly());
        assertTrue(recordingBackend.lastBrowser.canToggleFilter());
        recordingBackend.reset();

        command.onCommand(owner.player, bukkitCmd, "metro", new String[0]);
        assertNotNull(recordingBackend.lastBrowser);
        assertTrue(recordingBackend.lastBrowser.manageableOnly());
        recordingBackend.reset();

        command.onCommand(guest.player, bukkitCmd, "metro", new String[0]);
        assertNotNull(recordingBackend.lastBrowser);
        assertFalse(recordingBackend.lastBrowser.manageableOnly());
        assertFalse(recordingBackend.lastBrowser.canToggleFilter());
        recordingBackend.reset();

        command.onCommand(nobody.player, bukkitCmd, "metro", new String[0]);
        assertNull(recordingBackend.lastBrowser);
        assertTrue(nobody.joinedPlain().contains("do not have permission"));
        nobody.clear();

        // Console /metro -> prints text help (never opens GUI)
        command.onCommand(console, bukkitCmd, "metro", new String[0]);
        assertNull(recordingBackend.lastBrowser);
        assertTrue(String.join("\n", consoleMsgs).contains("Metro Commands"));
        consoleMsgs.clear();

        // /metro help -> ALWAYS prints text help for players & console
        command.onCommand(admin.player, bukkitCmd, "metro", new String[] {"help"});
        assertNull(recordingBackend.lastBrowser);
        assertTrue(admin.joinedPlain().contains("Metro Commands"));
        admin.clear();

        // /metro admin -> player-only shortcut
        command.onCommand(console, bukkitCmd, "metro", new String[] {"admin"});
        assertTrue(String.join("\n", consoleMsgs).contains("only be run by a player"));
        consoleMsgs.clear();

        command.onCommand(guest.player, bukkitCmd, "metro", new String[] {"admin"});
        assertNull(recordingBackend.lastBrowser);
        assertTrue(guest.joinedPlain().contains("do not have permission"));
        guest.clear();

        command.onCommand(owner.player, bukkitCmd, "metro", new String[] {"admin"});
        assertNotNull(recordingBackend.lastBrowser);
        assertTrue(recordingBackend.lastBrowser.manageableOnly());
        recordingBackend.reset();

        command.onCommand(owner.player, bukkitCmd, "metro", new String[] {"admin", "extra"});
        assertNull(recordingBackend.lastBrowser);
        assertTrue(owner.joinedPlain().contains("Usage: /metro admin"));
        owner.clear();

        // Disable GUI -> /metro prints text help for players, /metro admin reports disabled, onReload closes panels
        // without unregistering active listeners so re-enabling GUI reuses the backend cleanly.
        MetroConfig prev = configRef.get();
        MetroConfig disabled = new MetroConfig(
                prev.debug(), prev.locale(), prev.storage(), prev.cart(), prev.sign(),
                prev.disabledWorlds(), prev.migration(), prev.integration(), prev.fare(),
                prev.psd(), prev.creation(), new GuiConfig(false, GuiConfig.Mode.AUTO));
        configRef.set(disabled);
        controller.onReload(disabled);
        assertEquals(1, recordingBackend.closeAllCalls.get());
        assertEquals(0, recordingBackend.unregisterCalls.get());

        // Switching gui.mode on reload unregisters the replaced non-chest backend's listeners
        MetroConfig chestModeCfg = new MetroConfig(
                prev.debug(), prev.locale(), prev.storage(), prev.cart(), prev.sign(),
                prev.disabledWorlds(), prev.migration(), prev.integration(), prev.fare(),
                prev.psd(), prev.creation(), new GuiConfig(true, GuiConfig.Mode.CHEST));
        configRef.set(chestModeCfg);
        controller.onReload(chestModeCfg);
        assertEquals(1, recordingBackend.unregisterCalls.get());
        assertEquals(MetroGuiBackend.ID_CHEST_GUI, controller.activeBackendId());

        // Restore disabled state for remaining command assertions
        configRef.set(disabled);
        controller.onReload(disabled);

        command.onCommand(admin.player, bukkitCmd, "metro", new String[0]);
        assertNull(recordingBackend.lastBrowser);
        assertTrue(admin.joinedPlain().contains("Metro Commands"));
        admin.clear();

        command.onCommand(admin.player, bukkitCmd, "metro", new String[] {"admin"});
        assertNull(recordingBackend.lastBrowser);
        assertTrue(admin.joinedPlain().contains("disabled in config.yml"));
    }

    @Test
    void revalidatesPermissionsOnEveryDispatchedActionPreventingStaleMenuBypass() {
        TestPlayer owner = new TestPlayer(
                "Owner",
                OWNER_ID,
                PermissionService.INFO,
                "metro.own.mode",
                "metro.own.speed",
                "metro.own.fare",
                "metro.own.update",
                "metro.own.trust",
                "metro.own.remove");
        seedLine(owner.player, "Red");
        UUID redId = registry.lineByName("Red").id();

        // Revoke ALL permissions after the menu was opened (simulating stale menu / forged packet!)
        owner.granted.clear();
        owner.granted.add(PermissionService.INFO);
        // Disable allow-owner-pricing so owner also loses fare permission
        MetroConfig prev = configRef.get();
        FareConfig noOwnerFare = new FareConfig(
                true, FareConfig.FareMode.FIXED, 5.0, Collections.<String, Double>emptyMap(),
                true, "EMERALD", 1, FareConfig.RevenueMode.CREATOR, false, 2.0, 20.0);
        configRef.set(new MetroConfig(
                prev.debug(), prev.locale(), prev.storage(), prev.cart(), prev.sign(),
                prev.disabledWorlds(), prev.migration(), prev.integration(), noOwnerFare,
                prev.psd(), prev.creation(), prev.gui()));

        // Every mutation action MUST be rejected with common.no-permission and ZERO state changes!
        PanelAction[] forgedActions = {
            PanelAction.cycleMode(redId, true, 0),
            PanelAction.adjustSpeed(redId, 0.2, true, 0),
            PanelAction.adjustFare(redId, 1.0, true, 0),
            PanelAction.resetFare(redId, true, 0),
            PanelAction.transferCreatorServer(redId, true, 0),
            PanelAction.refreshSigns(redId, true, 0),
            PanelAction.openManagers(redId, 0, true, 0),
            PanelAction.addManagerUuid(redId, OFFLINE_ID, "Bob", 0, true, 0),
            PanelAction.removeManager(redId, OFFLINE_ID, "Bob", 0, true, 0),
            PanelAction.requestRemoveLine(redId, true, 0),
            PanelAction.confirmRemoveLine(redId, true, 0)
        };
        for (PanelAction forged : forgedActions) {
            owner.clear();
            controller.dispatch(owner.player, forged);
            assertTrue(owner.joinedPlain().contains("do not have permission"),
                    "Expected no-permission for forged action " + forged.type());
        }
        assertNotNull(registry.line(redId));
        assertEquals(LineMode.NORMAL, registry.line(redId).mode());
        assertEquals(0.4, registry.line(redId).speed(), 1e-6);
        assertNull(registry.line(redId).fareOverride());
        assertEquals(OWNER_ID, registry.line(redId).creatorUuid());
    }

    @Test
    void processesDialogDetailFormAndManagerTextSubmissionsWithBoundsAndValidation() {
        TestPlayer owner = new TestPlayer(
                "Owner",
                OWNER_ID,
                PermissionService.INFO,
                "metro.own.mode",
                "metro.own.speed",
                "metro.own.trust");
        playerLookup.addKnownOffline(OFFLINE_ID, "OfflineBob");
        seedLine(owner.player, "Red");
        UUID redId = registry.lineByName("Red").id();

        // Apply valid detail form (mode=loop, speed=1.2, fare=12.5)
        Map<String, Object> form = new LinkedHashMap<String, Object>();
        form.put(MetroPanelController.INPUT_MODE, "loop");
        form.put(MetroPanelController.INPUT_SPEED, Double.valueOf(1.2));
        form.put(MetroPanelController.INPUT_FARE, "12.50");
        controller.dispatch(owner.player, PanelAction.applyDetailForm(redId, true, 0, form));

        assertEquals(LineMode.LOOP, registry.line(redId).mode());
        assertEquals(1.2, registry.line(redId).speed(), 1e-6);
        assertEquals(0, new BigDecimal("12.5").compareTo(registry.line(redId).fareOverride()));
        assertFalse(fareRefreshes.isEmpty());

        // Non-admin out-of-bounds fare rejected cleanly (max-price=20.0)
        owner.clear();
        Map<String, Object> badFareForm = Collections.<String, Object>singletonMap(
                MetroPanelController.INPUT_FARE, "99");
        controller.dispatch(owner.player, PanelAction.applyDetailForm(redId, true, 0, badFareForm));
        assertTrue(owner.joinedPlain().contains("exceeds the maximum allowed price"));
        assertEquals(0, new BigDecimal("12.5").compareTo(registry.line(redId).fareOverride()));

        // Reset fare via "default" text input
        Map<String, Object> resetForm = Collections.<String, Object>singletonMap(
                MetroPanelController.INPUT_FARE, "default");
        controller.dispatch(owner.player, PanelAction.applyDetailForm(redId, true, 0, resetForm));
        assertNull(registry.line(redId).fareOverride());

        // Add manager by known offline name & reject unknown typo
        controller.dispatch(
                owner.player,
                PanelAction.addManagerText(
                        redId, 0, true, 0,
                        Collections.<String, Object>singletonMap(MetroPanelController.INPUT_MANAGER, "OfflineBob")));
        assertTrue(registry.line(redId).isManager(OFFLINE_ID));

        owner.clear();
        controller.dispatch(
                owner.player,
                PanelAction.addManagerText(
                        redId, 0, true, 0,
                        Collections.<String, Object>singletonMap(MetroPanelController.INPUT_MANAGER, "GhostTypo")));
        assertTrue(owner.joinedPlain().contains("not found"));

        // Shutdown closes active panels and unregisters listeners
        controller.shutdown();
        assertEquals(1, recordingBackend.closeAllCalls.get());
        assertEquals(1, recordingBackend.unregisterCalls.get());
    }

    @Test
    void acceptsSpigotNumericAndStringBooleanPayloadsForSettingsForm() {
        TestPlayer configEditor = new TestPlayer("ConfigOp", ADMIN_ID, PermissionService.CONFIG);
        String key = MetroPanelController.settingInputKey("fare.use-item");
        assertFalse(configRef.get().fare().useItem());

        // Spigot 1.21.6 NbtOps -> JsonOps serializes BooleanInput ByteTag 1b/0b as JSON numbers (Double 1.0 / 0.0)
        controller.dispatch(configEditor.player, PanelAction.applySettingsForm(
                PanelViewModel.SettingsTab.FARE, true, 0,
                Collections.<String, Object>singletonMap(key, Double.valueOf(1.0))));
        assertTrue(configRef.get().fare().useItem(), "Double 1.0 must toggle setting on");

        controller.dispatch(configEditor.player, PanelAction.applySettingsForm(
                PanelViewModel.SettingsTab.FARE, true, 0,
                Collections.<String, Object>singletonMap(key, Double.valueOf(0.0))));
        assertFalse(configRef.get().fare().useItem(), "Double 0.0 must toggle setting off");

        // Integer 1 / String "0" / String "1" also supported cleanly
        controller.dispatch(configEditor.player, PanelAction.applySettingsForm(
                PanelViewModel.SettingsTab.FARE, true, 0,
                Collections.<String, Object>singletonMap(key, Integer.valueOf(1))));
        assertTrue(configRef.get().fare().useItem());

        controller.dispatch(configEditor.player, PanelAction.applySettingsForm(
                PanelViewModel.SettingsTab.FARE, true, 0,
                Collections.<String, Object>singletonMap(key, "0")));
        assertFalse(configRef.get().fare().useItem());

        controller.dispatch(configEditor.player, PanelAction.applySettingsForm(
                PanelViewModel.SettingsTab.FARE, true, 0,
                Collections.<String, Object>singletonMap(key, "1")));
        assertTrue(configRef.get().fare().useItem());

        // Invalid numeric values are safely rejected (state unchanged)
        controller.dispatch(configEditor.player, PanelAction.applySettingsForm(
                PanelViewModel.SettingsTab.FARE, true, 0,
                Collections.<String, Object>singletonMap(key, Double.valueOf(2.0))));
        assertTrue(configRef.get().fare().useItem());
    }

    @Test
    void settingsPanelIsStrictlyPermissionGatedAndAppliesLiveConfigChanges() {
        TestPlayer configEditor = new TestPlayer("ConfigOp", ADMIN_ID, PermissionService.CONFIG);
        TestPlayer owner = new TestPlayer("Owner", OWNER_ID, PermissionService.INFO);
        seedLine(owner.player, "Red");

        // Owner without metro.config must NOT see Settings button and forged settings actions must be denied!
        command.onCommand(owner.player, bukkitCmd, "metro", new String[0]);
        assertNotNull(recordingBackend.lastBrowser);
        assertFalse(recordingBackend.lastBrowser.canEditSettings());
        recordingBackend.reset();

        owner.clear();
        controller.dispatch(owner.player, PanelAction.openSettings(PanelViewModel.SettingsTab.FARE, true, 0));
        assertNull(recordingBackend.lastSettings);
        assertTrue(owner.joinedPlain().contains("do not have permission"));

        owner.clear();
        controller.dispatch(owner.player, PanelAction.updateSetting(
                PanelViewModel.SettingsTab.FARE, "fare.use-vault", "false", true, 0));
        assertTrue(configRef.get().fare().useVault(), "Unauthorized player must not mutate config");
        assertTrue(owner.joinedPlain().contains("do not have permission"));

        owner.clear();
        controller.dispatch(owner.player, PanelAction.applySettingsForm(
                PanelViewModel.SettingsTab.FARE, true, 0,
                Collections.<String, Object>singletonMap("fare_mode", "per-station")));
        assertEquals(FareConfig.FareMode.FIXED, configRef.get().fare().mode());
        assertTrue(owner.joinedPlain().contains("do not have permission"));

        // Player with metro.config ONLY can open panel, sees Settings button, opens Settings, and saves form live!
        command.onCommand(configEditor.player, bukkitCmd, "metro", new String[0]);
        assertNotNull(recordingBackend.lastBrowser);
        assertTrue(recordingBackend.lastBrowser.canEditSettings());
        recordingBackend.reset();

        controller.dispatch(configEditor.player, PanelAction.openSettings(PanelViewModel.SettingsTab.FARE, true, 0));
        assertNotNull(recordingBackend.lastSettings);
        assertEquals(PanelViewModel.SettingsTab.FARE, recordingBackend.lastSettings.activeTab());
        assertTrue(recordingBackend.lastSettings.vaultAvailable());
        assertEquals("ui.settings.payment-vault", recordingBackend.lastSettings.activePaymentStatusKey());

        Map<String, Object> form = new LinkedHashMap<String, Object>();
        form.put("fare_enabled", Boolean.TRUE);
        form.put("fare_mode", "per-station");
        form.put("fare_use_vault", Boolean.FALSE);
        form.put("fare_use_item", Boolean.TRUE);
        form.put("fare_default_price", "3.0");
        form.put("fare_item_material", "DIAMOND");
        form.put("fare_item_amount", "2");
        controller.dispatch(configEditor.player, PanelAction.applySettingsForm(
                PanelViewModel.SettingsTab.FARE, true, 0, form));

        assertEquals(FareConfig.FareMode.PER_STATION, configRef.get().fare().mode());
        assertFalse(configRef.get().fare().useVault());
        assertTrue(configRef.get().fare().useItem());
        assertEquals(3.0, configRef.get().fare().defaultPrice(), 1e-9);
        assertEquals("DIAMOND", configRef.get().fare().itemMaterial());
        assertEquals(2, configRef.get().fare().itemAmount());
        assertNotNull(recordingBackend.lastSettings);
        assertEquals("ui.settings.payment-item", recordingBackend.lastSettings.activePaymentStatusKey());
    }

    @Test
    void transferCreatorViaPanelSupportsPlayerAndServerTransfersWhilePreservingManagers() {
        TestPlayer admin = new TestPlayer("Admin", ADMIN_ID, PermissionService.ADMIN);
        TestPlayer owner = new TestPlayer("Owner", OWNER_ID, PermissionService.INFO, PermissionService.OWN_OWNER);
        TestPlayer guest = new TestPlayer("Guest", GUEST_ID, PermissionService.INFO);
        UUID mgrId = UUID.fromString("00000000-0000-0000-0000-000000000666");
        UUID newOwnerId = UUID.fromString("00000000-0000-0000-0000-000000000777");
        playerLookup.addKnownOffline(OWNER_ID, "Owner");
        playerLookup.addKnownOffline(mgrId, "MgrOne");
        playerLookup.addKnownOffline(newOwnerId, "NewOwner");

        seedLine(owner.player, "Red");
        UUID redId = registry.lineByName("Red").id();
        metroService.addLineManager(admin.player, "Red", mgrId, "MgrOne");

        // Manager cannot open TransferCreator or forge transfer
        TestPlayer mgr = new TestPlayer("MgrOne", mgrId, PermissionService.INFO, PermissionService.OWN_OWNER);
        controller.openLineDetail(mgr.player, redId, true, 0);
        assertFalse(recordingBackend.lastDetail.canTransferCreator());
        mgr.clear();
        controller.dispatch(mgr.player, PanelAction.transferCreatorUuid(redId, newOwnerId, "NewOwner", true, 0));
        assertTrue(mgr.joinedPlain().contains("do not have permission"));
        assertEquals(OWNER_ID, registry.line(redId).creatorUuid());

        // Non-OP creator CANNOT transfer to Server via button or text "server"
        controller.dispatch(owner.player, PanelAction.openTransferCreator(redId, true, 0));
        assertFalse(recordingBackend.lastTransferCreator.canTransferToServerNow());
        owner.clear();
        controller.dispatch(owner.player, PanelAction.transferCreatorServer(redId, true, 0));
        assertTrue(owner.joinedPlain().contains("do not have permission"));
        assertEquals(OWNER_ID, registry.line(redId).creatorUuid());
        owner.clear();
        controller.dispatch(owner.player, PanelAction.transferCreatorText(
                redId, true, 0, Collections.<String, Object>singletonMap(
                        MetroPanelController.INPUT_NEW_CREATOR, "server")));
        assertTrue(owner.joinedPlain().contains("do not have permission"));
        assertEquals(OWNER_ID, registry.line(redId).creatorUuid());

        // Admin sees TransferCreator + Server option, transfers to NewOwner -> MgrOne stays manager!
        controller.openLineDetail(admin.player, redId, true, 0);
        assertTrue(recordingBackend.lastDetail.canTransferCreator());
        controller.dispatch(admin.player, PanelAction.openTransferCreator(redId, true, 0));
        assertNotNull(recordingBackend.lastTransferCreator);
        assertTrue(recordingBackend.lastTransferCreator.canTransferToServerNow());
        assertEquals("Owner", recordingBackend.lastTransferCreator.creatorLabel());

        controller.dispatch(admin.player, PanelAction.transferCreatorText(
                redId, true, 0, Collections.<String, Object>singletonMap(
                        MetroPanelController.INPUT_NEW_CREATOR, "NewOwner")));
        assertEquals(newOwnerId, registry.line(redId).creatorUuid());
        assertTrue(registry.line(redId).isManager(mgrId), "Existing manager must remain unchanged");
        assertNotNull(recordingBackend.lastDetail);
        assertEquals("NewOwner", recordingBackend.lastDetail.creatorLabel());

        // Admin transfers line to Server (public) via text "server" -> creatorUuid=null, MgrOne STILL stays manager!
        controller.dispatch(admin.player, PanelAction.transferCreatorText(
                redId, true, 0, Collections.<String, Object>singletonMap(
                        MetroPanelController.INPUT_NEW_CREATOR, "server")));
        assertNull(registry.line(redId).creatorUuid());
        assertTrue(registry.line(redId).isServerLine());
        assertTrue(registry.line(redId).isManager(mgrId));
        assertEquals("Server (Public)", recordingBackend.lastDetail.creatorLabel());

        // Admin promotes existing manager MgrOne from Server line -> MgrOne becomes creator and deduplicates managers!
        controller.dispatch(admin.player, PanelAction.transferCreatorUuid(redId, mgrId, "MgrOne", true, 0));
        assertEquals(mgrId, registry.line(redId).creatorUuid());
        assertFalse(registry.line(redId).isServerLine());
        assertFalse(registry.line(redId).isManager(mgrId));
        assertFalse(guest.joinedPlain().contains("Error"));
    }

    private void seedLine(Player creator, String lineName) {
        BlockPos p0 = new BlockPos(WORLD_ID, 0, 65, 0);
        Block rail = mock(Block.class);
        when(rail.getType()).thenReturn(Material.RAIL);
        blocks.put(p0.down(1), rail);

        Block signBlock = mock(Block.class);
        Sign signState = mock(Sign.class);
        WallSign wallData = mock(WallSign.class);
        when(wallData.getFacing()).thenReturn(BlockFace.SOUTH);
        when(signBlock.getType()).thenReturn(Material.WALL_SIGN);
        when(signBlock.getBlockData()).thenReturn(wallData);
        when(signBlock.getState()).thenReturn(signState);
        when(signBlock.getWorld()).thenReturn(world);
        when(signBlock.getX()).thenReturn(p0.x());
        when(signBlock.getY()).thenReturn(p0.y());
        when(signBlock.getZ()).thenReturn(p0.z());
        when(signState.getLines()).thenReturn(new String[] {"", "", "", ""});
        blocks.put(p0, signBlock);

        metroService.createOrAttachPlatform(
                creator, p0, Direction.SOUTH, lineName, 0, Direction.EAST, PlatformBound.BOTH, "Central");
    }

    private static MessageService createMessages() {
        CatalogLoader loader = new CatalogLoader(
                new File("unused"), path -> MetroPanelControllerTest.class.getClassLoader().getResourceAsStream(path));
        LocaleCatalog catalog = LocaleCatalog.of(loader.loadJarDefaults(new ArrayList<LocalizedMessage>()));
        Logger logger = Logger.getLogger("panel-controller-test");
        logger.setUseParentHandlers(false);
        return new MessageService(catalog, "en_us", new LocaleResolver(), logger);
    }

    private static MetroStorage noopStorage() {
        return new MetroStorage() {
            @Override
            public String backendName() {
                return "sqlite";
            }

            @Override
            public StorageSnapshot loadAll() {
                return StorageSnapshot.empty();
            }

            @Override
            public void apply(List<StorageOp> ops) {
            }

            @Override
            public Map<String, String> diagnostics() {
                return Collections.emptyMap();
            }

            @Override
            public void close() {
            }
        };
    }

    private static final class RecordingBackend implements MetroGuiBackend {
        PanelViewModel.LineBrowserView lastBrowser;
        PanelViewModel.LineDetailView lastDetail;
        PanelViewModel.TransferCreatorView lastTransferCreator;
        PanelViewModel.SettingsView lastSettings;
        final AtomicInteger closeAllCalls = new AtomicInteger(0);
        final AtomicInteger unregisterCalls = new AtomicInteger(0);

        void reset() {
            lastBrowser = null;
            lastDetail = null;
            lastTransferCreator = null;
            lastSettings = null;
        }

        @Override
        public String backendId() {
            return "recording";
        }

        @Override
        public boolean isDialogBased() {
            return true;
        }

        @Override
        public void registerListeners(Plugin plugin, PanelActionDispatcher dispatcher) {
        }

        @Override
        public void unregisterListeners() {
            unregisterCalls.incrementAndGet();
        }

        @Override
        public void openLineBrowser(Player player, PanelViewModel.LineBrowserView view, PanelActionDispatcher d) {
            this.lastBrowser = view;
        }

        @Override
        public void openLineDetail(Player player, PanelViewModel.LineDetailView view, PanelActionDispatcher d) {
            this.lastDetail = view;
        }

        @Override
        public void openStations(Player player, PanelViewModel.StationsView view, PanelActionDispatcher d) {
        }

        @Override
        public void openManagers(Player player, PanelViewModel.ManagersView view, PanelActionDispatcher d) {
        }

        @Override
        public void openTransferCreator(Player player, PanelViewModel.TransferCreatorView view, PanelActionDispatcher d) {
            this.lastTransferCreator = view;
        }

        @Override
        public void openConfirmRemove(Player player, PanelViewModel.ConfirmRemoveView view, PanelActionDispatcher d) {
        }

        @Override
        public void openSettings(Player player, PanelViewModel.SettingsView view, PanelActionDispatcher d) {
            this.lastSettings = view;
        }

        @Override
        public void close(Player player) {
        }

        @Override
        public void closeAll() {
            closeAllCalls.incrementAndGet();
        }
    }

    private static final class TestPlayer {
        final Player player;
        final Set<String> granted;
        final List<String> sent = new ArrayList<String>();

        TestPlayer(String name, UUID uuid, String... perms) {
            this.granted = new HashSet<String>(Arrays.asList(perms));
            this.player = mock(Player.class);
            when(player.getName()).thenReturn(name);
            when(player.getUniqueId()).thenReturn(uuid);
            when(player.getLocale()).thenReturn("en_us");
            when(player.hasPermission(anyString())).thenAnswer(inv -> granted.contains(inv.getArgument(0)));
            when(player.isPermissionSet(anyString())).thenAnswer(inv -> granted.contains(inv.getArgument(0)));
            org.mockito.Mockito.doAnswer(inv -> {
                sent.add(inv.getArgument(0));
                return null;
            }).when(player).sendMessage(anyString());
        }

        void clear() {
            sent.clear();
        }

        String joinedPlain() {
            StringBuilder sb = new StringBuilder();
            for (String s : sent) {
                sb.append(ChatColor.stripColor(s)).append('\n');
            }
            return sb.toString();
        }
    }

    private static final class StubPlayers implements CommandContext.PlayerLookup {
        private final Map<String, CommandContext.ResolvedPlayer> offline =
                new LinkedHashMap<String, CommandContext.ResolvedPlayer>();
        private final Map<UUID, String> names = new HashMap<UUID, String>();

        void addKnownOffline(UUID uuid, String name) {
            offline.put(name.toLowerCase(), new CommandContext.ResolvedPlayer(uuid, name));
            names.put(uuid, name);
        }

        @Override
        public CommandContext.ResolvedPlayer findOnline(String name) {
            return null;
        }

        @Override
        public CommandContext.ResolvedPlayer findKnownOffline(String name) {
            return name == null ? null : offline.get(name.toLowerCase());
        }

        @Override
        public String nameForUuid(UUID uuid) {
            return names.containsKey(uuid) ? names.get(uuid) : (uuid == null ? null : uuid.toString());
        }

        @Override
        public List<String> onlinePlayerNames() {
            return Collections.emptyList();
        }
    }
}
