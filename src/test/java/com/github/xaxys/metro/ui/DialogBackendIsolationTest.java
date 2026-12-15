package com.github.xaxys.metro.ui;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import java.io.ByteArrayInputStream;
import java.io.DataInputStream;
import java.io.File;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;
import java.util.logging.Logger;

import org.bukkit.ChatColor;
import org.bukkit.entity.Player;
import org.bukkit.inventory.Inventory;
import org.bukkit.inventory.InventoryHolder;
import org.bukkit.inventory.ItemStack;
import org.bukkit.plugin.Plugin;
import org.junit.jupiter.api.Test;

import com.github.xaxys.metro.command.CommandContext;
import com.github.xaxys.metro.command.PermissionService;
import com.github.xaxys.metro.compat.BlockCompat;
import com.github.xaxys.metro.compat.LegacySignAccess;
import com.github.xaxys.metro.compat.reflect.ReflectException;
import com.github.xaxys.metro.compat.reflect.SelectionContext;
import com.github.xaxys.metro.compat.reflect.SemanticVersion;
import com.github.xaxys.metro.compat.reflect.VersionedDispatcher;
import com.github.xaxys.metro.config.GuiConfig;
import com.github.xaxys.metro.config.MetroConfig;
import com.github.xaxys.metro.i18n.CatalogLoader;
import com.github.xaxys.metro.i18n.LocaleCatalog;
import com.github.xaxys.metro.i18n.LocaleResolver;
import com.github.xaxys.metro.i18n.LocalizedMessage;
import com.github.xaxys.metro.i18n.MessageService;
import com.github.xaxys.metro.model.LineMode;
import com.github.xaxys.metro.model.MetroLine;
import com.github.xaxys.metro.model.MetroStation;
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
import com.github.xaxys.metro.ui.chest.MetroInventoryHolder;
import com.github.xaxys.metro.ui.dialog.DialogSessionStore;
import com.github.xaxys.metro.ui.dialog.PaperDialogBackend;

class DialogBackendIsolationTest {

    @Test
    void sessionNonceValidationRejectsForgedStaleAndCrossPlayerPackets() {
        UUID aliceId = UUID.fromString("00000000-0000-0000-0000-0000000000a1");
        UUID bobId = UUID.fromString("00000000-0000-0000-0000-0000000000b2");
        Player alice = mock(Player.class);
        when(alice.getUniqueId()).thenReturn(aliceId);

        DialogSessionStore store = new DialogSessionStore();
        PanelAction closeAction = PanelAction.close();
        PanelAction browserAction = PanelAction.openBrowser(true, 0);

        DialogSessionStore.SessionBuilder sb1 = store.beginSession(alice);
        String key1 = sb1.bindKeyValue(browserAction);
        String fullId1 = sb1.bindNamespacedId(closeAction);
        DialogSessionStore.Session session1 = sb1.build();
        store.activate(session1);

        assertEquals(16, session1.nonce().length());
        assertTrue(session1.nonce().matches("[0-9a-f]{16}"));
        assertTrue(key1.startsWith("ui/" + session1.nonce() + "/"));
        assertTrue(fullId1.startsWith("metro:ui/" + session1.nonce() + "/"));

        // Valid lookup succeeds
        assertSame(browserAction, store.resolveAction(aliceId, "metro", key1));

        // Wrong namespace, forged nonce, unknown token, cross-player replay all rejected
        assertNull(store.resolveAction(aliceId, "minecraft", key1));
        assertNull(store.resolveAction(aliceId, "metro", "ui/0000000000000000/b0"));
        assertNull(store.resolveAction(aliceId, "metro", "ui/" + session1.nonce() + "/b99"));
        assertNull(store.resolveAction(bobId, "metro", key1));
        assertNull(store.resolveAction(aliceId, "metro", "malformed"));

        // Opening a second screen rotates the nonce and invalidates session1 immediately!
        DialogSessionStore.SessionBuilder sb2 = store.beginSession(alice);
        String key2 = sb2.bindKeyValue(closeAction);
        DialogSessionStore.Session session2 = sb2.build();
        store.activate(session2);

        assertNotEquals(session1.nonce(), session2.nonce());
        assertNull(store.resolveAction(aliceId, "metro", key1), "Stale nonce must be rejected after rotation");
        assertSame(closeAction, store.resolveAction(aliceId, "metro", key2));

        // Clear invalidates active session
        store.clear(aliceId);
        assertFalse(store.hasSession(aliceId));
        assertNull(store.resolveAction(aliceId, "metro", key2));

        // One-shot consumeAction: forged packets do not disturb session, valid consume succeeds ONCE,
        // and immediate replay with the identical nonce+token is rejected.
        DialogSessionStore.SessionBuilder sb3 = store.beginSession(alice);
        String key3 = sb3.bindKeyValue(browserAction);
        DialogSessionStore.Session session3 = sb3.build();
        store.activate(session3);

        assertNull(store.consumeAction(aliceId, "metro", "ui/0000000000000000/b0"));
        assertNull(store.consumeAction(aliceId, "metro", "ui/" + session3.nonce() + "/b99"));
        assertNull(store.consumeAction(bobId, "metro", key3));
        assertTrue(store.hasSession(aliceId), "Forged packet must not invalidate active session");

        assertSame(browserAction, store.consumeAction(aliceId, "metro", key3));
        assertFalse(store.hasSession(aliceId), "Valid consumeAction must atomically consume the session");
        assertNull(store.consumeAction(aliceId, "metro", key3), "Immediate replay of consumed nonce must fail");
    }

