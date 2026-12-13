package com.github.xaxys.metro.integration.coreprotect;

import java.lang.invoke.MethodHandle;
import java.lang.invoke.MethodHandles;
import java.lang.invoke.MethodType;
import java.lang.reflect.Method;
import java.util.Locale;
import java.util.Objects;
import java.util.Optional;
import java.util.logging.Level;

import com.github.xaxys.metro.compat.reflect.MethodHandleCache;
import com.github.xaxys.metro.compat.reflect.Reflect;
import com.github.xaxys.metro.compat.reflect.ReflectException;
import com.github.xaxys.metro.compat.reflect.SelectionContext;
import com.github.xaxys.metro.compat.reflect.SemanticVersion;
import com.github.xaxys.metro.compat.reflect.VersionedDispatcher;
import com.github.xaxys.metro.config.IntegrationConfig;
import com.github.xaxys.metro.i18n.MessageService;
import com.github.xaxys.metro.service.AuditGateway;
import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.block.BlockState;
import org.bukkit.plugin.Plugin;
import org.bukkit.plugin.PluginManager;

/**
 * Isolated CoreProtect audit logging hook.
 * <p>
 * Binds only when {@code CoreProtect} is enabled, {@code api.isEnabled()} is {@code true}, and
 * {@code api.APIVersion()} meets the minimum supported API level ({@value #MIN_API_VERSION} on MC
 * 1.13+, {@value #MIN_LEGACY_API_VERSION} on pre-1.13). Version-maps API overloads via
 * {@link VersionedDispatcher} and cached fixed-arity {@link MethodHandle}s: preferring
 * {@code BlockState} overloads, falling back to {@code Location/Material/BlockData} on 1.13+, and
 * falling back to {@code Location/Material/byte} on pre-1.13 when {@code BlockData} is absent.
 */
public final class CoreProtectHook implements AuditGateway {

    public static final String PLUGIN_NAME = "CoreProtect";
    public static final int MIN_API_VERSION = 6;
    public static final int MIN_LEGACY_API_VERSION = 5;

    private static final String BLOCK_DATA_CLASS_NAME = "org.bukkit.block.data.BlockData";
    private static final SemanticVersion V1_13 = SemanticVersion.of(1, 13, 0);

    interface Backend {
        String bindingId();

        void logRemoval(String user, BlockState state);

        void logPlacement(String user, BlockState state);

        void logInteraction(String user, Location location);
    }

    private final PluginManager pluginManager;
    private final MessageService messages;
    private final MethodHandleCache cache;

    private IntegrationConfig currentConfig = IntegrationConfig.defaults();
    private SelectionContext currentContext;
    private String defaultActor = IntegrationConfig.DEFAULT_COREPROTECT_ACTOR;
    private Backend activeBackend;

    public CoreProtectHook(Plugin plugin, MessageService messages) {
        this(
                Objects.requireNonNull(plugin, "plugin").getServer().getPluginManager(),
                messages,
                new MethodHandleCache());
    }

    public CoreProtectHook(PluginManager pluginManager, MessageService messages) {
        this(pluginManager, messages, new MethodHandleCache());
    }

    CoreProtectHook(PluginManager pluginManager, MessageService messages, MethodHandleCache cache) {
        this.pluginManager = Objects.requireNonNull(pluginManager, "pluginManager");
        this.messages = Objects.requireNonNull(messages, "messages");
        this.cache = Objects.requireNonNull(cache, "cache");
    }

    public boolean isActive() {
        return activeBackend != null;
    }

    public String bindingId() {
        Backend backend = activeBackend;
        return backend == null ? VersionedDispatcher.STATUS_NONE : backend.bindingId();
    }

    /**
     * Enables or disables CoreProtect auditing according to configuration and plugin availability.
     */
    public boolean sync(IntegrationConfig config, SelectionContext selectionContext) {
        this.currentConfig = Objects.requireNonNull(config, "config");
        this.currentContext = Objects.requireNonNull(selectionContext, "selectionContext");
        this.defaultActor = normalizeDefaultActor(config.coreProtectActorName());

        if (!config.coreProtectEnabled() || !pluginManager.isPluginEnabled(PLUGIN_NAME)) {
            shutdown();
            return false;
        }
        if (activeBackend != null) {
            return true;
        }
        return bindInternal();
    }

    /**
     * Detaches immediately when CoreProtect is disabling (immune to Bukkit's
     * {@code PluginDisableEvent} timing window where {@code isPluginEnabled} is still true).
     */
    public void onPluginDisable(String pluginName) {
        if (PLUGIN_NAME.equals(pluginName)) {
            shutdown();
        }
    }

