package com.github.xaxys.metro.ui.chest;

import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicBoolean;

import org.bukkit.ChatColor;
import org.bukkit.Material;
import org.bukkit.Server;
import org.bukkit.entity.HumanEntity;
import org.bukkit.entity.Player;
import org.bukkit.event.Event;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.HandlerList;
import org.bukkit.event.Listener;
import org.bukkit.event.inventory.InventoryClickEvent;
import org.bukkit.event.inventory.InventoryCloseEvent;
import org.bukkit.event.inventory.InventoryDragEvent;
import org.bukkit.event.player.PlayerQuitEvent;
import org.bukkit.inventory.Inventory;
import org.bukkit.inventory.InventoryHolder;
import org.bukkit.inventory.InventoryView;
import org.bukkit.inventory.ItemStack;
import org.bukkit.inventory.meta.ItemMeta;
import org.bukkit.plugin.Plugin;

import com.github.xaxys.metro.compat.BlockCompat;
import com.github.xaxys.metro.config.ConfigService;
import com.github.xaxys.metro.config.MetroConfig;
import com.github.xaxys.metro.i18n.MessageService;
import com.github.xaxys.metro.ui.MetroGuiBackend;
import com.github.xaxys.metro.ui.MetroPanelController;
import com.github.xaxys.metro.ui.PanelAction;
import com.github.xaxys.metro.ui.PanelActionDispatcher;
import com.github.xaxys.metro.ui.PanelViewModel;

/**
 * Universal Chest GUI {@link MetroGuiBackend} supporting Bukkit, Spigot, Paper, Folia, and
 * Bedrock/Geyser clients across MC 1.11.2 through 26.x.
 *
 * <p>Security and compatibility guarantees:
 * <ul>
 *   <li>All icons are resolved cross-version via {@link BlockCompat#resolveMaterial(String...)}
 *       and verified with {@link BlockCompat#isItemMaterial(Material)} (zero 1.13+ enum linkage).</li>
 *   <li>Inventory titles are truncated safely to 32 characters without splitting color codes
 *       (pre-1.13 Bukkit hard limit).</li>
 *   <li>{@link ChestGuiListener} unconditionally cancels EVERY {@link InventoryClickEvent} (normal,
 *       shift-click, hotbar swap, offhand swap, double-click, drop) and {@link InventoryDragEvent}
 *       whenever the top inventory belongs to a {@link MetroInventoryHolder}.</li>
 *   <li>All open inventories are tracked per player and closed cleanly on plugin disable.</li>
 * </ul>
 */
public final class ChestGuiBackend implements MetroGuiBackend {

    public static final int MAX_LEGACY_TITLE_LENGTH = 32;

    // Browser & Stations (54 slots: 0..44 content, 45..53 nav bar)
    public static final int BROWSER_SIZE = 54;
    public static final int BROWSER_CONTENT_SLOTS = 45;
    public static final int SLOT_NAV_PREV = 45;
    public static final int SLOT_NAV_SECONDARY = 47;
    public static final int SLOT_NAV_CLOSE = 49;
    public static final int SLOT_NAV_SETTINGS = 51;
    public static final int SLOT_NAV_NEXT = 53;

    // Global Settings (45 slots: row 0 tabs, rows 1..3 settings grid, row 4 back/close)
    public static final int SETTINGS_SIZE = 45;
    public static final int SLOT_SETTINGS_TAB_FARE = 2;
    public static final int SLOT_SETTINGS_TAB_CART = 4;
    public static final int SLOT_SETTINGS_TAB_PSD = 6;
    public static final int SLOT_SETTINGS_STATUS = 25;
    private static final int[] SETTINGS_SLOTS = {10, 11, 12, 13, 14, 15, 16, 19, 20, 21, 22, 23, 24, 25};

    // Line Detail (45 slots: 5 rows)
    public static final int DETAIL_SIZE = 45;
    public static final int SLOT_DETAIL_INFO = 4;
    public static final int SLOT_DETAIL_MODE = 10;
    public static final int SLOT_DETAIL_SPEED_MINUS = 12;
    public static final int SLOT_DETAIL_SPEED_INFO = 13;
    public static final int SLOT_DETAIL_SPEED_PLUS = 14;
    public static final int SLOT_DETAIL_OWNER = 16;
    public static final int SLOT_DETAIL_FARE_MINUS = 20;
    public static final int SLOT_DETAIL_FARE_INFO = 21;
    public static final int SLOT_DETAIL_FARE_PLUS = 22;
    public static final int SLOT_DETAIL_FARE_RESET = 24;
    public static final int SLOT_DETAIL_REFRESH = 28;
    public static final int SLOT_DETAIL_STATIONS = 30;
    public static final int SLOT_DETAIL_MANAGERS = 32;
    public static final int SLOT_DETAIL_REMOVE = 34;
    public static final int SLOT_DETAIL_BACK = 36;
    public static final int SLOT_DETAIL_CLOSE = 40;

    // Transfer Creator (54 slots: row 0 header/server button, rows 1..4 candidates, row 5 nav bar)
    public static final int SLOT_TRANSFER_SERVER = 6;

    // Managers (54 slots: 0..17 managers, 18..26 divider, 27..44 online quick-add, 45..53 nav bar)
    public static final int MANAGERS_SIZE = 54;
    public static final int MANAGERS_SLOT_COUNT = 18;
    public static final int MANAGERS_ONLINE_START = 27;
    public static final int MANAGERS_ONLINE_COUNT = 18;

    // Confirm Remove (27 slots)
    public static final int CONFIRM_SIZE = 27;
    public static final int SLOT_CONFIRM_YES = 11;
    public static final int SLOT_CONFIRM_INFO = 13;
    public static final int SLOT_CONFIRM_NO = 15;

    /** Factory abstraction allowing unit tests to run without CraftBukkit static server state. */
    @FunctionalInterface
    public interface InventoryFactory {
        Inventory create(InventoryHolder holder, int size, String title);
    }

    /** Factory abstraction for constructing labelled ItemStacks cleanly in production and tests. */
    @FunctionalInterface
    public interface ItemFactory {
        ItemStack create(Material material, String displayName, List<String> lore);
    }

    private final MessageService messages;
    private final InventoryFactory inventoryFactory;
    private final ItemFactory itemFactory;
    private final Map<UUID, ActiveSession> activeSessions = new ConcurrentHashMap<UUID, ActiveSession>();
    private final AtomicBoolean listenersRegistered = new AtomicBoolean(false);
    private volatile PanelActionDispatcher dispatcher;
    private volatile ChestGuiListener listener;

    public ChestGuiBackend(MessageService messages, final Server server) {
        this(
                messages,
                new InventoryFactory() {
                    @Override
                    public Inventory create(InventoryHolder holder, int size, String title) {
                        return server.createInventory(holder, size, title);
                    }
                },
                defaultItemFactory());
        Objects.requireNonNull(server, "server");
    }

    public ChestGuiBackend(MessageService messages, InventoryFactory inventoryFactory, ItemFactory itemFactory) {
        this.messages = Objects.requireNonNull(messages, "messages");
        this.inventoryFactory = Objects.requireNonNull(inventoryFactory, "inventoryFactory");
        this.itemFactory = Objects.requireNonNull(itemFactory, "itemFactory");
    }

    @Override
    public String backendId() {
        return ID_CHEST_GUI;
    }

    @Override
    public boolean isDialogBased() {
        return false;
    }

    @Override
    public int browserPageSize() {
        return BROWSER_CONTENT_SLOTS;
    }

    @Override
    public int stationsPageSize() {
        return BROWSER_CONTENT_SLOTS;
    }

    @Override
    public int managersPageSize() {
        return MANAGERS_SLOT_COUNT;
    }

    @Override
    public void registerListeners(Plugin plugin, PanelActionDispatcher actionDispatcher) {
        this.dispatcher = Objects.requireNonNull(actionDispatcher, "actionDispatcher");
        if (plugin != null && listenersRegistered.compareAndSet(false, true)) {
            ChestGuiListener created = new ChestGuiListener(this);
            try {
                plugin.getServer().getPluginManager().registerEvents(created, plugin);
                this.listener = created;
            } catch (Throwable failure) {
                listenersRegistered.set(false);
                throw failure;
            }
        }
    }

