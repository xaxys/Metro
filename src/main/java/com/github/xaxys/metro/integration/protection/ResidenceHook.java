package com.github.xaxys.metro.integration.protection;

import java.lang.invoke.MethodHandle;
import java.lang.invoke.MethodType;
import java.lang.reflect.Method;
import java.lang.reflect.Modifier;
import java.util.Objects;
import java.util.Optional;
import java.util.UUID;

import com.github.xaxys.metro.compat.reflect.MethodHandleCache;
import com.github.xaxys.metro.compat.reflect.Reflect;
import com.github.xaxys.metro.compat.reflect.ReflectException;
import com.github.xaxys.metro.compat.reflect.SelectionContext;
import com.github.xaxys.metro.compat.reflect.VersionRange;
import com.github.xaxys.metro.compat.reflect.VersionedDispatcher;
import com.github.xaxys.metro.config.IntegrationConfig;
import org.bukkit.Location;
import org.bukkit.World;
import org.bukkit.entity.Player;

/**
 * Residence protection hook (v4 and v5/v6) backed by {@link VersionedDispatcher} and cached
 * {@link MethodHandle}s. Zero compile-time Residence dependency and zero per-call reflection scans.
 */
public final class ResidenceHook implements ProtectionHook {

    public static final String PLUGIN_NAME = "Residence";
    public static final String ADMIN_MOVE_PERMISSION = "residence.admin.move";

    private static final String FLAG_BUILD = "build";
    private static final String FLAG_DESTROY = "destroy";
    private static final String FLAG_USE = "use";
    private static final String FLAG_MOVE = "move";
    private static final String FLAG_ADMIN = "admin";

    enum TriState {
        TRUE,
        FALSE,
        UNSET
    }

    static final class ClassNames {
        static final ClassNames DEFAULT = new ClassNames(
                "com.bekvon.bukkit.residence.Residence",
                "com.bekvon.bukkit.residence.protection.FlagPermissions",
                "com.bekvon.bukkit.residence.protection.FlagPermissions$FlagCombo",
                "com.bekvon.bukkit.residence.protection.ClaimedResidence",
                "com.bekvon.bukkit.residence.protection.ResidencePermissions",
                "com.bekvon.bukkit.residence.protection.ResidenceManager",
                "com.bekvon.bukkit.residence.protection.WorldFlagManager");

        final String residenceClass;
        final String flagPermissionsClass;
        final String flagComboClass;
        final String claimedResidenceClass;
        final String residencePermissionsClass;
        final String residenceManagerClass;
        final String worldFlagManagerClass;

        ClassNames(
                String residenceClass,
                String flagPermissionsClass,
                String flagComboClass,
                String claimedResidenceClass,
                String residencePermissionsClass,
                String residenceManagerClass,
                String worldFlagManagerClass) {
            this.residenceClass = residenceClass;
            this.flagPermissionsClass = flagPermissionsClass;
            this.flagComboClass = flagComboClass;
            this.claimedResidenceClass = claimedResidenceClass;
            this.residencePermissionsClass = residencePermissionsClass;
            this.residenceManagerClass = residenceManagerClass;
            this.worldFlagManagerClass = worldFlagManagerClass;
        }
    }

    interface Backend {
        String bindingId();

        void registerCustomFlag(String flagName);

        boolean isResAdminOn(Player player);

        Object residenceAt(Location location);

        boolean isOwner(Object residence, Player player);

        Object residencePermissions(Object residence);

        TriState residenceFlagState(Object residencePerms, Player player, String flagName);

        boolean residenceFlagDefault(Object residencePerms, Player player, String flagName, boolean defaultValue);

        Object worldPermissions(Location location, Player player);

        TriState worldFlagState(Object worldPerms, Player player, String worldName, String flagName);

        boolean worldFlagDefault(Object worldPerms, Player player, String worldName, String flagName, boolean defaultValue);
    }

    private final Backend backend;
    private final String useFlag;
    private final String buildFlag;
    private final String adminFlag;
    private final boolean fallbackNativeFlags;
    private final boolean allowResadminBypass;
    private final boolean delegateLineManagement;

