package com.github.xaxys.metro.integration.protection;

import java.lang.invoke.MethodHandle;
import java.lang.invoke.MethodType;
import java.lang.reflect.Array;
import java.util.Objects;

import com.github.xaxys.metro.compat.reflect.MethodHandleCache;
import com.github.xaxys.metro.compat.reflect.Reflect;
import com.github.xaxys.metro.compat.reflect.ReflectException;
import com.github.xaxys.metro.compat.reflect.SelectionContext;
import com.github.xaxys.metro.compat.reflect.VersionRange;
import com.github.xaxys.metro.compat.reflect.VersionedDispatcher;
import org.bukkit.Location;
import org.bukkit.World;
import org.bukkit.entity.Player;

/**
 * WorldGuard 7 protection hook using {@link VersionedDispatcher} and cached {@link MethodHandle}s.
 * <p>
 * Registers {@code StateFlag("metro-use", true)} and {@code StateFlag("metro-build", false)} during
 * {@code onLoad()}, checks {@code SessionManager#hasBypass}, queries {@code RegionQuery} via proper
 * 3-argument varargs ({@code StateFlag[]}) handles with {@code BukkitAdapter.adapt}, and supports
 * {@code Flags.ENTRY} for {@link ProtectionAction#ENTER_REGION}.
 */
public final class WorldGuardHook implements ProtectionHook {

    public static final String PLUGIN_NAME = "WorldGuard";
    public static final String FLAG_METRO_USE = "metro-use";
    public static final String FLAG_METRO_BUILD = "metro-build";

    static final class ClassNames {
        static final ClassNames DEFAULT = new ClassNames(
                "com.sk89q.worldguard.WorldGuard",
                "com.sk89q.worldguard.bukkit.WorldGuardPlugin",
                "com.sk89q.worldguard.internal.platform.WorldGuardPlatform",
                "com.sk89q.worldguard.protection.flags.Flag",
                "com.sk89q.worldguard.protection.flags.StateFlag",
                "com.sk89q.worldguard.protection.flags.StateFlag$State",
                "com.sk89q.worldguard.protection.flags.Flags",
                "com.sk89q.worldguard.protection.flags.registry.FlagRegistry",
                "com.sk89q.worldguard.protection.flags.registry.FlagConflictException",
                "com.sk89q.worldguard.protection.regions.RegionContainer",
                "com.sk89q.worldguard.protection.regions.RegionQuery",
                "com.sk89q.worldguard.session.SessionManager",
                "com.sk89q.worldguard.LocalPlayer",
                "com.sk89q.worldedit.bukkit.BukkitAdapter",
                "com.sk89q.worldedit.util.Location",
                "com.sk89q.worldedit.world.World");

        final String worldGuardClass;
        final String worldGuardPluginClass;
        final String platformClass;
        final String flagClass;
        final String stateFlagClass;
        final String stateClass;
        final String flagsClass;
        final String flagRegistryClass;
        final String flagConflictExceptionClass;
        final String regionContainerClass;
        final String regionQueryClass;
        final String sessionManagerClass;
        final String localPlayerClass;
        final String bukkitAdapterClass;
        final String weLocationClass;
        final String weWorldClass;

        ClassNames(
                String worldGuardClass,
                String worldGuardPluginClass,
                String platformClass,
                String flagClass,
                String stateFlagClass,
                String stateClass,
                String flagsClass,
                String flagRegistryClass,
                String flagConflictExceptionClass,
                String regionContainerClass,
                String regionQueryClass,
                String sessionManagerClass,
                String localPlayerClass,
                String bukkitAdapterClass,
                String weLocationClass,
                String weWorldClass) {
            this.worldGuardClass = worldGuardClass;
            this.worldGuardPluginClass = worldGuardPluginClass;
            this.platformClass = platformClass;
            this.flagClass = flagClass;
            this.stateFlagClass = stateFlagClass;
            this.stateClass = stateClass;
            this.flagsClass = flagsClass;
            this.flagRegistryClass = flagRegistryClass;
            this.flagConflictExceptionClass = flagConflictExceptionClass;
            this.regionContainerClass = regionContainerClass;
            this.regionQueryClass = regionQueryClass;
            this.sessionManagerClass = sessionManagerClass;
            this.localPlayerClass = localPlayerClass;
            this.bukkitAdapterClass = bukkitAdapterClass;
            this.weLocationClass = weLocationClass;
            this.weWorldClass = weWorldClass;
        }
    }