    @Override
    public void unregisterListeners() {
        ChestGuiListener registered = this.listener;
        this.listener = null;
        if (registered != null) {
            try {
                HandlerList.unregisterAll(registered);
            } catch (Throwable ignored) {
                // Ignore unregister failures during shutdown
            }
        }
        listenersRegistered.set(false);
    }

    /** Exposes the listener instance for direct event dispatch in unit tests. */
    public ChestGuiListener createOrGetListener(PanelActionDispatcher actionDispatcher) {
        this.dispatcher = Objects.requireNonNull(actionDispatcher, "actionDispatcher");
        ChestGuiListener existing = this.listener;
        if (existing == null) {
            existing = new ChestGuiListener(this);
            this.listener = existing;
        }
        return existing;
    }

    @Override
    public void openLineBrowser(
            Player player,
            PanelViewModel.LineBrowserView view,
            PanelActionDispatcher actionDispatcher) {
        Objects.requireNonNull(player, "player");
        Objects.requireNonNull(view, "view");
        this.dispatcher = Objects.requireNonNull(actionDispatcher, "actionDispatcher");

        String titleKey = view.manageableOnly() ? "ui.title.browser-manageable" : "ui.title.browser-all";
        String title = truncateChestTitle(messages.format(
                player, titleKey, Integer.valueOf(view.page() + 1), Integer.valueOf(view.totalPages())));

        Map<Integer, PanelAction> actions = new LinkedHashMap<Integer, PanelAction>();
        ItemStack[] contents = new ItemStack[BROWSER_SIZE];

        Material lineMat = resolveIcon("MINECART", "PAPER");
        Material ownMat = resolveIcon("POWERED_RAIL", "MINECART", "PAPER");
        Material fillerMat = resolveIcon("GRAY_STAINED_GLASS_PANE", "STAINED_GLASS_PANE", "GLASS_PANE", "THIN_GLASS", "PAPER");

        List<PanelViewModel.LineSummary> entries = view.lines();
        if (entries.isEmpty()) {
            String emptyLoreKey = view.manageableOnly()
                    ? "ui.dialog.browser-empty-manageable"
                    : "ui.dialog.browser-empty-all";
            contents[22] = buildItem(
                    resolveIcon("PAPER", "STONE"),
                    messages.format(player, "ui.button.empty-item-name"),
                    Collections.singletonList(messages.format(player, emptyLoreKey)));
        } else {
            int limit = Math.min(entries.size(), BROWSER_CONTENT_SLOTS);
            for (int i = 0; i < limit; i++) {
                PanelViewModel.LineSummary line = entries.get(i);
                String name = messages.format(player, "ui.button.line-item-name", line.name(), line.roleTag());
                List<String> lore = messages.lines(
                        player,
                        "ui.button.line-item-lore",
                        line.modeLabel(),
                        Double.valueOf(line.speed()),
                        line.effectiveFareText(),
                        line.fareSourceLabel(),
                        Integer.valueOf(line.stationCount()),
                        Integer.valueOf(line.platformCount()),
                        Integer.valueOf(line.routerCount()));
                contents[i] = buildItem(line.manageable() ? ownMat : lineMat, name, lore);
                actions.put(Integer.valueOf(i), PanelAction.openDetail(line.lineId(), view.manageableOnly(), view.page()));
            }
        }

        fillRange(contents, BROWSER_CONTENT_SLOTS, BROWSER_SIZE, fillerMat);

        if (view.page() > 0) {
            contents[SLOT_NAV_PREV] = buildItem(
                    resolveIcon("ARROW", "PAPER"),
                    messages.format(player, "ui.button.prev-page"),
                    Collections.singletonList(messages.format(
                            player, "ui.button.page-lore",
                            Integer.valueOf(view.page()), Integer.valueOf(view.totalPages()))));
            actions.put(Integer.valueOf(SLOT_NAV_PREV), PanelAction.openBrowser(view.manageableOnly(), view.page() - 1));
        }

        if (view.canToggleFilter()) {
            String filterNameKey = view.manageableOnly() ? "ui.button.filter-to-all" : "ui.button.filter-to-manageable";
            String filterLoreKey = view.manageableOnly()
                    ? "ui.button.filter-to-all-lore"
                    : "ui.button.filter-to-manageable-lore";
            contents[SLOT_NAV_SECONDARY] = buildItem(
                    resolveIcon("HOPPER", "COMPASS", "PAPER"),
                    messages.format(player, filterNameKey),
                    Collections.singletonList(messages.format(player, filterLoreKey)));
            actions.put(Integer.valueOf(SLOT_NAV_SECONDARY), PanelAction.openBrowser(!view.manageableOnly(), 0));
        }

        contents[SLOT_NAV_CLOSE] = buildItem(
                resolveIcon("BARRIER", "IRON_DOOR", "PAPER"),
                messages.format(player, "ui.button.close"),
                Collections.<String>emptyList());
        actions.put(Integer.valueOf(SLOT_NAV_CLOSE), PanelAction.close());

        if (view.canEditSettings()) {
            contents[SLOT_NAV_SETTINGS] = buildItem(
                    resolveIcon("COMPARATOR", "REDSTONE_COMPARATOR", "ANVIL", "REDSTONE", "PAPER"),
                    messages.format(player, "ui.button.settings-name"),
                    Collections.singletonList(messages.format(player, "ui.button.settings-lore")));
            actions.put(
                    Integer.valueOf(SLOT_NAV_SETTINGS),
                    PanelAction.openSettings(PanelViewModel.SettingsTab.FARE, view.manageableOnly(), view.page()));
        }

        if (view.page() + 1 < view.totalPages()) {
            contents[SLOT_NAV_NEXT] = buildItem(
                    resolveIcon("ARROW", "PAPER"),
                    messages.format(player, "ui.button.next-page"),
                    Collections.singletonList(messages.format(
                            player, "ui.button.page-lore",
                            Integer.valueOf(view.page() + 2), Integer.valueOf(view.totalPages()))));
            actions.put(Integer.valueOf(SLOT_NAV_NEXT), PanelAction.openBrowser(view.manageableOnly(), view.page() + 1));
        }

        openBuilt(player, contents, actions, title);
    }

