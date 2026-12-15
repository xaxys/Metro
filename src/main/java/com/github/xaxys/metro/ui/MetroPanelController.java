package com.github.xaxys.metro.ui;

import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.UUID;
import java.util.function.BooleanSupplier;
import java.util.function.Consumer;
import java.util.function.Supplier;
import java.util.logging.Level;

import org.bukkit.ChatColor;
import org.bukkit.entity.Player;
import org.bukkit.plugin.Plugin;

import com.github.xaxys.metro.command.CommandContext;
import com.github.xaxys.metro.command.PermissionService;
import com.github.xaxys.metro.compat.reflect.SelectionContext;
import com.github.xaxys.metro.compat.reflect.VersionedDispatcher;
import com.github.xaxys.metro.config.ConfigService;
import com.github.xaxys.metro.config.FareConfig;
import com.github.xaxys.metro.config.GuiConfig;
import com.github.xaxys.metro.config.MetroConfig;
import com.github.xaxys.metro.fare.FareCalculator;
import com.github.xaxys.metro.fare.FareService;
import com.github.xaxys.metro.i18n.MessageService;
import com.github.xaxys.metro.model.DestinationPlanner;
import com.github.xaxys.metro.model.LineMode;
import com.github.xaxys.metro.model.MetroLine;
import com.github.xaxys.metro.model.MetroPlatform;
import com.github.xaxys.metro.model.MetroStation;
import com.github.xaxys.metro.model.PlatformBound;
import com.github.xaxys.metro.service.MetroService;
import com.github.xaxys.metro.service.OperationReport;
import com.github.xaxys.metro.state.MetroRegistry;
import com.github.xaxys.metro.ui.chest.ChestGuiBackend;

/**
 * Thin semantic controller for the {@code /metro} interactive management panel.
 *
 * <p>Delegates 100% of state mutations to {@link MetroService}, authorization checks to
 * {@link PermissionService}, effective fare calculations to {@link FareCalculator}, and reads to
 * {@link MetroRegistry}. Every screen open and every click or dialog submission re-validates
 * permissions and line existence so stale menus or forged packets can never bypass security.</p>
 */
public final class MetroPanelController implements CommandContext.PanelOpener, PanelActionDispatcher {

    public static final String INPUT_MODE = "mode";
    public static final String INPUT_SPEED = "speed";
    public static final String INPUT_FARE = "fare";
    public static final String INPUT_MANAGER = "manager_name";
    public static final String INPUT_NEW_CREATOR = "new_creator";

    private static final List<String> FARE_TAB_KEYS = Collections.unmodifiableList(Arrays.asList(
            "fare.enabled",
            "fare.mode",
            "fare.use-vault",
            "fare.use-item",
            "fare.default-price",
            "fare.item.material",
            "fare.item.amount",
            "fare.revenue-mode",
            "fare.allow-owner-pricing",
            "fare.min-price",
            "fare.max-price"));

    private static final List<String> CART_TAB_KEYS = Collections.unmodifiableList(Arrays.asList(
            "cart.default-speed",
            "cart.max-speed",
            "cart.auto-board",
            "cart.announce-mode",
            "cart.idle-timeout-seconds",
            "sign.wax-signs",
            "debug"));

    private static final List<String> PSD_TAB_KEYS = Collections.unmodifiableList(Arrays.asList(
            "psd.enabled",
            "psd.open-step-ticks",
            "psd.close-delay-ticks",
            "psd.open-timeout-seconds",
            "psd.manual-door-close-seconds",
            "creation.enabled",
            "creation.use-vault",
            "creation.use-item"));

    /** Returns the ordered config keys belonging to {@code tab} in the global Settings panel. */
    public static List<String> settingKeysForTab(PanelViewModel.SettingsTab tab) {
        if (tab == PanelViewModel.SettingsTab.CART) {
            return CART_TAB_KEYS;
        }
        if (tab == PanelViewModel.SettingsTab.PSD) {
            return PSD_TAB_KEYS;
        }
        return FARE_TAB_KEYS;
    }

    /** Converts a dotted/hyphenated config key into a valid Minecraft Dialog input identifier ({@code [a-z0-9_]+}). */
    public static String settingInputKey(String configKey) {
        return configKey == null ? "" : configKey.replace('.', '_').replace('-', '_');
    }

    private final MetroRegistry registry;
    private final MetroService metroService;
    private final PermissionService permissions;
    private final MessageService messages;
    private final Supplier<MetroConfig> configSupplier;
    private final CommandContext.PlayerLookup players;
    private final SelectionContext selectionContext;
    private final ChestGuiBackend chestBackend;
    private final Consumer<UUID> postLineRefreshAction;
    private final Consumer<UUID> postLineFareRefreshAction;
    private final ConfigService configService;
    private final BooleanSupplier vaultAvailableSupplier;

    private volatile Plugin plugin;
    private volatile GuiConfig.Mode activeMode;
    private volatile VersionedDispatcher<MetroGuiBackend> activeDispatcher;
    private volatile MetroGuiBackend activeBackend;

    public MetroPanelController(
            MetroRegistry registry,
            MetroService metroService,
            PermissionService permissions,
            MessageService messages,
            Supplier<MetroConfig> configSupplier,
            CommandContext.PlayerLookup players,
            SelectionContext selectionContext,
            ChestGuiBackend chestBackend,
            Consumer<UUID> postLineRefreshAction,
            Consumer<UUID> postLineFareRefreshAction) {
        this(
                registry,
                metroService,
                permissions,
                messages,
                configSupplier,
                players,
                selectionContext,
                chestBackend,
                null,
                postLineRefreshAction,
                postLineFareRefreshAction,
                null,
                null);
    }

    public MetroPanelController(
            MetroRegistry registry,
            MetroService metroService,
            PermissionService permissions,
            MessageService messages,
            Supplier<MetroConfig> configSupplier,
            CommandContext.PlayerLookup players,
            SelectionContext selectionContext,
            ChestGuiBackend chestBackend,
            VersionedDispatcher<MetroGuiBackend> customDispatcher,
            Consumer<UUID> postLineRefreshAction,
            Consumer<UUID> postLineFareRefreshAction) {
        this(
                registry,
                metroService,
                permissions,
                messages,
                configSupplier,
                players,
                selectionContext,
                chestBackend,
                customDispatcher,
                postLineRefreshAction,
                postLineFareRefreshAction,
                null,
                null);
    }

