package com.github.xaxys.metro.command;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.UUID;
import java.util.function.BooleanSupplier;
import java.util.function.Consumer;
import java.util.function.Supplier;

import org.bukkit.OfflinePlayer;
import org.bukkit.Server;
import org.bukkit.command.CommandSender;
import org.bukkit.entity.Player;

import com.github.xaxys.metro.compat.CompatReport;
import com.github.xaxys.metro.config.ConfigService;
import com.github.xaxys.metro.config.MetroConfig;
import com.github.xaxys.metro.i18n.MessageService;
import com.github.xaxys.metro.service.MetroService;
import com.github.xaxys.metro.service.WorldLookup;
import com.github.xaxys.metro.state.MetroRegistry;

/**
 * Immutable dependency bundle shared by {@link MetroCommand}, subcommand handlers, and
 * {@link Completions}, keeping command execution decoupled from {@code MetroPlugin} for unit tests.
 */
public final class CommandContext {

    /**
     * Callback invoked by {@code /metro reload}.
     */
    @FunctionalInterface
    public interface ReloadAction {
        void reload(CommandSender actor);
    }

    /**
     * Callback invoked by {@code /metro} and {@code /metro admin} to open the interactive GUI panel.
     */
    @FunctionalInterface
    public interface PanelOpener {
        void openLineBrowser(Player player, boolean manageableOnly);
    }

    /** Immutable resolved player identity (UUID + display name). */
    public static final class ResolvedPlayer {
        private final UUID uuid;
        private final String name;

        public ResolvedPlayer(UUID uuid, String name) {
            this.uuid = Objects.requireNonNull(uuid, "uuid");
            this.name = (name == null || name.isEmpty()) ? uuid.toString() : name;
        }

        public UUID uuid() {
            return uuid;
        }

        public String name() {
            return name;
        }
    }

    /**
     * Non-blocking player lookup SPI for {@code /metro trust} and {@code /metro untrust}.
     * Implementations MUST NOT perform blocking Mojang HTTP lookups for unknown names.
     */
    public interface PlayerLookup {

        PlayerLookup EMPTY = new PlayerLookup() {
            @Override
            public ResolvedPlayer findOnline(String name) {
                return null;
            }

            @Override
            public ResolvedPlayer findKnownOffline(String name) {
                return null;
            }

            @Override
            public String nameForUuid(UUID uuid) {
                return uuid == null ? null : uuid.toString();
            }

            @Override
            public List<String> onlinePlayerNames() {
                return Collections.emptyList();
            }
        };

        ResolvedPlayer findOnline(String name);

        ResolvedPlayer findKnownOffline(String name);

        String nameForUuid(UUID uuid);

        List<String> onlinePlayerNames();

        /**
         * Creates a server-backed {@link PlayerLookup} that resolves online players via
         * {@link Server#getPlayerExact(String)}, UUIDs via {@link Server#getOfflinePlayer(UUID)},
         * and offline players strictly from cached {@link Server#getOfflinePlayers()} with
         * {@link OfflinePlayer#hasPlayedBefore()} (zero blocking network calls).
         */
        static PlayerLookup fromServer(final Server server) {
            if (server == null) {
                return EMPTY;
            }
            return new PlayerLookup() {
                @Override
                public ResolvedPlayer findOnline(String name) {
                    if (name == null || name.isEmpty()) {
                        return null;
                    }
                    Player online = server.getPlayerExact(name);
                    if (online != null) {
                        return new ResolvedPlayer(online.getUniqueId(), online.getName());
                    }
                    for (Player p : server.getOnlinePlayers()) {
                        if (p != null && name.equalsIgnoreCase(p.getName())) {
                            return new ResolvedPlayer(p.getUniqueId(), p.getName());
                        }
                    }
                    return null;
                }

                @Override
                public ResolvedPlayer findKnownOffline(String name) {
                    if (name == null || name.isEmpty()) {
                        return null;
                    }
                    OfflinePlayer[] offlinePlayers = server.getOfflinePlayers();
                    if (offlinePlayers == null) {
                        return null;
                    }
                    for (OfflinePlayer offline : offlinePlayers) {
                        if (offline != null
                                && offline.hasPlayedBefore()
                                && offline.getName() != null
                                && offline.getName().equalsIgnoreCase(name)) {
                            return new ResolvedPlayer(offline.getUniqueId(), offline.getName());
                        }
                    }
                    return null;
                }

                @Override
                public String nameForUuid(UUID uuid) {
                    if (uuid == null) {
                        return null;
                    }
                    Player online = server.getPlayer(uuid);
                    if (online != null && online.getName() != null && !online.getName().isEmpty()) {
                        return online.getName();
                    }
                    OfflinePlayer offline = server.getOfflinePlayer(uuid);
                    if (offline != null && offline.getName() != null && !offline.getName().isEmpty()) {
                        return offline.getName();
                    }
                    return uuid.toString();
                }

                @Override
                public List<String> onlinePlayerNames() {
                    List<String> names = new ArrayList<String>();
                    for (Player p : server.getOnlinePlayers()) {
                        if (p != null && p.getName() != null && !p.getName().isEmpty()) {
                            names.add(p.getName());
                        }
                    }
                    Collections.sort(names, String.CASE_INSENSITIVE_ORDER);
                    return names;
                }
            };
        }
    }