    @Override
    public void openLineDetail(
            Player player,
            PanelViewModel.LineDetailView view,
            PanelActionDispatcher actionDispatcher) {
        Objects.requireNonNull(player, "player");
        Objects.requireNonNull(view, "view");
        this.dispatcher = Objects.requireNonNull(actionDispatcher, "actionDispatcher");

        String title = truncateChestTitle(messages.format(player, "ui.title.detail", view.name()));
        Map<Integer, PanelAction> actions = new LinkedHashMap<Integer, PanelAction>();
        ItemStack[] contents = new ItemStack[DETAIL_SIZE];

        Material fillerMat = resolveIcon("GRAY_STAINED_GLASS_PANE", "STAINED_GLASS_PANE", "GLASS_PANE", "THIN_GLASS", "PAPER");
        fillRange(contents, 0, DETAIL_SIZE, fillerMat);

        // Info summary item (slot 4)
        List<String> infoLore = messages.lines(
                player,
                "ui.button.detail-info-lore",
                view.creatorLabel(),
                view.modeLabel(),
                Double.valueOf(view.speed()),
                view.effectiveFareText(),
                view.fareSourceLabel(),
                Integer.valueOf(view.stationCount()),
                Integer.valueOf(view.platformCount()),
                Integer.valueOf(view.routerCount()),
                Integer.valueOf(view.managerCount()));
        contents[SLOT_DETAIL_INFO] = buildItem(
                resolveIcon("MINECART", "PAPER"),
                messages.format(player, "ui.button.detail-info-name", view.name(), view.roleTag()),
                infoLore);

        // Mode control (slot 10)
        contents[SLOT_DETAIL_MODE] = buildItem(
                resolveIcon("COMPASS", "PAPER"),
                messages.format(player, "ui.button.mode-name", view.modeLabel()),
                Collections.singletonList(messages.format(
                        player, view.canMode() ? "ui.button.mode-lore-edit" : "ui.button.mode-lore-readonly")));
        if (view.canMode()) {
            actions.put(
                    Integer.valueOf(SLOT_DETAIL_MODE),
                    PanelAction.cycleMode(view.lineId(), view.returnManageableOnly(), view.returnPage()));
        }

        // Speed controls (slots 12, 13, 14)
        List<String> speedLore = Collections.singletonList(messages.format(
                player,
                "ui.button.speed-lore",
                Double.valueOf(view.speed()),
                Double.valueOf(view.minSpeed()),
                Double.valueOf(view.maxSpeed())));
        if (view.canSpeed()) {
            contents[SLOT_DETAIL_SPEED_MINUS] = buildItem(
                    resolveIcon("REDSTONE", "PAPER"),
                    messages.format(player, "ui.button.speed-minus-name"),
                    speedLore);
            actions.put(
                    Integer.valueOf(SLOT_DETAIL_SPEED_MINUS),
                    PanelAction.adjustSpeed(view.lineId(), -0.1, view.returnManageableOnly(), view.returnPage()));

            contents[SLOT_DETAIL_SPEED_INFO] = buildItem(
                    resolveIcon("POWERED_RAIL", "PAPER"),
                    messages.format(player, "ui.button.speed-readonly-name", Double.valueOf(view.speed())),
                    speedLore);

            contents[SLOT_DETAIL_SPEED_PLUS] = buildItem(
                    resolveIcon("SUGAR", "FEATHER", "PAPER"),
                    messages.format(player, "ui.button.speed-plus-name"),
                    speedLore);
            actions.put(
                    Integer.valueOf(SLOT_DETAIL_SPEED_PLUS),
                    PanelAction.adjustSpeed(view.lineId(), 0.1, view.returnManageableOnly(), view.returnPage()));
        } else {
            contents[SLOT_DETAIL_SPEED_INFO] = buildItem(
                    resolveIcon("POWERED_RAIL", "PAPER"),
                    messages.format(player, "ui.button.speed-readonly-name", Double.valueOf(view.speed())),
                    Collections.singletonList(messages.format(player, "ui.button.speed-readonly-lore")));
        }

        // Creator / Transfer Creator (slot 16)
        if (view.canTransferCreator()) {
            contents[SLOT_DETAIL_OWNER] = buildItem(
                    resolveIcon("GOLDEN_HELMET", "GOLD_HELMET", "PLAYER_HEAD", "SKULL_ITEM", "PAPER"),
                    messages.format(player, "ui.button.transfer-creator-name"),
                    Collections.singletonList(messages.format(player, "ui.button.transfer-creator-lore")));
            actions.put(
                    Integer.valueOf(SLOT_DETAIL_OWNER),
                    PanelAction.openTransferCreator(view.lineId(), view.returnManageableOnly(), view.returnPage()));
        } else {
            contents[SLOT_DETAIL_OWNER] = buildItem(
                    resolveIcon("IRON_HELMET", "PLAYER_HEAD", "SKULL_ITEM", "PAPER"),
                    messages.format(player, "ui.button.creator-readonly-name", view.creatorLabel()),
                    Collections.singletonList(messages.format(player, "ui.button.creator-readonly-lore")));
        }

        // Fare controls (slots 20, 21, 22, 24)
        List<String> fareLore = Collections.singletonList(messages.format(
                player, "ui.button.fare-lore", view.effectiveFareText(), view.fareSourceLabel()));
        if (view.canFare()) {
            contents[SLOT_DETAIL_FARE_MINUS] = buildItem(
                    resolveIcon("IRON_INGOT", "GOLD_NUGGET", "PAPER"),
                    messages.format(player, "ui.button.fare-minus-name"),
                    fareLore);
            actions.put(
                    Integer.valueOf(SLOT_DETAIL_FARE_MINUS),
                    PanelAction.adjustFare(view.lineId(), -1.0, view.returnManageableOnly(), view.returnPage()));

            contents[SLOT_DETAIL_FARE_INFO] = buildItem(
                    resolveIcon("GOLD_INGOT", "EMERALD", "PAPER"),
                    messages.format(player, "ui.button.fare-readonly-name", view.effectiveFareText()),
                    fareLore);

            contents[SLOT_DETAIL_FARE_PLUS] = buildItem(
                    resolveIcon("EMERALD", "GOLD_INGOT", "PAPER"),
                    messages.format(player, "ui.button.fare-plus-name"),
                    fareLore);
            actions.put(
                    Integer.valueOf(SLOT_DETAIL_FARE_PLUS),
                    PanelAction.adjustFare(view.lineId(), 1.0, view.returnManageableOnly(), view.returnPage()));

            contents[SLOT_DETAIL_FARE_RESET] = buildItem(
                    resolveIcon("MILK_BUCKET", "BUCKET", "PAPER"),
                    messages.format(player, "ui.button.fare-reset-name"),
                    fareLore);
            actions.put(
                    Integer.valueOf(SLOT_DETAIL_FARE_RESET),
                    PanelAction.resetFare(view.lineId(), view.returnManageableOnly(), view.returnPage()));
        } else {
            contents[SLOT_DETAIL_FARE_PLUS] = buildItem(
                    resolveIcon("GOLD_INGOT", "EMERALD", "PAPER"),
                    messages.format(player, "ui.button.fare-readonly-name", view.effectiveFareText()),
                    Collections.singletonList(messages.format(
                            player, "ui.button.fare-readonly-lore", view.fareSourceLabel())));
        }

        // Refresh Signs (slot 28, gated by canUpdate)
        if (view.canUpdate()) {
            contents[SLOT_DETAIL_REFRESH] = buildItem(
                    resolveIcon("OAK_SIGN", "SIGN", "PAPER"),
                    messages.format(player, "ui.button.refresh-signs-name"),
                    Collections.singletonList(messages.format(player, "ui.button.refresh-signs-lore")));
            actions.put(
                    Integer.valueOf(SLOT_DETAIL_REFRESH),
                    PanelAction.refreshSigns(view.lineId(), view.returnManageableOnly(), view.returnPage()));
        }

        // Stations view (slot 30, always viewable)
        contents[SLOT_DETAIL_STATIONS] = buildItem(
                resolveIcon("BOOK", "PAPER"),
                messages.format(player, "ui.button.stations-name", Integer.valueOf(view.stationCount())),
                Collections.singletonList(messages.format(player, "ui.button.stations-lore")));
        actions.put(
                Integer.valueOf(SLOT_DETAIL_STATIONS),
                PanelAction.openStations(view.lineId(), 0, view.returnManageableOnly(), view.returnPage()));

        // Managers view (slot 32, gated by canTrust)
        if (view.canTrust()) {
            contents[SLOT_DETAIL_MANAGERS] = buildItem(
                    resolveIcon("NAME_TAG", "BOOK", "PAPER"),
                    messages.format(player, "ui.button.managers-name", Integer.valueOf(view.managerCount())),
                    Collections.singletonList(messages.format(player, "ui.button.managers-lore")));
            actions.put(
                    Integer.valueOf(SLOT_DETAIL_MANAGERS),
                    PanelAction.openManagers(view.lineId(), 0, view.returnManageableOnly(), view.returnPage()));
        }

        // Remove Line -> opens 2-step ConfirmRemove (slot 34, gated by canRemove)
        if (view.canRemove()) {
            contents[SLOT_DETAIL_REMOVE] = buildItem(
                    resolveIcon("BARRIER", "REDSTONE_BLOCK", "TNT", "PAPER"),
                    messages.format(player, "ui.button.remove-line-name"),
                    Collections.singletonList(messages.format(player, "ui.button.remove-line-lore")));
            actions.put(
                    Integer.valueOf(SLOT_DETAIL_REMOVE),
                    PanelAction.requestRemoveLine(view.lineId(), view.returnManageableOnly(), view.returnPage()));
        }

        // Bottom bar: Back (36), Close (40)
        contents[SLOT_DETAIL_BACK] = buildItem(
                resolveIcon("ARROW", "FEATHER", "PAPER"),
                messages.format(player, "ui.button.back"),
                Collections.<String>emptyList());
        actions.put(
                Integer.valueOf(SLOT_DETAIL_BACK),
                PanelAction.openBrowser(view.returnManageableOnly(), view.returnPage()));

        contents[SLOT_DETAIL_CLOSE] = buildItem(
                resolveIcon("BARRIER", "IRON_DOOR", "PAPER"),
                messages.format(player, "ui.button.close"),
                Collections.<String>emptyList());
        actions.put(Integer.valueOf(SLOT_DETAIL_CLOSE), PanelAction.close());

        openBuilt(player, contents, actions, title);
    }