    public MetroPanelController(
            MetroRegistry registry,
            MetroService metroService,
            PermissionService permissions,
            MessageService messages,
            Supplier<MetroConfig> configSupplier,
            CommandContext.PlayerLookup players,
            SelectionContext selectionContext,
            ChestGuiBackend chestBackend,
            VersionedDispatcher<MetroGuiBackend> customDispatcher,
            Consumer<UUID> postLineRefreshAction,
            Consumer<UUID> postLineFareRefreshAction,
            ConfigService configService,
            BooleanSupplier vaultAvailableSupplier) {
        this.registry = Objects.requireNonNull(registry, "registry");
        this.metroService = Objects.requireNonNull(metroService, "metroService");
        this.permissions = Objects.requireNonNull(permissions, "permissions");
        this.messages = Objects.requireNonNull(messages, "messages");
        this.configSupplier = Objects.requireNonNull(configSupplier, "configSupplier");
        this.players = players != null ? players : CommandContext.PlayerLookup.EMPTY;
        this.selectionContext = Objects.requireNonNull(selectionContext, "selectionContext");
        this.chestBackend = Objects.requireNonNull(chestBackend, "chestBackend");
        this.postLineRefreshAction = postLineRefreshAction;
        this.postLineFareRefreshAction = postLineFareRefreshAction;
        this.configService = configService;
        this.vaultAvailableSupplier = vaultAvailableSupplier != null
                ? vaultAvailableSupplier
                : new BooleanSupplier() {
                    @Override
                    public boolean getAsBoolean() {
                        return false;
                    }
                };

        MetroConfig initialConfig = configSupplier.get();
        this.activeMode = initialConfig != null ? initialConfig.gui().mode() : GuiConfig.DEFAULT_MODE;
        if (customDispatcher != null) {
            this.activeDispatcher = customDispatcher;
            this.activeBackend = customDispatcher.resolve(this.selectionContext).orElse(this.chestBackend);
        } else {
            resolveForMode(this.activeMode);
        }
    }

    /**
     * Registers event listeners for the universal Chest fallback and the active backend.
     */
    public void initialize(Plugin plugin) {
        this.plugin = plugin;
        chestBackend.registerListeners(plugin, this);
        MetroGuiBackend current = activeBackend;
        if (current != null && current != chestBackend) {
            try {
                current.registerListeners(plugin, this);
            } catch (Throwable failure) {
                handleBackendFailure(current, failure);
            }
        }
    }

    /**
     * Updates active GUI backend on {@code /metro reload} without restart.
     */
    public void onReload(MetroConfig nextConfig) {
        if (nextConfig == null) {
            return;
        }
        GuiConfig gui = nextConfig.gui();
        if (!gui.enabled()) {
            closeAllOpenPanels();
            return;
        }
        if (gui.mode() != activeMode) {
            MetroGuiBackend previous = this.activeBackend;
            closeAllOpenPanels();
            unregisterBackendListeners(previous);
            this.activeMode = gui.mode();
            resolveForMode(gui.mode());
            MetroGuiBackend next = activeBackend;
            if (next != null && next != chestBackend && plugin != null) {
                try {
                    next.registerListeners(plugin, this);
                } catch (Throwable failure) {
                    handleBackendFailure(next, failure);
                }
            }
        }
    }

    /** Closes all open Metro GUIs, unregisters listeners, and clears session state on plugin disable. */
    public void shutdown() {
        MetroGuiBackend current = this.activeBackend;
        closeAllOpenPanels();
        unregisterBackendListeners(current);
        try {
            chestBackend.unregisterListeners();
        } catch (Throwable ignored) {
            // Ignore unregister failures during plugin disable
        }
    }

    public VersionedDispatcher<MetroGuiBackend> dispatcher() {
        return activeDispatcher;
    }

    public MetroGuiBackend activeBackend() {
        return activeBackend;
    }

    public String activeBackendId() {
        MetroGuiBackend current = activeBackend;
        return current != null ? current.backendId() : MetroGuiBackend.ID_CHEST_GUI;
    }

    public ChestGuiBackend chestBackend() {
        return chestBackend;
    }

    // -------------------------------------------------------------------------
    // Screen openers
    // -------------------------------------------------------------------------

    @Override
    public void openLineBrowser(Player player, boolean manageableOnly) {
        openLineBrowser(player, manageableOnly, 0);
    }

    public void openLineBrowser(Player player, boolean manageableOnly, int requestedPage) {
        if (player == null) {
            return;
        }
        if (!isGuiEnabled()) {
            messages.send(player, "ui.disabled");
            return;
        }
        boolean canViewAll = permissions.canInfo(player) || permissions.isAdmin(player);
        boolean canEditSettings = canEditSettings(player);
        boolean canManageAny = permissions.isAdmin(player)
                || canEditSettings
                || permissions.canManageAnyLine(player, registry.lines());

        boolean effectiveManageableOnly = manageableOnly;
        if (effectiveManageableOnly) {
            if (!canManageAny && !canViewAll) {
                messages.send(player, "common.no-permission");
                return;
            }
        } else {
            if (!canViewAll) {
                if (canManageAny) {
                    effectiveManageableOnly = true;
                } else {
                    messages.send(player, "common.no-permission");
                    return;
                }
            }
        }

        final List<MetroLine> sourceLines = effectiveManageableOnly
                ? permissions.getManageableLines(player, registry.lines())
                : registry.lines();
        final boolean finalManageableOnly = effectiveManageableOnly;
        final boolean canToggleFilter = canViewAll && (canManageAny || effectiveManageableOnly);

        renderWithFallback(player, backend -> {
            PanelViewModel.LineBrowserView view = buildLineBrowserView(
                    player,
                    sourceLines,
                    finalManageableOnly,
                    canToggleFilter,
                    canEditSettings,
                    requestedPage,
                    backend.browserPageSize());
            backend.openLineBrowser(player, view, this);
        });
    }

    private PanelViewModel.LineBrowserView buildLineBrowserView(
            Player player,
            List<MetroLine> sourceLines,
            boolean manageableOnly,
            boolean canToggleFilter,
            boolean canEditSettings,
            int requestedPage,
            int rawPageSize) {
        int pageSize = Math.max(1, rawPageSize);
        int totalPages = Math.max(1, (sourceLines.size() + pageSize - 1) / pageSize);
        int page = clampPage(requestedPage, totalPages);

        int from = page * pageSize;
        int to = Math.min(sourceLines.size(), from + pageSize);
        List<PanelViewModel.LineSummary> pageItems = new ArrayList<PanelViewModel.LineSummary>(Math.max(0, to - from));
        FareConfig fareConfig = currentConfig().fare();
        UUID playerId = player.getUniqueId();

        for (int i = from; i < to; i++) {
            MetroLine line = sourceLines.get(i);
            List<MetroStation> stations = registry.stations(line.id());
            int platformCount = countPlatforms(stations);
            int routerCount = registry.routers(line.id()).size();
            String modeLabel = messages.format(player, "common.mode." + line.mode().key());
            String roleTag = formatRoleTag(player, playerId, line);
            String fareText = formatEffectiveFare(fareConfig, line);
            String fareSource = messages.format(
                    player,
                    line.fareOverride() != null ? "command.fare.source-override" : "command.fare.source-default");
            boolean manageable = permissions.canManageLine(player, line);
            pageItems.add(new PanelViewModel.LineSummary(
                    line.id(),
                    line.name(),
                    roleTag,
                    line.mode(),
                    modeLabel,
                    line.speed(),
                    fareText,
                    fareSource,
                    stations.size(),
                    platformCount,
                    routerCount,
                    manageable));
        }

        return new PanelViewModel.LineBrowserView(
                manageableOnly,
                canToggleFilter,
                page,
                totalPages,
                sourceLines.size(),
                pageItems,
                canEditSettings);
    }