    private final MetroRegistry registry;
    private final MetroService metroService;
    private final MessageService messages;
    private final PermissionService permissions;
    private final WorldLookup worlds;
    private final Supplier<MetroConfig> configSupplier;
    private final Supplier<CompatReport> compatReportSupplier;
    private final Supplier<String> storageBackendSupplier;
    private final Supplier<Map<String, String>> storageDiagnosticsSupplier;
    private final ReloadAction reloadAction;
    private final BooleanSupplier debugStateSupplier;
    private final Consumer<Boolean> debugStateSetter;
    private final Consumer<UUID> postLineRefreshAction;
    private final Consumer<UUID> postLineFareRefreshAction;
    private final PlayerLookup players;
    private final PanelOpener panelOpener;
    private final ConfigService configService;

    public CommandContext(
            MetroRegistry registry,
            MetroService metroService,
            MessageService messages,
            PermissionService permissions,
            WorldLookup worlds,
            Supplier<MetroConfig> configSupplier,
            Supplier<CompatReport> compatReportSupplier,
            Supplier<String> storageBackendSupplier,
            Supplier<Map<String, String>> storageDiagnosticsSupplier,
            ReloadAction reloadAction,
            BooleanSupplier debugStateSupplier,
            Consumer<Boolean> debugStateSetter) {
        this(
                registry,
                metroService,
                messages,
                permissions,
                worlds,
                configSupplier,
                compatReportSupplier,
                storageBackendSupplier,
                storageDiagnosticsSupplier,
                reloadAction,
                debugStateSupplier,
                debugStateSetter,
                null,
                null,
                PlayerLookup.EMPTY,
                null);
    }

    public CommandContext(
            MetroRegistry registry,
            MetroService metroService,
            MessageService messages,
            PermissionService permissions,
            WorldLookup worlds,
            Supplier<MetroConfig> configSupplier,
            Supplier<CompatReport> compatReportSupplier,
            Supplier<String> storageBackendSupplier,
            Supplier<Map<String, String>> storageDiagnosticsSupplier,
            ReloadAction reloadAction,
            BooleanSupplier debugStateSupplier,
            Consumer<Boolean> debugStateSetter,
            Consumer<UUID> postLineRefreshAction) {
        this(
                registry,
                metroService,
                messages,
                permissions,
                worlds,
                configSupplier,
                compatReportSupplier,
                storageBackendSupplier,
                storageDiagnosticsSupplier,
                reloadAction,
                debugStateSupplier,
                debugStateSetter,
                postLineRefreshAction,
                null,
                PlayerLookup.EMPTY,
                null);
    }

    public CommandContext(
            MetroRegistry registry,
            MetroService metroService,
            MessageService messages,
            PermissionService permissions,
            WorldLookup worlds,
            Supplier<MetroConfig> configSupplier,
            Supplier<CompatReport> compatReportSupplier,
            Supplier<String> storageBackendSupplier,
            Supplier<Map<String, String>> storageDiagnosticsSupplier,
            ReloadAction reloadAction,
            BooleanSupplier debugStateSupplier,
            Consumer<Boolean> debugStateSetter,
            Consumer<UUID> postLineRefreshAction,
            Consumer<UUID> postLineFareRefreshAction,
            PlayerLookup players) {
        this(
                registry,
                metroService,
                messages,
                permissions,
                worlds,
                configSupplier,
                compatReportSupplier,
                storageBackendSupplier,
                storageDiagnosticsSupplier,
                reloadAction,
                debugStateSupplier,
                debugStateSetter,
                postLineRefreshAction,
                postLineFareRefreshAction,
                players,
                null);
    }

