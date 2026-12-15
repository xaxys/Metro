package com.github.xaxys.metro;

import java.io.File;
import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.function.BooleanSupplier;
import java.util.function.Consumer;
import java.util.function.Supplier;
import java.util.logging.Level;

import org.bukkit.ChatColor;
import org.bukkit.command.CommandSender;
import org.bukkit.command.PluginCommand;
import org.bukkit.event.HandlerList;
import org.bukkit.plugin.PluginManager;
import org.bukkit.plugin.java.JavaPlugin;

import com.github.xaxys.metro.command.CommandContext;
import com.github.xaxys.metro.command.MetroCommand;
import com.github.xaxys.metro.command.PermissionService;
import com.github.xaxys.metro.compat.CompatLayer;
import com.github.xaxys.metro.compat.CompatReport;
import com.github.xaxys.metro.compat.SignAccess;
import com.github.xaxys.metro.compat.reflect.BukkitSelectionContext;
import com.github.xaxys.metro.compat.reflect.SelectionContext;
import com.github.xaxys.metro.compat.reflect.SemanticVersion;
import com.github.xaxys.metro.compat.reflect.ServerEnvironment;
import com.github.xaxys.metro.compat.reflect.VersionedDispatcher;
import com.github.xaxys.metro.config.ConfigService;
import com.github.xaxys.metro.config.IntegrationConfig;
import com.github.xaxys.metro.config.MetroConfig;
import com.github.xaxys.metro.fare.CreationCostService;
import com.github.xaxys.metro.fare.FareService;
import com.github.xaxys.metro.i18n.CatalogLoader;
import com.github.xaxys.metro.i18n.LocaleCatalog;
import com.github.xaxys.metro.i18n.LocaleResolver;
import com.github.xaxys.metro.i18n.LocalizedMessage;
import com.github.xaxys.metro.i18n.MessageService;
import com.github.xaxys.metro.integration.IntegrationManager;
import com.github.xaxys.metro.listener.InteractListener;
import com.github.xaxys.metro.listener.SignListener;
import com.github.xaxys.metro.listener.SignProtectListener;
import com.github.xaxys.metro.listener.VehicleListener;
import com.github.xaxys.metro.listener.WorldListener;
import com.github.xaxys.metro.migration.LegacyDbMigrator;
import com.github.xaxys.metro.migration.MigrationReport;
import com.github.xaxys.metro.model.BlockPos;
import com.github.xaxys.metro.model.MetroException;
import com.github.xaxys.metro.model.MetroLine;
import com.github.xaxys.metro.model.MetroPlatform;
import com.github.xaxys.metro.model.MetroStation;
import com.github.xaxys.metro.psd.FareSummaryProvider;
import com.github.xaxys.metro.psd.PsdManager;
import com.github.xaxys.metro.runtime.BoardingGatekeeper;
import com.github.xaxys.metro.runtime.CartService;
import com.github.xaxys.metro.runtime.SchedulerAdapter;
import com.github.xaxys.metro.service.AuditGateway;
import com.github.xaxys.metro.service.MetroService;
import com.github.xaxys.metro.service.OperationReport;
import com.github.xaxys.metro.service.ProtectionGateway;
import com.github.xaxys.metro.service.SignRenderer;
import com.github.xaxys.metro.service.WorldLookup;
import com.github.xaxys.metro.state.MetroRegistry;
import com.github.xaxys.metro.storage.MetroStorage;
import com.github.xaxys.metro.storage.PersistenceExecutor;
import com.github.xaxys.metro.storage.StorageException;
import com.github.xaxys.metro.storage.StorageFactory;
import com.github.xaxys.metro.storage.StorageLogger;
import com.github.xaxys.metro.storage.StorageSnapshot;
import com.github.xaxys.metro.ui.MetroPanelController;
import com.github.xaxys.metro.ui.chest.ChestGuiBackend;