    public void openLineDetail(Player player, UUID lineId, boolean returnManageableOnly, int returnPage) {
        if (player == null || lineId == null) {
            return;
        }
        if (!isGuiEnabled()) {
            messages.send(player, "ui.disabled");
            return;
        }
        MetroLine line = registry.line(lineId);
        if (line == null) {
            messages.send(player, "common.line-not-found", lineId.toString());
            openLineBrowser(player, returnManageableOnly, returnPage);
            return;
        }
        if (!canInspectLine(player, line)) {
            messages.send(player, "common.no-permission");
            return;
        }

        MetroConfig cfg = currentConfig();
        FareConfig fareConfig = cfg.fare();
        List<MetroStation> stations = registry.stations(line.id());
        int platformCount = countPlatforms(stations);
        int routerCount = registry.routers(line.id()).size();

        String creatorLabel;
        if (line.creatorUuid() != null) {
            String resolvedName = players.nameForUuid(line.creatorUuid());
            creatorLabel = (resolvedName != null && !resolvedName.isEmpty())
                    ? resolvedName
                    : line.creatorUuid().toString();
        } else {
            creatorLabel = messages.format(player, "ui.button.creator-none");
        }

        String modeLabel = messages.format(player, "common.mode." + line.mode().key());
        String roleTag = formatRoleTag(player, player.getUniqueId(), line);
        String fareText = formatEffectiveFare(fareConfig, line);
        String fareSource = messages.format(
                player,
                line.fareOverride() != null ? "command.fare.source-override" : "command.fare.source-default");

        PanelViewModel.LineDetailView view = new PanelViewModel.LineDetailView(
                line.id(),
                line.name(),
                roleTag,
                creatorLabel,
                line.mode(),
                modeLabel,
                line.speed(),
                MetroLine.MIN_SPEED,
                cfg.cart().maxSpeed(),
                line.fareOverride() != null ? line.fareOverride().toPlainString() : null,
                fareText,
                fareSource,
                line.creatorUuid() != null,
                stations.size(),
                platformCount,
                routerCount,
                line.managers().size(),
                permissions.can(player, PermissionService.LineAction.MODE, line),
                permissions.can(player, PermissionService.LineAction.SPEED, line),
                permissions.canConfigureFare(player, line),
                permissions.can(player, PermissionService.LineAction.UPDATE, line),
                permissions.canManageTrust(player, line),
                permissions.canTransferCreator(player, line),
                permissions.can(player, PermissionService.LineAction.REMOVE, line),
                returnManageableOnly,
                returnPage);

        renderWithFallback(player, b -> b.openLineDetail(player, view, this));
    }

    public void openStations(Player player, UUID lineId, int requestedPage, boolean returnManageableOnly, int returnPage) {
        if (player == null || lineId == null) {
            return;
        }
        if (!isGuiEnabled()) {
            messages.send(player, "ui.disabled");
            return;
        }
        MetroLine line = registry.line(lineId);
        if (line == null) {
            messages.send(player, "common.line-not-found", lineId.toString());
            openLineBrowser(player, returnManageableOnly, returnPage);
            return;
        }
        if (!canInspectLine(player, line)) {
            messages.send(player, "common.no-permission");
            return;
        }

        final List<MetroStation> allStations = registry.stations(line.id());
        renderWithFallback(player, backend -> {
            PanelViewModel.StationsView view = buildStationsView(
                    player,
                    line,
                    allStations,
                    requestedPage,
                    backend.stationsPageSize(),
                    returnManageableOnly,
                    returnPage);
            backend.openStations(player, view, this);
        });
    }

    private PanelViewModel.StationsView buildStationsView(
            Player player,
            MetroLine line,
            List<MetroStation> allStations,
            int requestedPage,
            int rawPageSize,
            boolean returnManageableOnly,
            int returnPage) {
        int pageSize = Math.max(1, rawPageSize);
        int totalPages = Math.max(1, (allStations.size() + pageSize - 1) / pageSize);
        int page = clampPage(requestedPage, totalPages);

        int from = page * pageSize;
        int to = Math.min(allStations.size(), from + pageSize);
        List<PanelViewModel.StationEntry> entries = new ArrayList<PanelViewModel.StationEntry>(Math.max(0, to - from));

        for (int i = from; i < to; i++) {
            MetroStation station = allStations.get(i);
            List<MetroPlatform> platforms = registry.platforms(station.id());
            List<PanelViewModel.PlatformEntry> platformEntries = new ArrayList<PanelViewModel.PlatformEntry>(platforms.size());
            for (MetroPlatform p : platforms) {
                String boundLabel = messages.format(player, boundMessageKey(p.bound()));
                MetroStation dest = DestinationPlanner.resolveDestination(
                        line.mode(),
                        p.bound(),
                        allStations,
                        station.index(),
                        p.selectedDestStationId());
                String destLabel = dest != null
                        ? dest.name()
                        : ChatColor.stripColor(messages.format(player, "command.info.arrival-only"));
                platformEntries.add(new PanelViewModel.PlatformEntry(
                        p.tagNumber(),
                        boundLabel,
                        p.launchDirection().shortName(),
                        destLabel));
            }
            entries.add(new PanelViewModel.StationEntry(station.index(), station.name(), platformEntries));
        }

        return new PanelViewModel.StationsView(
                line.id(),
                line.name(),
                page,
                totalPages,
                entries,
                returnManageableOnly,
                returnPage);
    }

    public void openManagers(Player player, UUID lineId, int requestedPage, boolean returnManageableOnly, int returnPage) {
        if (player == null || lineId == null) {
            return;
        }
        if (!isGuiEnabled()) {
            messages.send(player, "ui.disabled");
            return;
        }
        MetroLine line = registry.line(lineId);
        if (line == null) {
            messages.send(player, "common.line-not-found", lineId.toString());
            openLineBrowser(player, returnManageableOnly, returnPage);
            return;
        }
        if (!permissions.canManageTrust(player, line)) {
            messages.send(player, "common.no-permission");
            return;
        }

        Set<UUID> managerIds = line.managers();
        final List<PanelViewModel.PlayerEntry> allManagers = new ArrayList<PanelViewModel.PlayerEntry>(managerIds.size());
        for (UUID managerId : managerIds) {
            allManagers.add(new PanelViewModel.PlayerEntry(managerId, players.nameForUuid(managerId)));
        }

        final List<PanelViewModel.PlayerEntry> onlineCandidates = new ArrayList<PanelViewModel.PlayerEntry>();
        for (String name : players.onlinePlayerNames()) {
            CommandContext.ResolvedPlayer resolved = players.findOnline(name);
            if (resolved != null
                    && !line.isCreator(resolved.uuid())
                    && !line.isManager(resolved.uuid())) {
                onlineCandidates.add(new PanelViewModel.PlayerEntry(resolved.uuid(), resolved.name()));
            }
        }

        renderWithFallback(player, backend -> {
            PanelViewModel.ManagersView view = buildManagersView(
                    line,
                    allManagers,
                    onlineCandidates,
                    requestedPage,
                    backend.managersPageSize(),
                    returnManageableOnly,
                    returnPage);
            backend.openManagers(player, view, this);
        });
    }