    @Test
    void dispatcherSelectsChestFallbackAcrossLegacyAndForcedChestModes() {
        MessageService messages = createMessages();
        ChestGuiBackend chest = new ChestGuiBackend(
                messages,
                (h, s, t) -> mock(Inventory.class),
                (m, n, l) -> new ItemStack(m, 1));

        // Mode CHEST always binds directly to chest-gui even on 1.21.8
        VersionedDispatcher<MetroGuiBackend> chestMode = MetroGuiBackend.createDispatcher(
                GuiConfig.Mode.CHEST, chest, messages);
        assertSame(chest, chestMode.require(SelectionContext.of(SemanticVersion.of(1, 21, 8), Collections.emptyMap())));
        assertEquals(MetroGuiBackend.ID_CHEST_GUI, chestMode.bindingStatus());

        // Mode AUTO on 1.11.2, 1.12.2, 1.21.5 skips dialog candidates and binds to chest-gui
        for (SemanticVersion version : new SemanticVersion[] {
                SemanticVersion.of(1, 11, 2), SemanticVersion.of(1, 12, 2), SemanticVersion.of(1, 21, 5)}) {
            VersionedDispatcher<MetroGuiBackend> autoMode = MetroGuiBackend.createDispatcher(
                    GuiConfig.Mode.AUTO, chest, messages);
            assertSame(chest, autoMode.require(SelectionContext.of(version, Collections.emptyMap())));
            assertEquals(MetroGuiBackend.ID_CHEST_GUI, autoMode.bindingStatus());
        }

        // Mode DIALOG falls back cleanly to chest-gui when native dialog API classes are absent
        VersionedDispatcher<MetroGuiBackend> dialogMode = MetroGuiBackend.createDispatcher(
                GuiConfig.Mode.DIALOG, chest, messages);
        assertSame(chest, dialogMode.require(SelectionContext.of(SemanticVersion.of(1, 21, 8), Collections.emptyMap())));
        assertEquals(MetroGuiBackend.ID_CHEST_GUI, dialogMode.bindingStatus());

        // PaperDialogBackend probe returns false on Spigot 1.13.2 test classpath (zero LinkageError)
        assertFalse(PaperDialogBackend.isSupported());
        assertNull(PaperDialogBackend.tryCreate(messages));
        assertFalse(MetroGuiBackend.hasSpigotDialogApi());
    }