/**
 * Main Bukkit/Spigot plugin entry point for Metro v2.0.
 *
 * <p>Coordinates startup (compat layer, config/i18n, storage/migration, registry, services,
 * runtime cart engine, hardened listeners, and {@code /metro} command), live configuration/locale
 * reload (never overwriting admin files), and graceful shutdown (shutting down active carts,
 * unregistering only listeners owned by this plugin, cancelling plugin tasks, and draining
 * {@link PersistenceExecutor}).
 */
public final class MetroPlugin extends JavaPlugin {

    private final List<Consumer<MetroConfig>> reloadListeners = new CopyOnWriteArrayList<Consumer<MetroConfig>>();

    private CompatLayer compatLayer;
    private volatile MetroConfig config;
    private volatile boolean debugEnabled;
    private LocaleResolver localeResolver;
    private CatalogLoader catalogLoader;
    private MessageService messages;
    private MetroRegistry registry;
    private PersistenceExecutor persistence;
    private SignRenderer signRenderer;
    private MetroService metroService;
    private CartService cartService;
    private PermissionService permissionService;
    private IntegrationManager integrations;
    private FareService fareService;
    private CreationCostService creationCostService;
    private PsdManager psdManager;
    private ConfigService configService;
    private MetroPanelController panelController;

    @Override
    public void onLoad() {
        this.integrations = new IntegrationManager(this);
        this.integrations.onLoad();
    }

