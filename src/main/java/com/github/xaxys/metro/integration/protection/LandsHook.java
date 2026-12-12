package com.github.xaxys.metro.integration.protection;

import java.lang.invoke.MethodHandle;
import java.lang.invoke.MethodType;
import java.util.Objects;
import java.util.UUID;

import com.github.xaxys.metro.compat.reflect.MethodHandleCache;
import com.github.xaxys.metro.compat.reflect.Reflect;
import com.github.xaxys.metro.compat.reflect.ReflectException;
import com.github.xaxys.metro.compat.reflect.SelectionContext;
import com.github.xaxys.metro.compat.reflect.VersionedDispatcher;
import org.bukkit.Location;
import org.bukkit.entity.Player;
import org.bukkit.plugin.Plugin;

/**
 * Lands protection hook registering custom {@code RoleFlag}s ({@code metro_use}, {@code metro_build})
 * during {@code onLoad()} and evaluating {@code Area#hasRoleFlag} via cached {@link MethodHandle}s.
 */
public final class LandsHook implements ProtectionHook {

    public static final String PLUGIN_NAME = "Lands";
    public static final String FLAG_METRO_USE = "metro_use";
    public static final String FLAG_METRO_BUILD = "metro_build";

    static final class ClassNames {
        static final ClassNames DEFAULT = new ClassNames(
                "me.angeschossen.lands.api.LandsIntegration",
                "me.angeschossen.lands.api.land.Area",
                "me.angeschossen.lands.api.flags.type.RoleFlag",
                "me.angeschossen.lands.api.flags.enums.FlagTarget",
                "me.angeschossen.lands.api.flags.enums.RoleFlagCategory",
                "me.angeschossen.lands.api.flags.type.Flags");

        final String integrationClass;
        final String areaClass;
        final String roleFlagClass;
        final String flagTargetClass;
        final String roleFlagCategoryClass;
        final String flagsClass;

        ClassNames(
                String integrationClass,
                String areaClass,
                String roleFlagClass,
                String flagTargetClass,
                String roleFlagCategoryClass,
                String flagsClass) {
            this.integrationClass = integrationClass;
            this.areaClass = areaClass;
            this.roleFlagClass = roleFlagClass;
            this.flagTargetClass = flagTargetClass;
            this.roleFlagCategoryClass = roleFlagCategoryClass;
            this.flagsClass = flagsClass;
        }
    }

    /**
     * Lands integration handle and custom {@code RoleFlag}s registered during {@code onLoad()}.
     */
    public static final class RegisteredFlags {
        public static final RegisteredFlags EMPTY = new RegisteredFlags(null, null, null);

        private final Object api;
        private final Object metroUseFlag;
        private final Object metroBuildFlag;

        RegisteredFlags(Object api, Object metroUseFlag, Object metroBuildFlag) {
            this.api = api;
            this.metroUseFlag = metroUseFlag;
            this.metroBuildFlag = metroBuildFlag;
        }

        public boolean hasAny() {
            return metroUseFlag != null || metroBuildFlag != null;
        }

        public Object api() {
            return api;
        }

        public Object metroUseFlag() {
            return metroUseFlag;
        }

        public Object metroBuildFlag() {
            return metroBuildFlag;
        }
    }

    private final Object api;
    private final MethodHandle getArea;
    private final MethodHandle hasRoleFlagUuid;
    private final MethodHandle hasRoleFlagPlayer;
    private final Object createFlag;
    private final Object destroyFlag;
    private final Object useFlag;
    private final Object enterFlag;

    private LandsHook(
            Object api,
            MethodHandle getArea,
            MethodHandle hasRoleFlagUuid,
            MethodHandle hasRoleFlagPlayer,
            Object createFlag,
            Object destroyFlag,
            Object useFlag,
            Object enterFlag) {
        this.api = api;
        this.getArea = getArea;
        this.hasRoleFlagUuid = hasRoleFlagUuid;
        this.hasRoleFlagPlayer = hasRoleFlagPlayer;
        this.createFlag = createFlag;
        this.destroyFlag = destroyFlag;
        this.useFlag = useFlag;
        this.enterFlag = enterFlag;
    }

