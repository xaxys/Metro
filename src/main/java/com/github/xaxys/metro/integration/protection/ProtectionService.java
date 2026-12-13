package com.github.xaxys.metro.integration.protection;

import java.util.ArrayList;
import java.util.Collections;
import java.util.Iterator;
import java.util.List;
import java.util.Objects;
import java.util.logging.Level;

import com.github.xaxys.metro.compat.reflect.SelectionContext;
import com.github.xaxys.metro.config.IntegrationConfig;
import com.github.xaxys.metro.i18n.MessageService;
import com.github.xaxys.metro.service.ProtectionGateway;
import org.bukkit.Location;
import org.bukkit.entity.Player;
import org.bukkit.event.Event;
import org.bukkit.plugin.Plugin;
import org.bukkit.plugin.PluginManager;

/**
 * Aggregates all active region-protection hooks and manages their lifecycle ({@link #onLoad()},
 * {@link #onEnable(IntegrationConfig, SelectionContext)}, {@link #reload(IntegrationConfig, SelectionContext)},
 * {@link #shutdown()}).
 * <p>
 * Hooks are bound only when both configured enabled and reported enabled by {@link PluginManager}.
 * Unexpected hook errors never fail open for {@link ProtectionAction#CREATE} or
 * {@link ProtectionAction#DESTROY}.
 */
public final class ProtectionService implements ProtectionGateway {

    interface HookFactory {
        ProtectionHook create(
                Plugin plugin,
                SelectionContext context,
                IntegrationConfig config,
                WorldGuardHook.RegisteredFlags wgFlags,
                LandsHook.RegisteredFlags landsFlags);
    }

    private final Plugin plugin;
    private final PluginManager pluginManager;
    private final List<ProtectionHook> activeHooks = new ArrayList<ProtectionHook>();

    private MessageService messages;
    private IntegrationConfig currentConfig = IntegrationConfig.defaults();
    private SelectionContext currentContext;
    private WorldGuardHook.RegisteredFlags worldGuardFlags;
    private LandsHook.RegisteredFlags landsFlags;
    private boolean loadFlagsLogged;

    private final HookFactory residenceFactory;
    private final HookFactory worldGuardFactory;
    private final HookFactory griefPreventionFactory;
    private final HookFactory townyFactory;
    private final HookFactory landsFactory;
    private final HookFactory plotSquaredFactory;

    public ProtectionService(Plugin plugin) {
        this(
                plugin,
                Objects.requireNonNull(plugin, "plugin").getServer().getPluginManager(),
                null);
    }

    public ProtectionService(Plugin plugin, PluginManager pluginManager, MessageService messages) {
        this(
                plugin,
                pluginManager,
                messages,
                (p, ctx, cfg, wg, lands) -> ResidenceHook.bind(ctx, cfg),
                (p, ctx, cfg, wg, lands) -> WorldGuardHook.bind(ctx, wg),
                (p, ctx, cfg, wg, lands) -> GriefPreventionHook.bind(ctx),
                (p, ctx, cfg, wg, lands) -> TownyHook.bind(ctx),
                (p, ctx, cfg, wg, lands) -> LandsHook.bind(p, ctx, lands),
                (p, ctx, cfg, wg, lands) -> PlotSquaredHook.bind(ctx));
    }

    ProtectionService(
            Plugin plugin,
            PluginManager pluginManager,
            MessageService messages,
            HookFactory residenceFactory,
            HookFactory worldGuardFactory,
            HookFactory griefPreventionFactory,
            HookFactory townyFactory,
            HookFactory landsFactory,
            HookFactory plotSquaredFactory) {
        this.plugin = Objects.requireNonNull(plugin, "plugin");
        this.pluginManager = Objects.requireNonNull(pluginManager, "pluginManager");
        this.messages = messages;
        this.residenceFactory = Objects.requireNonNull(residenceFactory, "residenceFactory");
        this.worldGuardFactory = Objects.requireNonNull(worldGuardFactory, "worldGuardFactory");
        this.griefPreventionFactory = Objects.requireNonNull(griefPreventionFactory, "griefPreventionFactory");
        this.townyFactory = Objects.requireNonNull(townyFactory, "townyFactory");
        this.landsFactory = Objects.requireNonNull(landsFactory, "landsFactory");
        this.plotSquaredFactory = Objects.requireNonNull(plotSquaredFactory, "plotSquaredFactory");
    }