    private ResidenceHook(Backend backend, IntegrationConfig config) {
        this.backend = Objects.requireNonNull(backend, "backend");
        IntegrationConfig.ResidenceConfig res = config.residence();
        this.useFlag = res.useFlag();
        this.buildFlag = res.buildFlag();
        this.adminFlag = res.adminFlag();
        this.fallbackNativeFlags = res.fallbackNativeFlags();
        this.allowResadminBypass = res.allowResadminBypass();
        this.delegateLineManagement = res.delegateLineManagement();
    }

    /**
     * Resolves the matching Residence v4 or v5/v6 backend using {@link VersionedDispatcher},
     * caches all {@link MethodHandle}s, and registers Metro's custom Residence flags.
     */
    public static ResidenceHook bind(SelectionContext selectionContext, IntegrationConfig config) {
        return bind(selectionContext, config, ClassNames.DEFAULT, new MethodHandleCache());
    }

    static ResidenceHook bind(
            SelectionContext selectionContext,
            IntegrationConfig config,
            ClassNames names,
            MethodHandleCache cache) {
        Objects.requireNonNull(selectionContext, "selectionContext");
        Objects.requireNonNull(config, "config");
        Objects.requireNonNull(names, "names");
        Objects.requireNonNull(cache, "cache");

        VersionedDispatcher<Backend> dispatcher = createDispatcher(names, cache);
        Optional<Backend> resolved = dispatcher.resolve(selectionContext);
        if (!resolved.isPresent()) {
            throw new ReflectException("integration.residence.unsupported", null);
        }
        Backend backend = resolved.get();
        ResidenceHook hook = new ResidenceHook(backend, config);
        hook.registerCustomFlags();
        return hook;
    }

    private void registerCustomFlags() {
        if (useFlag != null && !useFlag.isEmpty()) {
            backend.registerCustomFlag(useFlag);
        }
        if (buildFlag != null && !buildFlag.isEmpty()) {
            backend.registerCustomFlag(buildFlag);
        }
        if (adminFlag != null && !adminFlag.isEmpty()) {
            backend.registerCustomFlag(adminFlag);
        }
    }

    String bindingId() {
        return backend.bindingId();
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
        if (allowResadminBypass && backend.isResAdminOn(player)) {
            return true;
        }
        if (action == ProtectionAction.ENTER_REGION && player.hasPermission(ADMIN_MOVE_PERMISSION)) {
            return true;
        }
        Object residence = backend.residenceAt(location);
        if (residence != null) {
            return checkClaimedResidence(residence, player, action);
        }
        return checkWilderness(location, player, action);
    }

    @Override
    public boolean hasLineAdminDelegation(Player player, Location anchorLocation) {
        if (!delegateLineManagement || player == null || anchorLocation == null || anchorLocation.getWorld() == null) {
            return false;
        }
        Object residence = backend.residenceAt(anchorLocation);
        if (residence == null) {
            return false;
        }
        if (allowResadminBypass && backend.isResAdminOn(player)) {
            return true;
        }
        if (backend.isOwner(residence, player)) {
            return true;
        }
        Object perms = backend.residencePermissions(residence);
        if (perms == null) {
            return false;
        }
        if (adminFlag != null && !adminFlag.isEmpty()) {
            TriState custom = backend.residenceFlagState(perms, player, adminFlag);
            if (custom == TriState.TRUE) {
                return true;
            }
            if (custom == TriState.FALSE) {
                return false;
            }
        }
        return backend.residenceFlagDefault(perms, player, FLAG_ADMIN, false);
    }

    private boolean checkClaimedResidence(Object residence, Player player, ProtectionAction action) {
        if (backend.isOwner(residence, player)) {
            return true;
        }
        Object perms = backend.residencePermissions(residence);
        if (perms == null) {
            return !action.failClosedOnError();
        }
        switch (action) {
            case ENTER_REGION:
                return backend.residenceFlagDefault(perms, player, FLAG_MOVE, true);
            case CREATE:
                return checkClaimedBuild(perms, player, false);
            case DESTROY:
                return checkClaimedBuild(perms, player, true);
            case USE:
                return checkClaimedUse(perms, player);
            default:
                return false;
        }
    }

    private boolean checkClaimedBuild(Object perms, Player player, boolean destroy) {
        if (buildFlag != null && !buildFlag.isEmpty()) {
            TriState custom = backend.residenceFlagState(perms, player, buildFlag);
            if (custom == TriState.TRUE) {
                return true;
            }
            if (custom == TriState.FALSE) {
                return false;
            }
        }
        if (!fallbackNativeFlags) {
            return false;
        }
        if (destroy) {
            TriState destroyState = backend.residenceFlagState(perms, player, FLAG_DESTROY);
            if (destroyState == TriState.TRUE) {
                return true;
            }
            if (destroyState == TriState.FALSE) {
                return false;
            }
        }
        return backend.residenceFlagDefault(perms, player, FLAG_BUILD, false);
    }