    @Override
    public void openStations(
            Player player,
            PanelViewModel.StationsView view,
            PanelActionDispatcher actionDispatcher) {
        Objects.requireNonNull(player, "player");
        Objects.requireNonNull(view, "view");
        this.dispatcher = Objects.requireNonNull(actionDispatcher, "actionDispatcher");

        String title = truncateChestTitle(messages.format(player, "ui.title.stations", view.lineName()));
        Map<Integer, PanelAction> actions = new LinkedHashMap<Integer, PanelAction>();
        ItemStack[] contents = new ItemStack[BROWSER_SIZE];

        Material stationMat = resolveIcon("OAK_SIGN", "SIGN", "PAPER");
        Material fillerMat = resolveIcon("GRAY_STAINED_GLASS_PANE", "STAINED_GLASS_PANE", "GLASS_PANE", "THIN_GLASS", "PAPER");

        List<PanelViewModel.StationEntry> entries = view.stations();
        if (entries.isEmpty()) {
            contents[22] = buildItem(
                    resolveIcon("PAPER", "STONE"),
                    messages.format(player, "ui.dialog.stations-empty"),
                    Collections.<String>emptyList());
        } else {
            int limit = Math.min(entries.size(), BROWSER_CONTENT_SLOTS);
            for (int i = 0; i < limit; i++) {
                PanelViewModel.StationEntry station = entries.get(i);
                List<String> lore = new ArrayList<String>(station.platforms().size());
                for (PanelViewModel.PlatformEntry p : station.platforms()) {
                    lore.add(messages.format(
                            player,
                            "ui.button.station-platform-line",
                            Integer.valueOf(p.tagNumber()),
                            p.boundLabel(),
                            p.directionShort(),
                            p.destinationLabel()));
                }
                contents[i] = buildItem(
                        stationMat,
                        messages.format(player, "ui.button.station-item-name", Integer.valueOf(station.index()), station.name()),
                        lore);
            }
        }

        fillRange(contents, BROWSER_CONTENT_SLOTS, BROWSER_SIZE, fillerMat);

        if (view.page() > 0) {
            contents[SLOT_NAV_PREV] = buildItem(
                    resolveIcon("ARROW", "PAPER"),
                    messages.format(player, "ui.button.prev-page"),
                    Collections.singletonList(messages.format(
                            player, "ui.button.page-lore",
                            Integer.valueOf(view.page()), Integer.valueOf(view.totalPages()))));
            actions.put(
                    Integer.valueOf(SLOT_NAV_PREV),
                    PanelAction.openStations(view.lineId(), view.page() - 1, view.returnManageableOnly(), view.returnPage()));
        }

        contents[SLOT_NAV_SECONDARY] = buildItem(
                resolveIcon("ARROW", "FEATHER", "PAPER"),
                messages.format(player, "ui.button.back"),
                Collections.<String>emptyList());
        actions.put(
                Integer.valueOf(SLOT_NAV_SECONDARY),
                PanelAction.openDetail(view.lineId(), view.returnManageableOnly(), view.returnPage()));

        contents[SLOT_NAV_CLOSE] = buildItem(
                resolveIcon("BARRIER", "IRON_DOOR", "PAPER"),
                messages.format(player, "ui.button.close"),
                Collections.<String>emptyList());
        actions.put(Integer.valueOf(SLOT_NAV_CLOSE), PanelAction.close());

        if (view.page() + 1 < view.totalPages()) {
            contents[SLOT_NAV_NEXT] = buildItem(
                    resolveIcon("ARROW", "PAPER"),
                    messages.format(player, "ui.button.next-page"),
                    Collections.singletonList(messages.format(
                            player, "ui.button.page-lore",
                            Integer.valueOf(view.page() + 2), Integer.valueOf(view.totalPages()))));
            actions.put(
                    Integer.valueOf(SLOT_NAV_NEXT),
                    PanelAction.openStations(view.lineId(), view.page() + 1, view.returnManageableOnly(), view.returnPage()));
        }

        openBuilt(player, contents, actions, title);
    }

    @Override
    public void openManagers(
            Player player,
            PanelViewModel.ManagersView view,
            PanelActionDispatcher actionDispatcher) {
        Objects.requireNonNull(player, "player");
        Objects.requireNonNull(view, "view");
        this.dispatcher = Objects.requireNonNull(actionDispatcher, "actionDispatcher");

        String title = truncateChestTitle(messages.format(player, "ui.title.managers", view.lineName()));
        Map<Integer, PanelAction> actions = new LinkedHashMap<Integer, PanelAction>();
        ItemStack[] contents = new ItemStack[MANAGERS_SIZE];

        Material fillerMat = resolveIcon("GRAY_STAINED_GLASS_PANE", "STAINED_GLASS_PANE", "GLASS_PANE", "THIN_GLASS", "PAPER");
        Material mgrMat = resolveIcon("PLAYER_HEAD", "SKULL_ITEM", "PAPER");
        Material addMat = resolveIcon("EMERALD", "LIME_WOOL", "WOOL", "PAPER");

        // Rows 0..1 (slots 0..17): current trusted managers (click to remove)
        List<PanelViewModel.PlayerEntry> managers = view.managers();
        if (managers.isEmpty()) {
            contents[4] = buildItem(
                    resolveIcon("PAPER", "STONE"),
                    messages.format(player, "ui.dialog.managers-empty"),
                    Collections.<String>emptyList());
        } else {
            int limit = Math.min(managers.size(), MANAGERS_SLOT_COUNT);
            for (int i = 0; i < limit; i++) {
                PanelViewModel.PlayerEntry entry = managers.get(i);
                contents[i] = buildItem(
                        mgrMat,
                        messages.format(player, "ui.button.manager-item-name", entry.displayName()),
                        Collections.singletonList(messages.format(player, "ui.button.manager-item-lore")));
                actions.put(
                        Integer.valueOf(i),
                        PanelAction.removeManager(
                                view.lineId(),
                                entry.uuid(),
                                entry.displayName(),
                                view.page(),
                                view.returnManageableOnly(),
                                view.returnPage()));
            }
        }

        // Row 2 divider (slots 18..26)
        fillRange(contents, MANAGERS_SLOT_COUNT, MANAGERS_ONLINE_START, fillerMat);

        // Rows 3..4 (slots 27..44): online player quick-add buttons
        List<PanelViewModel.PlayerEntry> online = view.onlineCandidates();
        int onlineLimit = Math.min(online.size(), MANAGERS_ONLINE_COUNT);
        for (int i = 0; i < onlineLimit; i++) {
            PanelViewModel.PlayerEntry candidate = online.get(i);
            int slot = MANAGERS_ONLINE_START + i;
            contents[slot] = buildItem(
                    addMat,
                    messages.format(player, "ui.button.online-add-name", candidate.displayName()),
                    Collections.singletonList(messages.format(player, "ui.button.online-add-lore")));
            actions.put(
                    Integer.valueOf(slot),
                    PanelAction.addManagerUuid(
                            view.lineId(),
                            candidate.uuid(),
                            candidate.displayName(),
                            view.page(),
                            view.returnManageableOnly(),
                            view.returnPage()));
        }

        // Row 5 nav bar (slots 45..53)
        fillRange(contents, BROWSER_CONTENT_SLOTS, MANAGERS_SIZE, fillerMat);

        if (view.page() > 0) {
            contents[SLOT_NAV_PREV] = buildItem(
                    resolveIcon("ARROW", "PAPER"),
                    messages.format(player, "ui.button.prev-page"),
                    Collections.singletonList(messages.format(
                            player, "ui.button.page-lore",
                            Integer.valueOf(view.page()), Integer.valueOf(view.totalPages()))));
            actions.put(
                    Integer.valueOf(SLOT_NAV_PREV),
                    PanelAction.openManagers(view.lineId(), view.page() - 1, view.returnManageableOnly(), view.returnPage()));
        }

        contents[SLOT_NAV_SECONDARY] = buildItem(
                resolveIcon("ARROW", "FEATHER", "PAPER"),
                messages.format(player, "ui.button.back"),
                Collections.<String>emptyList());
        actions.put(
                Integer.valueOf(SLOT_NAV_SECONDARY),
                PanelAction.openDetail(view.lineId(), view.returnManageableOnly(), view.returnPage()));

        contents[SLOT_NAV_CLOSE] = buildItem(
                resolveIcon("BARRIER", "IRON_DOOR", "PAPER"),
                messages.format(player, "ui.button.close"),
                Collections.<String>emptyList());
        actions.put(Integer.valueOf(SLOT_NAV_CLOSE), PanelAction.close());

        if (view.page() + 1 < view.totalPages()) {
            contents[SLOT_NAV_NEXT] = buildItem(
                    resolveIcon("ARROW", "PAPER"),
                    messages.format(player, "ui.button.next-page"),
                    Collections.singletonList(messages.format(
                            player, "ui.button.page-lore",
                            Integer.valueOf(view.page() + 2), Integer.valueOf(view.totalPages()))));
            actions.put(
                    Integer.valueOf(SLOT_NAV_NEXT),
                    PanelAction.openManagers(view.lineId(), view.page() + 1, view.returnManageableOnly(), view.returnPage()));
        }

        openBuilt(player, contents, actions, title);
    }