    @Override
    public void onEnable() {
        this.compatLayer = CompatLayer.initialize(getServer());

        MetroConfig.LoadResult configLoad = MetroConfig.load(getDataFolder(), this::getResource);
        this.config = configLoad.config();
        this.debugEnabled = this.config.debug();

        this.localeResolver = new LocaleResolver(this.compatLayer.locale());
        this.localeResolver.setUseClientLocale(this.config.locale().useClientLocale());
        this.catalogLoader = new CatalogLoader(new File(getDataFolder(), "messages"), this::getResource);

        List<LocalizedMessage> catalogIssues = new ArrayList<LocalizedMessage>();
        LocaleCatalog catalog = this.catalogLoader.load(catalogIssues);
        this.messages = new MessageService(
                catalog,
                this.config.locale().defaultLocale(),
                this.localeResolver,
                getLogger());
        logStartupCatalogAndConfigWarnings(configLoad, catalogIssues);

        StorageLogger storageLogger = StorageLogger.of(this.messages);
        StorageFactory.OpenedStorage opened;
        try {
            opened = StorageFactory.open(getDataFolder().toPath(), this.config.storage(), storageLogger);
        } catch (StorageException e) {
            this.messages.log(Level.SEVERE, e, "log.plugin.startup-failed", e.errorKey());
            getServer().getPluginManager().disablePlugin(this);
            return;
        }

        MetroStorage storage = opened.storage();
        StorageSnapshot snapshot = opened.initialSnapshot();
        MigrationReport migrationReport = LegacyDbMigrator.migrateIfNeeded(
                getDataFolder().toPath(), storage, this.config, this.messages);
        if (migrationReport.status() == MigrationReport.Status.MIGRATED) {
            try {
                snapshot = storage.loadAll();
            } catch (StorageException e) {
                this.messages.log(Level.SEVERE, e, "log.plugin.startup-failed", e.errorKey());
                closeStorageQuietly(storage);
                getServer().getPluginManager().disablePlugin(this);
                return;
            }
        }

        try {
            this.registry = MetroRegistry.fromSnapshot(
                    snapshot.lines(),
                    snapshot.stations(),
                    snapshot.platforms(),
                    snapshot.routers());
        } catch (MetroException e) {
            this.messages.log(Level.SEVERE, e, "log.plugin.startup-failed", e.code().key());
            closeStorageQuietly(storage);
            getServer().getPluginManager().disablePlugin(this);
            return;
        }
        this.persistence = new PersistenceExecutor(storage, storageLogger);

        WorldLookup worldLookup = WorldLookup.fromServer(getServer());
        Supplier<MetroConfig> configSupplier = new Supplier<MetroConfig>() {
            @Override
            public MetroConfig get() {
                return config;
            }
        };
        this.signRenderer = new SignRenderer(
                this.registry,
                worldLookup,
                this.compatLayer.signAccess(),
                this.compatLayer.blocks(),
                configSupplier,
                AuditGateway.NOOP);
        this.metroService = new MetroService(
                this.registry,
                this.persistence,
                this.signRenderer,
                this.messages,
                this.compatLayer.signAccess(),
                this.compatLayer.blocks(),
                worldLookup,
                configSupplier);
        this.permissionService = this.metroService.permissionService();

        SchedulerAdapter scheduler = SchedulerAdapter.bukkit(this);
        this.cartService = new CartService(
                this.registry,
                configSupplier,
                this.compatLayer,
                this.messages,
                scheduler,
                worldLookup);
        this.cartService.setLegacyRouterAdopter(this.metroService::tryAdoptLegacyRouter);
        this.metroService.setTripCancelHook(this.cartService);

        this.fareService = new FareService(this.registry, configSupplier, this.messages, getServer());
        this.fareService.refreshVaultHook();
        this.creationCostService = new CreationCostService(
                this.registry,
                configSupplier,
                this.permissionService,
                this.messages,
                this.fareService);
        this.cartService.setBoardingGatekeeper(this.fareService);
        addReloadListener(new Consumer<MetroConfig>() {
            @Override
            public void accept(MetroConfig nextConfig) {
                if (fareService != null) {
                    fareService.refreshVaultHook();
                }
                if (creationCostService != null) {
                    creationCostService.resetWarnings();
                }
            }
        });

        if (this.integrations == null) {
            this.integrations = new IntegrationManager(this);
        }
        SelectionContext selectionContext = new BukkitSelectionContext(
                this.compatLayer.environment(), getServer().getPluginManager());
        this.integrations.onEnable(
                this.config.integration(),
                this.registry.asyncSnapshot(),
                this.messages,
                selectionContext,
                createWorldEditReconcileCallback());
        setProtectionGateway(this.integrations.protectionGateway());
        setAuditGateway(this.integrations.auditGateway());
        addReloadListener(new Consumer<MetroConfig>() {
            @Override
            public void accept(MetroConfig nextConfig) {
                if (integrations != null) {
                    integrations.reload(nextConfig);
                }
            }
        });

        this.psdManager = new PsdManager(
                this.registry,
                this.metroService,
                this.cartService,
                this.persistence,
                this.compatLayer,
                worldLookup,
                scheduler,
                configSupplier,
                this.messages);
        this.psdManager.setFareSummaryProvider(new FareSummaryProvider() {
            @Override
            public String formatForSign(
                    MetroLine line,
                    MetroStation origin,
                    MetroPlatform platform,
                    MetroStation destination) {
                return fareService != null
                        ? fareService.formatFareSummary(null, line, origin, platform, destination)
                        : "";
            }
        });
        this.psdManager.loadFromSnapshot(snapshot);
        this.cartService.addPlatformActivityListener(this.psdManager);
        this.metroService.setTripCancelHook(PsdManager.composeCancelHooks(this.cartService, this.psdManager));
        addReloadListener(new Consumer<MetroConfig>() {
            @Override
            public void accept(MetroConfig nextConfig) {
                if (psdManager != null) {
                    psdManager.refreshAllSigns(false);
                }
            }
        });

        CommandContext.PlayerLookup playerLookup = CommandContext.PlayerLookup.fromServer(getServer());
        Consumer<UUID> postLineRefresh = createPostLineRefreshAction();
        Consumer<UUID> postLineFareRefresh = createPostLineFareRefreshAction();
        this.configService = new ConfigService(
                configSupplier,
                this::applyLiveConfig,
                getDataFolder(),
                this::getResource,
                this.messages);
        ChestGuiBackend chestGuiBackend = new ChestGuiBackend(this.messages, getServer());
        this.panelController = new MetroPanelController(
                this.registry,
                this.metroService,
                this.permissionService,
                this.messages,
                configSupplier,
                playerLookup,
                selectionContext,
                chestGuiBackend,
                null,
                postLineRefresh,
                postLineFareRefresh,
                this.configService,
                new BooleanSupplier() {
                    @Override
                    public boolean getAsBoolean() {
                        return fareService != null && fareService.isVaultAvailable();
                    }
                });
        this.panelController.initialize(this);
        addReloadListener(new Consumer<MetroConfig>() {
            @Override
            public void accept(MetroConfig nextConfig) {
                if (panelController != null) {
                    panelController.onReload(nextConfig);
                }
            }
        });

        registerListeners(configSupplier, scheduler);
        registerCommands(worldLookup, configSupplier, playerLookup, postLineRefresh, postLineFareRefresh);

        this.cartService.cleanupOrphanCartsOnStartup(getServer());
        this.cartService.start();

        ServerEnvironment env = this.compatLayer.environment();
        String serverDesc = String.format(
                Locale.ROOT,
                "%1$s %2$s",
                env.flavour(),
                env.minecraftVersion().map(SemanticVersion::toString).orElse(CompatReport.UNKNOWN));
        this.messages.log(Level.INFO, "log.plugin.enabled", getDescription().getVersion(), serverDesc);
    }