    /**
     * Attaches or replaces the {@link MessageService} (called during {@code onEnable} once i18n is ready).
     */
    public void setMessageService(MessageService messages) {
        this.messages = Objects.requireNonNull(messages, "messages");
    }

    /**
     * Registers early custom protection flags (WorldGuard {@code StateFlag}s and Lands
     * {@code RoleFlag}s) during {@code JavaPlugin#onLoad()}. Never throws.
     */
    public void onLoad() {
        try {
            if (pluginManager.getPlugin(WorldGuardHook.PLUGIN_NAME) != null) {
                worldGuardFlags = WorldGuardHook.registerFlagsOnLoad();
            }
        } catch (Throwable ignored) {
            worldGuardFlags = null;
        }
        try {
            if (pluginManager.getPlugin(LandsHook.PLUGIN_NAME) != null) {
                landsFlags = LandsHook.registerFlagsOnLoad(plugin);
            }
        } catch (Throwable ignored) {
            landsFlags = null;
        }
        loadFlagsLogged = false;
    }

    /**
     * Binds all configured and enabled protection hooks during {@code JavaPlugin#onEnable()}.
     */
    public void onEnable(IntegrationConfig config, SelectionContext selectionContext) {
        reload(config, selectionContext);
    }

    /**
     * Rebinds all protection hooks from the updated configuration.
     */
    public void reload(IntegrationConfig config, SelectionContext selectionContext) {
        this.currentConfig = Objects.requireNonNull(config, "config");
        this.currentContext = Objects.requireNonNull(selectionContext, "selectionContext");
        logLoadFlagsOnce();
        clearHooks();

        tryBind(ResidenceHook.PLUGIN_NAME, config.residenceEnabled(), residenceFactory);
        tryBind(WorldGuardHook.PLUGIN_NAME, config.worldGuardEnabled(), worldGuardFactory);
        tryBind(GriefPreventionHook.PLUGIN_NAME, config.griefPreventionEnabled(), griefPreventionFactory);
        tryBind(TownyHook.PLUGIN_NAME, config.townyEnabled(), townyFactory);
        tryBind(LandsHook.PLUGIN_NAME, config.landsEnabled(), landsFactory);
        tryBind(PlotSquaredHook.PLUGIN_NAME, config.plotSquaredEnabled(), plotSquaredFactory);

        if (config.genericEventProbe()) {
            activeHooks.add(new GenericEventProbeHook(pluginManager));
            log(Level.WARNING, null, "integration.protection.generic-probe-enabled");
        }
    }

    /**
     * Immediately removes any hook bound to a disabling plugin without re-checking
     * {@code isPluginEnabled} (avoids Bukkit's {@code PluginDisableEvent} timing window).
     */
    public void onPluginDisable(String pluginName) {
        if (pluginName == null || pluginName.isEmpty()) {
            return;
        }
        Iterator<ProtectionHook> it = activeHooks.iterator();
        while (it.hasNext()) {
            ProtectionHook hook = it.next();
            if (pluginName.equals(hook.pluginName())) {
                it.remove();
                closeQuietly(hook);
            }
        }
    }