    /**
     * Custom StateFlags registered during {@code onLoad()}.
     */
    public static final class RegisteredFlags {
        public static final RegisteredFlags EMPTY = new RegisteredFlags(null, null);

        private final Object metroUseFlag;
        private final Object metroBuildFlag;

        RegisteredFlags(Object metroUseFlag, Object metroBuildFlag) {
            this.metroUseFlag = metroUseFlag;
            this.metroBuildFlag = metroBuildFlag;
        }

        public boolean hasAny() {
            return metroUseFlag != null || metroBuildFlag != null;
        }

        public Object metroUseFlag() {
            return metroUseFlag;
        }

        public Object metroBuildFlag() {
            return metroBuildFlag;
        }
    }

    interface Backend {
        boolean hasBypass(Player player, World world);

        boolean allowEntry(Player player, Location location);

        boolean allowBuild(Player player, Location location);

        boolean allowUse(Player player, Location location);
    }

    private final Backend backend;

    private WorldGuardHook(Backend backend) {
        this.backend = Objects.requireNonNull(backend, "backend");
    }

    /**
     * Registers {@code metro-use} and {@code metro-build} StateFlags with WorldGuard during
     * {@code JavaPlugin#onLoad()}. Never throws if WorldGuard is absent.
     */
    public static RegisteredFlags registerFlagsOnLoad() {
        return registerFlagsOnLoad(ClassNames.DEFAULT, new MethodHandleCache());
    }

    static RegisteredFlags registerFlagsOnLoad(ClassNames names, MethodHandleCache cache) {
        Class<?> wgClass = Reflect.findClass(names.worldGuardClass).orElse(null);
        Class<?> flagClass = Reflect.findClass(names.flagClass).orElse(null);
        Class<?> stateFlagClass = Reflect.findClass(names.stateFlagClass).orElse(null);
        Class<?> flagRegistryClass = Reflect.findClass(names.flagRegistryClass).orElse(null);
        Class<?> conflictClass = Reflect.findClass(names.flagConflictExceptionClass).orElse(null);
        if (wgClass == null || flagClass == null || stateFlagClass == null || flagRegistryClass == null) {
            return RegisteredFlags.EMPTY;
        }

        MethodHandle getInstance = HandleSupport.unreflect(wgClass, "getInstance").orElse(null);
        MethodHandle getFlagRegistry = HandleSupport.unreflect(wgClass, "getFlagRegistry").orElse(null);
        MethodHandle registerMethod = HandleSupport.unreflect(flagRegistryClass, "register", flagClass).orElse(null);
        MethodHandle getMethod = HandleSupport.unreflect(flagRegistryClass, "get", String.class).orElse(null);
        MethodHandle stateFlagCtor = HandleSupport.constructorExact(
                cache, stateFlagClass, MethodType.methodType(void.class, String.class, boolean.class)).orElse(null);
        if (getInstance == null || getFlagRegistry == null || registerMethod == null
                || getMethod == null || stateFlagCtor == null) {
            return RegisteredFlags.EMPTY;
        }

        try {
            Object wg = getInstance.invoke();
            if (wg == null) {
                return RegisteredFlags.EMPTY;
            }
            Object registry = getFlagRegistry.invoke(wg);
            if (registry == null) {
                return RegisteredFlags.EMPTY;
            }
            Object useFlag = registerOrReuseStateFlag(
                    registry, registerMethod, getMethod, stateFlagCtor, stateFlagClass, conflictClass,
                    FLAG_METRO_USE, true);
            Object buildFlag = registerOrReuseStateFlag(
                    registry, registerMethod, getMethod, stateFlagCtor, stateFlagClass, conflictClass,
                    FLAG_METRO_BUILD, false);
            return new RegisteredFlags(useFlag, buildFlag);
        } catch (Throwable error) {
            return RegisteredFlags.EMPTY;
        }
    }