    @Test
    void runtimeLinkageErrorInDialogBackendGracefullyFallsBackToChestGui() throws Exception {
        MessageService messages = createMessages();
        MetroRegistry registry = new MetroRegistry();
        PersistenceExecutor persistence = new PersistenceExecutor(noopStorage(), StorageLogger.NOOP);
        try {
            WorldLookup worlds = id -> null;
            SignRenderer renderer = new SignRenderer(
                    registry, worlds, new LegacySignAccess(), BlockCompat.createDefault(),
                    MetroConfig::defaults, AuditGateway.NOOP);
            MetroService service = new MetroService(
                    registry, persistence, renderer, messages,
                    new LegacySignAccess(), BlockCompat.createDefault(), worlds, MetroConfig::defaults);

            AtomicInteger chestOpens = new AtomicInteger(0);
            ChestGuiBackend chest = new ChestGuiBackend(
                    messages,
                    (h, s, t) -> mock(Inventory.class),
                    (m, n, l) -> new ItemStack(m, 1));

            MetroGuiBackend brokenDialog = new MetroGuiBackend() {
                @Override
                public String backendId() {
                    return ID_SPIGOT_DIALOG;
                }

                @Override
                public boolean isDialogBased() {
                    return true;
                }

                @Override
                public void registerListeners(Plugin plugin, PanelActionDispatcher dispatcher) {
                }

                @Override
                public void openLineBrowser(Player p, PanelViewModel.LineBrowserView v, PanelActionDispatcher d) {
                    throw new NoSuchMethodError("simulated 1.21.6 dialog mismatch");
                }

                @Override
                public void openLineDetail(Player p, PanelViewModel.LineDetailView v, PanelActionDispatcher d) {
                    throw new NoSuchMethodError("simulated 1.21.6 dialog mismatch");
                }

                @Override
                public void openStations(Player p, PanelViewModel.StationsView v, PanelActionDispatcher d) {
                    throw new NoSuchMethodError("simulated 1.21.6 dialog mismatch");
                }

                @Override
                public void openManagers(Player p, PanelViewModel.ManagersView v, PanelActionDispatcher d) {
                    throw new NoSuchMethodError("simulated 1.21.6 dialog mismatch");
                }

                @Override
                public void openTransferCreator(Player p, PanelViewModel.TransferCreatorView v, PanelActionDispatcher d) {
                    throw new NoSuchMethodError("simulated 1.21.6 dialog mismatch");
                }

                @Override
                public void openConfirmRemove(Player p, PanelViewModel.ConfirmRemoveView v, PanelActionDispatcher d) {
                    throw new NoSuchMethodError("simulated 1.21.6 dialog mismatch");
                }

                @Override
                public void openSettings(Player p, PanelViewModel.SettingsView v, PanelActionDispatcher d) {
                    throw new NoSuchMethodError("simulated 1.21.6 dialog mismatch");
                }

                @Override
                public void close(Player p) {
                }

                @Override
                public void closeAll() {
                }
            };

            VersionedDispatcher<MetroGuiBackend> dispatcher = VersionedDispatcher
                    .<MetroGuiBackend>builder(MetroGuiBackend.DISPATCHER_NAME)
                    .candidate(MetroGuiBackend.ID_SPIGOT_DIALOG)
                    .factory(() -> brokenDialog)
                    .add()
                    .fallback(MetroGuiBackend.ID_CHEST_GUI, () -> chest)
                    .build();

            MetroPanelController controller = new MetroPanelController(
                    registry,
                    service,
                    service.permissionService(),
                    messages,
                    MetroConfig::defaults,
                    CommandContext.PlayerLookup.EMPTY,
                    SelectionContext.of(SemanticVersion.of(1, 21, 6), Collections.emptyMap()),
                    chest,
                    dispatcher,
                    null,
                    null);

            assertEquals(MetroGuiBackend.ID_SPIGOT_DIALOG, controller.activeBackendId());

            Player admin = mock(Player.class);
            when(admin.getUniqueId()).thenReturn(UUID.randomUUID());
            when(admin.getName()).thenReturn("Admin");
            when(admin.getLocale()).thenReturn("en_us");
            when(admin.hasPermission(anyString())).thenReturn(true);
            when(admin.openInventory(any(Inventory.class))).thenAnswer(inv -> {
                chestOpens.incrementAndGet();
                return null;
            });

            // Opening browser catches NoSuchMethodError, falls back permanently to chest-gui, and opens chest!
            controller.openLineBrowser(admin, true);
            assertEquals(1, chestOpens.get());
            assertEquals(MetroGuiBackend.ID_CHEST_GUI, controller.activeBackendId());
            assertEquals(MetroGuiBackend.ID_CHEST_GUI, dispatcher.bindingStatus());
            verify(admin).openInventory(any(Inventory.class));
        } finally {
            persistence.shutdownAndClose(5000L);
        }
    }