    @Override
    public void openTransferCreator(
            Player player,
            PanelViewModel.TransferCreatorView view,
            PanelActionDispatcher actionDispatcher) {
        Objects.requireNonNull(player, "player");
        Objects.requireNonNull(view, "view");
        this.dispatcher = Objects.requireNonNull(actionDispatcher, "actionDispatcher");

        String title = truncateChestTitle(messages.format(player, "ui.title.transfer-creator", view.lineName()));
        Map<Integer, PanelAction> actions = new LinkedHashMap<Integer, PanelAction>();
        ItemStack[] contents = new ItemStack[BROWSER_SIZE];

        Material fillerMat = resolveIcon("GRAY_STAINED_GLASS_PANE", "STAINED_GLASS_PANE", "GLASS_PANE", "THIN_GLASS", "PAPER");
        Material headMat = resolveIcon("PLAYER_HEAD", "SKULL_ITEM", "EMERALD", "PAPER");

        // Row 0: header + info item (slot 4) + optional OP Transfer-to-Server button (slot 6)
        fillRange(contents, 0, 9, fillerMat);
        contents[4] = buildItem(
                resolveIcon("GOLDEN_HELMET", "GOLD_HELMET", "BOOK", "PAPER"),
                messages.format(player, "ui.button.transfer-creator-info-name", view.lineName()),
                messages.lines(
                        player,
                        "ui.button.transfer-creator-info-lore",
                        view.creatorLabel(),
                        Integer.valueOf(view.managerCount()),
                        view.lineName()));
        if (view.canTransferToServerNow()) {
            contents[SLOT_TRANSFER_SERVER] = buildItem(
                    resolveIcon("BEACON", "NETHER_STAR", "EMERALD_BLOCK", "PAPER"),
                    messages.format(player, "ui.dialog.transfer-creator-server"),
                    Collections.singletonList(messages.format(player, "ui.button.transfer-creator-server-lore")));
            actions.put(
                    Integer.valueOf(SLOT_TRANSFER_SERVER),
                    PanelAction.transferCreatorServer(
                            view.lineId(), view.returnManageableOnly(), view.returnPage()));
        }

        // Rows 1..4 (slots 9..44): clickable candidate players
        List<PanelViewModel.PlayerEntry> candidates = view.candidates();
        if (candidates.isEmpty()) {
            contents[22] = buildItem(
                    resolveIcon("PAPER", "STONE"),
                    messages.format(player, "ui.button.transfer-creator-empty-name"),
                    Collections.singletonList(messages.format(
                            player, "ui.button.transfer-creator-empty-lore", view.lineName())));
        } else {
            int limit = Math.min(candidates.size(), 36);
            for (int i = 0; i < limit; i++) {
                PanelViewModel.PlayerEntry candidate = candidates.get(i);
                int slot = 9 + i;
                contents[slot] = buildItem(
                        headMat,
                        messages.format(player, "ui.dialog.transfer-creator-pick", candidate.displayName()),
                        Collections.singletonList(messages.format(
                                player, "ui.button.transfer-creator-pick-lore", candidate.displayName())));
                actions.put(
                        Integer.valueOf(slot),
                        PanelAction.transferCreatorUuid(
                                view.lineId(),
                                candidate.uuid(),
                                candidate.displayName(),
                                view.returnManageableOnly(),
                                view.returnPage()));
            }
        }

        // Row 5 nav bar
        fillRange(contents, BROWSER_CONTENT_SLOTS, BROWSER_SIZE, fillerMat);
        contents[SLOT_NAV_SECONDARY] = buildItem(
                resolveIcon("ARROW", "FEATHER", "PAPER"),
                messages.format(player, "ui.button.back"),
                Collections.<String>emptyList());
        actions.put(
                Integer.valueOf(SLOT_NAV_SECONDARY),
                PanelAction.openDetail(view.lineId(), view.returnManageableOnly(), view.returnPage()));

        contents[SLOT_NAV_CLOSE] = buildItem(
                resolveIcon("BARRIER", "IRON_DOOR", "PAPER"),
                messages.format(player, "ui.button.close"),
                Collections.<String>emptyList());
        actions.put(Integer.valueOf(SLOT_NAV_CLOSE), PanelAction.close());

        openBuilt(player, contents, actions, title);
    }

    @Override
    public void openConfirmRemove(
            Player player,
            PanelViewModel.ConfirmRemoveView view,
            PanelActionDispatcher actionDispatcher) {
        Objects.requireNonNull(player, "player");
        Objects.requireNonNull(view, "view");
        this.dispatcher = Objects.requireNonNull(actionDispatcher, "actionDispatcher");

        String title = truncateChestTitle(messages.format(player, "ui.title.confirm-remove"));
        Map<Integer, PanelAction> actions = new LinkedHashMap<Integer, PanelAction>();
        ItemStack[] contents = new ItemStack[CONFIRM_SIZE];

        Material fillerMat = resolveIcon("GRAY_STAINED_GLASS_PANE", "STAINED_GLASS_PANE", "GLASS_PANE", "THIN_GLASS", "PAPER");
        fillRange(contents, 0, CONFIRM_SIZE, fillerMat);

        contents[SLOT_CONFIRM_YES] = buildItem(
                resolveIcon("RED_WOOL", "WOOL", "BARRIER", "REDSTONE_BLOCK", "PAPER"),
                messages.format(player, "ui.button.confirm-yes-name"),
                Collections.singletonList(messages.format(player, "ui.button.confirm-yes-lore", view.lineName())));
        actions.put(
                Integer.valueOf(SLOT_CONFIRM_YES),
                PanelAction.confirmRemoveLine(view.lineId(), view.returnManageableOnly(), view.returnPage()));

        contents[SLOT_CONFIRM_INFO] = buildItem(
                resolveIcon("BARRIER", "PAPER"),
                messages.format(player, "ui.button.confirm-remove-info-name", view.lineName()),
                messages.lines(
                        player,
                        "ui.button.confirm-remove-info-lore",
                        Integer.valueOf(view.stationCount()),
                        Integer.valueOf(view.platformCount()),
                        Integer.valueOf(view.routerCount())));

        contents[SLOT_CONFIRM_NO] = buildItem(
                resolveIcon("LIME_WOOL", "WOOL", "ARROW", "PAPER"),
                messages.format(player, "ui.button.confirm-no-name"),
                Collections.singletonList(messages.format(player, "ui.button.confirm-no-lore")));
        actions.put(
                Integer.valueOf(SLOT_CONFIRM_NO),
                PanelAction.openDetail(view.lineId(), view.returnManageableOnly(), view.returnPage()));

        openBuilt(player, contents, actions, title);
    }