    @Override
    public void onDisable() {
        this.reloadListeners.clear();
        if (this.panelController != null) {
            this.panelController.shutdown();
            this.panelController = null;
        }
        if (this.integrations != null) {
            this.integrations.onDisable();
            this.integrations = null;
        }
        setProtectionGateway(ProtectionGateway.ALLOW_ALL);
        setAuditGateway(AuditGateway.NOOP);

        if (this.cartService != null) {
            this.cartService.setBoardingGatekeeper(BoardingGatekeeper.NO_OP);
            this.cartService.shutdown();
            this.cartService = null;
        }
        if (this.psdManager != null) {
            this.psdManager.shutdown();
            this.psdManager = null;
        }
        this.fareService = null;
        this.creationCostService = null;
        this.configService = null;
        HandlerList.unregisterAll(this);
        getServer().getScheduler().cancelTasks(this);

        if (this.persistence != null) {
            try {
                this.persistence.shutdownAndClose(PersistenceExecutor.DEFAULT_SHUTDOWN_TIMEOUT_MS);
            } catch (StorageException e) {
                if (this.messages != null) {
                    this.messages.log(Level.SEVERE, e, "storage.close-failed", e.errorKey());
                }
            }
            this.persistence = null;
        }
        if (this.messages != null) {
            this.messages.log(Level.INFO, "log.plugin.disabled");
        }
    }

    /**
     * Reloads {@code config.yml} and {@code messages/*.yml} without ever overwriting admin files on
     * disk, updates live snapshots, notifies listeners, sends confirmation to {@code actor}, and
     * logs the reload to console.
     */
    public void reload(CommandSender actor) {
        MetroConfig.LoadResult configLoad = MetroConfig.load(getDataFolder(), this::getResource);
        MetroConfig nextConfig = configLoad.config();

        List<LocalizedMessage> catalogIssues = new ArrayList<LocalizedMessage>();
        LocaleCatalog nextCatalog = this.catalogLoader.load(catalogIssues);

        this.config = nextConfig;
        this.debugEnabled = nextConfig.debug();
        this.localeResolver.setUseClientLocale(nextConfig.locale().useClientLocale());
        this.messages.update(nextCatalog, nextConfig.locale().defaultLocale());

        logStartupCatalogAndConfigWarnings(configLoad, catalogIssues);

        for (Consumer<MetroConfig> listener : reloadListeners) {
            listener.accept(nextConfig);
        }

        int localeCount = nextCatalog.locales().size();
        String activeDefault = this.messages.defaultLocale();
        if (actor != null) {
            this.messages.send(actor, "common.reloaded", activeDefault, Integer.valueOf(localeCount));
        }
        String actorName = (actor != null && actor.getName() != null && !actor.getName().isEmpty())
                ? actor.getName()
                : nextConfig.integration().coreProtectActorName();
        String plainSummary = ChatColor.stripColor(
                this.messages.formatDefault("common.reloaded", activeDefault, Integer.valueOf(localeCount)));
        this.messages.log(Level.INFO, OperationReport.LOG_MUTATION_KEY, actorName, plainSummary);
    }