    /**
     * Attempts to bind if CoreProtect enables dynamically after Metro.
     */
    public void onPluginEnable(String pluginName) {
        if (PLUGIN_NAME.equals(pluginName) && currentContext != null && currentConfig != null
                && currentConfig.coreProtectEnabled() && activeBackend == null
                && pluginManager.isPluginEnabled(PLUGIN_NAME)) {
            bindInternal();
        }
    }

    public void shutdown() {
        activeBackend = null;
    }

    /**
     * Logs a sign state edit as removal of {@code oldState} followed by placement of
     * {@code newState} so CoreProtect rollbacks restore prior sign text cleanly.
     */
    @Override
    public void logSignEdit(String actor, BlockState oldState, BlockState newState) {
        Backend backend = activeBackend;
        if (backend == null || (oldState == null && newState == null)) {
            return;
        }
        String user = resolveActor(actor);
        try {
            if (oldState != null) {
                backend.logRemoval(user, oldState);
            }
            if (newState != null) {
                backend.logPlacement(user, newState);
            }
        } catch (Throwable error) {
            messages.log(
                    Level.WARNING,
                    error,
                    "integration.coreprotect.log-failed",
                    "logSignEdit",
                    error.getClass().getSimpleName());
        }
    }

    /**
     * Logs removal of a Metro sign using its captured pre-removal {@link BlockState}.
     */
    @Override
    public void logSignRemoval(String actor, BlockState oldState) {
        Backend backend = activeBackend;
        if (backend == null || oldState == null) {
            return;
        }
        String user = resolveActor(actor);
        try {
            backend.logRemoval(user, oldState);
        } catch (Throwable error) {
            messages.log(
                    Level.WARNING,
                    error,
                    "integration.coreprotect.log-failed",
                    "logSignRemoval",
                    error.getClass().getSimpleName());
        }
    }

    /**
     * Logs a player interaction with a platform sign when spawning a Metro cart.
     */
    @Override
    public void logCartSpawn(String playerName, Location signLocation) {
        Backend backend = activeBackend;
        if (backend == null || signLocation == null) {
            return;
        }
        String user = resolveActor(playerName);
        try {
            backend.logInteraction(user, signLocation);
        } catch (Throwable error) {
            messages.log(
                    Level.WARNING,
                    error,
                    "integration.coreprotect.log-failed",
                    "logCartSpawn",
                    error.getClass().getSimpleName());
        }
    }

    private boolean bindInternal() {
        try {
            Plugin cpPlugin = pluginManager.getPlugin(PLUGIN_NAME);
            if (cpPlugin == null) {
                return false;
            }
            Object api = resolveApi(cpPlugin);
            if (api == null) {
                messages.log(Level.WARNING, "integration.hook-disabled", PLUGIN_NAME, "api-missing");
                return false;
            }
            if (!isApiEnabled(api)) {
                messages.log(Level.WARNING, "integration.hook-disabled", PLUGIN_NAME, "api-disabled");
                return false;
            }
            int apiVersion = readApiVersion(api);
            int minVersion = isPreFlatteningContext(currentContext) ? MIN_LEGACY_API_VERSION : MIN_API_VERSION;
            if (apiVersion < minVersion) {
                messages.log(
                        Level.WARNING,
                        "integration.hook-disabled",
                        PLUGIN_NAME,
                        String.format(Locale.ROOT, "api-version-%1$d", Integer.valueOf(apiVersion)));
                return false;
            }
            Optional<Backend> resolved = resolveBackend(api, currentContext);
            if (!resolved.isPresent()) {
                messages.log(Level.WARNING, "integration.hook-disabled", PLUGIN_NAME, "unsupported-api");
                return false;
            }
            activeBackend = resolved.get();
            messages.log(Level.INFO, "integration.hook-enabled", PLUGIN_NAME);
            return true;
        } catch (Throwable error) {
            activeBackend = null;
            messages.log(
                    Level.WARNING,
                    error,
                    "integration.hook-disabled",
                    PLUGIN_NAME,
                    error.getClass().getSimpleName());
            return false;
        }
    }