    @Test
    void reflectExceptionPermanentlyDemotesDialogBackendUnregistersAndRepaginatesForChestGui() throws Exception {
        MessageService messages = createMessages();
        MetroRegistry registry = new MetroRegistry();
        PersistenceExecutor persistence = new PersistenceExecutor(noopStorage(), StorageLogger.NOOP);
        try {
            // Seed 20 lines (exceeds Dialog browserPageSize=12, fits in Chest browserPageSize=45),
            // plus 15 stations and 14 managers on Line00 (exceeding Dialog 10, fitting in Chest 45/18).
            UUID ownerId = UUID.randomUUID();
            Set<UUID> managers = new LinkedHashSet<UUID>();
            for (int m = 0; m < 14; m++) {
                managers.add(UUID.randomUUID());
            }
            List<MetroLine> seededLines = new ArrayList<MetroLine>();
            List<MetroStation> seededStations = new ArrayList<MetroStation>();
            UUID line0Id = null;
            for (int i = 0; i < 20; i++) {
                UUID id = UUID.randomUUID();
                if (i == 0) {
                    line0Id = id;
                }
                MetroLine line = new MetroLine(
                        id,
                        String.format("Line%02d", i),
                        LineMode.NORMAL,
                        0.4,
                        ownerId,
                        i == 0 ? managers : Collections.<UUID>emptySet(),
                        null);
                seededLines.add(line);
                if (i == 0) {
                    for (int s = 0; s < 15; s++) {
                        seededStations.add(new MetroStation(UUID.randomUUID(), id, s, "Station" + s));
                    }
                }
            }
            registry.replaceAll(
                    seededLines,
                    seededStations,
                    Collections.emptyList(),
                    Collections.emptyList());

            WorldLookup worlds = id -> null;
            SignRenderer renderer = new SignRenderer(
                    registry, worlds, new LegacySignAccess(), BlockCompat.createDefault(),
                    MetroConfig::defaults, AuditGateway.NOOP);
            MetroService service = new MetroService(
                    registry, persistence, renderer, messages,
                    new LegacySignAccess(), BlockCompat.createDefault(), worlds, MetroConfig::defaults);

            AtomicReference<MetroInventoryHolder> lastHolder = new AtomicReference<MetroInventoryHolder>();
            AtomicInteger chestOpens = new AtomicInteger(0);
            ChestGuiBackend chest = new ChestGuiBackend(
                    messages,
                    (InventoryHolder holder, int size, String title) -> {
                        if (holder instanceof MetroInventoryHolder) {
                            lastHolder.set((MetroInventoryHolder) holder);
                        }
                        Inventory inv = mock(Inventory.class);
                        when(inv.getHolder()).thenReturn(holder);
                        return inv;
                    },
                    (m, n, l) -> new ItemStack(m, 1));

            // 1. Browser fallback on ReflectException: demotes permanently, unregisters listeners,
            //    and renders ALL 20 lines on a single 45-slot Chest page (not truncated to 12).
            AtomicInteger browserOpenAttempts = new AtomicInteger(0);
            AtomicInteger browserUnregisters = new AtomicInteger(0);
            AtomicInteger browserCloses = new AtomicInteger(0);
            MetroGuiBackend failingPaperBrowser = new FailingDialogBackend(
                    MetroGuiBackend.ID_PAPER_DIALOG,
                    12,
                    10,
                    10,
                    browserOpenAttempts,
                    browserCloses,
                    browserUnregisters);

            VersionedDispatcher<MetroGuiBackend> browserDispatcher = VersionedDispatcher
                    .<MetroGuiBackend>builder(MetroGuiBackend.DISPATCHER_NAME)
                    .candidate(MetroGuiBackend.ID_PAPER_DIALOG)
                    .factory(() -> failingPaperBrowser)
                    .add()
                    .fallback(MetroGuiBackend.ID_CHEST_GUI, () -> chest)
                    .build();

            MetroPanelController browserController = new MetroPanelController(
                    registry,
                    service,
                    service.permissionService(),
                    messages,
                    MetroConfig::defaults,
                    CommandContext.PlayerLookup.EMPTY,
                    SelectionContext.of(SemanticVersion.of(1, 21, 7), Collections.emptyMap()),
                    chest,
                    browserDispatcher,
                    null,
                    null);

            Player admin = mock(Player.class);
            when(admin.getUniqueId()).thenReturn(UUID.randomUUID());
            when(admin.getName()).thenReturn("Admin");
            when(admin.getLocale()).thenReturn("en_us");
            when(admin.hasPermission(anyString())).thenReturn(true);
            when(admin.openInventory(any(Inventory.class))).thenAnswer(inv -> {
                chestOpens.incrementAndGet();
                return null;
            });

            assertEquals(MetroGuiBackend.ID_PAPER_DIALOG, browserController.activeBackendId());
            browserController.openLineBrowser(admin, false, 0);

            assertEquals(1, browserOpenAttempts.get());
            assertEquals(1, browserCloses.get(), "Failed dialog backend must close active sessions");
            assertEquals(1, browserUnregisters.get(), "Failed dialog backend must unregister its listeners");
            assertEquals(MetroGuiBackend.ID_CHEST_GUI, browserController.activeBackendId());
            assertEquals(1, chestOpens.get());
            assertNotNull(lastHolder.get());
            // All 20 lines must be bound to slots 0..19 (full 45-slot Chest page, NOT 12-item Dialog slice!)
            for (int slot = 0; slot < 20; slot++) {
                PanelAction a = lastHolder.get().actionAt(slot);
                assertNotNull(a, "Expected line button at Chest slot " + slot);
                assertEquals(PanelAction.Type.OPEN_DETAIL, a.type());
            }
            assertNull(lastHolder.get().actionAt(ChestGuiBackend.SLOT_NAV_NEXT),
                    "20 lines fit on 1 Chest page; next-page button must not appear");

            // Subsequent open goes straight to chestBackend without re-invoking broken Dialog backend!
            browserController.openLineBrowser(admin, false, 0);
            assertEquals(1, browserOpenAttempts.get(), "Broken PaperDialogBackend must stay permanently demoted");
            assertEquals(2, chestOpens.get());

            // 2. Stations & Managers fallback re-pagination: verify 15 stations and 14 managers
            //    each fit on 1 Chest page (45 / 18) instead of Dialog's 10-item page size.
            AtomicInteger stationsAttempts = new AtomicInteger(0);
            MetroGuiBackend failingStations = new FailingDialogBackend(
                    MetroGuiBackend.ID_PAPER_DIALOG, 12, 10, 10,
                    stationsAttempts, new AtomicInteger(0), new AtomicInteger(0));
            MetroPanelController stationsController = new MetroPanelController(
                    registry, service, service.permissionService(), messages,
                    MetroConfig::defaults, CommandContext.PlayerLookup.EMPTY,
                    SelectionContext.of(SemanticVersion.of(1, 21, 7), Collections.emptyMap()),
                    chest,
                    VersionedDispatcher.<MetroGuiBackend>builder(MetroGuiBackend.DISPATCHER_NAME)
                            .candidate(MetroGuiBackend.ID_PAPER_DIALOG)
                            .factory(() -> failingStations)
                            .add()
                            .fallback(MetroGuiBackend.ID_CHEST_GUI, () -> chest)
                            .build(),
                    null, null);

            lastHolder.set(null);
            stationsController.openStations(admin, line0Id, 0, false, 0);
            assertEquals(MetroGuiBackend.ID_CHEST_GUI, stationsController.activeBackendId());
            assertNull(lastHolder.get().actionAt(ChestGuiBackend.SLOT_NAV_NEXT),
                    "15 stations fit on 1 Chest page (pageSize=45); must not be sliced to Dialog pageSize=10");

            AtomicInteger managersAttempts = new AtomicInteger(0);
            MetroGuiBackend failingManagers = new FailingDialogBackend(
                    MetroGuiBackend.ID_PAPER_DIALOG, 12, 10, 10,
                    managersAttempts, new AtomicInteger(0), new AtomicInteger(0));
            MetroPanelController managersController = new MetroPanelController(
                    registry, service, service.permissionService(), messages,
                    MetroConfig::defaults, CommandContext.PlayerLookup.EMPTY,
                    SelectionContext.of(SemanticVersion.of(1, 21, 7), Collections.emptyMap()),
                    chest,
                    VersionedDispatcher.<MetroGuiBackend>builder(MetroGuiBackend.DISPATCHER_NAME)
                            .candidate(MetroGuiBackend.ID_PAPER_DIALOG)
                            .factory(() -> failingManagers)
                            .add()
                            .fallback(MetroGuiBackend.ID_CHEST_GUI, () -> chest)
                            .build(),
                    null, null);

            lastHolder.set(null);
            managersController.openManagers(admin, line0Id, 0, false, 0);
            assertEquals(MetroGuiBackend.ID_CHEST_GUI, managersController.activeBackendId());
            for (int slot = 0; slot < 14; slot++) {
                PanelAction a = lastHolder.get().actionAt(slot);
                assertNotNull(a, "Expected manager button at Chest slot " + slot);
                assertEquals(PanelAction.Type.REMOVE_MANAGER, a.type());
            }
            assertNull(lastHolder.get().actionAt(ChestGuiBackend.SLOT_NAV_NEXT),
                    "14 managers fit on 1 Chest page (pageSize=18); must not be sliced to Dialog pageSize=10");
        } finally {
            persistence.shutdownAndClose(5000L);
        }
    }