    public void openTransferCreator(Player player, UUID lineId, boolean returnManageableOnly, int returnPage) {
        if (player == null || lineId == null) {
            return;
        }
        if (!isGuiEnabled()) {
            messages.send(player, "ui.disabled");
            return;
        }
        MetroLine line = registry.line(lineId);
        if (line == null) {
            messages.send(player, "common.line-not-found", lineId.toString());
            openLineBrowser(player, returnManageableOnly, returnPage);
            return;
        }
        if (!permissions.canTransferCreator(player, line)) {
            messages.send(player, "common.no-permission");
            return;
        }

        String creatorLabel;
        if (line.creatorUuid() != null) {
            String resolved = players.nameForUuid(line.creatorUuid());
            creatorLabel = (resolved != null && !resolved.isEmpty()) ? resolved : line.creatorUuid().toString();
        } else {
            creatorLabel = messages.format(player, "ui.button.creator-none");
        }

        Map<UUID, PanelViewModel.PlayerEntry> candidateById = new LinkedHashMap<UUID, PanelViewModel.PlayerEntry>();
        for (String name : players.onlinePlayerNames()) {
            CommandContext.ResolvedPlayer resolved = players.findOnline(name);
            if (resolved != null && !line.isCreator(resolved.uuid())) {
                candidateById.put(resolved.uuid(), new PanelViewModel.PlayerEntry(resolved.uuid(), resolved.name()));
            }
        }
        for (UUID managerId : line.managers()) {
            if (!line.isCreator(managerId) && !candidateById.containsKey(managerId)) {
                candidateById.put(managerId, new PanelViewModel.PlayerEntry(managerId, players.nameForUuid(managerId)));
            }
        }
        List<PanelViewModel.PlayerEntry> candidates = new ArrayList<PanelViewModel.PlayerEntry>(candidateById.values());
        Collections.sort(candidates, (a, b) -> String.CASE_INSENSITIVE_ORDER.compare(a.displayName(), b.displayName()));

        PanelViewModel.TransferCreatorView view = new PanelViewModel.TransferCreatorView(
                line.id(),
                line.name(),
                creatorLabel,
                !line.isServerLine(),
                permissions.canTransferToServer(player, line),
                line.managers().size(),
                candidates,
                returnManageableOnly,
                returnPage);
        renderWithFallback(player, b -> b.openTransferCreator(player, view, this));
    }

    private PanelViewModel.ManagersView buildManagersView(
            MetroLine line,
            List<PanelViewModel.PlayerEntry> allManagers,
            List<PanelViewModel.PlayerEntry> onlineCandidates,
            int requestedPage,
            int rawPageSize,
            boolean returnManageableOnly,
            int returnPage) {
        int pageSize = Math.max(1, rawPageSize);
        int totalPages = Math.max(1, (allManagers.size() + pageSize - 1) / pageSize);
        int page = clampPage(requestedPage, totalPages);

        int from = page * pageSize;
        int to = Math.min(allManagers.size(), from + pageSize);
        List<PanelViewModel.PlayerEntry> pageManagers = new ArrayList<PanelViewModel.PlayerEntry>(Math.max(0, to - from));
        for (int i = from; i < to; i++) {
            pageManagers.add(allManagers.get(i));
        }

        return new PanelViewModel.ManagersView(
                line.id(),
                line.name(),
                page,
                totalPages,
                allManagers.size(),
                pageManagers,
                onlineCandidates,
                returnManageableOnly,
                returnPage);
    }

    public void openConfirmRemove(Player player, UUID lineId, boolean returnManageableOnly, int returnPage) {
        if (player == null || lineId == null) {
            return;
        }
        if (!isGuiEnabled()) {
            messages.send(player, "ui.disabled");
            return;
        }
        MetroLine line = registry.line(lineId);
        if (line == null) {
            messages.send(player, "common.line-not-found", lineId.toString());
            openLineBrowser(player, returnManageableOnly, returnPage);
            return;
        }
        if (!permissions.can(player, PermissionService.LineAction.REMOVE, line)) {
            messages.send(player, "common.no-permission");
            return;
        }
        List<MetroStation> stations = registry.stations(line.id());
        int platformCount = countPlatforms(stations);
        int routerCount = registry.routers(line.id()).size();
        PanelViewModel.ConfirmRemoveView view = new PanelViewModel.ConfirmRemoveView(
                line.id(),
                line.name(),
                stations.size(),
                platformCount,
                routerCount,
                returnManageableOnly,
                returnPage);
        renderWithFallback(player, b -> b.openConfirmRemove(player, view, this));
    }

    public void openSettings(
            Player player,
            PanelViewModel.SettingsTab tab,
            boolean returnManageableOnly,
            int returnPage) {
        if (player == null) {
            return;
        }
        if (!isGuiEnabled()) {
            messages.send(player, "ui.disabled");
            return;
        }
        if (!canEditSettings(player)) {
            messages.send(player, "common.no-permission");
            return;
        }
        PanelViewModel.SettingsView view = new PanelViewModel.SettingsView(
                currentConfig(),
                vaultAvailableSupplier.getAsBoolean(),
                tab == null ? PanelViewModel.SettingsTab.FARE : tab,
                returnManageableOnly,
                returnPage);
        renderWithFallback(player, b -> b.openSettings(player, view, this));
    }

    // -------------------------------------------------------------------------
    // Action dispatch (re-validates EVERY permission & invariant)
    // -------------------------------------------------------------------------