    private Optional<Backend> resolveBackend(final Object api, SelectionContext context) {
        final Class<?> apiClass = api.getClass();
        VersionedDispatcher<Backend> dispatcher = VersionedDispatcher.<Backend>builder("coreprotect")
                .candidate("coreprotect-blockstate")
                .probe(() -> hasBlockStateOverloads(apiClass))
                .factory(() -> BlockStateBackend.create("coreprotect-blockstate", api, apiClass, cache))
                .add()
                .candidate("coreprotect-blockdata")
                .probe(() -> hasBlockDataOverloads(apiClass))
                .factory(() -> BlockDataBackend.create("coreprotect-blockdata", api, apiClass, cache))
                .add()
                .candidate("coreprotect-legacy-byte")
                .probe(() -> hasLegacyByteOverloads(apiClass))
                .factory(() -> LegacyByteBackend.create("coreprotect-legacy-byte", api, apiClass, cache))
                .add()
                .build();
        return dispatcher.resolve(context);
    }

    private static boolean isPreFlatteningContext(SelectionContext context) {
        if (!Reflect.hasClass(BLOCK_DATA_CLASS_NAME)) {
            return true;
        }
        return context != null
                && context.serverVersion().isPresent()
                && context.serverVersion().get().compareTo(V1_13) < 0;
    }

    private Object resolveApi(Plugin cpPlugin) throws Throwable {
        MethodHandle getApi = unreflect(cpPlugin.getClass(), "getAPI").orElse(null);
        if (getApi == null) {
            return null;
        }
        return getApi.invoke(cpPlugin);
    }

    private boolean isApiEnabled(Object api) throws Throwable {
        MethodHandle handle = virtualExact(cache, api.getClass(), "isEnabled", MethodType.methodType(boolean.class))
                .orElseGet(() -> unreflect(api.getClass(), "isEnabled").orElse(null));
        return handle != null && (boolean) handle.invoke(api);
    }

    private int readApiVersion(Object api) throws Throwable {
        MethodHandle handle = virtualExact(cache, api.getClass(), "APIVersion", MethodType.methodType(int.class))
                .orElseGet(() -> unreflect(api.getClass(), "APIVersion").orElse(null));
        return handle == null ? 0 : (int) handle.invoke(api);
    }

    private static boolean hasBlockStateOverloads(Class<?> apiClass) {
        return Reflect.findMethod(apiClass, "logRemoval", String.class, BlockState.class).isPresent()
                && Reflect.findMethod(apiClass, "logPlacement", String.class, BlockState.class).isPresent()
                && Reflect.findMethod(apiClass, "logInteraction", String.class, Location.class).isPresent();
    }

    private static boolean hasBlockDataOverloads(Class<?> apiClass) {
        Optional<Class<?>> blockDataClass = Reflect.findClass(BLOCK_DATA_CLASS_NAME);
        if (!blockDataClass.isPresent()) {
            return false;
        }
        Class<?> bd = blockDataClass.get();
        return Reflect.findMethod(apiClass, "logRemoval", String.class, Location.class, Material.class, bd).isPresent()
                && Reflect.findMethod(apiClass, "logPlacement", String.class, Location.class, Material.class, bd).isPresent()
                && Reflect.findMethod(apiClass, "logInteraction", String.class, Location.class).isPresent();
    }

    private static boolean hasLegacyByteOverloads(Class<?> apiClass) {
        return Reflect.findMethod(apiClass, "logRemoval", String.class, Location.class, Material.class, byte.class).isPresent()
                && Reflect.findMethod(apiClass, "logPlacement", String.class, Location.class, Material.class, byte.class).isPresent()
                && Reflect.findMethod(apiClass, "logInteraction", String.class, Location.class).isPresent();
    }

    private String resolveActor(String actor) {
        if (actor == null) {
            return defaultActor;
        }
        String trimmed = actor.trim();
        return trimmed.isEmpty() ? defaultActor : trimmed;
    }

    private static String normalizeDefaultActor(String actorName) {
        if (actorName == null) {
            return IntegrationConfig.DEFAULT_COREPROTECT_ACTOR;
        }
        String trimmed = actorName.trim();
        return trimmed.isEmpty() ? IntegrationConfig.DEFAULT_COREPROTECT_ACTOR : trimmed;
    }

    private static Optional<MethodHandle> virtualExact(
            MethodHandleCache cache,
            Class<?> owner,
            String name,
            MethodType type) {
        Optional<MethodHandle> handle = cache.virtual(owner, name, type);
        return handle.isPresent() ? Optional.of(handle.get().asFixedArity()) : Optional.empty();
    }

    private static Optional<MethodHandle> unreflect(Class<?> owner, String name, Class<?>... params) {
        Optional<Method> method = Reflect.findMethod(owner, name, params);
        if (!method.isPresent()) {
            return Optional.empty();
        }
        try {
            return Optional.of(MethodHandles.publicLookup().unreflect(method.get()).asFixedArity());
        } catch (IllegalAccessException | LinkageError ignored) {
            try {
                return Optional.of(MethodHandles.lookup().unreflect(method.get()).asFixedArity());
            } catch (IllegalAccessException | LinkageError failed) {
                return Optional.empty();
            }
        }
    }