    /**
     * Attempts to bind a protection plugin if it enabled dynamically after Metro.
     */
    public void onPluginEnable(String pluginName) {
        if (pluginName == null || currentContext == null || currentConfig == null) {
            return;
        }
        for (ProtectionHook existing : activeHooks) {
            if (pluginName.equals(existing.pluginName())) {
                return;
            }
        }
        switch (pluginName) {
            case ResidenceHook.PLUGIN_NAME:
                tryBind(pluginName, currentConfig.residenceEnabled(), residenceFactory);
                break;
            case WorldGuardHook.PLUGIN_NAME:
                tryBind(pluginName, currentConfig.worldGuardEnabled(), worldGuardFactory);
                break;
            case GriefPreventionHook.PLUGIN_NAME:
                tryBind(pluginName, currentConfig.griefPreventionEnabled(), griefPreventionFactory);
                break;
            case TownyHook.PLUGIN_NAME:
                tryBind(pluginName, currentConfig.townyEnabled(), townyFactory);
                break;
            case LandsHook.PLUGIN_NAME:
                tryBind(pluginName, currentConfig.landsEnabled(), landsFactory);
                break;
            case PlotSquaredHook.PLUGIN_NAME:
                tryBind(pluginName, currentConfig.plotSquaredEnabled(), plotSquaredFactory);
                break;
            default:
                break;
        }
    }

    /**
     * Closes and removes all active hooks during {@code JavaPlugin#onDisable()}.
     */
    public void shutdown() {
        clearHooks();
    }

    /**
     * Evaluates whether {@code player} may perform {@code action} at {@code location} across all
     * active protection hooks.
     * <p>
     * Never silently fails open on errors for {@link ProtectionAction#CREATE} or
     * {@link ProtectionAction#DESTROY}.
     */
    public boolean allows(Player player, ProtectionAction action, Location location) {
        if (player == null || action == null || location == null || location.getWorld() == null) {
            return false;
        }
        for (ProtectionHook hook : activeHooks) {
            try {
                boolean allowed = action == ProtectionAction.ENTER_REGION
                        ? hook.canEnter(player, location)
                        : hook.allows(player, action, location);
                if (!allowed) {
                    return false;
                }
            } catch (Throwable error) {
                log(
                        Level.WARNING,
                        error,
                        "integration.protection.hook-error",
                        hook.name(),
                        action.name(),
                        error.getClass().getSimpleName());
                if (action.failClosedOnError()) {
                    return false;
                }
            }
        }
        return true;
    }

    /**
     * {@link ProtectionGateway} adapter mapping service actions to {@link ProtectionAction}.
     */
    @Override
    public boolean allows(Player player, ProtectionGateway.Action action, Location location) {
        if (action == null) {
            return false;
        }
        switch (action) {
            case CREATE:
                return allows(player, ProtectionAction.CREATE, location);
            case DESTROY:
                return allows(player, ProtectionAction.DESTROY, location);
            case USE:
                return allows(player, ProtectionAction.USE, location);
            default:
                return false;
        }
    }

    /**
     * Evaluates region entry checks (such as Residence {@code move: false} and WorldGuard
     * {@code entry: deny}) at {@code location}.
     */
    @Override
    public boolean canEnter(Player player, Location location) {
        return allows(player, ProtectionAction.ENTER_REGION, location);
    }

    @Override
    public boolean hasLineAdminDelegation(Player player, Location anchorLocation) {
        if (player == null || anchorLocation == null || anchorLocation.getWorld() == null) {
            return false;
        }
        for (ProtectionHook hook : activeHooks) {
            try {
                if (hook.hasLineAdminDelegation(player, anchorLocation)) {
                    return true;
                }
            } catch (Throwable error) {
                log(
                        Level.WARNING,
                        error,
                        "integration.protection.hook-error",
                        hook.name(),
                        "LINE_ADMIN_DELEGATION",
                        error.getClass().getSimpleName());
            }
        }
        return false;
    }

    /**
     * Pre-checks whether {@code player} may enter a destination platform location, honoring
     * {@code integration.protection.check-destination-move}.
     */
    public boolean checkDestinationEntry(Player player, Location destination) {
        if (currentConfig == null || !currentConfig.checkDestinationMove()) {
            return true;
        }
        return canEnter(player, destination);
    }