    @Override
    public void dispatch(Player player, PanelAction action) {
        if (player == null || action == null) {
            return;
        }
        if (action.type() == PanelAction.Type.CLOSE) {
            closeForPlayer(player);
            return;
        }
        if (!isGuiEnabled()) {
            closeForPlayer(player);
            messages.send(player, "ui.disabled");
            return;
        }

        switch (action.type()) {
            case OPEN_BROWSER:
                openLineBrowser(player, action.flag(), action.page());
                break;
            case OPEN_DETAIL:
                openLineDetail(player, action.lineId(), action.flag(), action.returnPage());
                break;
            case CYCLE_MODE:
                handleCycleMode(player, action);
                break;
            case ADJUST_SPEED:
                handleAdjustSpeed(player, action);
                break;
            case ADJUST_FARE:
                handleAdjustFare(player, action);
                break;
            case RESET_FARE:
                handleResetFare(player, action);
                break;
            case APPLY_DETAIL_FORM:
                handleApplyDetailForm(player, action);
                break;
            case REFRESH_SIGNS:
                handleRefreshSigns(player, action);
                break;
            case OPEN_STATIONS:
                openStations(player, action.lineId(), action.page(), action.flag(), action.returnPage());
                break;
            case OPEN_MANAGERS:
                openManagers(player, action.lineId(), action.page(), action.flag(), action.returnPage());
                break;
            case ADD_MANAGER_UUID:
                handleAddManagerUuid(player, action);
                break;
            case ADD_MANAGER_TEXT:
                handleAddManagerText(player, action);
                break;
            case REMOVE_MANAGER:
                handleRemoveManager(player, action);
                break;
            case OPEN_TRANSFER_CREATOR:
                openTransferCreator(player, action.lineId(), action.flag(), action.returnPage());
                break;
            case TRANSFER_CREATOR_UUID:
                handleTransferCreatorUuid(player, action);
                break;
            case TRANSFER_CREATOR_TEXT:
                handleTransferCreatorText(player, action);
                break;
            case TRANSFER_CREATOR_SERVER:
                handleTransferCreatorServer(player, action);
                break;
            case REQUEST_REMOVE_LINE:
                openConfirmRemove(player, action.lineId(), action.flag(), action.returnPage());
                break;
            case CONFIRM_REMOVE_LINE:
                handleConfirmRemoveLine(player, action);
                break;
            case OPEN_SETTINGS:
                openSettings(player, action.settingsTab(), action.flag(), action.returnPage());
                break;
            case UPDATE_SETTING:
                handleUpdateSetting(player, action);
                break;
            case APPLY_SETTINGS_FORM:
                handleApplySettingsForm(player, action);
                break;
            default:
                break;
        }
    }

    private void handleCycleMode(Player player, PanelAction action) {
        MetroLine line = requireExistingLine(player, action);
        if (line == null) {
            return;
        }
        if (!permissions.can(player, PermissionService.LineAction.MODE, line)) {
            messages.send(player, "common.no-permission");
            return;
        }
        LineMode nextMode = nextMode(line.mode());
        OperationReport report = metroService.setLineMode(player, line.name(), nextMode);
        if (report.success()) {
            notifyLineRefreshed(line.id());
        }
        openLineDetail(player, line.id(), action.flag(), action.returnPage());
    }

    private void handleAdjustSpeed(Player player, PanelAction action) {
        MetroLine line = requireExistingLine(player, action);
        if (line == null) {
            return;
        }
        if (!permissions.can(player, PermissionService.LineAction.SPEED, line)) {
            messages.send(player, "common.no-permission");
            return;
        }
        double maxSpeed = currentConfig().cart().maxSpeed();
        double rawNext = line.speed() + action.delta();
        double rounded = Math.round(rawNext * 10.0) / 10.0;
        double clamped = Math.max(MetroLine.MIN_SPEED, Math.min(maxSpeed, rounded));
        if (Math.abs(clamped - line.speed()) >= 0.001) {
            metroService.setLineSpeed(player, line.name(), clamped);
        }
        openLineDetail(player, line.id(), action.flag(), action.returnPage());
    }

    private void handleAdjustFare(Player player, PanelAction action) {
        MetroLine line = requireExistingLine(player, action);
        if (line == null) {
            return;
        }
        if (!permissions.canConfigureFare(player, line)) {
            messages.send(player, "common.no-permission");
            return;
        }
        FareConfig fareConfig = currentConfig().fare();
        BigDecimal current = FareCalculator.resolveUnitPriceDecimal(fareConfig, line);
        BigDecimal delta = BigDecimal.valueOf(Math.round(action.delta()));
        BigDecimal next = current.add(delta);
        if (next.signum() < 0) {
            next = BigDecimal.ZERO;
        }
        if (validateAndApplyFare(player, line, next, next.toPlainString())) {
            notifyLineFareChanged(line.id());
        }
        openLineDetail(player, line.id(), action.flag(), action.returnPage());
    }

    private void handleResetFare(Player player, PanelAction action) {
        MetroLine line = requireExistingLine(player, action);
        if (line == null) {
            return;
        }
        if (!permissions.canConfigureFare(player, line)) {
            messages.send(player, "common.no-permission");
            return;
        }
        OperationReport report = metroService.setLineFareOverride(player, line.name(), null);
        if (report.success()) {
            notifyLineFareChanged(line.id());
        }
        openLineDetail(player, line.id(), action.flag(), action.returnPage());
    }

    private void handleApplyDetailForm(Player player, PanelAction action) {
        MetroLine line = requireExistingLine(player, action);
        if (line == null) {
            return;
        }
        Map<String, Object> values = action.formValues();
        boolean anyAttempted = false;

        // 1. Mode (SingleOption)
        if (values.containsKey(INPUT_MODE)) {
            String rawMode = stringValue(values.get(INPUT_MODE));
            LineMode parsedMode = LineMode.parse(rawMode);
            if (parsedMode != null && parsedMode != line.mode()) {
                anyAttempted = true;
                if (!permissions.can(player, PermissionService.LineAction.MODE, line)) {
                    messages.send(player, "common.no-permission");
                } else {
                    OperationReport report = metroService.setLineMode(player, line.name(), parsedMode);
                    if (report.success()) {
                        notifyLineRefreshed(line.id());
                        line = registry.line(line.id());
                        if (line == null) {
                            openLineBrowser(player, action.flag(), action.returnPage());
                            return;
                        }
                    }
                }
            }
        }

        // 2. Speed (NumberRange)
        if (values.containsKey(INPUT_SPEED)) {
            Double parsedSpeed = doubleValue(values.get(INPUT_SPEED));
            if (parsedSpeed != null && Double.isFinite(parsedSpeed.doubleValue())) {
                double rounded = Math.round(parsedSpeed.doubleValue() * 10.0) / 10.0;
                if (Math.abs(rounded - line.speed()) >= 0.005) {
                    anyAttempted = true;
                    if (!permissions.can(player, PermissionService.LineAction.SPEED, line)) {
                        messages.send(player, "common.no-permission");
                    } else {
                        metroService.setLineSpeed(player, line.name(), rounded);
                        line = registry.line(line.id());
                        if (line == null) {
                            openLineBrowser(player, action.flag(), action.returnPage());
                            return;
                        }
                    }
                }
            }
        }

        // 3. Fare (Text)
        if (values.containsKey(INPUT_FARE)) {
            String rawFare = stringValue(values.get(INPUT_FARE));
            String trimmed = rawFare == null ? "" : rawFare.trim();
            String currentInitial = line.fareOverride() != null ? line.fareOverride().toPlainString() : "";
            if (!trimmed.equals(currentInitial)) {
                anyAttempted = true;
                if (!permissions.canConfigureFare(player, line)) {
                    messages.send(player, "common.no-permission");
                } else if (trimmed.isEmpty() || "default".equalsIgnoreCase(trimmed)) {
                    OperationReport report = metroService.setLineFareOverride(player, line.name(), null);
                    if (report.success()) {
                        notifyLineFareChanged(line.id());
                    }
                } else {
                    BigDecimal parsedPrice = null;
                    try {
                        parsedPrice = MetroLine.parseFareOverride(trimmed);
                    } catch (IllegalArgumentException e) {
                        messages.send(player, "command.fare.invalid-price", trimmed);
                    }
                    if (parsedPrice != null && validateAndApplyFare(player, line, parsedPrice, trimmed)) {
                        notifyLineFareChanged(line.id());
                    }
                }
                line = registry.line(line.id());
                if (line == null) {
                    openLineBrowser(player, action.flag(), action.returnPage());
                    return;
                }
            }
        }

        if (!anyAttempted) {
            messages.send(player, "ui.no-changes");
        }
        openLineDetail(player, action.lineId(), action.flag(), action.returnPage());
    }