    private static RuntimeException rethrow(Throwable error) {
        if (error instanceof RuntimeException) {
            return (RuntimeException) error;
        }
        if (error instanceof Error) {
            throw (Error) error;
        }
        return new ReflectException("integration.coreprotect.invoke", error);
    }

    private static final class BlockStateBackend implements Backend {

        private final String bindingId;
        private final Object api;
        private final MethodHandle logRemoval;
        private final MethodHandle logPlacement;
        private final MethodHandle logInteraction;

        private BlockStateBackend(
                String bindingId,
                Object api,
                MethodHandle logRemoval,
                MethodHandle logPlacement,
                MethodHandle logInteraction) {
            this.bindingId = bindingId;
            this.api = api;
            this.logRemoval = logRemoval;
            this.logPlacement = logPlacement;
            this.logInteraction = logInteraction;
        }

        static BlockStateBackend create(String bindingId, Object api, Class<?> apiClass, MethodHandleCache cache) {
            MethodHandle removal = virtualExact(
                    cache, apiClass, "logRemoval", MethodType.methodType(boolean.class, String.class, BlockState.class))
                    .orElseGet(() -> unreflect(apiClass, "logRemoval", String.class, BlockState.class).orElse(null));
            MethodHandle placement = virtualExact(
                    cache, apiClass, "logPlacement", MethodType.methodType(boolean.class, String.class, BlockState.class))
                    .orElseGet(() -> unreflect(apiClass, "logPlacement", String.class, BlockState.class).orElse(null));
            MethodHandle interaction = virtualExact(
                    cache, apiClass, "logInteraction", MethodType.methodType(boolean.class, String.class, Location.class))
                    .orElseGet(() -> unreflect(apiClass, "logInteraction", String.class, Location.class).orElse(null));
            if (removal == null || placement == null || interaction == null) {
                return null;
            }
            return new BlockStateBackend(bindingId, api, removal, placement, interaction);
        }

        @Override
        public String bindingId() {
            return bindingId;
        }

        @Override
        public void logRemoval(String user, BlockState state) {
            try {
                logRemoval.invoke(api, user, state);
            } catch (Throwable ex) {
                throw rethrow(ex);
            }
        }

        @Override
        public void logPlacement(String user, BlockState state) {
            try {
                logPlacement.invoke(api, user, state);
            } catch (Throwable ex) {
                throw rethrow(ex);
            }
        }

        @Override
        public void logInteraction(String user, Location location) {
            try {
                logInteraction.invoke(api, user, location);
            } catch (Throwable ex) {
                throw rethrow(ex);
            }
        }
    }

    private static final class BlockDataBackend implements Backend {

        private final String bindingId;
        private final Object api;
        private final MethodHandle logRemoval;
        private final MethodHandle logPlacement;
        private final MethodHandle logInteraction;
        private final MethodHandle getBlockData;

        private BlockDataBackend(
                String bindingId,
                Object api,
                MethodHandle logRemoval,
                MethodHandle logPlacement,
                MethodHandle logInteraction,
                MethodHandle getBlockData) {
            this.bindingId = bindingId;
            this.api = api;
            this.logRemoval = logRemoval;
            this.logPlacement = logPlacement;
            this.logInteraction = logInteraction;
            this.getBlockData = getBlockData;
        }

        static BlockDataBackend create(String bindingId, Object api, Class<?> apiClass, MethodHandleCache cache) {
            Class<?> blockDataClass = Reflect.findClass(BLOCK_DATA_CLASS_NAME).orElse(null);
            if (blockDataClass == null) {
                return null;
            }
            MethodType dataType = MethodType.methodType(
                    boolean.class, String.class, Location.class, Material.class, blockDataClass);
            MethodHandle removal = virtualExact(cache, apiClass, "logRemoval", dataType)
                    .orElseGet(() -> unreflect(apiClass, "logRemoval", String.class, Location.class, Material.class, blockDataClass)
                            .orElse(null));
            MethodHandle placement = virtualExact(cache, apiClass, "logPlacement", dataType)
                    .orElseGet(() -> unreflect(apiClass, "logPlacement", String.class, Location.class, Material.class, blockDataClass)
                            .orElse(null));
            MethodHandle interaction = virtualExact(
                    cache, apiClass, "logInteraction", MethodType.methodType(boolean.class, String.class, Location.class))
                    .orElseGet(() -> unreflect(apiClass, "logInteraction", String.class, Location.class).orElse(null));
            MethodHandle blockDataGetter = virtualExact(
                    cache, BlockState.class, "getBlockData", MethodType.methodType(blockDataClass))
                    .orElseGet(() -> unreflect(BlockState.class, "getBlockData").orElse(null));
            if (removal == null || placement == null || interaction == null || blockDataGetter == null) {
                return null;
            }
            return new BlockDataBackend(bindingId, api, removal, placement, interaction, blockDataGetter);
        }