    private static final class FailingDialogBackend implements MetroGuiBackend {
        private final String id;
        private final int browserSize;
        private final int stationsSize;
        private final int managersSize;
        private final AtomicInteger openAttempts;
        private final AtomicInteger closeAllCalls;
        private final AtomicInteger unregisterCalls;

        FailingDialogBackend(
                String id,
                int browserSize,
                int stationsSize,
                int managersSize,
                AtomicInteger openAttempts,
                AtomicInteger closeAllCalls,
                AtomicInteger unregisterCalls) {
            this.id = id;
            this.browserSize = browserSize;
            this.stationsSize = stationsSize;
            this.managersSize = managersSize;
            this.openAttempts = openAttempts;
            this.closeAllCalls = closeAllCalls;
            this.unregisterCalls = unregisterCalls;
        }

        @Override
        public String backendId() {
            return id;
        }

        @Override
        public boolean isDialogBased() {
            return true;
        }

        @Override
        public int browserPageSize() {
            return browserSize;
        }

        @Override
        public int stationsPageSize() {
            return stationsSize;
        }

        @Override
        public int managersPageSize() {
            return managersSize;
        }

        @Override
        public void registerListeners(Plugin plugin, PanelActionDispatcher dispatcher) {
        }

        @Override
        public void unregisterListeners() {
            unregisterCalls.incrementAndGet();
        }

