package com.github.xaxys.metro.integration.worldedit;

import java.lang.reflect.Constructor;
import java.lang.reflect.InvocationTargetException;
import java.util.Objects;
import java.util.Set;
import java.util.function.BooleanSupplier;
import java.util.function.Consumer;
import java.util.function.Supplier;
import java.util.logging.Level;

import com.github.xaxys.metro.config.IntegrationConfig;
import com.github.xaxys.metro.i18n.MessageService;
import com.github.xaxys.metro.model.BlockPos;
import com.github.xaxys.metro.state.MetroRegistry;
import com.github.xaxys.metro.state.RegistrySnapshot;
import org.bukkit.plugin.Plugin;
import org.bukkit.plugin.PluginManager;

/**
 * Isolated WorldEdit / FastAsyncWorldEdit lifecycle hook.
 * <p>
 * Holds zero compile-time references to {@code com.sk89q.worldedit.*} types. Loads
 * {@link WorldEditEventBridge} reflectively only after confirming WorldEdit or FastAsyncWorldEdit
 * is enabled, catches all linkage/runtime failures cleanly, and unregisters from the EventBus on
 * disable/reload.
 */
public final class WorldEditHook {

    public static final String PLUGIN_WORLDEDIT = "WorldEdit";
    public static final String PLUGIN_FAWE = "FastAsyncWorldEdit";

    private static final String BRIDGE_CLASS =
            "com.github.xaxys.metro.integration.worldedit.WorldEditEventBridge";
    private static final Consumer<Set<BlockPos>> NOOP_CALLBACK = new Consumer<Set<BlockPos>>() {
        @Override
        public void accept(Set<BlockPos> positions) {
        }
    };

    interface Registration {
        void register();

        void unregister();
    }

    interface RegistrationFactory {
        Registration create(
                Plugin plugin,
                RegistrySnapshot snapshot,
                MessageService messages,
                MainThreadScheduler scheduler,
                BooleanSupplier protectModeSupplier,
                Supplier<Consumer<Set<BlockPos>>> callbackSupplier) throws Throwable;
    }

    private final Plugin plugin;
    private final PluginManager pluginManager;
    private final RegistrySnapshot snapshot;
    private final MessageService messages;
    private final MainThreadScheduler scheduler;
    private final RegistrationFactory factory;

    private volatile boolean protectMode;
    private volatile Consumer<Set<BlockPos>> reconcileCallback;
    private Registration activeRegistration;
    private String activePluginName;

    public WorldEditHook(
            Plugin plugin,
            MetroRegistry registry,
            MessageService messages,
            Consumer<Set<BlockPos>> reconcileCallback) {
        this(
                plugin,
                Objects.requireNonNull(plugin, "plugin").getServer().getPluginManager(),
                Objects.requireNonNull(registry, "registry").asyncSnapshot(),
                messages,
                bukkitMainThreadScheduler(plugin),
                reconcileCallback,
                new ReflectiveRegistrationFactory());
    }

    public WorldEditHook(
            Plugin plugin,
            PluginManager pluginManager,
            RegistrySnapshot snapshot,
            MessageService messages,
            MainThreadScheduler scheduler,
            Consumer<Set<BlockPos>> reconcileCallback) {
        this(
                plugin,
                pluginManager,
                snapshot,
                messages,
                scheduler,
                reconcileCallback,
                new ReflectiveRegistrationFactory());
    }

    WorldEditHook(
            Plugin plugin,
            PluginManager pluginManager,
            RegistrySnapshot snapshot,
            MessageService messages,
            MainThreadScheduler scheduler,
            Consumer<Set<BlockPos>> reconcileCallback,
            RegistrationFactory factory) {
        this.plugin = Objects.requireNonNull(plugin, "plugin");
        this.pluginManager = Objects.requireNonNull(pluginManager, "pluginManager");
        this.snapshot = Objects.requireNonNull(snapshot, "snapshot");
        this.messages = Objects.requireNonNull(messages, "messages");
        this.scheduler = Objects.requireNonNull(scheduler, "scheduler");
        this.reconcileCallback = reconcileCallback == null ? NOOP_CALLBACK : reconcileCallback;
        this.factory = Objects.requireNonNull(factory, "factory");
    }

    public boolean isActive() {
        return activeRegistration != null;
    }

    /**
     * Returns {@value #PLUGIN_FAWE} or {@value #PLUGIN_WORLDEDIT} while active, or {@code null}
     * when inactive.
     */
    public String activePluginName() {
        return activePluginName;
    }

    public boolean isProtectMode() {
        return protectMode;
    }