        @Override
        public String bindingId() {
            return bindingId;
        }

        @Override
        public void logRemoval(String user, BlockState state) {
            try {
                Object blockData = getBlockData.invoke(state);
                logRemoval.invoke(api, user, state.getLocation(), state.getType(), blockData);
            } catch (Throwable ex) {
                throw rethrow(ex);
            }
        }

        @Override
        public void logPlacement(String user, BlockState state) {
            try {
                Object blockData = getBlockData.invoke(state);
                logPlacement.invoke(api, user, state.getLocation(), state.getType(), blockData);
            } catch (Throwable ex) {
                throw rethrow(ex);
            }
        }

        @Override
        public void logInteraction(String user, Location location) {
            try {
                logInteraction.invoke(api, user, location);
            } catch (Throwable ex) {
                throw rethrow(ex);
            }
        }
    }

    private static final class LegacyByteBackend implements Backend {

        private final String bindingId;
        private final Object api;
        private final MethodHandle logRemoval;
        private final MethodHandle logPlacement;
        private final MethodHandle logInteraction;
        private final MethodHandle getRawData;

        private LegacyByteBackend(
                String bindingId,
                Object api,
                MethodHandle logRemoval,
                MethodHandle logPlacement,
                MethodHandle logInteraction,
                MethodHandle getRawData) {
            this.bindingId = bindingId;
            this.api = api;
            this.logRemoval = logRemoval;
            this.logPlacement = logPlacement;
            this.logInteraction = logInteraction;
            this.getRawData = getRawData;
        }

        static LegacyByteBackend create(String bindingId, Object api, Class<?> apiClass, MethodHandleCache cache) {
            MethodType byteType = MethodType.methodType(
                    boolean.class, String.class, Location.class, Material.class, byte.class);
            MethodHandle removal = virtualExact(cache, apiClass, "logRemoval", byteType)
                    .orElseGet(() -> unreflect(apiClass, "logRemoval", String.class, Location.class, Material.class, byte.class)
                            .orElse(null));
            MethodHandle placement = virtualExact(cache, apiClass, "logPlacement", byteType)
                    .orElseGet(() -> unreflect(apiClass, "logPlacement", String.class, Location.class, Material.class, byte.class)
                            .orElse(null));
            MethodHandle interaction = virtualExact(
                    cache, apiClass, "logInteraction", MethodType.methodType(boolean.class, String.class, Location.class))
                    .orElseGet(() -> unreflect(apiClass, "logInteraction", String.class, Location.class).orElse(null));
            if (removal == null || placement == null || interaction == null) {
                return null;
            }
            MethodHandle rawDataGetter = virtualExact(
                    cache, BlockState.class, "getRawData", MethodType.methodType(byte.class))
                    .orElseGet(() -> unreflect(BlockState.class, "getRawData").orElse(null));
            return new LegacyByteBackend(bindingId, api, removal, placement, interaction, rawDataGetter);
        }

        @Override
        public String bindingId() {
            return bindingId;
        }

        @Override
        public void logRemoval(String user, BlockState state) {
            try {
                logRemoval.invoke(api, user, state.getLocation(), state.getType(), readRawData(state));
            } catch (Throwable ex) {
                throw rethrow(ex);
            }
        }

        @Override
        public void logPlacement(String user, BlockState state) {
            try {
                logPlacement.invoke(api, user, state.getLocation(), state.getType(), readRawData(state));
            } catch (Throwable ex) {
                throw rethrow(ex);
            }
        }

        @Override
        public void logInteraction(String user, Location location) {
            try {
                logInteraction.invoke(api, user, location);
            } catch (Throwable ex) {
                throw rethrow(ex);
            }
        }

        private byte readRawData(BlockState state) {
            if (getRawData == null || state == null) {
                return (byte) 0;
            }
            try {
                return (byte) getRawData.invoke(state);
            } catch (Throwable ignored) {
                return (byte) 0;
            }
        }
    }
}
