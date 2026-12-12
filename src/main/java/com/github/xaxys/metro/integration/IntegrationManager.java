package com.github.xaxys.metro.integration;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Objects;
import java.util.Set;
import java.util.function.Consumer;

import com.github.xaxys.metro.compat.reflect.BukkitSelectionContext;
import com.github.xaxys.metro.compat.reflect.SelectionContext;
import com.github.xaxys.metro.compat.reflect.ServerEnvironment;
import com.github.xaxys.metro.config.IntegrationConfig;
import com.github.xaxys.metro.config.MetroConfig;
import com.github.xaxys.metro.i18n.MessageService;
import com.github.xaxys.metro.integration.coreprotect.CoreProtectHook;
import com.github.xaxys.metro.integration.papi.PlaceholderHook;
import com.github.xaxys.metro.integration.protection.ProtectionService;
import com.github.xaxys.metro.integration.worldedit.WorldEditHook;
import com.github.xaxys.metro.model.BlockPos;
import com.github.xaxys.metro.service.AuditGateway;
import com.github.xaxys.metro.service.ProtectionGateway;
import com.github.xaxys.metro.state.MetroRegistry;
import com.github.xaxys.metro.state.RegistrySnapshot;
import org.bukkit.event.EventHandler;
import org.bukkit.event.HandlerList;
import org.bukkit.event.Listener;
import org.bukkit.event.server.PluginDisableEvent;
import org.bukkit.event.server.PluginEnableEvent;
import org.bukkit.plugin.Plugin;
import org.bukkit.plugin.PluginManager;

/**
 * Single lifecycle facade coordinating all optional third-party integrations (PlaceholderAPI,
 * region protection hooks, CoreProtect, and WorldEdit/FAWE) so {@code MetroPlugin} only needs
 * minimal calls: {@link #onLoad()}, {@link #onEnable}, {@link #reload}, and {@link #onDisable()}.
 */
public final class IntegrationManager {

    private final Plugin plugin;
    private final PluginManager pluginManager;
    private final ProtectionService protectionService;

    private PlaceholderHook placeholderHook;
    private CoreProtectHook coreProtectHook;
    private WorldEditHook worldEditHook;
    private IntegrationConfig currentConfig = IntegrationConfig.defaults();
    private SelectionContext selectionContext;
    private PluginLifecycleListener lifecycleListener;

    public IntegrationManager(Plugin plugin) {
        this(
                plugin,
                Objects.requireNonNull(plugin, "plugin").getServer().getPluginManager(),
                new ProtectionService(plugin));
    }

    IntegrationManager(Plugin plugin, PluginManager pluginManager, ProtectionService protectionService) {
        this.plugin = Objects.requireNonNull(plugin, "plugin");
        this.pluginManager = Objects.requireNonNull(pluginManager, "pluginManager");
        this.protectionService = Objects.requireNonNull(protectionService, "protectionService");
    }

    IntegrationManager(
            Plugin plugin,
            PluginManager pluginManager,
            ProtectionService protectionService,
            PlaceholderHook placeholderHook,
            CoreProtectHook coreProtectHook,
            WorldEditHook worldEditHook) {
        this(plugin, pluginManager, protectionService);
        this.placeholderHook = placeholderHook;
        this.coreProtectHook = coreProtectHook;
        this.worldEditHook = worldEditHook;
    }

    /**
     * Runs early {@code onLoad()} flag registration (WorldGuard StateFlags, Lands RoleFlags).
     * Never throws even when optional plugins are absent or incompatible.
     */
    public void onLoad() {
        try {
            protectionService.onLoad();
        } catch (Throwable ignored) {
            // Early integration load failures must never abort plugin load.
        }
    }

    /**
     * Enables all configured third-party integrations using the live server's
     * {@link BukkitSelectionContext}.
     */
    public void onEnable(
            MetroConfig config,
            MetroRegistry registry,
            MessageService messages,
            Consumer<Set<BlockPos>> worldEditReconcileCallback) {
        Objects.requireNonNull(config, "config");
        Objects.requireNonNull(registry, "registry");
        ServerEnvironment environment = ServerEnvironment.detect(plugin.getServer());
        SelectionContext context = new BukkitSelectionContext(environment, pluginManager);
        onEnable(config.integration(), registry.asyncSnapshot(), messages, context, worldEditReconcileCallback);
    }

    /**
     * Enables all configured third-party integrations with an explicit {@link SelectionContext}.
     */
    public void onEnable(
            IntegrationConfig config,
            RegistrySnapshot snapshot,
            MessageService messages,
            SelectionContext selectionContext,
            Consumer<Set<BlockPos>> worldEditReconcileCallback) {
        Objects.requireNonNull(config, "config");
        Objects.requireNonNull(snapshot, "snapshot");
        Objects.requireNonNull(messages, "messages");
        Objects.requireNonNull(selectionContext, "selectionContext");

        this.currentConfig = config;
        this.selectionContext = selectionContext;
        protectionService.setMessageService(messages);

        if (placeholderHook == null) {
            placeholderHook = new PlaceholderHook(plugin, pluginManager, snapshot, messages);
        }
        if (coreProtectHook == null) {
            coreProtectHook = new CoreProtectHook(pluginManager, messages);
        }
        if (worldEditHook == null) {
            worldEditHook = new WorldEditHook(
                    plugin,
                    pluginManager,
                    snapshot,
                    messages,
                    task -> {
                        if (plugin.isEnabled()) {
                            plugin.getServer().getScheduler().runTask(plugin, task);
                        }
                    },
                    worldEditReconcileCallback);
        } else if (worldEditReconcileCallback != null) {
            worldEditHook.setReconcileCallback(worldEditReconcileCallback);
        }

        syncAll(config);
        registerLifecycleListener();
    }