    @Override
    public void openSettings(
            Player player,
            PanelViewModel.SettingsView view,
            PanelActionDispatcher actionDispatcher) {
        Objects.requireNonNull(player, "player");
        Objects.requireNonNull(view, "view");
        this.dispatcher = Objects.requireNonNull(actionDispatcher, "actionDispatcher");

        PanelViewModel.SettingsTab tab = view.activeTab();
        String titleKey = tab == PanelViewModel.SettingsTab.CART
                ? "ui.title.settings-cart"
                : (tab == PanelViewModel.SettingsTab.PSD ? "ui.title.settings-psd" : "ui.title.settings-fare");
        String title = truncateChestTitle(messages.format(player, titleKey));

        Map<Integer, PanelAction> leftActions = new LinkedHashMap<Integer, PanelAction>();
        Map<Integer, PanelAction> rightActions = new LinkedHashMap<Integer, PanelAction>();
        Map<Integer, PanelAction> shiftLeftActions = new LinkedHashMap<Integer, PanelAction>();
        Map<Integer, PanelAction> shiftRightActions = new LinkedHashMap<Integer, PanelAction>();
        ItemStack[] contents = new ItemStack[SETTINGS_SIZE];

        Material fillerMat = resolveIcon("GRAY_STAINED_GLASS_PANE", "STAINED_GLASS_PANE", "GLASS_PANE", "THIN_GLASS", "PAPER");
        fillRange(contents, 0, SETTINGS_SIZE, fillerMat);

        // Row 0: Tab switchers
        placeSettingsTab(
                player, contents, leftActions, SLOT_SETTINGS_TAB_FARE, view,
                PanelViewModel.SettingsTab.FARE, "ui.settings.tab-fare",
                resolveIcon("GOLD_INGOT", "EMERALD", "PAPER"));
        placeSettingsTab(
                player, contents, leftActions, SLOT_SETTINGS_TAB_CART, view,
                PanelViewModel.SettingsTab.CART, "ui.settings.tab-cart",
                resolveIcon("MINECART", "POWERED_RAIL", "PAPER"));
        placeSettingsTab(
                player, contents, leftActions, SLOT_SETTINGS_TAB_PSD, view,
                PanelViewModel.SettingsTab.PSD, "ui.settings.tab-psd",
                resolveIcon("IRON_DOOR", "GLASS", "PAPER"));

        // Rows 1..3: Settings controls for active tab
        List<String> keys = MetroPanelController.settingKeysForTab(tab);
        int limit = Math.min(keys.size(), SETTINGS_SLOTS.length);
        for (int i = 0; i < limit; i++) {
            String configKey = keys.get(i);
            ConfigService.SettingDef def = ConfigService.findSettingDef(configKey);
            if (def == null) {
                continue;
            }
            int slot = SETTINGS_SLOTS[i];
            placeSettingControl(
                    player,
                    view,
                    def,
                    slot,
                    contents,
                    leftActions,
                    rightActions,
                    shiftLeftActions,
                    shiftRightActions);
        }

        // On Fare tab, place live Vault & active payment summary icon in slot 25
        if (tab == PanelViewModel.SettingsTab.FARE) {
            List<String> statusLore = messages.lines(
                    player,
                    "ui.settings.chest-status-lore",
                    messages.format(player, view.vaultStatusKey()),
                    messages.format(player, view.activePaymentStatusKey()));
            contents[SLOT_SETTINGS_STATUS] = buildItem(
                    resolveIcon("BOOK", "PAPER"),
                    messages.format(player, "ui.settings.chest-status-name"),
                    statusLore);
        }

        // Row 4: Back & Close
        contents[SLOT_DETAIL_BACK] = buildItem(
                resolveIcon("ARROW", "FEATHER", "PAPER"),
                messages.format(player, "ui.button.back"),
                Collections.<String>emptyList());
        leftActions.put(
                Integer.valueOf(SLOT_DETAIL_BACK),
                PanelAction.openBrowser(view.returnManageableOnly(), view.returnPage()));

        contents[SLOT_DETAIL_CLOSE] = buildItem(
                resolveIcon("BARRIER", "IRON_DOOR", "PAPER"),
                messages.format(player, "ui.button.close"),
                Collections.<String>emptyList());
        leftActions.put(Integer.valueOf(SLOT_DETAIL_CLOSE), PanelAction.close());

        openBuilt(player, contents, leftActions, rightActions, shiftLeftActions, shiftRightActions, title);
    }

    private void placeSettingsTab(
            Player player,
            ItemStack[] contents,
            Map<Integer, PanelAction> actions,
            int slot,
            PanelViewModel.SettingsView view,
            PanelViewModel.SettingsTab targetTab,
            String labelKey,
            Material icon) {
        String baseLabel = messages.format(player, labelKey);
        boolean active = view.activeTab() == targetTab;
        String displayName = active
                ? messages.format(player, "ui.settings.tab-active-format", baseLabel)
                : baseLabel;
        String loreKey = active ? "ui.settings.tab-current-lore" : "ui.settings.tab-switch-lore";
        contents[slot] = buildItem(icon, displayName, Collections.singletonList(messages.format(player, loreKey)));
        actions.put(
                Integer.valueOf(slot),
                PanelAction.openSettings(targetTab, view.returnManageableOnly(), view.returnPage()));
    }