    private boolean checkClaimedUse(Object perms, Player player) {
        if (useFlag != null && !useFlag.isEmpty()) {
            TriState custom = backend.residenceFlagState(perms, player, useFlag);
            if (custom == TriState.TRUE) {
                return true;
            }
            if (custom == TriState.FALSE) {
                return false;
            }
        }
        if (!fallbackNativeFlags) {
            return true;
        }
        return backend.residenceFlagDefault(perms, player, FLAG_USE, false);
    }

    private boolean checkWilderness(Location location, Player player, ProtectionAction action) {
        Object worldPerms = backend.worldPermissions(location, player);
        if (worldPerms == null) {
            return true;
        }
        World world = location.getWorld();
        String worldName = world == null ? "" : world.getName();
        switch (action) {
            case ENTER_REGION:
                return backend.worldFlagDefault(worldPerms, player, worldName, FLAG_MOVE, true);
            case CREATE:
                return checkWildernessBuild(worldPerms, player, worldName, false);
            case DESTROY:
                return checkWildernessBuild(worldPerms, player, worldName, true);
            case USE:
                return checkWildernessUse(worldPerms, player, worldName);
            default:
                return false;
        }
    }

    private boolean checkWildernessBuild(Object worldPerms, Player player, String worldName, boolean destroy) {
        if (buildFlag != null && !buildFlag.isEmpty()) {
            TriState custom = backend.worldFlagState(worldPerms, player, worldName, buildFlag);
            if (custom == TriState.TRUE) {
                return true;
            }
            if (custom == TriState.FALSE) {
                return false;
            }
        }
        if (!fallbackNativeFlags) {
            return true;
        }
        if (destroy) {
            TriState destroyState = backend.worldFlagState(worldPerms, player, worldName, FLAG_DESTROY);
            if (destroyState == TriState.TRUE) {
                return true;
            }
            if (destroyState == TriState.FALSE) {
                return false;
            }
        }
        return backend.worldFlagDefault(worldPerms, player, worldName, FLAG_BUILD, true);
    }

    private boolean checkWildernessUse(Object worldPerms, Player player, String worldName) {
        if (useFlag != null && !useFlag.isEmpty()) {
            TriState custom = backend.worldFlagState(worldPerms, player, worldName, useFlag);
            if (custom == TriState.TRUE) {
                return true;
            }
            if (custom == TriState.FALSE) {
                return false;
            }
        }
        if (!fallbackNativeFlags) {
            return true;
        }
        return backend.worldFlagDefault(worldPerms, player, worldName, FLAG_USE, true);
    }

    private static VersionedDispatcher<Backend> createDispatcher(final ClassNames names, final MethodHandleCache cache) {
        return VersionedDispatcher.<Backend>builder("residence")
                .candidate("residence-v5+")
                .pluginVersion(PLUGIN_NAME, VersionRange.atLeast(5, 0))
                .probe(() -> hasInstanceApi(names))
                .factory(() -> ReflectiveBackend.create("residence-v5+", true, names, cache))
                .add()
                .candidate("residence-v4")
                .pluginVersion(PLUGIN_NAME, VersionRange.below(5, 0))
                .probe(() -> hasStaticApi(names))
                .factory(() -> ReflectiveBackend.create("residence-v4", false, names, cache))
                .add()
                .candidate("residence-v5-probe")
                .requirePlugin(PLUGIN_NAME)
                .probe(() -> hasInstanceApi(names))
                .factory(() -> ReflectiveBackend.create("residence-v5-probe", true, names, cache))
                .add()
                .candidate("residence-v4-probe")
                .requirePlugin(PLUGIN_NAME)
                .probe(() -> hasStaticApi(names))
                .factory(() -> ReflectiveBackend.create("residence-v4-probe", false, names, cache))
                .add()
                .build();
    }

    private static boolean hasInstanceApi(ClassNames names) {
        Optional<Class<?>> resClass = Reflect.findClass(names.residenceClass);
        return resClass.isPresent()
                && Reflect.findMethod(resClass.get(), "getInstance").isPresent()
                && Reflect.findMethod(resClass.get(), "getResidenceManager").isPresent();
    }

