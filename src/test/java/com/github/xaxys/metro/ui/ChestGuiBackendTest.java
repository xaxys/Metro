package com.github.xaxys.metro.ui;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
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
import java.util.concurrent.atomic.AtomicReference;
import java.util.logging.Logger;

import org.bukkit.ChatColor;
import org.bukkit.Material;
import org.bukkit.World;
import org.bukkit.block.Block;
import org.bukkit.block.BlockFace;
import org.bukkit.block.Sign;
import org.bukkit.block.data.type.WallSign;
import org.bukkit.entity.Player;
import org.bukkit.event.Event;
import org.bukkit.event.inventory.ClickType;
import org.bukkit.event.inventory.DragType;
import org.bukkit.event.inventory.InventoryAction;
import org.bukkit.event.inventory.InventoryClickEvent;
import org.bukkit.event.inventory.InventoryCloseEvent;
import org.bukkit.event.inventory.InventoryDragEvent;
import org.bukkit.event.inventory.InventoryType;
import org.bukkit.event.player.PlayerQuitEvent;
import org.bukkit.inventory.Inventory;
import org.bukkit.inventory.InventoryHolder;
import org.bukkit.inventory.InventoryView;
import org.bukkit.inventory.ItemStack;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import com.github.xaxys.metro.command.CommandContext;
import com.github.xaxys.metro.command.PermissionService;
import com.github.xaxys.metro.compat.BlockCompat;
import com.github.xaxys.metro.compat.LegacySignAccess;
import com.github.xaxys.metro.compat.SignAccess;
import com.github.xaxys.metro.compat.reflect.SelectionContext;
import com.github.xaxys.metro.compat.reflect.SemanticVersion;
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
import com.github.xaxys.metro.ui.chest.MetroInventoryHolder;

class ChestGuiBackendTest {

    private static final UUID WORLD_ID = UUID.fromString("00000000-0000-0000-0000-000000000707");
    private static final UUID ADMIN_ID = UUID.fromString("00000000-0000-0000-0000-000000000101");
    private static final UUID OWNER_ID = UUID.fromString("00000000-0000-0000-0000-000000000202");
    private static final UUID GUEST_ID = UUID.fromString("00000000-0000-0000-0000-000000000303");
    private static final UUID ONLINE_ID = UUID.fromString("00000000-0000-0000-0000-000000000404");