        @Override
        public void openLineBrowser(Player p, PanelViewModel.LineBrowserView v, PanelActionDispatcher d) {
            openAttempts.incrementAndGet();
            throw new ReflectException("ui.paper.show-dialog", new RuntimeException("simulated reflection failure"));
        }

        @Override
        public void openLineDetail(Player p, PanelViewModel.LineDetailView v, PanelActionDispatcher d) {
            openAttempts.incrementAndGet();
            throw new ReflectException("ui.paper.show-dialog", new RuntimeException("simulated reflection failure"));
        }

        @Override
        public void openStations(Player p, PanelViewModel.StationsView v, PanelActionDispatcher d) {
            openAttempts.incrementAndGet();
            throw new ReflectException("ui.paper.show-dialog", new RuntimeException("simulated reflection failure"));
        }

        @Override
        public void openManagers(Player p, PanelViewModel.ManagersView v, PanelActionDispatcher d) {
            openAttempts.incrementAndGet();
            throw new ReflectException("ui.paper.show-dialog", new RuntimeException("simulated reflection failure"));
        }

        @Override
        public void openTransferCreator(Player p, PanelViewModel.TransferCreatorView v, PanelActionDispatcher d) {
            openAttempts.incrementAndGet();
            throw new ReflectException("ui.paper.show-dialog", new RuntimeException("simulated reflection failure"));
        }

        @Override
        public void openConfirmRemove(Player p, PanelViewModel.ConfirmRemoveView v, PanelActionDispatcher d) {
            openAttempts.incrementAndGet();
            throw new ReflectException("ui.paper.show-dialog", new RuntimeException("simulated reflection failure"));
        }

        @Override
        public void openSettings(Player p, PanelViewModel.SettingsView v, PanelActionDispatcher d) {
            openAttempts.incrementAndGet();
            throw new ReflectException("ui.paper.show-dialog", new RuntimeException("simulated reflection failure"));
        }

        @Override
        public void close(Player p) {
        }

        @Override
        public void closeAll() {
            closeAllCalls.incrementAndGet();
        }
    }