    private static boolean hasStaticApi(ClassNames names) {
        Optional<Class<?>> resClass = Reflect.findClass(names.residenceClass);
        if (!resClass.isPresent()) {
            return false;
        }
        Optional<Method> managerMethod = Reflect.findMethod(resClass.get(), "getResidenceManager");
        return managerMethod.isPresent() && Modifier.isStatic(managerMethod.get().getModifiers());
    }

    private static final class ReflectiveBackend implements Backend {

        private final String bindingId;
        private final boolean instanceMode;
        private final MethodHandle getInstance;
        private final MethodHandle getResidenceManager;
        private final MethodHandle getWorldFlags;
        private final MethodHandle isResAdminOn;
        private final MethodHandle addFlag;
        private final MethodHandle getByLoc;
        private final MethodHandle getPermissions;
        private final MethodHandle isOwnerPlayer;
        private final MethodHandle isOwnerName;
        private final MethodHandle getOwnerUuid;
        private final MethodHandle resPlayerHasCombo;
        private final Object comboOnlyTrue;
        private final Object comboOnlyFalse;
        private final MethodHandle resPlayerHasPlayerBool;
        private final MethodHandle resPlayerHasNameBool;
        private final MethodHandle worldGetPermsByName;
        private final MethodHandle worldGetPermsByPlayer;
        private final MethodHandle worldPlayerHasPlayer;
        private final MethodHandle worldPlayerHasName;
        private final MethodHandle worldHasFlag;

        private ReflectiveBackend(
                String bindingId,
                boolean instanceMode,
                MethodHandle getInstance,
                MethodHandle getResidenceManager,
                MethodHandle getWorldFlags,
                MethodHandle isResAdminOn,
                MethodHandle addFlag,
                MethodHandle getByLoc,
                MethodHandle getPermissions,
                MethodHandle isOwnerPlayer,
                MethodHandle isOwnerName,
                MethodHandle getOwnerUuid,
                MethodHandle resPlayerHasCombo,
                Object comboOnlyTrue,
                Object comboOnlyFalse,
                MethodHandle resPlayerHasPlayerBool,
                MethodHandle resPlayerHasNameBool,
                MethodHandle worldGetPermsByName,
                MethodHandle worldGetPermsByPlayer,
                MethodHandle worldPlayerHasPlayer,
                MethodHandle worldPlayerHasName,
                MethodHandle worldHasFlag) {
            this.bindingId = bindingId;
            this.instanceMode = instanceMode;
            this.getInstance = getInstance;
            this.getResidenceManager = getResidenceManager;
            this.getWorldFlags = getWorldFlags;
            this.isResAdminOn = isResAdminOn;
            this.addFlag = addFlag;
            this.getByLoc = getByLoc;
            this.getPermissions = getPermissions;
            this.isOwnerPlayer = isOwnerPlayer;
            this.isOwnerName = isOwnerName;
            this.getOwnerUuid = getOwnerUuid;
            this.resPlayerHasCombo = resPlayerHasCombo;
            this.comboOnlyTrue = comboOnlyTrue;
            this.comboOnlyFalse = comboOnlyFalse;
            this.resPlayerHasPlayerBool = resPlayerHasPlayerBool;
            this.resPlayerHasNameBool = resPlayerHasNameBool;
            this.worldGetPermsByName = worldGetPermsByName;
            this.worldGetPermsByPlayer = worldGetPermsByPlayer;
            this.worldPlayerHasPlayer = worldPlayerHasPlayer;
            this.worldPlayerHasName = worldPlayerHasName;
            this.worldHasFlag = worldHasFlag;
        }