    /**
     * Registers Lands custom {@code RoleFlag}s during {@code JavaPlugin#onLoad()}.
     * Never throws when Lands is absent.
     */
    public static RegisteredFlags registerFlagsOnLoad(Plugin plugin) {
        return registerFlagsOnLoad(plugin, ClassNames.DEFAULT, new MethodHandleCache());
    }

    static RegisteredFlags registerFlagsOnLoad(Plugin plugin, ClassNames names, MethodHandleCache cache) {
        if (plugin == null) {
            return RegisteredFlags.EMPTY;
        }
        Class<?> integrationClass = Reflect.findClass(names.integrationClass).orElse(null);
        Class<?> roleFlagClass = Reflect.findClass(names.roleFlagClass).orElse(null);
        Class<?> targetClass = Reflect.findClass(names.flagTargetClass).orElse(null);
        Class<?> categoryClass = Reflect.findClass(names.roleFlagCategoryClass).orElse(null);
        if (integrationClass == null || roleFlagClass == null || targetClass == null || categoryClass == null) {
            return RegisteredFlags.EMPTY;
        }

        MethodHandle ofPlugin = HandleSupport.unreflect(integrationClass, "of", Plugin.class).orElse(null);
        MethodHandle roleFlagOf = HandleSupport.staticExact(
                cache,
                roleFlagClass,
                "of",
                MethodType.methodType(roleFlagClass, integrationClass, targetClass, categoryClass, String.class))
                .orElse(null);
        if (roleFlagOf == null) {
            roleFlagOf = HandleSupport.unreflect(
                    roleFlagClass, "of", integrationClass, targetClass, categoryClass, String.class).orElse(null);
        }
        Object playerTarget = HandleSupport.enumConstant(targetClass, "PLAYER").orElse(null);
        Object actionCategory = HandleSupport.enumConstant(categoryClass, "ACTION").orElse(null);
        if (ofPlugin == null || roleFlagOf == null || playerTarget == null || actionCategory == null) {
            return RegisteredFlags.EMPTY;
        }

        try {
            Object api = ofPlugin.invoke(plugin);
            if (api == null) {
                return RegisteredFlags.EMPTY;
            }
            Object useFlag = safeRegisterRoleFlag(roleFlagOf, api, playerTarget, actionCategory, FLAG_METRO_USE);
            Object buildFlag = safeRegisterRoleFlag(roleFlagOf, api, playerTarget, actionCategory, FLAG_METRO_BUILD);
            return new RegisteredFlags(api, useFlag, buildFlag);
        } catch (Throwable error) {
            return RegisteredFlags.EMPTY;
        }
    }

    private static Object safeRegisterRoleFlag(
            MethodHandle roleFlagOf,
            Object api,
            Object target,
            Object category,
            String name) {
        try {
            return roleFlagOf.invoke(api, target, category, name);
        } catch (Throwable ignored) {
            return null;
        }
    }

    public static LandsHook bind(Plugin plugin, SelectionContext selectionContext, RegisteredFlags registeredFlags) {
        return bind(plugin, selectionContext, registeredFlags, ClassNames.DEFAULT, new MethodHandleCache());
    }

    static LandsHook bind(
            Plugin plugin,
            SelectionContext selectionContext,
            RegisteredFlags registeredFlags,
            ClassNames names,
            MethodHandleCache cache) {
        Objects.requireNonNull(plugin, "plugin");
        Objects.requireNonNull(selectionContext, "selectionContext");
        final RegisteredFlags flags = registeredFlags == null ? RegisteredFlags.EMPTY : registeredFlags;

        VersionedDispatcher<LandsHook> dispatcher = VersionedDispatcher.<LandsHook>builder("lands")
                .candidate("lands-api")
                .requirePlugin(PLUGIN_NAME)
                .requireClass(names.integrationClass)
                .requireClass(names.areaClass)
                .requireClass(names.roleFlagClass)
                .factory(() -> createHook(plugin, flags, names, cache))
                .add()
                .build();

        return dispatcher.resolve(selectionContext)
                .orElseThrow(() -> new ReflectException("integration.lands.unsupported", null));
    }