    @Test
    void dialogLayoutGeometryAndCatalogLinesFitAlignedColumnInBothLocales() {
        // 2-column button grid (160 + 8 gap + 160 = 328) aligns cleanly with inputs and body width.
        assertEquals(PaperDialogBackend.BUTTON_WIDTH_GRID * 2 + 8, PaperDialogBackend.INPUT_WIDTH);
        assertEquals(PaperDialogBackend.BUTTON_WIDTH_GRID, PaperDialogBackend.BUTTON_WIDTH_EXIT);
        assertTrue(PaperDialogBackend.BODY_WIDTH >= PaperDialogBackend.INPUT_WIDTH);
        assertTrue(PaperDialogBackend.BODY_WIDTH <= 360);

        MessageService messages = createMessages();
        int maxButtonTextPx = PaperDialogBackend.BUTTON_WIDTH_GRID - 8;
        int maxInputLabelPx = PaperDialogBackend.INPUT_WIDTH;
        int maxBodyLinePx = PaperDialogBackend.BODY_WIDTH;

        for (String locale : new String[] {"en_us", "zh_cn"}) {
            String roleOwn = messages.format(locale, "command.list.tag-own");
            String modeNormal = messages.format(locale, "common.mode.normal");
            String fareSource = messages.format(locale, "command.fare.source-default");
            String boundForward = messages.format(locale, "common.bound.forward");

            // 1. Detail card renders as 4 concise lines, none overflowing BODY_WIDTH
            List<String> detailLines = messages.lines(
                    locale,
                    "ui.dialog.detail-body",
                    "CentralLine",
                    roleOwn,
                    modeNormal,
                    Double.valueOf(0.40),
                    "5.0",
                    fareSource,
                    "AlexBuilder",
                    Integer.valueOf(12),
                    Integer.valueOf(24),
                    Integer.valueOf(4),
                    Integer.valueOf(3));
            assertEquals(4, detailLines.size(), locale + " detail-body must be 4 lines");
            for (String line : detailLines) {
                assertTrue(estimatePixelWidth(line) <= maxBodyLinePx,
                        locale + " detail-body line too wide (" + estimatePixelWidth(line) + "px): " + line);
            }

            // 2. Confirm-remove body renders as 2 concise lines within BODY_WIDTH
            List<String> confirmLines = messages.lines(
                    locale,
                    "ui.dialog.confirm-remove-body",
                    "CentralLine",
                    Integer.valueOf(12),
                    Integer.valueOf(24),
                    Integer.valueOf(4));
            assertEquals(2, confirmLines.size(), locale + " confirm-remove-body must be 2 lines");
            for (String line : confirmLines) {
                assertTrue(estimatePixelWidth(line) <= maxBodyLinePx,
                        locale + " confirm-remove-body line too wide (" + estimatePixelWidth(line) + "px): " + line);
            }

            // 2b. Transfer-creator body renders as 2 concise lines within BODY_WIDTH
            List<String> transferLines = messages.lines(
                    locale,
                    "ui.dialog.transfer-creator-body",
                    "AlexBuilder",
                    Integer.valueOf(3));
            assertEquals(2, transferLines.size(), locale + " transfer-creator-body must be 2 lines");
            for (String line : transferLines) {
                assertTrue(estimatePixelWidth(line) <= maxBodyLinePx,
                        locale + " transfer-creator-body line too wide (" + estimatePixelWidth(line) + "px): " + line);
            }

            // 3. Browser subtitles, managers header, and 1-platform station entry fit on 1 line
            String platformInline = messages.format(
                    locale, "ui.button.station-platform-inline", Integer.valueOf(1), boundForward, "E", "EastGate");
            String[] singleBodyLines = {
                messages.format(locale, "ui.dialog.browser-subtitle-manageable", Integer.valueOf(12)),
                messages.format(locale, "ui.dialog.browser-subtitle-all", Integer.valueOf(12)),
                messages.format(locale, "ui.dialog.managers-header", Integer.valueOf(3)),
                messages.format(locale, "ui.dialog.stations-entry", Integer.valueOf(1), "WestGate", platformInline)
            };
            for (String line : singleBodyLines) {
                assertFalse(line.contains("\n"), locale + " expected single line: " + line);
                assertTrue(estimatePixelWidth(line) <= maxBodyLinePx,
                        locale + " body line too wide (" + estimatePixelWidth(line) + "px): " + line);
            }

            // 4. All dialog input labels fit comfortably above/inside INPUT_WIDTH
            String[] inputKeys = {
                "ui.dialog.input-mode",
                "ui.dialog.input-speed",
                "ui.dialog.input-fare",
                "ui.dialog.input-manager",
                "ui.dialog.input-new-creator",
                "ui.dialog.input-new-creator-admin"
            };
            for (String key : inputKeys) {
                String label = messages.format(locale, key);
                assertTrue(estimatePixelWidth(label) <= maxInputLabelPx,
                        locale + " input label too wide for " + key + ": " + label);
            }

            // 5. All static grid button labels fit cleanly inside BUTTON_WIDTH_GRID
            String[] buttonTexts = {
                messages.format(locale, "ui.dialog.browser-line-button", "Central", roleOwn, Integer.valueOf(8)),
                messages.format(locale, "ui.dialog.apply-settings"),
                messages.format(locale, "ui.dialog.add-manager"),
                messages.format(locale, "ui.dialog.remove-manager-button", "AlexBuilder"),
                messages.format(locale, "ui.button.filter-to-all"),
                messages.format(locale, "ui.button.filter-to-manageable"),
                messages.format(locale, "ui.button.prev-page"),
                messages.format(locale, "ui.button.next-page"),
                messages.format(locale, "ui.button.back"),
                messages.format(locale, "ui.button.close"),
                messages.format(locale, "ui.button.refresh-browser"),
                messages.format(locale, "ui.button.refresh-signs-name"),
                messages.format(locale, "ui.button.stations-name", Integer.valueOf(12)),
                messages.format(locale, "ui.button.managers-name", Integer.valueOf(3)),
                messages.format(locale, "ui.button.remove-line-name"),
                messages.format(locale, "ui.button.confirm-yes-name"),
                messages.format(locale, "ui.button.confirm-no-name"),
                messages.format(locale, "ui.button.settings-name"),
                messages.format(locale, "ui.button.transfer-creator-name"),
                messages.format(locale, "ui.dialog.transfer-creator-submit"),
                messages.format(locale, "ui.dialog.transfer-creator-server"),
                messages.format(locale, "ui.dialog.transfer-creator-pick", "AlexBuilder"),
                messages.format(locale, "ui.settings.save"),
                messages.format(locale, "ui.settings.tab-active-format", messages.format(locale, "ui.settings.tab-fare")),
                messages.format(locale, "ui.settings.tab-active-format", messages.format(locale, "ui.settings.tab-cart")),
                messages.format(locale, "ui.settings.tab-active-format", messages.format(locale, "ui.settings.tab-psd"))
            };
            for (String btn : buttonTexts) {
                assertTrue(estimatePixelWidth(btn) <= maxButtonTextPx,
                        locale + " button label too wide (" + estimatePixelWidth(btn) + "px): " + btn);
            }
        }
    }