    public CommandContext(
            MetroRegistry registry,
            MetroService metroService,
            MessageService messages,
            PermissionService permissions,
            WorldLookup worlds,
            Supplier<MetroConfig> configSupplier,
            Supplier<CompatReport> compatReportSupplier,
            Supplier<String> storageBackendSupplier,
            Supplier<Map<String, String>> storageDiagnosticsSupplier,
            ReloadAction reloadAction,
            BooleanSupplier debugStateSupplier,
            Consumer<Boolean> debugStateSetter,
            Consumer<UUID> postLineRefreshAction,
            Consumer<UUID> postLineFareRefreshAction,
            PlayerLookup players,
            PanelOpener panelOpener) {
        this(
                registry,
                metroService,
                messages,
                permissions,
                worlds,
                configSupplier,
                compatReportSupplier,
                storageBackendSupplier,
                storageDiagnosticsSupplier,
                reloadAction,
                debugStateSupplier,
                debugStateSetter,
                postLineRefreshAction,
                postLineFareRefreshAction,
                players,
                panelOpener,
                null);
    }

    public CommandContext(
            MetroRegistry registry,
            MetroService metroService,
            MessageService messages,
            PermissionService permissions,
            WorldLookup worlds,
            Supplier<MetroConfig> configSupplier,
            Supplier<CompatReport> compatReportSupplier,
            Supplier<String> storageBackendSupplier,
            Supplier<Map<String, String>> storageDiagnosticsSupplier,
            ReloadAction reloadAction,
            BooleanSupplier debugStateSupplier,
            Consumer<Boolean> debugStateSetter,
            Consumer<UUID> postLineRefreshAction,
            Consumer<UUID> postLineFareRefreshAction,
            PlayerLookup players,
            PanelOpener panelOpener,
            ConfigService configService) {
        this.registry = Objects.requireNonNull(registry, "registry");
        this.metroService = Objects.requireNonNull(metroService, "metroService");
        this.messages = Objects.requireNonNull(messages, "messages");
        this.permissions = Objects.requireNonNull(permissions, "permissions");
        this.worlds = Objects.requireNonNull(worlds, "worlds");
        this.configSupplier = Objects.requireNonNull(configSupplier, "configSupplier");
        this.compatReportSupplier = Objects.requireNonNull(compatReportSupplier, "compatReportSupplier");
        this.storageBackendSupplier = Objects.requireNonNull(storageBackendSupplier, "storageBackendSupplier");
        this.storageDiagnosticsSupplier = Objects.requireNonNull(
                storageDiagnosticsSupplier, "storageDiagnosticsSupplier");
        this.reloadAction = Objects.requireNonNull(reloadAction, "reloadAction");
        this.debugStateSupplier = Objects.requireNonNull(debugStateSupplier, "debugStateSupplier");
        this.debugStateSetter = Objects.requireNonNull(debugStateSetter, "debugStateSetter");
        this.postLineRefreshAction = postLineRefreshAction;
        this.postLineFareRefreshAction = postLineFareRefreshAction;
        this.players = players != null ? players : PlayerLookup.EMPTY;
        this.panelOpener = panelOpener;
        this.configService = configService;
    }

    public MetroRegistry registry() {
        return registry;
    }

    public MetroService metroService() {
        return metroService;
    }

    public MessageService messages() {
        return messages;
    }

    public PermissionService permissions() {
        return permissions;
    }

    public WorldLookup worlds() {
        return worlds;
    }

    public PlayerLookup players() {
        return players;
    }

    public PanelOpener panelOpener() {
        return panelOpener;
    }

    public ConfigService configService() {
        return configService;
    }

    public MetroConfig config() {
        return configSupplier.get();
    }

    public CompatReport compatReport() {
        CompatReport report = compatReportSupplier.get();
        return report != null ? report : CompatReport.builder().build();
    }

    public String storageBackend() {
        String name = storageBackendSupplier.get();
        return name == null ? "unknown" : name;
    }

    public Map<String, String> storageDiagnostics() {
        Map<String, String> map = storageDiagnosticsSupplier.get();
        return map != null ? map : Collections.<String, String>emptyMap();
    }

    public void reload(CommandSender actor) {
        reloadAction.reload(actor);
    }

    public boolean isDebugEnabled() {
        return debugStateSupplier.getAsBoolean();
    }

    public void setDebugEnabled(boolean enabled) {
        debugStateSetter.accept(Boolean.valueOf(enabled));
    }

    /** Notifies optional sign subsystems (e.g. {@code [Metro:gate]}) after {@code /metro mode} or {@code /metro update}. */
    public void notifyLineRefreshed(UUID lineIdOrNullForAll) {
        if (postLineRefreshAction != null) {
            postLineRefreshAction.accept(lineIdOrNullForAll);
        }
    }

    /** Refreshes loaded {@code [Metro:gate]} signs on {@code lineId} after {@code /metro fare} updates. */
    public void notifyLineFareChanged(UUID lineId) {
        if (postLineFareRefreshAction != null) {
            postLineFareRefreshAction.accept(lineId);
        } else if (postLineRefreshAction != null) {
            postLineRefreshAction.accept(lineId);
        }
    }
}