    private static Object registerOrReuseStateFlag(
            Object registry,
            MethodHandle registerMethod,
            MethodHandle getMethod,
            MethodHandle stateFlagCtor,
            Class<?> stateFlagClass,
            Class<?> conflictClass,
            String flagName,
            boolean defaultAllow) throws Throwable {
        Object candidate = stateFlagCtor.invoke(flagName, defaultAllow);
        try {
            registerMethod.invoke(registry, candidate);
            return candidate;
        } catch (Throwable error) {
            boolean conflict = (conflictClass != null && conflictClass.isInstance(error))
                    || error instanceof IllegalStateException;
            if (!conflict) {
                throw error;
            }
            Object existing = getMethod.invoke(registry, flagName);
            return (existing != null && stateFlagClass.isInstance(existing)) ? existing : null;
        }
    }

    /**
     * Binds WorldGuard 7 handles once using {@link VersionedDispatcher} and {@link MethodHandleCache}.
     */
    public static WorldGuardHook bind(SelectionContext selectionContext, RegisteredFlags registeredFlags) {
        return bind(selectionContext, registeredFlags, ClassNames.DEFAULT, new MethodHandleCache());
    }

    static WorldGuardHook bind(
            SelectionContext selectionContext,
            RegisteredFlags registeredFlags,
            ClassNames names,
            MethodHandleCache cache) {
        Objects.requireNonNull(selectionContext, "selectionContext");
        final RegisteredFlags flags = registeredFlags == null ? RegisteredFlags.EMPTY : registeredFlags;

        VersionedDispatcher<Backend> dispatcher = VersionedDispatcher.<Backend>builder("worldguard")
                .candidate("worldguard-v7")
                .pluginVersion(PLUGIN_NAME, VersionRange.atLeast(7, 0))
                .requireClass(names.worldGuardClass)
                .requireClass(names.bukkitAdapterClass)
                .factory(() -> ReflectiveBackend.create(flags, names, cache))
                .add()
                .candidate("worldguard-v7-probe")
                .requirePlugin(PLUGIN_NAME)
                .requireClass(names.worldGuardClass)
                .requireClass(names.bukkitAdapterClass)
                .factory(() -> ReflectiveBackend.create(flags, names, cache))
                .add()
                .build();

        Backend backend = dispatcher.resolve(selectionContext)
                .orElseThrow(() -> new ReflectException("integration.worldguard.unsupported", null));
        return new WorldGuardHook(backend);
    }

    @Override
    public String name() {
        return PLUGIN_NAME;
    }

    @Override
    public boolean allows(Player player, ProtectionAction action, Location location) {
        if (player == null || action == null || location == null || location.getWorld() == null) {
            return false;
        }
        if (backend.hasBypass(player, location.getWorld())) {
            return true;
        }
        switch (action) {
            case ENTER_REGION:
                return backend.allowEntry(player, location);
            case CREATE:
            case DESTROY:
                return backend.allowBuild(player, location);
            case USE:
                return backend.allowUse(player, location);
            default:
                return false;
        }
    }

    private static final class ReflectiveBackend implements Backend {

        private final MethodHandle wgGetInstance;
        private final MethodHandle wgGetPlatform;
        private final MethodHandle platformGetRegionContainer;
        private final MethodHandle platformGetSessionManager;
        private final MethodHandle containerCreateQuery;
        private final MethodHandle sessionHasBypass;
        private final MethodHandle wgPluginInst;
        private final MethodHandle wgPluginWrapPlayer;
        private final MethodHandle adaptLocation;
        private final MethodHandle adaptWorld;
        private final MethodHandle queryTestState;
        private final MethodHandle queryTestBuild;
        private final MethodHandle queryState;
        private final Object stateAllow;
        private final Object stateDeny;
        private final Object emptyFlagArray;
        private final Object entryFlagArray;
        private final Object useFlagArray;
        private final Object metroUseFlagArray;
        private final Object metroBuildFlagArray;