    /**
     * Reloads integration enablement and options from an updated {@link MetroConfig}.
     */
    public void reload(MetroConfig config) {
        Objects.requireNonNull(config, "config");
        reload(config.integration());
    }

    /**
     * Reloads integration enablement and options from an updated {@link IntegrationConfig}.
     */
    public void reload(IntegrationConfig config) {
        Objects.requireNonNull(config, "config");
        this.currentConfig = config;
        syncAll(config);
    }

    /**
     * Cleanly unregisters all integration listeners, EventBus subscribers, and hooks.
     * Safe to invoke even if {@link #onEnable} was never called or called multiple times.
     */
    public void onDisable() {
        unregisterLifecycleListener();
        if (worldEditHook != null) {
            worldEditHook.unregister();
        }
        if (coreProtectHook != null) {
            coreProtectHook.shutdown();
        }
        protectionService.shutdown();
        if (placeholderHook != null) {
            placeholderHook.unregister();
        }
    }

    public ProtectionService protectionService() {
        return protectionService;
    }

    public ProtectionGateway protectionGateway() {
        return protectionService;
    }

    public PlaceholderHook placeholderHook() {
        return placeholderHook;
    }

    public CoreProtectHook coreProtectHook() {
        return coreProtectHook;
    }

    public AuditGateway auditGateway() {
        return coreProtectHook != null ? coreProtectHook : AuditGateway.NOOP;
    }

    public WorldEditHook worldEditHook() {
        return worldEditHook;
    }

    /**
     * Unmodifiable list of all currently active integration hook names for diagnostics.
     */
    public List<String> activeIntegrations() {
        List<String> active = new ArrayList<String>();
        if (placeholderHook != null && placeholderHook.isActive()) {
            active.add(PlaceholderHook.PLUGIN_NAME);
        }
        active.addAll(protectionService.activeHookNames());
        if (coreProtectHook != null && coreProtectHook.isActive()) {
            active.add(CoreProtectHook.PLUGIN_NAME);
        }
        if (worldEditHook != null && worldEditHook.isActive()) {
            String weName = worldEditHook.activePluginName();
            active.add(weName != null ? weName : WorldEditHook.PLUGIN_WORLDEDIT);
        }
        return Collections.unmodifiableList(active);
    }

    void onPluginDisable(String pluginName) {
        if (pluginName == null || pluginName.isEmpty()) {
            return;
        }
        if (placeholderHook != null) {
            placeholderHook.onPluginDisable(pluginName);
        }
        protectionService.onPluginDisable(pluginName);
        if (coreProtectHook != null) {
            coreProtectHook.onPluginDisable(pluginName);
        }
        if (worldEditHook != null) {
            worldEditHook.onPluginDisable(pluginName);
        }
    }

    void onPluginEnable(String pluginName) {
        if (pluginName == null || pluginName.isEmpty() || currentConfig == null) {
            return;
        }
        if (placeholderHook != null && PlaceholderHook.PLUGIN_NAME.equals(pluginName)) {
            placeholderHook.sync(currentConfig);
        }
        protectionService.onPluginEnable(pluginName);
        if (coreProtectHook != null) {
            coreProtectHook.onPluginEnable(pluginName);
        }
        if (worldEditHook != null) {
            worldEditHook.onPluginEnable(pluginName, currentConfig);
        }
    }

    private void syncAll(IntegrationConfig config) {
        if (selectionContext == null) {
            return;
        }
        if (placeholderHook != null) {
            placeholderHook.sync(config);
        }
        protectionService.reload(config, selectionContext);
        if (coreProtectHook != null) {
            coreProtectHook.sync(config, selectionContext);
        }
        if (worldEditHook != null) {
            worldEditHook.sync(config);
        }
    }

    private void registerLifecycleListener() {
        if (lifecycleListener != null) {
            return;
        }
        lifecycleListener = new PluginLifecycleListener(this);
        pluginManager.registerEvents(lifecycleListener, plugin);
    }

    private void unregisterLifecycleListener() {
        PluginLifecycleListener current = lifecycleListener;
        lifecycleListener = null;
        if (current != null) {
            HandlerList.unregisterAll(current);
        }
    }

    /**
     * Public Bukkit listener (for Paper ASM EventExecutor fast-path) tracking dynamic enable and
     * disable of optional integration plugins.
     */
    public static final class PluginLifecycleListener implements Listener {

        private final IntegrationManager manager;

        private PluginLifecycleListener(IntegrationManager manager) {
            this.manager = manager;
        }

        @EventHandler
        public void onPluginDisable(PluginDisableEvent event) {
            if (event != null && event.getPlugin() != null) {
                manager.onPluginDisable(event.getPlugin().getName());
            }
        }

        @EventHandler
        public void onPluginEnable(PluginEnableEvent event) {
            if (event != null && event.getPlugin() != null) {
                manager.onPluginEnable(event.getPlugin().getName());
            }
        }
    }
}