        static ReflectiveBackend create(
                String bindingId,
                boolean instanceMode,
                ClassNames names,
                MethodHandleCache cache) {
            Class<?> resClass = Reflect.findClass(names.residenceClass).orElse(null);
            Class<?> flagPermsClass = Reflect.findClass(names.flagPermissionsClass).orElse(null);
            Class<?> claimedClass = Reflect.findClass(names.claimedResidenceClass).orElse(null);
            Class<?> resPermsClass = Reflect.findClass(names.residencePermissionsClass).orElse(null);
            Class<?> managerClass = Reflect.findClass(names.residenceManagerClass).orElse(null);
            Class<?> worldFlagsClass = Reflect.findClass(names.worldFlagManagerClass).orElse(null);
            if (resClass == null || flagPermsClass == null || claimedClass == null
                    || resPermsClass == null || managerClass == null) {
                return null;
            }

            MethodHandle getInstance = instanceMode
                    ? HandleSupport.unreflect(resClass, "getInstance").orElse(null)
                    : null;
            if (instanceMode && getInstance == null) {
                return null;
            }
            MethodHandle getResidenceManager = HandleSupport.unreflect(resClass, "getResidenceManager").orElse(null);
            MethodHandle getByLoc = HandleSupport.unreflect(managerClass, "getByLoc", Location.class).orElse(null);
            MethodHandle getPermissions = HandleSupport.unreflect(claimedClass, "getPermissions").orElse(null);
            if (getResidenceManager == null || getByLoc == null || getPermissions == null) {
                return null;
            }

            MethodHandle getWorldFlags = HandleSupport.unreflect(resClass, "getWorldFlags").orElse(null);
            MethodHandle isResAdminOn = HandleSupport.unreflect(resClass, "isResAdminOn", Player.class).orElse(null);
            MethodHandle addFlag = HandleSupport.staticExact(
                    cache, flagPermsClass, "addFlag", MethodType.methodType(void.class, String.class)).orElse(null);
            if (addFlag == null) {
                addFlag = HandleSupport.unreflect(flagPermsClass, "addFlag", String.class).orElse(null);
            }

            MethodHandle isOwnerPlayer = HandleSupport.unreflect(claimedClass, "isOwner", Player.class).orElse(null);
            MethodHandle isOwnerName = HandleSupport.unreflect(claimedClass, "isOwner", String.class).orElse(null);
            MethodHandle getOwnerUuid = HandleSupport.unreflect(resPermsClass, "getOwnerUUID").orElse(null);

            MethodHandle resPlayerHasCombo = null;
            Object comboOnlyTrue = null;
            Object comboOnlyFalse = null;
            Optional<Class<?>> comboClassOpt = Reflect.findClass(names.flagComboClass);
            if (comboClassOpt.isPresent()) {
                Class<?> comboClass = comboClassOpt.get();
                comboOnlyTrue = HandleSupport.enumConstant(comboClass, "OnlyTrue").orElse(null);
                comboOnlyFalse = HandleSupport.enumConstant(comboClass, "OnlyFalse").orElse(null);
                if (comboOnlyTrue != null && comboOnlyFalse != null) {
                    resPlayerHasCombo = HandleSupport.virtualExact(
                            cache,
                            resPermsClass,
                            "playerHas",
                            MethodType.methodType(boolean.class, Player.class, String.class, comboClass))
                            .orElse(null);
                    if (resPlayerHasCombo == null) {
                        resPlayerHasCombo = HandleSupport.unreflect(
                                resPermsClass, "playerHas", Player.class, String.class, comboClass)
                                .orElse(null);
                    }
                }
            }

            MethodHandle resPlayerHasPlayerBool = HandleSupport.virtualExact(
                    cache,
                    resPermsClass,
                    "playerHas",
                    MethodType.methodType(boolean.class, Player.class, String.class, boolean.class))
                    .orElse(null);
            if (resPlayerHasPlayerBool == null) {
                resPlayerHasPlayerBool = HandleSupport.unreflect(
                        resPermsClass, "playerHas", Player.class, String.class, boolean.class)
                        .orElse(null);
            }
            MethodHandle resPlayerHasNameBool = HandleSupport.virtualExact(
                    cache,
                    resPermsClass,
                    "playerHas",
                    MethodType.methodType(boolean.class, String.class, String.class, boolean.class))
                    .orElse(null);
            if (resPlayerHasNameBool == null) {
                resPlayerHasNameBool = HandleSupport.unreflect(
                        resPermsClass, "playerHas", String.class, String.class, boolean.class)
                        .orElse(null);
            }
            if (resPlayerHasCombo == null && resPlayerHasPlayerBool == null && resPlayerHasNameBool == null) {
                return null;
            }

            MethodHandle worldGetPermsByName = worldFlagsClass == null ? null
                    : HandleSupport.unreflect(worldFlagsClass, "getPerms", String.class).orElse(null);
            MethodHandle worldGetPermsByPlayer = worldFlagsClass == null ? null
                    : HandleSupport.unreflect(worldFlagsClass, "getPerms", Player.class).orElse(null);

            MethodHandle worldPlayerHasPlayer = HandleSupport.virtualExact(
                    cache,
                    flagPermsClass,
                    "playerHas",
                    MethodType.methodType(boolean.class, Player.class, String.class, String.class, boolean.class))
                    .orElse(null);
            if (worldPlayerHasPlayer == null) {
                worldPlayerHasPlayer = HandleSupport.unreflect(
                        flagPermsClass, "playerHas", Player.class, String.class, String.class, boolean.class)
                        .orElse(null);
            }
            MethodHandle worldPlayerHasName = HandleSupport.virtualExact(
                    cache,
                    flagPermsClass,
                    "playerHas",
                    MethodType.methodType(boolean.class, String.class, String.class, String.class, boolean.class))
                    .orElse(null);
            if (worldPlayerHasName == null) {
                worldPlayerHasName = HandleSupport.unreflect(
                        flagPermsClass, "playerHas", String.class, String.class, String.class, boolean.class)
                        .orElse(null);
            }
            MethodHandle worldHasFlag = HandleSupport.virtualExact(
                    cache,
                    flagPermsClass,
                    "has",
                    MethodType.methodType(boolean.class, String.class, boolean.class))
                    .orElse(null);
            if (worldHasFlag == null) {
                worldHasFlag = HandleSupport.unreflect(flagPermsClass, "has", String.class, boolean.class).orElse(null);
            }

            return new ReflectiveBackend(
                    bindingId,
                    instanceMode,
                    getInstance,
                    getResidenceManager,
                    getWorldFlags,
                    isResAdminOn,
                    addFlag,
                    getByLoc,
                    getPermissions,
                    isOwnerPlayer,
                    isOwnerName,
                    getOwnerUuid,
                    resPlayerHasCombo,
                    comboOnlyTrue,
                    comboOnlyFalse,
                    resPlayerHasPlayerBool,
                    resPlayerHasNameBool,
                    worldGetPermsByName,
                    worldGetPermsByPlayer,
                    worldPlayerHasPlayer,
                    worldPlayerHasName,
                    worldHasFlag);
        }