    /**
     * Whether destination entry pre-checking is enabled in the active configuration.
     */
    public boolean isDestinationMoveCheckEnabled() {
        return currentConfig != null && currentConfig.checkDestinationMove();
    }

    /**
     * Unmodifiable list of currently active protection hook names.
     */
    public List<String> activeHookNames() {
        List<String> names = new ArrayList<String>(activeHooks.size());
        for (ProtectionHook hook : activeHooks) {
            names.add(hook.name());
        }
        return Collections.unmodifiableList(names);
    }

    /**
     * Convenience accessor for the localized denial key of an action.
     */
    public String deniedMessageKey(ProtectionAction action) {
        return Objects.requireNonNull(action, "action").deniedMessageKey();
    }

    /**
     * Returns {@code true} when {@code event} is a synthetic probe fired by
     * {@link GenericEventProbeHook} so Metro listeners can ignore their own probes.
     */
    @Override
    public boolean isSyntheticProbe(Event event) {
        return isSyntheticProbeEvent(event);
    }

    /**
     * Static helper equivalent to {@link #isSyntheticProbe(Event)}.
     */
    public static boolean isSyntheticProbeEvent(Event event) {
        return event instanceof GenericEventProbeHook.ProbeBlockBreakEvent;
    }

    /**
     * Registers a custom hook instance directly (intended for tests or extensions).
     */
    void registerHook(ProtectionHook hook) {
        activeHooks.add(Objects.requireNonNull(hook, "hook"));
    }

    private void tryBind(String pluginName, boolean enabledInConfig, HookFactory factory) {
        if (!enabledInConfig || !pluginManager.isPluginEnabled(pluginName)) {
            return;
        }
        try {
            ProtectionHook hook = factory.create(plugin, currentContext, currentConfig, worldGuardFlags, landsFlags);
            if (hook != null) {
                activeHooks.add(hook);
                log(Level.INFO, null, "integration.hook-enabled", hook.name());
            }
        } catch (Throwable error) {
            log(
                    Level.WARNING,
                    error,
                    "integration.hook-disabled",
                    pluginName,
                    error.getClass().getSimpleName());
        }
    }

    private void logLoadFlagsOnce() {
        if (loadFlagsLogged || messages == null) {
            return;
        }
        loadFlagsLogged = true;
        if (worldGuardFlags != null && worldGuardFlags.hasAny()) {
            log(
                    Level.INFO,
                    null,
                    "integration.protection.flags-registered",
                    WorldGuardHook.PLUGIN_NAME,
                    formatFlagPair(
                            worldGuardFlags.metroUseFlag() != null ? WorldGuardHook.FLAG_METRO_USE : null,
                            worldGuardFlags.metroBuildFlag() != null ? WorldGuardHook.FLAG_METRO_BUILD : null));
        }
        if (landsFlags != null && landsFlags.hasAny()) {
            log(
                    Level.INFO,
                    null,
                    "integration.protection.flags-registered",
                    LandsHook.PLUGIN_NAME,
                    formatFlagPair(
                            landsFlags.metroUseFlag() != null ? LandsHook.FLAG_METRO_USE : null,
                            landsFlags.metroBuildFlag() != null ? LandsHook.FLAG_METRO_BUILD : null));
        }
    }

    private static String formatFlagPair(String first, String second) {
        if (first != null && second != null) {
            return String.format("%1$s, %2$s", first, second);
        }
        return first != null ? first : (second != null ? second : "");
    }

    private void clearHooks() {
        for (ProtectionHook hook : activeHooks) {
            closeQuietly(hook);
        }
        activeHooks.clear();
    }

    private void closeQuietly(ProtectionHook hook) {
        try {
            hook.close();
        } catch (Throwable ignored) {
            // Shutdown/reload cleanup must not abort remaining hooks.
        }
    }

    private void log(Level level, Throwable error, String key, Object... args) {
        if (messages == null) {
            return;
        }
        messages.log(level, error, key, args);
    }
}