    private void placeSettingControl(
            Player player,
            PanelViewModel.SettingsView view,
            ConfigService.SettingDef def,
            int slot,
            ItemStack[] contents,
            Map<Integer, PanelAction> leftActions,
            Map<Integer, PanelAction> rightActions,
            Map<Integer, PanelAction> shiftLeftActions,
            Map<Integer, PanelAction> shiftRightActions) {
        String key = def.key();
        String inputKey = MetroPanelController.settingInputKey(key);
        MetroConfig cfg = view.config();
        String rawVal = ConfigService.formatCurrentValue(cfg, key);
        String label = messages.format(player, "ui.settings.label." + inputKey);
        String displayVal = formatChestValue(player, def, inputKey, rawVal);
        String itemName = messages.format(player, "ui.settings.chest-item-name", label, displayVal);
        PanelViewModel.SettingsTab tab = view.activeTab();
        boolean retOwn = view.returnManageableOnly();
        int retPage = view.returnPage();

        if (def.type() == ConfigService.ValueType.BOOLEAN) {
            boolean enabled = "true".equalsIgnoreCase(rawVal);
            Material mat = enabled
                    ? resolveIcon("LIME_DYE", "LIME_WOOL", "EMERALD", "WOOL", "PAPER")
                    : resolveIcon("GRAY_DYE", "RED_WOOL", "REDSTONE", "WOOL", "PAPER");
            List<String> lore = new ArrayList<String>(2);
            lore.add(messages.format(player, "ui.settings.chest-key-lore", key));
            lore.add(messages.format(player, "ui.settings.chest-toggle-lore"));
            contents[slot] = buildItem(mat, itemName, lore);
            PanelAction toggle = PanelAction.updateSetting(tab, key, Boolean.toString(!enabled), retOwn, retPage);
            leftActions.put(Integer.valueOf(slot), toggle);
            return;
        }

        if (def.type() == ConfigService.ValueType.ENUM) {
            List<String> opts = def.allowedValues();
            int curIdx = indexOfIgnoreCase(opts, rawVal);
            String nextOpt = opts.get((curIdx + 1) % opts.size());
            String prevOpt = opts.get((curIdx - 1 + opts.size()) % opts.size());
            List<String> lore = new ArrayList<String>(2);
            lore.add(messages.format(player, "ui.settings.chest-key-lore", key));
            lore.add(messages.format(player, "ui.settings.chest-cycle-lore"));
            contents[slot] = buildItem(resolveIcon("COMPASS", "NAME_TAG", "PAPER"), itemName, lore);
            leftActions.put(Integer.valueOf(slot), PanelAction.updateSetting(tab, key, nextOpt, retOwn, retPage));
            rightActions.put(Integer.valueOf(slot), PanelAction.updateSetting(tab, key, prevOpt, retOwn, retPage));
            return;
        }

        if (def.type() == ConfigService.ValueType.MATERIAL) {
            List<String> presets = ConfigService.MATERIAL_PRESETS;
            int curIdx = indexOfIgnoreCase(presets, rawVal);
            String nextMat = curIdx < 0 ? presets.get(0) : presets.get((curIdx + 1) % presets.size());
            String prevMat = curIdx < 0 ? presets.get(presets.size() - 1)
                    : presets.get((curIdx - 1 + presets.size()) % presets.size());
            List<String> lore = new ArrayList<String>(3);
            lore.add(messages.format(player, "ui.settings.chest-key-lore", key));
            lore.add(messages.format(player, "ui.settings.chest-cycle-lore"));
            lore.add(messages.format(player, "ui.settings.chest-command-hint", key));
            contents[slot] = buildItem(resolveIcon(rawVal, "EMERALD", "PAPER"), itemName, lore);
            leftActions.put(Integer.valueOf(slot), PanelAction.updateSetting(tab, key, nextMat, retOwn, retPage));
            rightActions.put(Integer.valueOf(slot), PanelAction.updateSetting(tab, key, prevMat, retOwn, retPage));
            return;
        }

        if (def.type() == ConfigService.ValueType.INT) {
            int cur = Integer.parseInt(rawVal);
            int small = intSmallStep(key);
            int big = intBigStep(key);
            int min = (int) def.minValue();
            int max = (int) def.maxValue();
            List<String> lore = new ArrayList<String>(3);
            lore.add(messages.format(player, "ui.settings.chest-key-lore", key));
            lore.add(messages.format(
                    player, "ui.settings.chest-step-lore", Integer.toString(small), Integer.toString(big)));
            lore.add(messages.format(player, "ui.settings.chest-command-hint", key));
            contents[slot] = buildItem(resolveIcon("CLOCK", "WATCH", "PAPER"), itemName, lore);
            leftActions.put(
                    Integer.valueOf(slot),
                    PanelAction.updateSetting(tab, key, Integer.toString(clampInt(cur + small, min, max)), retOwn, retPage));
            rightActions.put(
                    Integer.valueOf(slot),
                    PanelAction.updateSetting(tab, key, Integer.toString(clampInt(cur - small, min, max)), retOwn, retPage));
            shiftLeftActions.put(
                    Integer.valueOf(slot),
                    PanelAction.updateSetting(tab, key, Integer.toString(clampInt(cur + big, min, max)), retOwn, retPage));
            shiftRightActions.put(
                    Integer.valueOf(slot),
                    PanelAction.updateSetting(tab, key, Integer.toString(clampInt(cur - big, min, max)), retOwn, retPage));
            return;
        }

        // DOUBLE
        double cur = Double.parseDouble(rawVal);
        double small = doubleSmallStep(key);
        double big = doubleBigStep(key);
        List<String> lore = new ArrayList<String>(3);
        lore.add(messages.format(player, "ui.settings.chest-key-lore", key));
        lore.add(messages.format(
                player,
                "ui.settings.chest-step-lore",
                ConfigService.formatDouble(small),
                ConfigService.formatDouble(big)));
        lore.add(messages.format(player, "ui.settings.chest-command-hint", key));
        Material icon = key.startsWith("cart.")
                ? resolveIcon("POWERED_RAIL", "SUGAR", "PAPER")
                : resolveIcon("GOLD_NUGGET", "GOLD_INGOT", "PAPER");
        contents[slot] = buildItem(icon, itemName, lore);
        leftActions.put(
                Integer.valueOf(slot),
                PanelAction.updateSetting(tab, key, nextDoubleStep(cfg, def, cur, small), retOwn, retPage));
        rightActions.put(
                Integer.valueOf(slot),
                PanelAction.updateSetting(tab, key, nextDoubleStep(cfg, def, cur, -small), retOwn, retPage));
        shiftLeftActions.put(
                Integer.valueOf(slot),
                PanelAction.updateSetting(tab, key, nextDoubleStep(cfg, def, cur, big), retOwn, retPage));
        shiftRightActions.put(
                Integer.valueOf(slot),
                PanelAction.updateSetting(tab, key, nextDoubleStep(cfg, def, cur, -big), retOwn, retPage));
    }

    private String formatChestValue(
            Player player,
            ConfigService.SettingDef def,
            String inputKey,
            String rawVal) {
        if (def.type() == ConfigService.ValueType.BOOLEAN) {
            return messages.format(
                    player,
                    "true".equalsIgnoreCase(rawVal) ? "ui.settings.bool-on" : "ui.settings.bool-off");
        }
        if (def.type() == ConfigService.ValueType.ENUM) {
            return messages.format(player, "ui.settings.opt." + inputKey + "_" + rawVal.replace('-', '_'));
        }
        return rawVal;
    }

    private static String nextDoubleStep(
            MetroConfig cfg,
            ConfigService.SettingDef def,
            double current,
            double delta) {
        String key = def.key();
        double min = def.minValue();
        double max = def.maxValue();
        if ("cart.default-speed".equals(key)) {
            max = cfg.cart().maxSpeed();
        } else if ("fare.min-price".equals(key) && cfg.fare().maxPrice() > 0.0) {
            max = cfg.fare().maxPrice();
        } else if ("fare.max-price".equals(key)) {
            double minPrice = cfg.fare().minPrice();
            if (delta > 0.0 && current == 0.0 && minPrice > 0.0) {
                double jumped = Math.max(delta, minPrice);
                return ConfigService.formatDouble(Math.min(max, jumped));
            }
            double next = Math.round((current + delta) * 100.0) / 100.0;
            if (delta < 0.0 && (next <= 0.0 || (minPrice > 0.0 && next < minPrice))) {
                return "0.0";
            }
            return ConfigService.formatDouble(Math.max(min, Math.min(max, next)));
        }
        double rawNext = current + delta;
        double rounded = Math.round(rawNext * 100.0) / 100.0;
        double clamped = Math.max(min, Math.min(max, rounded));
        return ConfigService.formatDouble(clamped);
    }

    private static int intSmallStep(String key) {
        if ("cart.idle-timeout-seconds".equals(key) || "psd.open-timeout-seconds".equals(key)) {
            return 5;
        }
        if ("psd.close-delay-ticks".equals(key)) {
            return 10;
        }
        return 1;
    }

    private static int intBigStep(String key) {
        if ("cart.idle-timeout-seconds".equals(key)) {
            return 30;
        }
        if ("psd.open-timeout-seconds".equals(key)) {
            return 15;
        }
        if ("psd.close-delay-ticks".equals(key)) {
            return 20;
        }
        if ("fare.item.amount".equals(key)) {
            return 8;
        }
        if ("psd.manual-door-close-seconds".equals(key)) {
            return 5;
        }
        return 2;
    }

    private static double doubleSmallStep(String key) {
        if ("cart.default-speed".equals(key)) {
            return 0.1;
        }
        if ("cart.max-speed".equals(key)) {
            return 0.2;
        }
        return 1.0;
    }

    private static double doubleBigStep(String key) {
        if ("cart.default-speed".equals(key)) {
            return 0.5;
        }
        if ("cart.max-speed".equals(key)) {
            return 1.0;
        }
        return 10.0;
    }

    private static int clampInt(int value, int min, int max) {
        return Math.max(min, Math.min(max, value));
    }

    private static int indexOfIgnoreCase(List<String> list, String target) {
        for (int i = 0; i < list.size(); i++) {
            if (list.get(i).equalsIgnoreCase(target)) {
                return i;
            }
        }
        return -1;
    }