    public void setReconcileCallback(Consumer<Set<BlockPos>> reconcileCallback) {
        this.reconcileCallback = reconcileCallback == null ? NOOP_CALLBACK : reconcileCallback;
    }

    /**
     * Enables, updates, or disables the WorldEdit extent hook according to configuration and
     * plugin availability.
     */
    public boolean sync(IntegrationConfig config) {
        Objects.requireNonNull(config, "config");
        this.protectMode = config.worldEditProtect();
        if (!config.worldEditEnabled() || !isWorldEditPluginEnabled()) {
            unregister();
            return false;
        }
        if (activeRegistration != null) {
            return true;
        }
        return registerInternal();
    }

    /**
     * Unregisters cleanly when WorldEdit or FastAsyncWorldEdit is disabling (immune to Bukkit's
     * {@code PluginDisableEvent} timing window).
     */
    public void onPluginDisable(String pluginName) {
        if (PLUGIN_WORLDEDIT.equals(pluginName) || PLUGIN_FAWE.equals(pluginName)) {
            unregister();
        }
    }

    /**
     * Attempts to register if WorldEdit or FastAsyncWorldEdit enables dynamically after Metro.
     */
    public void onPluginEnable(String pluginName, IntegrationConfig config) {
        if ((PLUGIN_WORLDEDIT.equals(pluginName) || PLUGIN_FAWE.equals(pluginName)) && config != null) {
            sync(config);
        }
    }

    /**
     * Unregisters the WorldEdit EventBus listener if currently active. Safe to call repeatedly.
     */
    public void unregister() {
        Registration current = activeRegistration;
        activeRegistration = null;
        activePluginName = null;
        if (current == null) {
            return;
        }
        try {
            current.unregister();
        } catch (Throwable error) {
            messages.log(
                    Level.WARNING,
                    error,
                    "integration.hook-disabled",
                    PLUGIN_WORLDEDIT,
                    error.getClass().getSimpleName());
        }
    }

    private boolean isWorldEditPluginEnabled() {
        return pluginManager.isPluginEnabled(PLUGIN_WORLDEDIT)
                || pluginManager.isPluginEnabled(PLUGIN_FAWE);
    }

    private boolean registerInternal() {
        try {
            Registration registration = factory.create(
                    plugin,
                    snapshot,
                    messages,
                    scheduler,
                    () -> protectMode,
                    () -> reconcileCallback);
            if (registration == null) {
                messages.log(Level.WARNING, "integration.hook-disabled", PLUGIN_WORLDEDIT, "bridge-null");
                return false;
            }
            registration.register();
            activeRegistration = registration;
            String label = pluginManager.isPluginEnabled(PLUGIN_FAWE) ? PLUGIN_FAWE : PLUGIN_WORLDEDIT;
            activePluginName = label;
            messages.log(Level.INFO, "integration.hook-enabled", label);
            return true;
        } catch (Throwable error) {
            activeRegistration = null;
            activePluginName = null;
            messages.log(
                    Level.WARNING,
                    error,
                    "integration.hook-disabled",
                    PLUGIN_WORLDEDIT,
                    error.getClass().getSimpleName());
            return false;
        }
    }

    private static MainThreadScheduler bukkitMainThreadScheduler(final Plugin plugin) {
        return new MainThreadScheduler() {
            @Override
            public void runOnMainThread(Runnable task) {
                if (plugin.isEnabled()) {
                    plugin.getServer().getScheduler().runTask(plugin, task);
                }
            }
        };
    }

    private static final class ReflectiveRegistrationFactory implements RegistrationFactory {

        @Override
        public Registration create(
                Plugin plugin,
                RegistrySnapshot snapshot,
                MessageService messages,
                MainThreadScheduler scheduler,
                BooleanSupplier protectModeSupplier,
                Supplier<Consumer<Set<BlockPos>>> callbackSupplier) throws Throwable {
            ClassLoader loader = WorldEditHook.class.getClassLoader();
            Class<?> bridgeClass = Class.forName(BRIDGE_CLASS, true, loader);
            Constructor<?> ctor = bridgeClass.getDeclaredConstructor(
                    Plugin.class,
                    RegistrySnapshot.class,
                    MessageService.class,
                    MainThreadScheduler.class,
                    BooleanSupplier.class,
                    Supplier.class);
            try {
                return (Registration) ctor.newInstance(
                        plugin, snapshot, messages, scheduler, protectModeSupplier, callbackSupplier);
            } catch (InvocationTargetException ex) {
                Throwable cause = ex.getCause();
                throw cause != null ? cause : ex;
            }
        }
    }
}
