package com.github.xaxys.metro.integration.protection;

import java.lang.invoke.MethodHandle;
import java.lang.invoke.MethodType;
import java.util.Objects;

import com.github.xaxys.metro.compat.BlockCompat;
import com.github.xaxys.metro.compat.reflect.MethodHandleCache;
import com.github.xaxys.metro.compat.reflect.Reflect;
import com.github.xaxys.metro.compat.reflect.ReflectException;
import com.github.xaxys.metro.compat.reflect.SelectionContext;
import com.github.xaxys.metro.compat.reflect.VersionedDispatcher;
import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.block.Block;
import org.bukkit.entity.Player;

/**
 * Towny protection hook backed by cached {@link MethodHandle}s for
 * {@code PlayerCacheUtil.getCachePermission(Player, Location, Material, TownyPermission.ActionType)}.
 */
public final class TownyHook implements ProtectionHook {

    public static final String PLUGIN_NAME = "Towny";

    static final class ClassNames {
        static final ClassNames DEFAULT = new ClassNames(
                "com.palmergames.bukkit.towny.utils.PlayerCacheUtil",
                "com.palmergames.bukkit.towny.object.TownyPermission$ActionType");

        final String playerCacheUtilClass;
        final String actionTypeClass;

        ClassNames(String playerCacheUtilClass, String actionTypeClass) {
            this.playerCacheUtilClass = playerCacheUtilClass;
            this.actionTypeClass = actionTypeClass;
        }
    }

    private final MethodHandle getCachePermission;
    private final Object actionBuild;
    private final Object actionDestroy;
    private final Object actionSwitch;

    private TownyHook(
            MethodHandle getCachePermission,
            Object actionBuild,
            Object actionDestroy,
            Object actionSwitch) {
        this.getCachePermission = getCachePermission;
        this.actionBuild = actionBuild;
        this.actionDestroy = actionDestroy;
        this.actionSwitch = actionSwitch;
    }

    public static TownyHook bind(SelectionContext selectionContext) {
        return bind(selectionContext, ClassNames.DEFAULT, new MethodHandleCache());
    }

    static TownyHook bind(SelectionContext selectionContext, ClassNames names, MethodHandleCache cache) {
        Objects.requireNonNull(selectionContext, "selectionContext");
        Objects.requireNonNull(names, "names");
        Objects.requireNonNull(cache, "cache");

        VersionedDispatcher<TownyHook> dispatcher = VersionedDispatcher.<TownyHook>builder("towny")
                .candidate("towny-cache-util")
                .requirePlugin(PLUGIN_NAME)
                .requireClass(names.playerCacheUtilClass)
                .requireClass(names.actionTypeClass)
                .factory(() -> createHook(names, cache))
                .add()
                .build();

        return dispatcher.resolve(selectionContext)
                .orElseThrow(() -> new ReflectException("integration.towny.unsupported", null));
    }

    private static TownyHook createHook(ClassNames names, MethodHandleCache cache) {
        Class<?> utilClass = Reflect.findClass(names.playerCacheUtilClass).orElse(null);
        Class<?> actionTypeClass = Reflect.findClass(names.actionTypeClass).orElse(null);
        if (utilClass == null || actionTypeClass == null) {
            return null;
        }
        MethodHandle handle = HandleSupport.staticExact(
                cache,
                utilClass,
                "getCachePermission",
                MethodType.methodType(boolean.class, Player.class, Location.class, Material.class, actionTypeClass))
                .orElse(null);
        if (handle == null) {
            handle = HandleSupport.unreflect(
                    utilClass, "getCachePermission", Player.class, Location.class, Material.class, actionTypeClass)
                    .orElse(null);
        }
        Object build = HandleSupport.enumConstant(actionTypeClass, "BUILD").orElse(null);
        Object destroy = HandleSupport.enumConstant(actionTypeClass, "DESTROY").orElse(null);
        Object sw = HandleSupport.enumConstant(actionTypeClass, "SWITCH").orElse(null);
        if (handle == null || build == null || destroy == null || sw == null) {
            return null;
        }
        return new TownyHook(handle, build, destroy, sw);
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
        if (action == ProtectionAction.ENTER_REGION) {
            return true;
        }
        Object townyAction;
        switch (action) {
            case CREATE:
                townyAction = actionBuild;
                break;
            case DESTROY:
                townyAction = actionDestroy;
                break;
            case USE:
                townyAction = actionSwitch;
                break;
            default:
                return false;
        }
        Block block = location.getBlock();
        Material material = block != null ? block.getType() : BlockCompat.defaultRailMaterial();
        try {
            return (boolean) getCachePermission.invoke(player, location, material, townyAction);
        } catch (Throwable ex) {
            throw HandleSupport.rethrow(ex);
        }
    }
}