    private static int estimatePixelWidth(String formatted) {
        String plain = ChatColor.stripColor(formatted == null ? "" : formatted);
        int width = 0;
        for (int i = 0; i < plain.length(); i++) {
            char c = plain.charAt(i);
            if (c > 0x7F) {
                width += 9;
            } else if (c == ' ' || c == 'i' || c == 'l' || c == '.' || c == ',' || c == ':' || c == '|') {
                width += 4;
            } else {
                width += 6;
            }
        }
        return width;
    }

    @Test
    void corePluginAndControllerBytecodeContainsZeroDialogApiReferences() throws IOException {
        Path classesDir = resolveMainClassesDir();
        String[] checkedClasses = {
            "com/github/xaxys/metro/MetroPlugin",
            "com/github/xaxys/metro/ui/MetroPanelController",
            "com/github/xaxys/metro/ui/MetroGuiBackend",
            "com/github/xaxys/metro/ui/chest/ChestGuiBackend",
            "com/github/xaxys/metro/ui/dialog/DialogSessionStore",
            "com/github/xaxys/metro/ui/dialog/PaperDialogBackend",
            "com/github/xaxys/metro/ui/dialog/PaperDialogBackend$PaperHandles"
        };
        List<String> violations = new ArrayList<String>();
        for (String internal : checkedClasses) {
            Path classFile = classesDir.resolve(internal + ".class");
            assertTrue(Files.isRegularFile(classFile), "Missing compiled class: " + classFile);
            inspectForDialogRefs(internal, Files.readAllBytes(classFile), violations);
        }
        assertEquals(Collections.emptyList(), violations, "Unexpected direct dialog bytecode references");
    }

    private static Path resolveMainClassesDir() {
        String prop = System.getProperty("metro.mainClassesDir");
        if (prop != null && !prop.trim().isEmpty()) {
            return Paths.get(prop);
        }
        return Paths.get("build", "classes", "java", "main");
    }

    private static void inspectForDialogRefs(String owner, byte[] bytes, List<String> violations) throws IOException {
        DataInputStream in = new DataInputStream(new ByteArrayInputStream(bytes));
        assertEquals(0xCAFEBABE, in.readInt());
        in.readUnsignedShort();
        int major = in.readUnsignedShort();
        assertTrue(major <= 52, owner + " must stay Java 8 bytecode (major=" + major + ")");

        int cpCount = in.readUnsignedShort();
        int[] tags = new int[cpCount];
        String[] utf8 = new String[cpCount];
        int[] refA = new int[cpCount];
        int[] refB = new int[cpCount];

        for (int i = 1; i < cpCount; i++) {
            int tag = in.readUnsignedByte();
            tags[i] = tag;
            switch (tag) {
                case 1:
                    utf8[i] = in.readUTF();
                    break;
                case 3:
                case 4:
                    in.readInt();
                    break;
                case 5:
                case 6:
                    in.readLong();
                    i++;
                    break;
                case 7:
                case 8:
                case 16:
                case 19:
                case 20:
                    refA[i] = in.readUnsignedShort();
                    break;
                case 9:
                case 10:
                case 11:
                case 12:
                case 17:
                case 18:
                    refA[i] = in.readUnsignedShort();
                    refB[i] = in.readUnsignedShort();
                    break;
                case 15:
                    in.readUnsignedByte();
                    in.readUnsignedShort();
                    break;
                default:
                    throw new IOException("Unknown constant pool tag " + tag);
            }
        }
        for (int i = 1; i < cpCount; i++) {
            if (tags[i] == 7) {
                String cls = utf8[refA[i]];
                if (cls != null && (cls.startsWith("net/md_5/bungee/api/dialog/")
                        || cls.startsWith("io/papermc/paper/dialog/")
                        || cls.startsWith("io/papermc/paper/registry/data/dialog/")
                        || cls.equals("org/bukkit/event/player/PlayerCustomClickEvent")
                        || cls.equals("io/papermc/paper/event/player/PlayerCustomClickEvent"))) {
                    violations.add(owner + " links " + cls);
                }
            }
        }
    }

    private static MessageService createMessages() {
        CatalogLoader loader = new CatalogLoader(
                new File("unused"), path -> DialogBackendIsolationTest.class.getClassLoader().getResourceAsStream(path));
        LocaleCatalog catalog = LocaleCatalog.of(loader.loadJarDefaults(new ArrayList<LocalizedMessage>()));
        Logger logger = Logger.getLogger("dialog-isolation-test");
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
            public java.util.Map<String, String> diagnostics() {
                return Collections.emptyMap();
            }

            @Override
            public void close() {
            }
        };
    }
}