        private Object residenceInstance() {
            if (!instanceMode) {
                return null;
            }
            try {
                return getInstance.invoke();
            } catch (Throwable ex) {
                throw HandleSupport.rethrow(ex);
            }
        }

        @Override
        public String bindingId() {
            return bindingId;
        }

        @Override
        public void registerCustomFlag(String flagName) {
            if (addFlag == null) {
                return;
            }
            try {
                addFlag.invoke(flagName);
            } catch (Throwable ex) {
                throw HandleSupport.rethrow(ex);
            }
        }

        @Override
        public boolean isResAdminOn(Player player) {
            if (isResAdminOn == null) {
                return false;
            }
            try {
                if (isResAdminOn.type().parameterCount() == 2) {
                    Object instance = residenceInstance();
                    if (instance == null) {
                        return false;
                    }
                    return (boolean) isResAdminOn.invoke(instance, player);
                }
                return (boolean) isResAdminOn.invoke(player);
            } catch (Throwable ex) {
                throw HandleSupport.rethrow(ex);
            }
        }

        @Override
        public Object residenceAt(Location location) {
            try {
                Object manager;
                if (getResidenceManager.type().parameterCount() == 1) {
                    Object instance = residenceInstance();
                    if (instance == null) {
                        return null;
                    }
                    manager = getResidenceManager.invoke(instance);
                } else {
                    manager = getResidenceManager.invoke();
                }
                if (manager == null) {
                    return null;
                }
                return getByLoc.invoke(manager, location);
            } catch (Throwable ex) {
                throw HandleSupport.rethrow(ex);
            }
        }

        @Override
        public boolean isOwner(Object residence, Player player) {
            try {
                if (isOwnerPlayer != null) {
                    return (boolean) isOwnerPlayer.invoke(residence, player);
                }
                if (isOwnerName != null) {
                    return (boolean) isOwnerName.invoke(residence, player.getName());
                }
                if (getOwnerUuid != null) {
                    Object perms = residencePermissions(residence);
                    if (perms != null) {
                        Object ownerId = getOwnerUuid.invoke(perms);
                        if (ownerId instanceof UUID) {
                            return ownerId.equals(player.getUniqueId());
                        }
                    }
                }
                return false;
            } catch (Throwable ex) {
                throw HandleSupport.rethrow(ex);
            }
        }