        private ReflectiveBackend(
                MethodHandle wgGetInstance,
                MethodHandle wgGetPlatform,
                MethodHandle platformGetRegionContainer,
                MethodHandle platformGetSessionManager,
                MethodHandle containerCreateQuery,
                MethodHandle sessionHasBypass,
                MethodHandle wgPluginInst,
                MethodHandle wgPluginWrapPlayer,
                MethodHandle adaptLocation,
                MethodHandle adaptWorld,
                MethodHandle queryTestState,
                MethodHandle queryTestBuild,
                MethodHandle queryState,
                Object stateAllow,
                Object stateDeny,
                Object emptyFlagArray,
                Object entryFlagArray,
                Object useFlagArray,
                Object metroUseFlagArray,
                Object metroBuildFlagArray) {
            this.wgGetInstance = wgGetInstance;
            this.wgGetPlatform = wgGetPlatform;
            this.platformGetRegionContainer = platformGetRegionContainer;
            this.platformGetSessionManager = platformGetSessionManager;
            this.containerCreateQuery = containerCreateQuery;
            this.sessionHasBypass = sessionHasBypass;
            this.wgPluginInst = wgPluginInst;
            this.wgPluginWrapPlayer = wgPluginWrapPlayer;
            this.adaptLocation = adaptLocation;
            this.adaptWorld = adaptWorld;
            this.queryTestState = queryTestState;
            this.queryTestBuild = queryTestBuild;
            this.queryState = queryState;
            this.stateAllow = stateAllow;
            this.stateDeny = stateDeny;
            this.emptyFlagArray = emptyFlagArray;
            this.entryFlagArray = entryFlagArray;
            this.useFlagArray = useFlagArray;
            this.metroUseFlagArray = metroUseFlagArray;
            this.metroBuildFlagArray = metroBuildFlagArray;
        }

