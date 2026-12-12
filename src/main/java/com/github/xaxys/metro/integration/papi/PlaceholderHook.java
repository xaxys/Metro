package com.github.xaxys.metro.integration.papi;

import java.lang.reflect.Constructor;
import java.lang.reflect.InvocationTargetException;
import java.util.Objects;
import java.util.logging.Level;

import com.github.xaxys.metro.config.IntegrationConfig;
import com.github.xaxys.metro.i18n.MessageService;
import com.github.xaxys.metro.state.MetroRegistry;
import com.github.xaxys.metro.state.RegistrySnapshot;
import org.bukkit.plugin.Plugin;
import org.bukkit.plugin.PluginManager;

/**
 * Isolated lifecycle registrar for PlaceholderAPI.
 * <p>
 * Holds zero compile-time references to {@link MetroPlaceholderExpansion} or any
 * {@code me.clip.placeholderapi.*} type, so classloading this class never fails when
 * PlaceholderAPI is absent. All linkage and runtime failures are caught and logged via
 * {@link MessageService}, disabling only this hook.
 */
public final class PlaceholderHook {

    public static final String PLUGIN_NAME = "PlaceholderAPI";

    private static final String REGISTRATION_CLASS =
            "com.github.xaxys.metro.integration.papi.PlaceholderExpansionRegistration";

    interface Registration {
        boolean register();

        void unregister();
    }

    interface RegistrationFactory {
        Registration create(Plugin plugin, MetroPlaceholderResolver resolver) throws Throwable;
    }

    private final Plugin plugin;
    private final PluginManager pluginManager;
    private final MetroPlaceholderResolver resolver;
    private final MessageService messages;
    private final RegistrationFactory factory;

    private Registration activeRegistration;

    public PlaceholderHook(Plugin plugin, MetroRegistry registry, MessageService messages) {
        this(
                plugin,
                Objects.requireNonNull(plugin, "plugin").getServer().getPluginManager(),
                Objects.requireNonNull(registry, "registry").asyncSnapshot(),
                messages,
                new ReflectiveRegistrationFactory());
    }

    public PlaceholderHook(
            Plugin plugin,
            PluginManager pluginManager,
            RegistrySnapshot snapshot,
            MessageService messages) {
        this(plugin, pluginManager, snapshot, messages, new ReflectiveRegistrationFactory());
    }

    PlaceholderHook(
            Plugin plugin,
            PluginManager pluginManager,
            RegistrySnapshot snapshot,
            MessageService messages,
            RegistrationFactory factory) {
        this.plugin = Objects.requireNonNull(plugin, "plugin");
        this.pluginManager = Objects.requireNonNull(pluginManager, "pluginManager");
        this.resolver = new MetroPlaceholderResolver(Objects.requireNonNull(snapshot, "snapshot"));
        this.messages = Objects.requireNonNull(messages, "messages");
        this.factory = Objects.requireNonNull(factory, "factory");
    }

    /**
     * Pure async-safe resolver backing this hook.
     */
    public MetroPlaceholderResolver resolver() {
        return resolver;
    }

    /**
     * Returns {@code true} when the PlaceholderAPI expansion is currently registered.
     */
    public boolean isActive() {
        return activeRegistration != null;
    }

    /**
     * Enables or disables the PlaceholderAPI hook according to configuration and plugin availability.
     *
     * @return {@code true} if the expansion is active after this call
     */
    public boolean sync(IntegrationConfig config) {
        Objects.requireNonNull(config, "config");
        if (!config.placeholderApiEnabled() || !pluginManager.isPluginEnabled(PLUGIN_NAME)) {
            unregister();
            return false;
        }
        if (activeRegistration != null) {
            return true;
        }
        return registerInternal();
    }

    /**
     * Unregisters the expansion when PlaceholderAPI is disabling (avoids the Bukkit
     * {@code PluginDisableEvent} timing window where {@code isPluginEnabled} is still true).
     */
    public void onPluginDisable(String pluginName) {
        if (PLUGIN_NAME.equals(pluginName)) {
            unregister();
        }
    }

    /**
     * Unregisters the expansion if active. Safe to call repeatedly.
     */
    public void unregister() {
        Registration current = activeRegistration;
        activeRegistration = null;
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
                    PLUGIN_NAME,
                    error.getClass().getSimpleName());
        }
    }

    private boolean registerInternal() {
        try {
            Registration registration = factory.create(plugin, resolver);
            if (registration == null || !registration.register()) {
                messages.log(Level.WARNING, "integration.hook-disabled", PLUGIN_NAME, "register-rejected");
                return false;
            }
            activeRegistration = registration;
            messages.log(Level.INFO, "integration.hook-enabled", PLUGIN_NAME);
            return true;
        } catch (Throwable error) {
            activeRegistration = null;
            messages.log(
                    Level.WARNING,
                    error,
                    "integration.hook-disabled",
                    PLUGIN_NAME,
                    error.getClass().getSimpleName());
            return false;
        }
    }

    private static final class ReflectiveRegistrationFactory implements RegistrationFactory {

        @Override
        public Registration create(Plugin plugin, MetroPlaceholderResolver resolver) throws Throwable {
            ClassLoader loader = PlaceholderHook.class.getClassLoader();
            Class<?> bridgeClass = Class.forName(REGISTRATION_CLASS, true, loader);
            Constructor<?> ctor = bridgeClass.getDeclaredConstructor(Plugin.class, MetroPlaceholderResolver.class);
            try {
                return (Registration) ctor.newInstance(plugin, resolver);
            } catch (InvocationTargetException ex) {
                Throwable cause = ex.getCause();
                throw cause != null ? cause : ex;
            }
        }
    }
}