    private static LandsHook createHook(
            Plugin plugin,
            RegisteredFlags registeredFlags,
            ClassNames names,
            MethodHandleCache cache) {
        Class<?> integrationClass = Reflect.findClass(names.integrationClass).orElse(null);
        Class<?> areaClass = Reflect.findClass(names.areaClass).orElse(null);
        Class<?> roleFlagClass = Reflect.findClass(names.roleFlagClass).orElse(null);
        Class<?> flagsClass = Reflect.findClass(names.flagsClass).orElse(null);
        if (integrationClass == null || areaClass == null || roleFlagClass == null) {
            return null;
        }

        Object api = registeredFlags.api();
        if (api == null) {
            MethodHandle ofPlugin = HandleSupport.unreflect(integrationClass, "of", Plugin.class).orElse(null);
            if (ofPlugin == null) {
                return null;
            }
            try {
                api = ofPlugin.invoke(plugin);
            } catch (Throwable ex) {
                throw HandleSupport.rethrow(ex);
            }
        }
        if (api == null) {
            return null;
        }

        MethodHandle getArea = HandleSupport.unreflect(integrationClass, "getArea", Location.class).orElse(null);
        if (getArea == null) {
            getArea = HandleSupport.unreflect(integrationClass, "getAreaByLoc", Location.class).orElse(null);
        }
        MethodHandle hasRoleFlagUuid = HandleSupport.virtualExact(
                cache, areaClass, "hasRoleFlag", MethodType.methodType(boolean.class, UUID.class, roleFlagClass))
                .orElse(null);
        if (hasRoleFlagUuid == null) {
            hasRoleFlagUuid = HandleSupport.unreflect(areaClass, "hasRoleFlag", UUID.class, roleFlagClass).orElse(null);
        }
        MethodHandle hasRoleFlagPlayer = HandleSupport.virtualExact(
                cache, areaClass, "hasRoleFlag", MethodType.methodType(boolean.class, Player.class, roleFlagClass))
                .orElse(null);
        if (hasRoleFlagPlayer == null) {
            hasRoleFlagPlayer = HandleSupport.unreflect(areaClass, "hasRoleFlag", Player.class, roleFlagClass).orElse(null);
        }
        if (getArea == null || (hasRoleFlagUuid == null && hasRoleFlagPlayer == null)) {
            return null;
        }

        Object nativePlace = flagsClass == null ? null : HandleSupport.staticFieldValue(flagsClass, "BLOCK_PLACE").orElse(null);
        Object nativeBreak = flagsClass == null ? null : HandleSupport.staticFieldValue(flagsClass, "BLOCK_BREAK").orElse(null);
        Object nativeUse = flagsClass == null ? null : HandleSupport.staticFieldValue(flagsClass, "INTERACT_GENERAL").orElse(null);
        Object nativeEnter = flagsClass == null ? null : HandleSupport.staticFieldValue(flagsClass, "LAND_ENTER").orElse(null);

        Object createFlag = registeredFlags.metroBuildFlag() != null ? registeredFlags.metroBuildFlag() : nativePlace;
        Object destroyFlag = registeredFlags.metroBuildFlag() != null ? registeredFlags.metroBuildFlag() : nativeBreak;
        Object useFlag = registeredFlags.metroUseFlag() != null ? registeredFlags.metroUseFlag() : nativeUse;
        if (createFlag == null && destroyFlag == null && useFlag == null) {
            return null;
        }

        return new LandsHook(api, getArea, hasRoleFlagUuid, hasRoleFlagPlayer, createFlag, destroyFlag, useFlag, nativeEnter);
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
        Object flag;
        switch (action) {
            case CREATE:
                flag = createFlag;
                break;
            case DESTROY:
                flag = destroyFlag;
                break;
            case USE:
                flag = useFlag;
                break;
            case ENTER_REGION:
                flag = enterFlag;
                break;
            default:
                return false;
        }
        if (flag == null) {
            return true;
        }
        try {
            Object area = getArea.invoke(api, location);
            if (area == null) {
                return true;
            }
            if (hasRoleFlagUuid != null) {
                return (boolean) hasRoleFlagUuid.invoke(area, player.getUniqueId(), flag);
            }
            return (boolean) hasRoleFlagPlayer.invoke(area, player, flag);
        } catch (Throwable ex) {
            throw HandleSupport.rethrow(ex);
        }
    }
}