    /**
     * Applies a newly validated {@link MetroConfig} snapshot in memory and notifies all registered
     * runtime reload listeners immediately without requiring a manual {@code /metro reload}.
     */
    public void applyLiveConfig(MetroConfig nextConfig) {
        if (nextConfig == null) {
            return;
        }
        this.config = nextConfig;
        this.debugEnabled = nextConfig.debug();
        for (Consumer<MetroConfig> listener : reloadListeners) {
            listener.accept(nextConfig);
        }
    }

    public void addReloadListener(Consumer<MetroConfig> listener) {
        if (listener != null) {
            reloadListeners.add(listener);
        }
    }

    /**
     * Wires a {@link ProtectionGateway} across both {@link MetroService} and {@link CartService}.
     */
    public void setProtectionGateway(ProtectionGateway gateway) {
        ProtectionGateway effective = gateway == null ? ProtectionGateway.ALLOW_ALL : gateway;
        if (this.metroService != null) {
            this.metroService.setProtectionGateway(effective);
        }
        if (this.cartService != null) {
            this.cartService.setProtectionGateway(effective);
        }
    }

    /**
     * Wires an {@link AuditGateway} across {@link MetroService} ({@link SignRenderer}) and
     * {@link CartService}.
     */
    public void setAuditGateway(AuditGateway gateway) {
        AuditGateway effective = gateway == null ? AuditGateway.NOOP : gateway;
        if (this.metroService != null) {
            this.metroService.setAuditGateway(effective);
        }
        if (this.cartService != null) {
            this.cartService.setAuditGateway(effective);
        }
    }

    public CompatLayer compatLayer() {
        return compatLayer;
    }

    public MetroConfig metroConfig() {
        return config;
    }

    public boolean isDebugEnabled() {
        return debugEnabled;
    }

    public void setDebugEnabled(boolean debugEnabled) {
        this.debugEnabled = debugEnabled;
        MetroConfig current = this.config;
        if (current != null && current.debug() != debugEnabled) {
            this.config = new MetroConfig(
                    debugEnabled,
                    current.locale(),
                    current.storage(),
                    current.cart(),
                    current.sign(),
                    current.disabledWorlds(),
                    current.migration(),
                    current.integration(),
                    current.fare(),
                    current.psd(),
                    current.creation(),
                    current.gui());
        }
    }

    public LocaleResolver localeResolver() {
        return localeResolver;
    }

    public MessageService messages() {
        return messages;
    }

    public MetroRegistry registry() {
        return registry;
    }

    public PersistenceExecutor persistence() {
        return persistence;
    }

    public SignRenderer signRenderer() {
        return signRenderer;
    }

    public MetroService metroService() {
        return metroService;
    }

    public CartService cartService() {
        return cartService;
    }

    public PermissionService permissionService() {
        return permissionService;
    }

    public IntegrationManager integrations() {
        return integrations;
    }

    public FareService fareService() {
        return fareService;
    }

    public CreationCostService creationCostService() {
        return creationCostService;
    }

    public PsdManager psdManager() {
        return psdManager;
    }

    public MetroPanelController panelController() {
        return panelController;
    }

    public ConfigService configService() {
        return configService;
    }