        static ReflectiveBackend create(RegisteredFlags registeredFlags, ClassNames names, MethodHandleCache cache) {
            Class<?> wgClass = Reflect.findClass(names.worldGuardClass).orElse(null);
            Class<?> wgPluginClass = Reflect.findClass(names.worldGuardPluginClass).orElse(null);
            Class<?> platformClass = Reflect.findClass(names.platformClass).orElse(null);
            Class<?> stateFlagClass = Reflect.findClass(names.stateFlagClass).orElse(null);
            Class<?> stateClass = Reflect.findClass(names.stateClass).orElse(null);
            Class<?> flagsClass = Reflect.findClass(names.flagsClass).orElse(null);
            Class<?> flagRegistryClass = Reflect.findClass(names.flagRegistryClass).orElse(null);
            Class<?> containerClass = Reflect.findClass(names.regionContainerClass).orElse(null);
            Class<?> queryClass = Reflect.findClass(names.regionQueryClass).orElse(null);
            Class<?> sessionClass = Reflect.findClass(names.sessionManagerClass).orElse(null);
            Class<?> localPlayerClass = Reflect.findClass(names.localPlayerClass).orElse(null);
            Class<?> adapterClass = Reflect.findClass(names.bukkitAdapterClass).orElse(null);
            Class<?> weLocationClass = Reflect.findClass(names.weLocationClass).orElse(null);
            Class<?> weWorldClass = Reflect.findClass(names.weWorldClass).orElse(null);
            if (wgClass == null || wgPluginClass == null || platformClass == null || stateFlagClass == null
                    || stateClass == null || flagsClass == null || containerClass == null || queryClass == null
                    || sessionClass == null || localPlayerClass == null || adapterClass == null
                    || weLocationClass == null || weWorldClass == null) {
                return null;
            }

            Class<?> stateFlagArrayClass = Array.newInstance(stateFlagClass, 0).getClass();

            MethodHandle wgGetInstance = HandleSupport.unreflect(wgClass, "getInstance").orElse(null);
            MethodHandle wgGetPlatform = HandleSupport.unreflect(wgClass, "getPlatform").orElse(null);
            MethodHandle platformGetRegionContainer = HandleSupport.unreflect(platformClass, "getRegionContainer").orElse(null);
            MethodHandle platformGetSessionManager = HandleSupport.unreflect(platformClass, "getSessionManager").orElse(null);
            MethodHandle containerCreateQuery = HandleSupport.unreflect(containerClass, "createQuery").orElse(null);
            MethodHandle sessionHasBypass = HandleSupport.virtualExact(
                    cache,
                    sessionClass,
                    "hasBypass",
                    MethodType.methodType(boolean.class, localPlayerClass, weWorldClass))
                    .orElse(null);
            if (sessionHasBypass == null) {
                sessionHasBypass = HandleSupport.unreflect(sessionClass, "hasBypass", localPlayerClass, weWorldClass).orElse(null);
            }
            MethodHandle wgPluginInst = HandleSupport.unreflect(wgPluginClass, "inst").orElse(null);
            MethodHandle wgPluginWrapPlayer = HandleSupport.unreflect(wgPluginClass, "wrapPlayer", Player.class).orElse(null);
            MethodHandle adaptLocation = HandleSupport.unreflect(adapterClass, "adapt", Location.class).orElse(null);
            MethodHandle adaptWorld = HandleSupport.unreflect(adapterClass, "adapt", World.class).orElse(null);

            // Proper 3-argument varargs (StateFlag[]) handles, fixed-arity so Object args are never re-wrapped.
            MethodHandle queryTestState = HandleSupport.virtualExact(
                    cache,
                    queryClass,
                    "testState",
                    MethodType.methodType(boolean.class, weLocationClass, localPlayerClass, stateFlagArrayClass))
                    .orElse(null);
            if (queryTestState == null) {
                queryTestState = HandleSupport.unreflect(
                        queryClass, "testState", weLocationClass, localPlayerClass, stateFlagArrayClass)
                        .orElse(null);
            }
            MethodHandle queryTestBuild = HandleSupport.virtualExact(
                    cache,
                    queryClass,
                    "testBuild",
                    MethodType.methodType(boolean.class, weLocationClass, localPlayerClass, stateFlagArrayClass))
                    .orElse(null);
            if (queryTestBuild == null) {
                queryTestBuild = HandleSupport.unreflect(
                        queryClass, "testBuild", weLocationClass, localPlayerClass, stateFlagArrayClass)
                        .orElse(null);
            }
            MethodHandle queryState = HandleSupport.unreflect(
                    queryClass, "queryState", weLocationClass, localPlayerClass, stateFlagArrayClass)
                    .orElse(null);

            if (wgGetInstance == null || wgGetPlatform == null || platformGetRegionContainer == null
                    || platformGetSessionManager == null || containerCreateQuery == null || sessionHasBypass == null
                    || wgPluginInst == null || wgPluginWrapPlayer == null || adaptLocation == null || adaptWorld == null
                    || queryTestState == null || queryTestBuild == null) {
                return null;
            }

            Object stateAllow = HandleSupport.enumConstant(stateClass, "ALLOW").orElse(null);
            Object stateDeny = HandleSupport.enumConstant(stateClass, "DENY").orElse(null);
            Object entryFlag = HandleSupport.staticFieldValue(flagsClass, "ENTRY").orElse(null);
            Object useFlag = HandleSupport.staticFieldValue(flagsClass, "USE").orElse(null);

            Object metroUse = registeredFlags.metroUseFlag();
            Object metroBuild = registeredFlags.metroBuildFlag();
            if ((metroUse == null || metroBuild == null) && flagRegistryClass != null) {
                MethodHandle getFlagRegistry = HandleSupport.unreflect(wgClass, "getFlagRegistry").orElse(null);
                MethodHandle getFlag = HandleSupport.unreflect(flagRegistryClass, "get", String.class).orElse(null);
                if (getFlagRegistry != null && getFlag != null) {
                    try {
                        Object wg = wgGetInstance.invoke();
                        Object registry = wg == null ? null : getFlagRegistry.invoke(wg);
                        if (registry != null) {
                            if (metroUse == null) {
                                Object existing = getFlag.invoke(registry, FLAG_METRO_USE);
                                if (existing != null && stateFlagClass.isInstance(existing)) {
                                    metroUse = existing;
                                }
                            }
                            if (metroBuild == null) {
                                Object existing = getFlag.invoke(registry, FLAG_METRO_BUILD);
                                if (existing != null && stateFlagClass.isInstance(existing)) {
                                    metroBuild = existing;
                                }
                            }
                        }
                    } catch (Throwable ignored) {
                        // Custom flags remain optional; native flags still enforce protection.
                    }
                }
            }

            Object emptyFlagArray = Array.newInstance(stateFlagClass, 0);
            Object entryFlagArray = singleFlagArray(stateFlagClass, entryFlag);
            Object useFlagArray = singleFlagArray(stateFlagClass, useFlag);
            Object metroUseFlagArray = singleFlagArray(stateFlagClass, metroUse);
            Object metroBuildFlagArray = singleFlagArray(stateFlagClass, metroBuild);

            return new ReflectiveBackend(
                    wgGetInstance,
                    wgGetPlatform,
                    platformGetRegionContainer,
                    platformGetSessionManager,
                    containerCreateQuery,
                    sessionHasBypass,
                    wgPluginInst,
                    wgPluginWrapPlayer,
                    adaptLocation,
                    adaptWorld,
                    queryTestState,
                    queryTestBuild,
                    queryState,
                    stateAllow,
                    stateDeny,
                    emptyFlagArray,
                    entryFlagArray,
                    useFlagArray,
                    metroUseFlagArray,
                    metroBuildFlagArray);
        }