    private void handleRefreshSigns(Player player, PanelAction action) {
        MetroLine line = requireExistingLine(player, action);
        if (line == null) {
            return;
        }
        if (!permissions.can(player, PermissionService.LineAction.UPDATE, line)) {
            messages.send(player, "common.no-permission");
            return;
        }
        metroService.updateLine(player, line.name(), false);
        notifyLineRefreshed(line.id());
        if (registry.line(line.id()) != null) {
            openLineDetail(player, line.id(), action.flag(), action.returnPage());
        } else {
            openLineBrowser(player, action.flag(), action.returnPage());
        }
    }

    private void handleAddManagerUuid(Player player, PanelAction action) {
        MetroLine line = requireExistingLine(player, action);
        if (line == null) {
            return;
        }
        if (!permissions.canManageTrust(player, line)) {
            messages.send(player, "common.no-permission");
            return;
        }
        UUID targetId = action.targetPlayerId();
        if (targetId != null) {
            String targetName = action.textValue();
            if (targetName == null || targetName.isEmpty()) {
                targetName = players.nameForUuid(targetId);
            }
            metroService.addLineManager(player, line.name(), targetId, targetName);
        }
        openManagers(player, line.id(), action.page(), action.flag(), action.returnPage());
    }

    private void handleAddManagerText(Player player, PanelAction action) {
        MetroLine line = requireExistingLine(player, action);
        if (line == null) {
            return;
        }
        if (!permissions.canManageTrust(player, line)) {
            messages.send(player, "common.no-permission");
            return;
        }
        String rawTarget = stringValue(action.formValues().get(INPUT_MANAGER));
        String trimmed = rawTarget == null ? "" : rawTarget.trim();
        if (trimmed.isEmpty()) {
            openManagers(player, line.id(), action.page(), action.flag(), action.returnPage());
            return;
        }
        CommandContext.ResolvedPlayer resolved = resolveTargetPlayer(trimmed);
        if (resolved == null) {
            messages.send(player, "command.trust.player-not-found", trimmed);
        } else {
            metroService.addLineManager(player, line.name(), resolved.uuid(), resolved.name());
        }
        openManagers(player, line.id(), action.page(), action.flag(), action.returnPage());
    }

    private void handleRemoveManager(Player player, PanelAction action) {
        MetroLine line = requireExistingLine(player, action);
        if (line == null) {
            return;
        }
        if (!permissions.canManageTrust(player, line)) {
            messages.send(player, "common.no-permission");
            return;
        }
        UUID targetId = action.targetPlayerId();
        if (targetId != null) {
            String targetName = action.textValue();
            if (targetName == null || targetName.isEmpty()) {
                targetName = players.nameForUuid(targetId);
            }
            metroService.removeLineManager(player, line.name(), targetId, targetName);
        }
        openManagers(player, line.id(), action.page(), action.flag(), action.returnPage());
    }

    private void handleTransferCreatorUuid(Player player, PanelAction action) {
        MetroLine line = requireExistingLine(player, action);
        if (line == null) {
            return;
        }
        if (!permissions.canTransferCreator(player, line)) {
            messages.send(player, "common.no-permission");
            return;
        }
        UUID targetId = action.targetPlayerId();
        if (targetId != null) {
            String targetName = action.textValue();
            if (targetName == null || targetName.isEmpty()) {
                targetName = players.nameForUuid(targetId);
            }
            OperationReport report = metroService.transferLineCreator(player, line.name(), targetId, targetName);
            if (report.success()) {
                notifyLineFareChanged(line.id());
                openPostTransferScreen(player, line.id(), action.flag(), action.returnPage());
                return;
            }
        }
        openTransferCreator(player, line.id(), action.flag(), action.returnPage());
    }

    private void handleTransferCreatorText(Player player, PanelAction action) {
        MetroLine line = requireExistingLine(player, action);
        if (line == null) {
            return;
        }
        if (!permissions.canTransferCreator(player, line)) {
            messages.send(player, "common.no-permission");
            return;
        }
        String rawTarget = stringValue(action.formValues().get(INPUT_NEW_CREATOR));
        String trimmed = rawTarget == null ? "" : rawTarget.trim();
        if (trimmed.isEmpty()) {
            openTransferCreator(player, line.id(), action.flag(), action.returnPage());
            return;
        }
        if ("server".equalsIgnoreCase(trimmed) || "none".equalsIgnoreCase(trimmed)) {
            if (!permissions.canTransferToServer(player, line)) {
                messages.send(player, "common.no-permission");
                openTransferCreator(player, line.id(), action.flag(), action.returnPage());
                return;
            }
            OperationReport report = metroService.transferLineCreator(player, line.name(), null, null);
            if (report.success()) {
                notifyLineFareChanged(line.id());
                openPostTransferScreen(player, line.id(), action.flag(), action.returnPage());
                return;
            }
            openTransferCreator(player, line.id(), action.flag(), action.returnPage());
            return;
        }
        CommandContext.ResolvedPlayer resolved = resolveTargetPlayer(trimmed, line);
        if (resolved == null) {
            messages.send(player, "command.trust.player-not-found", trimmed);
            openTransferCreator(player, line.id(), action.flag(), action.returnPage());
            return;
        }
        OperationReport report = metroService.transferLineCreator(
                player, line.name(), resolved.uuid(), resolved.name());
        if (report.success()) {
            notifyLineFareChanged(line.id());
            openPostTransferScreen(player, line.id(), action.flag(), action.returnPage());
            return;
        }
        openTransferCreator(player, line.id(), action.flag(), action.returnPage());
    }

    private void handleTransferCreatorServer(Player player, PanelAction action) {
        MetroLine line = requireExistingLine(player, action);
        if (line == null) {
            return;
        }
        if (!permissions.canTransferToServer(player, line)) {
            messages.send(player, "common.no-permission");
            return;
        }
        OperationReport report = metroService.transferLineCreator(player, line.name(), null, null);
        if (report.success()) {
            notifyLineFareChanged(line.id());
            openPostTransferScreen(player, line.id(), action.flag(), action.returnPage());
            return;
        }
        openTransferCreator(player, line.id(), action.flag(), action.returnPage());
    }