    private Consumer<Set<BlockPos>> createWorldEditReconcileCallback() {
        return new Consumer<Set<BlockPos>>() {
            @Override
            public void accept(Set<BlockPos> touched) {
                if (touched == null || touched.isEmpty() || metroService == null) {
                    return;
                }
                Set<BlockPos> expanded = expandWithAttachedSignNeighbors(touched);
                MetroConfig activeConfig = config;
                String actorName = activeConfig != null
                        ? activeConfig.integration().coreProtectActorName()
                        : IntegrationConfig.DEFAULT_COREPROTECT_ACTOR;
                OperationReport report = metroService.reconcileDestroyedPositions(actorName, expanded, false);
                int psdRemoved = 0;
                if (psdManager != null) {
                    psdRemoved += psdManager.reconcileDestroyedPositions(expanded);
                    psdRemoved += psdManager.reconcileOrphans(false);
                    psdManager.refreshAllSigns(false);
                }
                int removed = report.totalMissing() + report.totalCleared() + psdRemoved;
                int refreshed = report.totalUpdated();
                if (messages != null && (removed > 0 || refreshed > 0)) {
                    messages.log(
                            Level.INFO,
                            "integration.worldedit.reconciled",
                            Integer.valueOf(touched.size()),
                            Integer.valueOf(removed),
                            Integer.valueOf(refreshed));
                }
            }
        };
    }

    private static Set<BlockPos> expandWithAttachedSignNeighbors(Set<BlockPos> touched) {
        Set<BlockPos> expanded = new LinkedHashSet<BlockPos>(touched.size() * 6);
        for (BlockPos pos : touched) {
            if (pos == null) {
                continue;
            }
            expanded.add(pos);
            expanded.add(pos.offset(1, 0, 0));
            expanded.add(pos.offset(-1, 0, 0));
            expanded.add(pos.offset(0, 0, 1));
            expanded.add(pos.offset(0, 0, -1));
            expanded.add(pos.down(1));
        }
        return expanded;
    }

    private void registerListeners(Supplier<MetroConfig> configSupplier, SchedulerAdapter scheduler) {
        PluginManager pm = getServer().getPluginManager();
        pm.registerEvents(
                new SignListener(
                        this.metroService,
                        this.registry,
                        this.compatLayer.signAccess(),
                        configSupplier,
                        this.messages,
                        scheduler,
                        pos -> psdManager != null && psdManager.isPsdSignPosition(pos),
                        this.creationCostService),
                this);
        pm.registerEvents(
                new InteractListener(
                        this.metroService,
                        this.cartService,
                        this.registry,
                        configSupplier,
                        this.messages),
                this);
        pm.registerEvents(
                new SignProtectListener(
                        this.metroService,
                        this.registry,
                        this.compatLayer.blocks(),
                        configSupplier,
                        this.messages),
                this);
        pm.registerEvents(new VehicleListener(this.cartService), this);
        pm.registerEvents(
                new WorldListener(
                        this.metroService,
                        this.cartService,
                        this.localeResolver,
                        configSupplier),
                this);
        this.compatLayer.locale().registerLocaleChangeListener(this, this.localeResolver::remember);
        if (this.psdManager != null) {
            pm.registerEvents(this.psdManager.listener(), this);
        }
        this.compatLayer.signAccess().registerSignOpenProtector(this, new SignAccess.PositionPredicate() {
            @Override
            public boolean test(UUID worldId, int x, int y, int z) {
                BlockPos pos = new BlockPos(worldId, x, y, z);
                return registry.isMetroSignPosition(pos)
                        || (psdManager != null && psdManager.isPsdSignPosition(pos));
            }
        });
    }

    private Consumer<UUID> createPostLineRefreshAction() {
        return new Consumer<UUID>() {
            @Override
            public void accept(UUID lineId) {
                if (psdManager == null) {
                    return;
                }
                if (lineId != null) {
                    psdManager.gateService().refreshGatesForLine(lineId, true);
                    psdManager.signalService().refreshSignalsForLine(lineId, true);
                } else {
                    psdManager.refreshAllSigns(true);
                }
            }
        };
    }