    @Override
    public void close(Player player) {
        if (player == null) {
            return;
        }
        ActiveSession removed = activeSessions.remove(player.getUniqueId());
        if (removed != null) {
            InventoryView open = player.getOpenInventory();
            if (open != null && open.getTopInventory() != null
                    && open.getTopInventory().getHolder() == removed.holder) {
                player.closeInventory();
            }
        }
    }

    @Override
    public void closeAll() {
        List<ActiveSession> snapshot = new ArrayList<ActiveSession>(activeSessions.values());
        activeSessions.clear();
        for (ActiveSession session : snapshot) {
            Player player = session.player;
            if (player != null) {
                try {
                    InventoryView open = player.getOpenInventory();
                    if (open != null && open.getTopInventory() != null
                            && open.getTopInventory().getHolder() instanceof MetroInventoryHolder) {
                        player.closeInventory();
                    }
                } catch (RuntimeException ignored) {
                    // Player may already be disconnected during server shutdown
                }
            }
        }
    }

    public boolean hasActiveSession(UUID playerId) {
        return playerId != null && activeSessions.containsKey(playerId);
    }

    /**
     * Resolves the first existing cross-version item material via {@link BlockCompat#resolveMaterial}
     * that satisfies {@link BlockCompat#isItemMaterial(Material)}, with safe fallback to
     * {@code PAPER} or {@code STONE}.
     */
    public static Material resolveIcon(String... candidates) {
        if (candidates != null) {
            for (int i = 0; i < candidates.length; i++) {
                Material matched = BlockCompat.resolveMaterial(candidates[i]);
                if (matched != null && BlockCompat.isItemMaterial(matched)) {
                    return matched;
                }
            }
        }
        Material fallback = BlockCompat.resolveMaterial("PAPER", "STONE");
        return fallback != null ? fallback : Material.AIR;
    }

    /**
     * Truncates a chest GUI title safely to {@value #MAX_LEGACY_TITLE_LENGTH} characters (MC 1.11.2
     * - 1.12.x hard limit) without leaving a dangling trailing color control character.
     */
    public static String truncateChestTitle(String rawTitle) {
        if (rawTitle == null || rawTitle.length() <= MAX_LEGACY_TITLE_LENGTH) {
            return rawTitle == null ? "" : rawTitle;
        }
        String cut = rawTitle.substring(0, MAX_LEGACY_TITLE_LENGTH);
        if (!cut.isEmpty() && cut.charAt(cut.length() - 1) == ChatColor.COLOR_CHAR) {
            cut = cut.substring(0, cut.length() - 1);
        }
        return cut;
    }

    private void openBuilt(Player player, ItemStack[] contents, Map<Integer, PanelAction> actions, String title) {
        openBuilt(player, contents, actions, null, null, null, title);
    }

    private void openBuilt(
            Player player,
            ItemStack[] contents,
            Map<Integer, PanelAction> leftActions,
            Map<Integer, PanelAction> rightActions,
            Map<Integer, PanelAction> shiftLeftActions,
            Map<Integer, PanelAction> shiftRightActions,
            String title) {
        MetroInventoryHolder finalHolder = new MetroInventoryHolder(
                player.getUniqueId(), leftActions, rightActions, shiftLeftActions, shiftRightActions);
        Inventory finalInv = inventoryFactory.create(finalHolder, contents.length, title);
        finalHolder.bindInventory(finalInv);
        for (int i = 0; i < contents.length; i++) {
            if (contents[i] != null) {
                finalInv.setItem(i, contents[i]);
            }
        }
        activeSessions.put(player.getUniqueId(), new ActiveSession(player, finalHolder));
        player.openInventory(finalInv);
    }

    private void fillRange(ItemStack[] contents, int startInclusive, int endExclusive, Material fillerMat) {
        ItemStack filler = buildItem(fillerMat, " ", Collections.<String>emptyList());
        for (int i = startInclusive; i < endExclusive; i++) {
            contents[i] = filler;
        }
    }

    private ItemStack buildItem(Material material, String displayName, List<String> lore) {
        return itemFactory.create(material, displayName, lore);
    }

    private void handleClick(InventoryClickEvent event) {
        InventoryView view = event.getView();
        Inventory top = view != null ? view.getTopInventory() : null;
        if (top == null || !(top.getHolder() instanceof MetroInventoryHolder)) {
            return;
        }
        // Strictly cancel EVERY click type (normal, shift, hotbar swap, offhand, double-click, drop)
        event.setCancelled(true);
        event.setResult(Event.Result.DENY);

        HumanEntity clicker = event.getWhoClicked();
        if (!(clicker instanceof Player)) {
            return;
        }
        Player player = (Player) clicker;
        MetroInventoryHolder holder = (MetroInventoryHolder) top.getHolder();
        if (!holder.isOwner(player.getUniqueId())) {
            return;
        }
        Inventory clicked = event.getClickedInventory();
        if (clicked == null || !clicked.equals(top)) {
            return;
        }
        int rawSlot = event.getRawSlot();
        if (rawSlot < 0 || rawSlot >= top.getSize()) {
            return;
        }
        PanelAction action = holder.actionAt(rawSlot, event.isRightClick(), event.isShiftClick());
        PanelActionDispatcher currentDispatcher = this.dispatcher;
        if (action != null && currentDispatcher != null) {
            currentDispatcher.dispatch(player, action);
        }
    }

    private void handleDrag(InventoryDragEvent event) {
        InventoryView view = event.getView();
        Inventory top = view != null ? view.getTopInventory() : null;
        if (top != null && top.getHolder() instanceof MetroInventoryHolder) {
            event.setCancelled(true);
            event.setResult(Event.Result.DENY);
        }
    }

    private void handleClose(InventoryCloseEvent event) {
        Inventory inv = event.getInventory();
        if (inv == null || !(inv.getHolder() instanceof MetroInventoryHolder)) {
            return;
        }
        HumanEntity human = event.getPlayer();
        if (human == null) {
            return;
        }
        UUID playerId = human.getUniqueId();
        ActiveSession current = activeSessions.get(playerId);
        if (current != null && current.holder == inv.getHolder()) {
            activeSessions.remove(playerId, current);
        }
    }

    private void handleQuit(PlayerQuitEvent event) {
        Player player = event.getPlayer();
        if (player != null) {
            activeSessions.remove(player.getUniqueId());
        }
    }

    private static ItemFactory defaultItemFactory() {
        return new ItemFactory() {
            @Override
            public ItemStack create(Material material, String displayName, List<String> lore) {
                ItemStack stack = new ItemStack(material, 1);
                ItemMeta meta = stack.getItemMeta();
                if (meta != null) {
                    if (displayName != null) {
                        meta.setDisplayName(displayName);
                    }
                    if (lore != null && !lore.isEmpty()) {
                        meta.setLore(lore);
                    }
                    stack.setItemMeta(meta);
                }
                return stack;
            }
        };
    }

    private static final class ActiveSession {
        private final Player player;
        private final MetroInventoryHolder holder;

        private ActiveSession(Player player, MetroInventoryHolder holder) {
            this.player = player;
            this.holder = holder;
        }
    }

    /**
     * Public static final listener class for Paper ASM fast-path event dispatch.
     */
    public static final class ChestGuiListener implements Listener {

        private final ChestGuiBackend backend;

        ChestGuiListener(ChestGuiBackend backend) {
            this.backend = backend;
        }

        @EventHandler(priority = EventPriority.HIGHEST)
        public void onInventoryClick(InventoryClickEvent event) {
            backend.handleClick(event);
        }

        @EventHandler(priority = EventPriority.HIGHEST)
        public void onInventoryDrag(InventoryDragEvent event) {
            backend.handleDrag(event);
        }

        @EventHandler(priority = EventPriority.MONITOR)
        public void onInventoryClose(InventoryCloseEvent event) {
            backend.handleClose(event);
        }

        @EventHandler(priority = EventPriority.MONITOR)
        public void onPlayerQuit(PlayerQuitEvent event) {
            backend.handleQuit(event);
        }
    }
}