    private void openPostTransferScreen(Player player, UUID lineId, boolean returnManageableOnly, int returnPage) {
        MetroLine updated = registry.line(lineId);
        if (updated != null && canInspectLine(player, updated)) {
            openLineDetail(player, updated.id(), returnManageableOnly, returnPage);
            return;
        }
        boolean canViewAll = permissions.canInfo(player) || permissions.isAdmin(player);
        boolean canManageAny = permissions.isAdmin(player)
                || canEditSettings(player)
                || permissions.canManageAnyLine(player, registry.lines());
        if (canManageAny) {
            openLineBrowser(player, returnManageableOnly, returnPage);
        } else if (canViewAll) {
            openLineBrowser(player, false, 0);
        } else {
            closeForPlayer(player);
        }
    }

    private void handleConfirmRemoveLine(Player player, PanelAction action) {
        MetroLine line = requireExistingLine(player, action);
        if (line == null) {
            return;
        }
        if (!permissions.can(player, PermissionService.LineAction.REMOVE, line)) {
            messages.send(player, "common.no-permission");
            return;
        }
        metroService.removeLine(player, line.name(), false);
        // After removal, return to LineBrowser if player still has permission, else close cleanly
        boolean canViewAll = permissions.canInfo(player) || permissions.isAdmin(player);
        boolean canManageAny = permissions.isAdmin(player)
                || permissions.canManageAnyLine(player, registry.lines());
        if (canManageAny) {
            openLineBrowser(player, action.flag(), action.returnPage());
        } else if (canViewAll) {
            openLineBrowser(player, false, 0);
        } else {
            closeForPlayer(player);
        }
    }

    private void handleUpdateSetting(Player player, PanelAction action) {
        if (!canEditSettings(player)) {
            messages.send(player, "common.no-permission");
            return;
        }
        String key = action.textValue();
        String newValue = action.secondaryText();
        if (key != null && newValue != null) {
            ConfigService.UpdateResult result = configService.setSingle(player, key, newValue);
            if (!result.success()) {
                messages.send(player, result.error());
            } else if (!result.noChanges()) {
                for (Map.Entry<String, String> entry : result.changedEntries().entrySet()) {
                    messages.send(player, "command.config.updated", entry.getKey(), entry.getValue());
                }
            }
        }
        openSettings(player, action.settingsTab(), action.flag(), action.returnPage());
    }

    private void handleApplySettingsForm(Player player, PanelAction action) {
        if (!canEditSettings(player)) {
            messages.send(player, "common.no-permission");
            return;
        }
        PanelViewModel.SettingsTab tab = action.settingsTab();
        Map<String, Object> values = action.formValues();
        Map<String, String> rawUpdates = new LinkedHashMap<String, String>();
        for (String configKey : settingKeysForTab(tab)) {
            String inputKey = settingInputKey(configKey);
            Object raw = values.containsKey(inputKey) ? values.get(inputKey) : values.get(configKey);
            if (raw != null) {
                ConfigService.SettingDef def = ConfigService.findSettingDef(configKey);
                if (def != null && def.type() == ConfigService.ValueType.BOOLEAN) {
                    Boolean parsed = booleanValue(raw);
                    rawUpdates.put(configKey, parsed != null ? String.valueOf(parsed) : String.valueOf(raw));
                } else {
                    rawUpdates.put(configKey, String.valueOf(raw));
                }
            }
        }

        ConfigService.UpdateResult result = configService.applyBatch(player, rawUpdates);
        if (!result.success()) {
            messages.send(player, result.error());
        } else if (result.noChanges()) {
            messages.send(player, "ui.settings.no-changes");
        } else {
            messages.send(player, "ui.settings.saved", Integer.valueOf(result.changedEntries().size()));
        }
        openSettings(player, tab, action.flag(), action.returnPage());
    }

    private boolean canEditSettings(Player player) {
        return configService != null && player != null && permissions.canConfigureGlobal(player);
    }

    // -------------------------------------------------------------------------
    // Helpers
    // -------------------------------------------------------------------------

    private boolean validateAndApplyFare(Player player, MetroLine line, BigDecimal price, String rawDisplay) {
        if (!permissions.hasGlobal(player, PermissionService.LineAction.FARE)) {
            FareConfig fareConfig = currentConfig().fare();
            double minPrice = fareConfig.minPrice();
            double maxPrice = fareConfig.maxPrice();
            if (price.compareTo(BigDecimal.valueOf(minPrice)) < 0) {
                messages.send(
                        player,
                        "command.fare.price-below-min",
                        rawDisplay,
                        FareService.formatPlainMoney(minPrice));
                return false;
            }
            if (maxPrice > 0.0 && price.compareTo(BigDecimal.valueOf(maxPrice)) > 0) {
                messages.send(
                        player,
                        "command.fare.price-above-max",
                        rawDisplay,
                        FareService.formatPlainMoney(maxPrice));
                return false;
            }
        }
        OperationReport report = metroService.setLineFareOverride(player, line.name(), price);
        return report.success();
    }

    private CommandContext.ResolvedPlayer resolveTargetPlayer(String trimmed) {
        return resolveTargetPlayer(trimmed, null);
    }

    private CommandContext.ResolvedPlayer resolveTargetPlayer(String trimmed, MetroLine contextLine) {
        UUID parsedUuid = tryParseUuid(trimmed);
        if (parsedUuid != null) {
            return new CommandContext.ResolvedPlayer(parsedUuid, players.nameForUuid(parsedUuid));
        }
        if (contextLine != null) {
            for (UUID managerId : contextLine.managers()) {
                String known = players.nameForUuid(managerId);
                if (known != null && known.equalsIgnoreCase(trimmed)) {
                    return new CommandContext.ResolvedPlayer(managerId, known);
                }
            }
        }
        CommandContext.ResolvedPlayer online = players.findOnline(trimmed);
        if (online != null) {
            return online;
        }
        return players.findKnownOffline(trimmed);
    }

    private static UUID tryParseUuid(String token) {
        if (token == null || token.length() != 36 || token.indexOf('-') < 0) {
            return null;
        }
        try {
            return UUID.fromString(token);
        } catch (IllegalArgumentException e) {
            return null;
        }
    }

    private MetroLine requireExistingLine(Player player, PanelAction action) {
        UUID lineId = action.lineId();
        MetroLine line = lineId == null ? null : registry.line(lineId);
        if (line == null) {
            messages.send(player, "common.line-not-found", lineId == null ? "" : lineId.toString());
            openLineBrowser(player, action.flag(), action.returnPage());
            return null;
        }
        return line;
    }

    private boolean canInspectLine(Player player, MetroLine line) {
        return permissions.canInfo(player) || permissions.canManageLine(player, line);
    }