    private Consumer<UUID> createPostLineFareRefreshAction() {
        return new Consumer<UUID>() {
            @Override
            public void accept(UUID lineId) {
                if (psdManager != null && lineId != null) {
                    psdManager.gateService().refreshGatesForLine(lineId, false);
                }
            }
        };
    }

    private CompatReport buildCompatReport() {
        CompatReport base = (panelController != null && panelController.dispatcher() != null)
                ? compatLayer.report(Collections.<VersionedDispatcher<?>>singletonList(panelController.dispatcher()))
                : compatLayer.report();
        CompatReport.Builder out = CompatReport.builder();
        for (Map.Entry<String, String> entry : base.entries().entrySet()) {
            out.put(entry.getKey(), entry.getValue());
        }
        MetroConfig activeConfig = this.config;
        if (activeConfig != null) {
            out.put("gui.enabled", activeConfig.gui().enabled());
            out.put("gui.mode", activeConfig.gui().mode().name().toLowerCase(Locale.ROOT));
        }
        if (panelController != null) {
            out.put("gui.backend", panelController.activeBackendId());
        }
        return out.build();
    }

    private void registerCommands(
            WorldLookup worldLookup,
            Supplier<MetroConfig> configSupplier,
            CommandContext.PlayerLookup playerLookup,
            Consumer<UUID> postLineRefresh,
            Consumer<UUID> postLineFareRefresh) {
        PluginCommand metroCmd = getCommand("metro");
        if (metroCmd == null) {
            this.messages.log(Level.WARNING, "log.plugin.command-missing");
            return;
        }
        CommandContext context = new CommandContext(
                this.registry,
                this.metroService,
                this.messages,
                this.permissionService,
                worldLookup,
                configSupplier,
                new Supplier<CompatReport>() {
                    @Override
                    public CompatReport get() {
                        return buildCompatReport();
                    }
                },
                new Supplier<String>() {
                    @Override
                    public String get() {
                        return persistence != null ? persistence.storage().backendName() : CompatReport.UNKNOWN;
                    }
                },
                new Supplier<Map<String, String>>() {
                    @Override
                    public Map<String, String> get() {
                        return persistence != null
                                ? persistence.diagnostics()
                                : Collections.<String, String>emptyMap();
                    }
                },
                new CommandContext.ReloadAction() {
                    @Override
                    public void reload(CommandSender actor) {
                        MetroPlugin.this.reload(actor);
                    }
                },
                new BooleanSupplier() {
                    @Override
                    public boolean getAsBoolean() {
                        return isDebugEnabled();
                    }
                },
                new Consumer<Boolean>() {
                    @Override
                    public void accept(Boolean enabled) {
                        setDebugEnabled(Boolean.TRUE.equals(enabled));
                    }
                },
                postLineRefresh,
                postLineFareRefresh,
                playerLookup,
                this.panelController,
                this.configService);
        MetroCommand executor = new MetroCommand(context);
        metroCmd.setExecutor(executor);
        metroCmd.setTabCompleter(executor);
    }

    private void logStartupCatalogAndConfigWarnings(
            MetroConfig.LoadResult configLoad,
            List<LocalizedMessage> catalogIssues) {
        configLoad.logWarnings(this.messages);
        for (LocalizedMessage issue : catalogIssues) {
            Level level = "log.i18n.merged-defaults".equals(issue.key()) ? Level.INFO : Level.WARNING;
            this.messages.log(level, issue);
        }
        if (!this.messages.isDefaultLocaleLoaded()) {
            this.messages.log(Level.WARNING, "log.i18n.default-locale-missing", this.messages.defaultLocale());
        }
    }

    private void closeStorageQuietly(MetroStorage storage) {
        if (storage == null) {
            return;
        }
        try {
            storage.close();
        } catch (StorageException e) {
            if (this.messages != null) {
                this.messages.log(Level.SEVERE, e, "storage.close-failed", e.errorKey());
            }
        }
    }
}