        @Override
        public Object residencePermissions(Object residence) {
            try {
                return getPermissions.invoke(residence);
            } catch (Throwable ex) {
                throw HandleSupport.rethrow(ex);
            }
        }

        @Override
        public TriState residenceFlagState(Object residencePerms, Player player, String flagName) {
            try {
                if (resPlayerHasCombo != null) {
                    if ((boolean) resPlayerHasCombo.invoke(residencePerms, player, flagName, comboOnlyTrue)) {
                        return TriState.TRUE;
                    }
                    if ((boolean) resPlayerHasCombo.invoke(residencePerms, player, flagName, comboOnlyFalse)) {
                        return TriState.FALSE;
                    }
                    return TriState.UNSET;
                }
                boolean withFalse = residenceFlagDefault(residencePerms, player, flagName, false);
                if (withFalse) {
                    return TriState.TRUE;
                }
                boolean withTrue = residenceFlagDefault(residencePerms, player, flagName, true);
                if (!withTrue) {
                    return TriState.FALSE;
                }
                return TriState.UNSET;
            } catch (Throwable ex) {
                throw HandleSupport.rethrow(ex);
            }
        }

        @Override
        public boolean residenceFlagDefault(Object residencePerms, Player player, String flagName, boolean defaultValue) {
            try {
                if (resPlayerHasPlayerBool != null) {
                    return (boolean) resPlayerHasPlayerBool.invoke(residencePerms, player, flagName, defaultValue);
                }
                if (resPlayerHasNameBool != null) {
                    return (boolean) resPlayerHasNameBool.invoke(residencePerms, player.getName(), flagName, defaultValue);
                }
                if (resPlayerHasCombo != null) {
                    if (defaultValue) {
                        return !(boolean) resPlayerHasCombo.invoke(residencePerms, player, flagName, comboOnlyFalse);
                    }
                    return (boolean) resPlayerHasCombo.invoke(residencePerms, player, flagName, comboOnlyTrue);
                }
                return defaultValue;
            } catch (Throwable ex) {
                throw HandleSupport.rethrow(ex);
            }
        }

        @Override
        public Object worldPermissions(Location location, Player player) {
            if (getWorldFlags == null) {
                return null;
            }
            try {
                Object worldFlags;
                if (getWorldFlags.type().parameterCount() == 1) {
                    Object instance = residenceInstance();
                    if (instance == null) {
                        return null;
                    }
                    worldFlags = getWorldFlags.invoke(instance);
                } else {
                    worldFlags = getWorldFlags.invoke();
                }
                if (worldFlags == null) {
                    return null;
                }
                World world = location.getWorld();
                if (worldGetPermsByName != null && world != null) {
                    return worldGetPermsByName.invoke(worldFlags, world.getName());
                }
                if (worldGetPermsByPlayer != null) {
                    return worldGetPermsByPlayer.invoke(worldFlags, player);
                }
                return null;
            } catch (Throwable ex) {
                throw HandleSupport.rethrow(ex);
            }
        }

        @Override
        public TriState worldFlagState(Object worldPerms, Player player, String worldName, String flagName) {
            boolean withFalse = worldFlagDefault(worldPerms, player, worldName, flagName, false);
            if (withFalse) {
                return TriState.TRUE;
            }
            boolean withTrue = worldFlagDefault(worldPerms, player, worldName, flagName, true);
            if (!withTrue) {
                return TriState.FALSE;
            }
            return TriState.UNSET;
        }

        @Override
        public boolean worldFlagDefault(
                Object worldPerms,
                Player player,
                String worldName,
                String flagName,
                boolean defaultValue) {
            try {
                if (worldPlayerHasPlayer != null) {
                    return (boolean) worldPlayerHasPlayer.invoke(worldPerms, player, worldName, flagName, defaultValue);
                }
                if (worldPlayerHasName != null) {
                    return (boolean) worldPlayerHasName.invoke(worldPerms, player.getName(), worldName, flagName, defaultValue);
                }
                if (worldHasFlag != null) {
                    return (boolean) worldHasFlag.invoke(worldPerms, flagName, defaultValue);
                }
                return defaultValue;
            } catch (Throwable ex) {
                throw HandleSupport.rethrow(ex);
            }
        }
    }
}