        private static Object singleFlagArray(Class<?> stateFlagClass, Object flag) {
            if (flag == null || !stateFlagClass.isInstance(flag)) {
                return null;
            }
            Object array = Array.newInstance(stateFlagClass, 1);
            Array.set(array, 0, flag);
            return array;
        }

        private Object platform() throws Throwable {
            Object wg = wgGetInstance.invoke();
            return wg == null ? null : wgGetPlatform.invoke(wg);
        }

        private Object wrapPlayer(Player player) throws Throwable {
            Object plugin = wgPluginInst.invoke();
            return plugin == null ? null : wgPluginWrapPlayer.invoke(plugin, player);
        }

        private Object createQuery() throws Throwable {
            Object platform = platform();
            if (platform == null) {
                return null;
            }
            Object container = platformGetRegionContainer.invoke(platform);
            return container == null ? null : containerCreateQuery.invoke(container);
        }

        @Override
        public boolean hasBypass(Player player, World world) {
            try {
                Object platform = platform();
                if (platform == null) {
                    return false;
                }
                Object sessionManager = platformGetSessionManager.invoke(platform);
                if (sessionManager == null) {
                    return false;
                }
                Object localPlayer = wrapPlayer(player);
                Object weWorld = adaptWorld.invoke(world);
                if (localPlayer == null || weWorld == null) {
                    return false;
                }
                return (boolean) sessionHasBypass.invoke(sessionManager, localPlayer, weWorld);
            } catch (Throwable ex) {
                throw HandleSupport.rethrow(ex);
            }
        }

        @Override
        public boolean allowEntry(Player player, Location location) {
            if (entryFlagArray == null) {
                return true;
            }
            try {
                Object query = createQuery();
                Object localPlayer = wrapPlayer(player);
                Object weLoc = adaptLocation.invoke(location);
                if (query == null || localPlayer == null || weLoc == null) {
                    return true;
                }
                return (boolean) queryTestState.invoke(query, weLoc, localPlayer, entryFlagArray);
            } catch (Throwable ex) {
                throw HandleSupport.rethrow(ex);
            }
        }

        @Override
        public boolean allowBuild(Player player, Location location) {
            try {
                Object query = createQuery();
                Object localPlayer = wrapPlayer(player);
                Object weLoc = adaptLocation.invoke(location);
                if (query == null || localPlayer == null || weLoc == null) {
                    return false;
                }
                if (queryState != null && metroBuildFlagArray != null) {
                    Object state = queryState.invoke(query, weLoc, localPlayer, metroBuildFlagArray);
                    if (state != null) {
                        if (state == stateAllow) {
                            return true;
                        }
                        if (state == stateDeny) {
                            return false;
                        }
                    }
                }
                return (boolean) queryTestBuild.invoke(query, weLoc, localPlayer, emptyFlagArray);
            } catch (Throwable ex) {
                throw HandleSupport.rethrow(ex);
            }
        }

        @Override
        public boolean allowUse(Player player, Location location) {
            try {
                Object query = createQuery();
                Object localPlayer = wrapPlayer(player);
                Object weLoc = adaptLocation.invoke(location);
                if (query == null || localPlayer == null || weLoc == null) {
                    return true;
                }
                if (queryState != null && metroUseFlagArray != null) {
                    Object state = queryState.invoke(query, weLoc, localPlayer, metroUseFlagArray);
                    if (state != null) {
                        if (state == stateAllow) {
                            return true;
                        }
                        if (state == stateDeny) {
                            return false;
                        }
                    }
                }
                if (useFlagArray == null) {
                    return true;
                }
                return (boolean) queryTestBuild.invoke(query, weLoc, localPlayer, useFlagArray);
            } catch (Throwable ex) {
                throw HandleSupport.rethrow(ex);
            }
        }
    }
}
