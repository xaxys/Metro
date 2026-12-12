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

/**
 * PlotSquared v6/v7 protection hook backed by cached {@link MethodHandle}s.
 */
public final class PlotSquaredHook implements ProtectionHook {

    public static final String PLUGIN_NAME = "PlotSquared";

    private static final String PERM_ADMIN = "plots.admin";
    private static final String PERM_BUILD_ROAD = "plots.admin.build.road";
    private static final String PERM_BUILD_UNOWNED = "plots.admin.build.unowned";
    private static final String PERM_BUILD_OTHER = "plots.admin.build.other";
    private static final String PERM_INTERACT_OTHER = "plots.admin.interact.other";
    private static final String PERM_ENTRY_DENIED = "plots.admin.entry.denied";

    static final class ClassNames {
        static final ClassNames DEFAULT = new ClassNames(
                "com.plotsquared.bukkit.util.BukkitUtil",
                "com.plotsquared.core.location.Location",
                "com.plotsquared.core.plot.Plot");

        final String bukkitUtilClass;
        final String plotLocationClass;
        final String plotClass;

        ClassNames(String bukkitUtilClass, String plotLocationClass, String plotClass) {
            this.bukkitUtilClass = bukkitUtilClass;
            this.plotLocationClass = plotLocationClass;
            this.plotClass = plotClass;
        }
    }

    private final MethodHandle adaptLocation;
    private final MethodHandle isPlotArea;
    private final MethodHandle getPlotAbs;
    private final MethodHandle hasOwner;
    private final MethodHandle isAdded;
    private final MethodHandle isDenied;

    private PlotSquaredHook(
            MethodHandle adaptLocation,
            MethodHandle isPlotArea,
            MethodHandle getPlotAbs,
            MethodHandle hasOwner,
            MethodHandle isAdded,
            MethodHandle isDenied) {
        this.adaptLocation = adaptLocation;
        this.isPlotArea = isPlotArea;
        this.getPlotAbs = getPlotAbs;
        this.hasOwner = hasOwner;
        this.isAdded = isAdded;
        this.isDenied = isDenied;
    }

    public static PlotSquaredHook bind(SelectionContext selectionContext) {
        return bind(selectionContext, ClassNames.DEFAULT, new MethodHandleCache());
    }

    static PlotSquaredHook bind(SelectionContext selectionContext, ClassNames names, MethodHandleCache cache) {
        Objects.requireNonNull(selectionContext, "selectionContext");
        Objects.requireNonNull(names, "names");
        Objects.requireNonNull(cache, "cache");

        VersionedDispatcher<PlotSquaredHook> dispatcher = VersionedDispatcher.<PlotSquaredHook>builder("plotsquared")
                .candidate("plotsquared-v6+")
                .requirePlugin(PLUGIN_NAME)
                .requireClass(names.bukkitUtilClass)
                .requireClass(names.plotLocationClass)
                .requireClass(names.plotClass)
                .factory(() -> createHook(names, cache))
                .add()
                .build();

        return dispatcher.resolve(selectionContext)
                .orElseThrow(() -> new ReflectException("integration.plotsquared.unsupported", null));
    }

    private static PlotSquaredHook createHook(ClassNames names, MethodHandleCache cache) {
        Class<?> utilClass = Reflect.findClass(names.bukkitUtilClass).orElse(null);
        Class<?> psLocClass = Reflect.findClass(names.plotLocationClass).orElse(null);
        Class<?> plotClass = Reflect.findClass(names.plotClass).orElse(null);
        if (utilClass == null || psLocClass == null || plotClass == null) {
            return null;
        }

        MethodHandle adaptLocation = HandleSupport.unreflect(utilClass, "adapt", Location.class).orElse(null);
        MethodHandle isPlotArea = HandleSupport.virtualExact(
                cache, psLocClass, "isPlotArea", MethodType.methodType(boolean.class)).orElse(null);
        if (isPlotArea == null) {
            isPlotArea = HandleSupport.unreflect(psLocClass, "isPlotArea").orElse(null);
        }
        MethodHandle getPlotAbs = HandleSupport.unreflect(psLocClass, "getPlotAbs").orElse(null);
        MethodHandle hasOwner = HandleSupport.virtualExact(
                cache, plotClass, "hasOwner", MethodType.methodType(boolean.class)).orElse(null);
        if (hasOwner == null) {
            hasOwner = HandleSupport.unreflect(plotClass, "hasOwner").orElse(null);
        }
        MethodHandle isAdded = HandleSupport.virtualExact(
                cache, plotClass, "isAdded", MethodType.methodType(boolean.class, UUID.class)).orElse(null);
        if (isAdded == null) {
            isAdded = HandleSupport.unreflect(plotClass, "isAdded", UUID.class).orElse(null);
        }
        MethodHandle isDenied = HandleSupport.virtualExact(
                cache, plotClass, "isDenied", MethodType.methodType(boolean.class, UUID.class)).orElse(null);
        if (isDenied == null) {
            isDenied = HandleSupport.unreflect(plotClass, "isDenied", UUID.class).orElse(null);
        }

        if (adaptLocation == null || isPlotArea == null || getPlotAbs == null
                || hasOwner == null || isAdded == null) {
            return null;
        }
        return new PlotSquaredHook(adaptLocation, isPlotArea, getPlotAbs, hasOwner, isAdded, isDenied);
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
        try {
            Object psLoc = adaptLocation.invoke(location);
            if (psLoc == null) {
                return true;
            }
            if (!(boolean) isPlotArea.invoke(psLoc)) {
                return true;
            }
            Object plot = getPlotAbs.invoke(psLoc);
            if (plot == null) {
                if (action == ProtectionAction.CREATE || action == ProtectionAction.DESTROY) {
                    return player.hasPermission(PERM_BUILD_ROAD) || player.hasPermission(PERM_ADMIN);
                }
                return true;
            }
            if (!(boolean) hasOwner.invoke(plot)) {
                if (action == ProtectionAction.CREATE || action == ProtectionAction.DESTROY) {
                    return player.hasPermission(PERM_BUILD_UNOWNED) || player.hasPermission(PERM_ADMIN);
                }
                return true;
            }
            UUID uuid = player.getUniqueId();
            boolean denied = isDenied != null && (boolean) isDenied.invoke(plot, uuid);
            if (denied) {
                switch (action) {
                    case ENTER_REGION:
                        return player.hasPermission(PERM_ENTRY_DENIED) || player.hasPermission(PERM_ADMIN);
                    case USE:
                        return player.hasPermission(PERM_INTERACT_OTHER) || player.hasPermission(PERM_ADMIN);
                    case CREATE:
                    case DESTROY:
                        return player.hasPermission(PERM_BUILD_OTHER) || player.hasPermission(PERM_ADMIN);
                    default:
                        return false;
                }
            }
            if (action == ProtectionAction.CREATE || action == ProtectionAction.DESTROY) {
                return (boolean) isAdded.invoke(plot, uuid)
                        || player.hasPermission(PERM_BUILD_OTHER)
                        || player.hasPermission(PERM_ADMIN);
            }
            return true;
        } catch (Throwable ex) {
            throw HandleSupport.rethrow(ex);
        }
    }
}