    private boolean isGuiEnabled() {
        MetroConfig cfg = currentConfig();
        return cfg == null || cfg.gui().enabled();
    }

    private MetroConfig currentConfig() {
        MetroConfig cfg = configSupplier.get();
        return cfg != null ? cfg : MetroConfig.defaults();
    }

    private void resolveForMode(GuiConfig.Mode mode) {
        VersionedDispatcher<MetroGuiBackend> nextDispatcher = MetroGuiBackend.createDispatcher(
                mode, chestBackend, messages);
        MetroGuiBackend resolved = nextDispatcher.resolve(selectionContext).orElse(chestBackend);
        this.activeDispatcher = nextDispatcher;
        this.activeBackend = resolved;
    }

    private MetroGuiBackend resolveActiveBackend() {
        MetroGuiBackend current = activeBackend;
        return current != null ? current : chestBackend;
    }

    private void renderWithFallback(Player player, Consumer<MetroGuiBackend> renderForBackend) {
        MetroGuiBackend backend = resolveActiveBackend();
        try {
            renderForBackend.accept(backend);
        } catch (Throwable failure) {
            if (backend == chestBackend) {
                throw failure;
            }
            MetroGuiBackend next = handleBackendFailure(backend, failure);
            if (next != null && next != chestBackend && next != backend) {
                try {
                    renderForBackend.accept(next);
                    return;
                } catch (Throwable secondaryFailure) {
                    handleBackendFailure(next, secondaryFailure);
                }
            }
            renderForBackend.accept(chestBackend);
        }
    }

    private MetroGuiBackend handleBackendFailure(MetroGuiBackend failed, Throwable failure) {
        String reason = failure.getClass().getSimpleName();
        messages.log(Level.WARNING, "ui.fallback-to-chest", reason);
        retireBackend(failed);
        if (failure instanceof LinkageError && activeDispatcher != null) {
            MetroGuiBackend next = activeDispatcher
                    .fallbackOnLinkageError(failed, selectionContext, (LinkageError) failure)
                    .orElse(chestBackend);
            if (next == null || next == failed) {
                next = chestBackend;
            }
            this.activeBackend = next;
            if (next != chestBackend && plugin != null) {
                try {
                    next.registerListeners(plugin, this);
                } catch (Throwable nested) {
                    retireBackend(next);
                    this.activeBackend = chestBackend;
                    return chestBackend;
                }
            }
            return next;
        }
        this.activeBackend = chestBackend;
        return chestBackend;
    }

    private void retireBackend(MetroGuiBackend backend) {
        if (backend == null || backend == chestBackend) {
            return;
        }
        try {
            backend.closeAll();
        } catch (Throwable ignored) {
            // Ignore backend-specific close errors during fallback
        }
        unregisterBackendListeners(backend);
    }

    private void unregisterBackendListeners(MetroGuiBackend backend) {
        if (backend == null || backend == chestBackend) {
            return;
        }
        try {
            backend.unregisterListeners();
        } catch (Throwable ignored) {
            // Ignore backend-specific unregister errors during reload/fallback/shutdown
        }
    }

    private void closeForPlayer(Player player) {
        MetroGuiBackend current = activeBackend;
        if (current != null && current != chestBackend) {
            try {
                current.close(player);
            } catch (Throwable ignored) {
                // Ignore backend-specific close errors
            }
        }
        chestBackend.close(player);
    }

    private void closeAllOpenPanels() {
        MetroGuiBackend current = activeBackend;
        if (current != null && current != chestBackend) {
            try {
                current.closeAll();
            } catch (Throwable ignored) {
                // Ignore backend-specific close errors during shutdown/reload
            }
        }
        chestBackend.closeAll();
    }

    private void notifyLineRefreshed(UUID lineId) {
        if (postLineRefreshAction != null) {
            postLineRefreshAction.accept(lineId);
        }
    }

    private void notifyLineFareChanged(UUID lineId) {
        if (postLineFareRefreshAction != null) {
            postLineFareRefreshAction.accept(lineId);
        } else if (postLineRefreshAction != null) {
            postLineRefreshAction.accept(lineId);
        }
    }

    private int countPlatforms(List<MetroStation> stations) {
        int count = 0;
        for (MetroStation station : stations) {
            count += registry.platforms(station.id()).size();
        }
        return count;
    }

    private String formatRoleTag(Player player, UUID playerId, MetroLine line) {
        if (playerId == null) {
            return "";
        }
        if (line.isCreator(playerId)) {
            return messages.format(player, "command.list.tag-own");
        }
        if (line.isManager(playerId)) {
            return messages.format(player, "command.list.tag-manager");
        }
        return "";
    }

    private static String formatEffectiveFare(FareConfig fareConfig, MetroLine line) {
        if (line.fareOverride() != null) {
            return line.fareOverride().toPlainString();
        }
        return FareService.formatPlainMoney(FareCalculator.resolveUnitPrice(fareConfig, line));
    }

    private static LineMode nextMode(LineMode current) {
        if (current == LineMode.NORMAL) {
            return LineMode.LOOP;
        }
        if (current == LineMode.LOOP) {
            return LineMode.ONEWAY;
        }
        return LineMode.NORMAL;
    }

    private static String boundMessageKey(PlatformBound bound) {
        if (bound == PlatformBound.FORWARD) {
            return "common.bound.forward";
        }
        if (bound == PlatformBound.BACKWARD) {
            return "common.bound.backward";
        }
        return "common.bound.both";
    }

    private static int clampPage(int requested, int totalPages) {
        if (requested < 0) {
            return 0;
        }
        if (requested >= totalPages) {
            return Math.max(0, totalPages - 1);
        }
        return requested;
    }

    private static String stringValue(Object raw) {
        return raw == null ? null : String.valueOf(raw);
    }

    private static Double doubleValue(Object raw) {
        if (raw instanceof Number) {
            return Double.valueOf(((Number) raw).doubleValue());
        }
        if (raw instanceof String) {
            try {
                return Double.valueOf(Double.parseDouble(((String) raw).trim()));
            } catch (NumberFormatException ignored) {
                return null;
            }
        }
        return null;
    }

    private static Boolean booleanValue(Object raw) {
        if (raw instanceof Boolean) {
            return (Boolean) raw;
        }
        if (raw instanceof Number) {
            double v = ((Number) raw).doubleValue();
            if (Double.isFinite(v)) {
                if (v == 1.0) {
                    return Boolean.TRUE;
                }
                if (v == 0.0) {
                    return Boolean.FALSE;
                }
            }
            return null;
        }
        if (raw instanceof String) {
            String s = ((String) raw).trim();
            if ("true".equalsIgnoreCase(s) || "1".equals(s)) {
                return Boolean.TRUE;
            }
            if ("false".equalsIgnoreCase(s) || "0".equals(s)) {
                return Boolean.FALSE;
            }
        }
        return null;
    }
}