    private MetroRegistry registry;
    private PersistenceExecutor persistence;
    private MetroService metroService;
    private PermissionService permissions;
    private MessageService messages;
    private AtomicReference<MetroConfig> configRef;
    private FakePlayerLookup playerLookup;
    private ChestGuiBackend chestBackend;
    private MetroPanelController controller;
    private ChestGuiBackend.ChestGuiListener listener;
    private World world;
    private Map<BlockPos, Block> blocks;
    private Map<UUID, FakeInventory> openTopByPlayer;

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
                b = mockBlock(Material.AIR);
                blocks.put(p, b);
            }
            return b;
        });

        WorldLookup lookup = id -> WORLD_ID.equals(id) ? world : null;
        messages = createMessages();
        MetroConfig base = MetroConfig.defaults();
        FareConfig fare = new FareConfig(
                true, FareConfig.FareMode.FIXED, 5.0, Collections.<String, Double>emptyMap(),
                true, "EMERALD", 1, FareConfig.RevenueMode.CREATOR, true, 0.0, 100.0);
        configRef = new AtomicReference<MetroConfig>(new MetroConfig(
                base.debug(), base.locale(), base.storage(), base.cart(), base.sign(),
                base.disabledWorlds(), base.migration(), base.integration(), fare,
                base.psd(), base.creation(), new GuiConfig(true, GuiConfig.Mode.CHEST)));

        SignAccess signAccess = new LegacySignAccess();
        BlockCompat blockCompat = BlockCompat.createDefault();
        SignRenderer renderer = new SignRenderer(
                registry, lookup, signAccess, blockCompat, configRef::get, AuditGateway.NOOP);
        metroService = new MetroService(
                registry, persistence, renderer, messages, signAccess, blockCompat, lookup, configRef::get);
        permissions = metroService.permissionService();
        playerLookup = new FakePlayerLookup();

        openTopByPlayer = new HashMap<UUID, FakeInventory>();
        chestBackend = new ChestGuiBackend(
                messages,
                (holder, size, title) -> new FakeInventory(holder, size, title).mock,
                (mat, name, lore) -> new ItemStack(mat, 1));
        controller = new MetroPanelController(
                registry,
                metroService,
                permissions,
                messages,
                configRef::get,
                playerLookup,
                SelectionContext.of(SemanticVersion.of(1, 13, 2), Collections.<String, String>emptyMap()),
                chestBackend,
                null,
                null);
        listener = chestBackend.createOrGetListener(controller);
    }

    @AfterEach
    void tearDown() throws Exception {
        persistence.shutdownAndClose(5000L);
    }

    @Test
    void paginatesMoreThan45LinesAndTogglesManageableVsAllFilter() {
        TestPlayer admin = createPlayer("Admin", ADMIN_ID, PermissionService.ADMIN);
        TestPlayer owner = createPlayer("Owner", OWNER_ID, PermissionService.INFO);

        // Create 47 lines: first 2 owned by Owner, remaining 45 owned by Admin
        for (int i = 0; i < 47; i++) {
            BlockPos pos = new BlockPos(WORLD_ID, i * 2, 65, 0);
            placeSignWithRail(pos);
            Player creator = i < 2 ? owner.player : admin.player;
            metroService.createOrAttachPlatform(
                    creator, pos, Direction.SOUTH, "L" + String.format("%02d", Integer.valueOf(i)),
                    0, Direction.EAST, PlatformBound.BOTH, "S0");
        }

        // Owner opens Manageable browser -> sees only 2 lines, single page, with filter toggle to All
        controller.openLineBrowser(owner.player, true);
        FakeInventory p1 = openTopByPlayer.get(OWNER_ID);
        assertNotNull(p1);
        assertEquals(ChestGuiBackend.BROWSER_SIZE, p1.size);
        MetroInventoryHolder h1 = (MetroInventoryHolder) p1.holder;
        assertNotNull(h1.actionAt(0));
        assertNotNull(h1.actionAt(1));
        assertNull(h1.actionAt(2));
        assertNull(h1.actionAt(ChestGuiBackend.SLOT_NAV_NEXT));
        assertNotNull(h1.actionAt(ChestGuiBackend.SLOT_NAV_SECONDARY)); // filter toggle

        // Click filter toggle -> switches to All Lines (47 lines -> 2 pages!)
        clickTop(owner.player, p1, ChestGuiBackend.SLOT_NAV_SECONDARY, ClickType.LEFT);
        FakeInventory allPage1 = openTopByPlayer.get(OWNER_ID);
        MetroInventoryHolder hAll1 = (MetroInventoryHolder) allPage1.holder;
        assertNotNull(hAll1.actionAt(44)); // 45th line on page 1
        assertNull(hAll1.actionAt(ChestGuiBackend.SLOT_NAV_PREV));
        assertNotNull(hAll1.actionAt(ChestGuiBackend.SLOT_NAV_NEXT));

        // Click Next Page -> page 2 has remaining 2 lines and Prev Page button
        clickTop(owner.player, allPage1, ChestGuiBackend.SLOT_NAV_NEXT, ClickType.LEFT);
        FakeInventory allPage2 = openTopByPlayer.get(OWNER_ID);
        MetroInventoryHolder hAll2 = (MetroInventoryHolder) allPage2.holder;
        assertNotNull(hAll2.actionAt(0));
        assertNotNull(hAll2.actionAt(1));
        assertNull(hAll2.actionAt(2));
        assertNotNull(hAll2.actionAt(ChestGuiBackend.SLOT_NAV_PREV));
        assertNull(hAll2.actionAt(ChestGuiBackend.SLOT_NAV_NEXT));
    }

    @Test
    void antiDupeStrictlyCancelsAllClickTypesBottomClicksAndDrags() {
        TestPlayer admin = createPlayer("Admin", ADMIN_ID, PermissionService.ADMIN);
        seedLine(admin.player, "Red", 0);

        controller.openLineBrowser(admin.player, true);
        FakeInventory inv = openTopByPlayer.get(ADMIN_ID);
        Inventory bottomInv = mock(Inventory.class);

        for (ClickType clickType : ClickType.values()) {
            InventoryView view = mockView(admin.player, inv.mock, bottomInv);
            // Click in bottom inventory (player's own inventory while Metro GUI is open) MUST still cancel!
            InventoryClickEvent bottomEvent = new InventoryClickEvent(
                    view, InventoryType.SlotType.CONTAINER, 60, clickType, InventoryAction.MOVE_TO_OTHER_INVENTORY, 0);
            // Make getClickedInventory return bottomInv
            InventoryClickEvent spyBottom = mock(InventoryClickEvent.class);
            when(spyBottom.getView()).thenReturn(view);
            when(spyBottom.getWhoClicked()).thenReturn(admin.player);
            when(spyBottom.getClickedInventory()).thenReturn(bottomInv);
            when(spyBottom.getRawSlot()).thenReturn(60);
            listener.onInventoryClick(spyBottom);
            org.mockito.Mockito.verify(spyBottom).setCancelled(true);
            org.mockito.Mockito.verify(spyBottom).setResult(Event.Result.DENY);

            // Real InventoryClickEvent on an empty/filler top slot MUST also cancel!
            InventoryClickEvent topFillerEvent = new InventoryClickEvent(
                    view, InventoryType.SlotType.CONTAINER, 46, clickType, InventoryAction.PICKUP_ALL, 0);
            listener.onInventoryClick(topFillerEvent);
            assertTrue(topFillerEvent.isCancelled(), "Must cancel " + clickType);
            assertEquals(Event.Result.DENY, topFillerEvent.getResult());
        }

        // InventoryDragEvent MUST also cancel unconditionally
        InventoryView view = mockView(admin.player, inv.mock, bottomInv);
        InventoryDragEvent dragEvent = new InventoryDragEvent(
                view,
                new ItemStack(Material.STONE),
                new ItemStack(Material.STONE),
                false,
                Collections.singletonMap(Integer.valueOf(0), new ItemStack(Material.STONE)));
        listener.onInventoryDrag(dragEvent);
        assertTrue(dragEvent.isCancelled());
        assertEquals(Event.Result.DENY, dragEvent.getResult());
    }

    @Test
    void enforcesPerControlPermissionGatingInteractiveMutationsAndTwoStepRemoveConfirmation() {
        TestPlayer owner = createPlayer(
                "Owner",
                OWNER_ID,
                PermissionService.INFO,
                "metro.own.mode",
                "metro.own.speed",
                "metro.own.fare",
                "metro.own.update",
                "metro.own.trust",
                "metro.own.remove");
        TestPlayer guest = createPlayer("Guest", GUEST_ID, PermissionService.INFO);
        playerLookup.addOnline(ONLINE_ID, "Helper");

        seedLine(owner.player, "Red", 0);
        UUID redId = registry.lineByName("Red").id();

        // Read-only guest sees LineDetail with NO interactive mutation slots (except Stations, Back, Close)
        controller.openLineDetail(guest.player, redId, false, 0);
        FakeInventory guestDetail = openTopByPlayer.get(GUEST_ID);
        MetroInventoryHolder guestHolder = (MetroInventoryHolder) guestDetail.holder;
        assertNull(guestHolder.actionAt(ChestGuiBackend.SLOT_DETAIL_MODE));
        assertNull(guestHolder.actionAt(ChestGuiBackend.SLOT_DETAIL_SPEED_MINUS));
        assertNull(guestHolder.actionAt(ChestGuiBackend.SLOT_DETAIL_SPEED_PLUS));
        assertNull(guestHolder.actionAt(ChestGuiBackend.SLOT_DETAIL_FARE_MINUS));
        assertNull(guestHolder.actionAt(ChestGuiBackend.SLOT_DETAIL_FARE_PLUS));
        assertNull(guestHolder.actionAt(ChestGuiBackend.SLOT_DETAIL_FARE_RESET));
        assertNull(guestHolder.actionAt(ChestGuiBackend.SLOT_DETAIL_PUBLIC));
        assertNull(guestHolder.actionAt(ChestGuiBackend.SLOT_DETAIL_REFRESH));
        assertNull(guestHolder.actionAt(ChestGuiBackend.SLOT_DETAIL_MANAGERS));
        assertNull(guestHolder.actionAt(ChestGuiBackend.SLOT_DETAIL_REMOVE));
        assertNotNull(guestHolder.actionAt(ChestGuiBackend.SLOT_DETAIL_STATIONS));

        // Owner sees full controls and exercises every single one
        controller.openLineDetail(owner.player, redId, true, 0);
        FakeInventory detail = openTopByPlayer.get(OWNER_ID);

        // Cycle mode: NORMAL -> LOOP -> ONEWAY -> NORMAL
        clickTop(owner.player, detail, ChestGuiBackend.SLOT_DETAIL_MODE, ClickType.LEFT);
        assertEquals(LineMode.LOOP, registry.line(redId).mode());
        clickTop(owner.player, openTopByPlayer.get(OWNER_ID), ChestGuiBackend.SLOT_DETAIL_MODE, ClickType.LEFT);
        assertEquals(LineMode.ONEWAY, registry.line(redId).mode());
        clickTop(owner.player, openTopByPlayer.get(OWNER_ID), ChestGuiBackend.SLOT_DETAIL_MODE, ClickType.LEFT);
        assertEquals(LineMode.NORMAL, registry.line(redId).mode());

        // Speed +0.1 and -0.1
        clickTop(owner.player, openTopByPlayer.get(OWNER_ID), ChestGuiBackend.SLOT_DETAIL_SPEED_PLUS, ClickType.LEFT);
        assertEquals(0.5, registry.line(redId).speed(), 1e-6);
        clickTop(owner.player, openTopByPlayer.get(OWNER_ID), ChestGuiBackend.SLOT_DETAIL_SPEED_MINUS, ClickType.LEFT);
        assertEquals(0.4, registry.line(redId).speed(), 1e-6);

        // Fare +1 (5 -> 6), -1 (6 -> 5), Reset Default (null)
        clickTop(owner.player, openTopByPlayer.get(OWNER_ID), ChestGuiBackend.SLOT_DETAIL_FARE_PLUS, ClickType.LEFT);
        assertEquals(0, new BigDecimal("6").compareTo(registry.line(redId).fareOverride()));
        clickTop(owner.player, openTopByPlayer.get(OWNER_ID), ChestGuiBackend.SLOT_DETAIL_FARE_MINUS, ClickType.LEFT);
        assertEquals(0, new BigDecimal("5").compareTo(registry.line(redId).fareOverride()));
        clickTop(owner.player, openTopByPlayer.get(OWNER_ID), ChestGuiBackend.SLOT_DETAIL_FARE_RESET, ClickType.LEFT);
        assertNull(registry.line(redId).fareOverride());

        // Public / Private toggle
        assertFalse(registry.line(redId).publicLine());
        clickTop(owner.player, openTopByPlayer.get(OWNER_ID), ChestGuiBackend.SLOT_DETAIL_PUBLIC, ClickType.LEFT);
        assertTrue(registry.line(redId).publicLine());

        // Refresh Signs
        clickTop(owner.player, openTopByPlayer.get(OWNER_ID), ChestGuiBackend.SLOT_DETAIL_REFRESH, ClickType.LEFT);
        assertTrue(owner.joinedPlain().contains("Updated line Red"));

        // Stations view -> Back
        clickTop(owner.player, openTopByPlayer.get(OWNER_ID), ChestGuiBackend.SLOT_DETAIL_STATIONS, ClickType.LEFT);
        FakeInventory stationsInv = openTopByPlayer.get(OWNER_ID);
        assertTrue(ChatColor.stripColor(stationsInv.title).contains("Stations"));
        clickTop(owner.player, stationsInv, ChestGuiBackend.SLOT_NAV_SECONDARY, ClickType.LEFT);

        // Managers view: online quick-add (slot 27) -> adds Helper -> click manager (slot 0) -> removes Helper!
        clickTop(owner.player, openTopByPlayer.get(OWNER_ID), ChestGuiBackend.SLOT_DETAIL_MANAGERS, ClickType.LEFT);
        FakeInventory mgrInv = openTopByPlayer.get(OWNER_ID);
        clickTop(owner.player, mgrInv, ChestGuiBackend.MANAGERS_ONLINE_START, ClickType.LEFT);
        assertTrue(registry.line(redId).isManager(ONLINE_ID));
        FakeInventory mgrInvAfterAdd = openTopByPlayer.get(OWNER_ID);
        clickTop(owner.player, mgrInvAfterAdd, 0, ClickType.LEFT);
        assertFalse(registry.line(redId).isManager(ONLINE_ID));
        // Back to LineDetail
        clickTop(owner.player, openTopByPlayer.get(OWNER_ID), ChestGuiBackend.SLOT_NAV_SECONDARY, ClickType.LEFT);

        // Remove Line -> opens 2-step ConfirmRemove (line STILL exists!)
        clickTop(owner.player, openTopByPlayer.get(OWNER_ID), ChestGuiBackend.SLOT_DETAIL_REMOVE, ClickType.LEFT);
        assertNotNull(registry.line(redId));
        FakeInventory confirmInv = openTopByPlayer.get(OWNER_ID);
        assertEquals(ChestGuiBackend.CONFIRM_SIZE, confirmInv.size);

        // Click Cancel -> returns to LineDetail without removing!
        clickTop(owner.player, confirmInv, ChestGuiBackend.SLOT_CONFIRM_NO, ClickType.LEFT);
        assertNotNull(registry.line(redId));
        assertEquals(ChestGuiBackend.DETAIL_SIZE, openTopByPlayer.get(OWNER_ID).size);

        // Click Remove Line -> Click Confirm -> line permanently deleted!
        clickTop(owner.player, openTopByPlayer.get(OWNER_ID), ChestGuiBackend.SLOT_DETAIL_REMOVE, ClickType.LEFT);
        clickTop(owner.player, openTopByPlayer.get(OWNER_ID), ChestGuiBackend.SLOT_CONFIRM_YES, ClickType.LEFT);
        assertNull(registry.line(redId));
    }

    @Test
    void resolvesCrossVersionIconsTruncates32CharTitlesAndCleansUpSessions() {
        // Cross-version material fallback resolution (never returns non-item or null)
        assertTrue(BlockCompat.isItemMaterial(ChestGuiBackend.resolveIcon("OAK_SIGN", "SIGN", "PAPER")));
        assertTrue(BlockCompat.isItemMaterial(ChestGuiBackend.resolveIcon("LIME_WOOL", "WOOL", "PAPER")));
        assertTrue(BlockCompat.isItemMaterial(ChestGuiBackend.resolveIcon("GRAY_STAINED_GLASS_PANE", "STAINED_GLASS_PANE", "PAPER")));
        assertTrue(BlockCompat.isItemMaterial(ChestGuiBackend.resolveIcon("NON_EXISTENT_1_25_ITEM", "PAPER")));
        // Rejects non-item block name and falls back to valid item
        assertEquals(Material.PAPER, ChestGuiBackend.resolveIcon("SIGN_POST", "WALL_SIGN", "WATER", "PAPER"));

        // 32-char legacy title truncation never leaves a trailing color char
        String longTitle = "1234567890123456789012345678901" + ChatColor.COLOR_CHAR + "aExtra";
        String truncated = ChestGuiBackend.truncateChestTitle(longTitle);
        assertTrue(truncated.length() <= ChestGuiBackend.MAX_LEGACY_TITLE_LENGTH);
        assertFalse(truncated.endsWith(String.valueOf(ChatColor.COLOR_CHAR)));

        // Session tracking cleanup on InventoryCloseEvent, PlayerQuitEvent, and closeAll()
        TestPlayer admin = createPlayer("Admin", ADMIN_ID, PermissionService.ADMIN);
        seedLine(admin.player, "Blue", 0);
        controller.openLineBrowser(admin.player, true);
        assertTrue(chestBackend.hasActiveSession(ADMIN_ID));

        FakeInventory open = openTopByPlayer.get(ADMIN_ID);
        InventoryView view = mockView(admin.player, open.mock, mock(Inventory.class));
        listener.onInventoryClose(new InventoryCloseEvent(view));
        assertFalse(chestBackend.hasActiveSession(ADMIN_ID));

        controller.openLineBrowser(admin.player, true);
        assertTrue(chestBackend.hasActiveSession(ADMIN_ID));
        listener.onPlayerQuit(new PlayerQuitEvent(admin.player, ""));
        assertFalse(chestBackend.hasActiveSession(ADMIN_ID));

        controller.openLineBrowser(admin.player, true);
        assertTrue(chestBackend.hasActiveSession(ADMIN_ID));
        chestBackend.closeAll();
        assertFalse(chestBackend.hasActiveSession(ADMIN_ID));
    }

    private void clickTop(Player player, FakeInventory top, int rawSlot, ClickType clickType) {
        Inventory bottom = mock(Inventory.class);
        InventoryView view = mockView(player, top.mock, bottom);
        InventoryClickEvent event = mock(InventoryClickEvent.class);
        when(event.getView()).thenReturn(view);
        when(event.getWhoClicked()).thenReturn(player);
        when(event.getClickedInventory()).thenReturn(top.mock);
        when(event.getRawSlot()).thenReturn(rawSlot);
        when(event.getClick()).thenReturn(clickType);
        listener.onInventoryClick(event);
    }

    private static InventoryView mockView(Player player, Inventory top, Inventory bottom) {
        InventoryView view = mock(InventoryView.class);
        when(view.getTopInventory()).thenReturn(top);
        when(view.getBottomInventory()).thenReturn(bottom);
        when(view.getPlayer()).thenReturn(player);
        when(view.getType()).thenReturn(InventoryType.CHEST);
        when(view.getInventory(anyInt())).thenAnswer(inv -> {
            int slot = inv.getArgument(0);
            return slot < top.getSize() ? top : bottom;
        });
        when(view.convertSlot(anyInt())).thenAnswer(inv -> inv.getArgument(0));
        return view;
    }

    private void seedLine(Player creator, String lineName, int xBase) {
        BlockPos p0 = new BlockPos(WORLD_ID, xBase, 65, 0);
        BlockPos p1 = new BlockPos(WORLD_ID, xBase + 10, 65, 0);
        placeSignWithRail(p0);
        placeSignWithRail(p1);
        metroService.createOrAttachPlatform(
                creator, p0, Direction.SOUTH, lineName, 0, Direction.EAST, PlatformBound.BOTH, "West Gate");
        metroService.createOrAttachPlatform(
                creator, p1, Direction.SOUTH, lineName, 1, Direction.EAST, PlatformBound.BOTH, "East Park");
    }

    private void placeSignWithRail(BlockPos signPos) {
        Block rail = mockBlock(Material.RAIL);
        blocks.put(signPos.down(1), rail);

        Block signBlock = mock(Block.class);
        Sign signState = mock(Sign.class);
        WallSign wallData = mock(WallSign.class);
        when(wallData.getFacing()).thenReturn(BlockFace.SOUTH);
        when(signBlock.getType()).thenReturn(Material.WALL_SIGN);
        when(signBlock.getBlockData()).thenReturn(wallData);
        when(signBlock.getState()).thenReturn(signState);
        when(signBlock.getWorld()).thenReturn(world);
        when(signBlock.getX()).thenReturn(signPos.x());
        when(signBlock.getY()).thenReturn(signPos.y());
        when(signBlock.getZ()).thenReturn(signPos.z());
        when(signState.getLines()).thenReturn(new String[] {"", "", "", ""});
        blocks.put(signPos, signBlock);
    }

    private static Block mockBlock(Material type) {
        Block b = mock(Block.class);
        when(b.getType()).thenReturn(type);
        return b;
    }

    private TestPlayer createPlayer(String name, UUID uuid, String... perms) {
        TestPlayer tp = new TestPlayer(name, uuid, perms);
        when(tp.player.openInventory(any(Inventory.class))).thenAnswer(inv -> {
            Inventory opened = inv.getArgument(0);
            FakeInventory fi = FakeInventory.byMock(opened);
            if (fi != null) {
                openTopByPlayer.put(uuid, fi);
                InventoryView v = mockView(tp.player, opened, mock(Inventory.class));
                when(tp.player.getOpenInventory()).thenReturn(v);
                return v;
            }
            return null;
        });
        return tp;
    }

    private static MessageService createMessages() {
        CatalogLoader loader = new CatalogLoader(
                new File("unused"), path -> ChestGuiBackendTest.class.getClassLoader().getResourceAsStream(path));
        LocaleCatalog catalog = LocaleCatalog.of(loader.loadJarDefaults(new ArrayList<LocalizedMessage>()));
        Logger logger = Logger.getLogger("chest-gui-test");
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

    private static final class FakeInventory {
        private static final Map<Inventory, FakeInventory> REGISTRY = new HashMap<Inventory, FakeInventory>();
        final Inventory mock;
        final InventoryHolder holder;
        final int size;
        final String title;
        final ItemStack[] slots;

        FakeInventory(InventoryHolder holder, int size, String title) {
            this.holder = holder;
            this.size = size;
            this.title = title;
            this.slots = new ItemStack[size];
            this.mock = mock(Inventory.class);
            when(this.mock.getHolder()).thenReturn(holder);
            when(this.mock.getSize()).thenReturn(size);
            when(this.mock.getItem(anyInt())).thenAnswer(inv -> {
                int idx = inv.getArgument(0);
                return (idx >= 0 && idx < slots.length) ? slots[idx] : null;
            });
            org.mockito.Mockito.doAnswer(inv -> {
                int idx = inv.getArgument(0);
                ItemStack item = inv.getArgument(1);
                if (idx >= 0 && idx < slots.length) {
                    slots[idx] = item;
                }
                return null;
            }).when(this.mock).setItem(anyInt(), any());
            REGISTRY.put(this.mock, this);
        }

        static FakeInventory byMock(Inventory mockInv) {
            return REGISTRY.get(mockInv);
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

        String joinedPlain() {
            StringBuilder sb = new StringBuilder();
            for (String line : sent) {
                sb.append(ChatColor.stripColor(line)).append('\n');
            }
            return sb.toString();
        }
    }

    private static final class FakePlayerLookup implements CommandContext.PlayerLookup {
        private final Map<String, CommandContext.ResolvedPlayer> online =
                new LinkedHashMap<String, CommandContext.ResolvedPlayer>();
        private final Map<UUID, String> names = new HashMap<UUID, String>();

        void addOnline(UUID uuid, String name) {
            online.put(name.toLowerCase(), new CommandContext.ResolvedPlayer(uuid, name));
            names.put(uuid, name);
        }

        @Override
        public CommandContext.ResolvedPlayer findOnline(String name) {
            return name == null ? null : online.get(name.toLowerCase());
        }

        @Override
        public CommandContext.ResolvedPlayer findKnownOffline(String name) {
            return null;
        }

        @Override
        public String nameForUuid(UUID uuid) {
            return names.containsKey(uuid) ? names.get(uuid) : (uuid == null ? null : uuid.toString());
        }

        @Override
        public List<String> onlinePlayerNames() {
            List<String> list = new ArrayList<String>();
            for (CommandContext.ResolvedPlayer p : online.values()) {
                list.add(p.name());
            }
            Collections.sort(list, String.CASE_INSENSITIVE_ORDER);
            return list;
        }
    }
}
