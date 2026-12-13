package com.github.xaxys.metro.integration.protection;

import java.lang.invoke.MethodHandle;
import java.lang.invoke.MethodType;
import java.util.Objects;
import java.util.Optional;
import java.util.function.Supplier;

import com.github.xaxys.metro.compat.BlockCompat;
import com.github.xaxys.metro.compat.reflect.MethodHandleCache;
import com.github.xaxys.metro.compat.reflect.Reflect;
import com.github.xaxys.metro.compat.reflect.ReflectException;
import com.github.xaxys.metro.compat.reflect.SelectionContext;
import com.github.xaxys.metro.compat.reflect.VersionRange;
import com.github.xaxys.metro.compat.reflect.VersionedDispatcher;
import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.block.Block;
import org.bukkit.entity.Player;
import org.bukkit.event.Event;

/**
 * GriefPrevention protection hook version-mapped via {@link VersionedDispatcher}:
 * <ul>
 *     <li>{@code >= 16.18}: {@code Claim#checkPermission(Player, ClaimPermission, Event)} returning
 *     {@code Supplier<String>} ({@code null} means allowed).</li>
 *     <li>{@code < 16.18}: {@code Claim#allowBuild(Player, Material)} and
 *     {@code Claim#allowAccess(Player)} returning {@code String} ({@code null} means allowed).</li>
 * </ul>
 * All field and method handles are resolved once at bind time.
 */
public final class GriefPreventionHook implements ProtectionHook {

    public static final String PLUGIN_NAME = "GriefPrevention";

    static final class ClassNames {
        static final ClassNames DEFAULT = new ClassNames(
                "me.ryanhamshire.GriefPrevention.GriefPrevention",
                "me.ryanhamshire.GriefPrevention.DataStore",
                "me.ryanhamshire.GriefPrevention.Claim",
                "me.ryanhamshire.GriefPrevention.ClaimPermission");

        final String pluginClass;
        final String dataStoreClass;
        final String claimClass;
        final String claimPermissionClass;

        ClassNames(String pluginClass, String dataStoreClass, String claimClass, String claimPermissionClass) {
            this.pluginClass = pluginClass;
            this.dataStoreClass = dataStoreClass;
            this.claimClass = claimClass;
            this.claimPermissionClass = claimPermissionClass;
        }
    }

    interface Backend {
        String bindingId();

        Object claimAt(Location location);

        boolean allowBuild(Object claim, Player player, Material material);

        boolean allowAccess(Object claim, Player player);
    }

    private final Backend backend;

    private GriefPreventionHook(Backend backend) {
        this.backend = Objects.requireNonNull(backend, "backend");
    }

    public static GriefPreventionHook bind(SelectionContext selectionContext) {
        return bind(selectionContext, ClassNames.DEFAULT, new MethodHandleCache());
    }

    static GriefPreventionHook bind(SelectionContext selectionContext, ClassNames names, MethodHandleCache cache) {
        Objects.requireNonNull(selectionContext, "selectionContext");
        Objects.requireNonNull(names, "names");
        Objects.requireNonNull(cache, "cache");

        VersionedDispatcher<Backend> dispatcher = VersionedDispatcher.<Backend>builder("griefprevention")
                .candidate("gp-16.18+")
                .pluginVersion(PLUGIN_NAME, VersionRange.atLeast(16, 18))
                .probe(() -> hasModernCheckPermission(names))
                .factory(() -> ModernBackend.create("gp-16.18+", names, cache))
                .add()
                .candidate("gp-legacy")
                .pluginVersion(PLUGIN_NAME, VersionRange.below(16, 18))
                .probe(() -> hasLegacyAllowMethods(names))
                .factory(() -> LegacyBackend.create("gp-legacy", names, cache))
                .add()
                .candidate("gp-modern-probe")
                .requirePlugin(PLUGIN_NAME)
                .probe(() -> hasModernCheckPermission(names))
                .factory(() -> ModernBackend.create("gp-modern-probe", names, cache))
                .add()
                .candidate("gp-legacy-probe")
                .requirePlugin(PLUGIN_NAME)
                .probe(() -> hasLegacyAllowMethods(names))
                .factory(() -> LegacyBackend.create("gp-legacy-probe", names, cache))
                .add()
                .build();

        Backend backend = dispatcher.resolve(selectionContext)
                .orElseThrow(() -> new ReflectException("integration.griefprevention.unsupported", null));
        return new GriefPreventionHook(backend);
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
        if (action == ProtectionAction.ENTER_REGION) {
            return true;
        }
        Object claim = backend.claimAt(location);
        if (claim == null) {
            return true;
        }
        if (action == ProtectionAction.USE) {
            return backend.allowAccess(claim, player);
        }
        Block block = location.getBlock();
        Material material = block != null ? block.getType() : BlockCompat.defaultRailMaterial();
        return backend.allowBuild(claim, player, material);
    }

    private static boolean hasModernCheckPermission(ClassNames names) {
        Optional<Class<?>> claimClass = Reflect.findClass(names.claimClass);
        Optional<Class<?>> permClass = Reflect.findClass(names.claimPermissionClass);
        return claimClass.isPresent()
                && permClass.isPresent()
                && Reflect.findMethod(claimClass.get(), "checkPermission", Player.class, permClass.get(), Event.class)
                .isPresent();
    }

    private static boolean hasLegacyAllowMethods(ClassNames names) {
        Optional<Class<?>> claimClass = Reflect.findClass(names.claimClass);
        return claimClass.isPresent()
                && Reflect.findMethod(claimClass.get(), "allowBuild", Player.class, Material.class).isPresent()
                && Reflect.findMethod(claimClass.get(), "allowAccess", Player.class).isPresent();
    }

    private abstract static class BaseClaimLookup implements Backend {
        private final String bindingId;
        private final MethodHandle instanceGetter;
        private final MethodHandle dataStoreGetter;
        private final MethodHandle getClaimAt;

        BaseClaimLookup(
                String bindingId,
                MethodHandle instanceGetter,
                MethodHandle dataStoreGetter,
                MethodHandle getClaimAt) {
            this.bindingId = bindingId;
            this.instanceGetter = instanceGetter;
            this.dataStoreGetter = dataStoreGetter;
            this.getClaimAt = getClaimAt;
        }

        @Override
        public final String bindingId() {
            return bindingId;
        }

        @Override
        public final Object claimAt(Location location) {
            try {
                Object plugin = instanceGetter.invoke();
                if (plugin == null) {
                    return null;
                }
                Object dataStore = dataStoreGetter.invoke(plugin);
                if (dataStore == null) {
                    return null;
                }
                return getClaimAt.invoke(dataStore, location, false, null);
            } catch (Throwable ex) {
                throw HandleSupport.rethrow(ex);
            }
        }
    }

    private static final class ModernBackend extends BaseClaimLookup {

        private final MethodHandle checkPermission;
        private final Object permBuild;
        private final Object permAccess;

        private ModernBackend(
                String bindingId,
                MethodHandle instanceGetter,
                MethodHandle dataStoreGetter,
                MethodHandle getClaimAt,
                MethodHandle checkPermission,
                Object permBuild,
                Object permAccess) {
            super(bindingId, instanceGetter, dataStoreGetter, getClaimAt);
            this.checkPermission = checkPermission;
            this.permBuild = permBuild;
            this.permAccess = permAccess;
        }

        static ModernBackend create(String bindingId, ClassNames names, MethodHandleCache cache) {
            Class<?> gpClass = Reflect.findClass(names.pluginClass).orElse(null);
            Class<?> dataStoreClass = Reflect.findClass(names.dataStoreClass).orElse(null);
            Class<?> claimClass = Reflect.findClass(names.claimClass).orElse(null);
            Class<?> permClass = Reflect.findClass(names.claimPermissionClass).orElse(null);
            if (gpClass == null || dataStoreClass == null || claimClass == null || permClass == null) {
                return null;
            }
            MethodHandle instanceGetter = HandleSupport.fieldGetter(gpClass, "instance").orElse(null);
            MethodHandle dataStoreGetter = HandleSupport.fieldGetter(gpClass, "dataStore").orElse(null);
            MethodHandle getClaimAt = HandleSupport.unreflect(
                    dataStoreClass, "getClaimAt", Location.class, boolean.class, claimClass).orElse(null);
            MethodHandle checkPermission = HandleSupport.virtualExact(
                    cache,
                    claimClass,
                    "checkPermission",
                    MethodType.methodType(Supplier.class, Player.class, permClass, Event.class))
                    .orElse(null);
            if (checkPermission == null) {
                checkPermission = HandleSupport.unreflect(
                        claimClass, "checkPermission", Player.class, permClass, Event.class).orElse(null);
            }
            Object permBuild = HandleSupport.enumConstant(permClass, "Build").orElse(null);
            Object permAccess = HandleSupport.enumConstant(permClass, "Access").orElse(null);
            if (instanceGetter == null || dataStoreGetter == null || getClaimAt == null
                    || checkPermission == null || permBuild == null || permAccess == null) {
                return null;
            }
            return new ModernBackend(
                    bindingId, instanceGetter, dataStoreGetter, getClaimAt, checkPermission, permBuild, permAccess);
        }

        @Override
        public boolean allowBuild(Object claim, Player player, Material material) {
            return invokeCheck(claim, player, permBuild);
        }

        @Override
        public boolean allowAccess(Object claim, Player player) {
            return invokeCheck(claim, player, permAccess);
        }

        private boolean invokeCheck(Object claim, Player player, Object permission) {
            try {
                Object denial = checkPermission.invoke(claim, player, permission, null);
                return denial == null;
            } catch (Throwable ex) {
                throw HandleSupport.rethrow(ex);
            }
        }
    }

    private static final class LegacyBackend extends BaseClaimLookup {

        private final MethodHandle allowBuild;
        private final MethodHandle allowAccess;

        private LegacyBackend(
                String bindingId,
                MethodHandle instanceGetter,
                MethodHandle dataStoreGetter,
                MethodHandle getClaimAt,
                MethodHandle allowBuild,
                MethodHandle allowAccess) {
            super(bindingId, instanceGetter, dataStoreGetter, getClaimAt);
            this.allowBuild = allowBuild;
            this.allowAccess = allowAccess;
        }

        static LegacyBackend create(String bindingId, ClassNames names, MethodHandleCache cache) {
            Class<?> gpClass = Reflect.findClass(names.pluginClass).orElse(null);
            Class<?> dataStoreClass = Reflect.findClass(names.dataStoreClass).orElse(null);
            Class<?> claimClass = Reflect.findClass(names.claimClass).orElse(null);
            if (gpClass == null || dataStoreClass == null || claimClass == null) {
                return null;
            }
            MethodHandle instanceGetter = HandleSupport.fieldGetter(gpClass, "instance").orElse(null);
            MethodHandle dataStoreGetter = HandleSupport.fieldGetter(gpClass, "dataStore").orElse(null);
            MethodHandle getClaimAt = HandleSupport.unreflect(
                    dataStoreClass, "getClaimAt", Location.class, boolean.class, claimClass).orElse(null);
            MethodHandle allowBuild = HandleSupport.virtualExact(
                    cache,
                    claimClass,
                    "allowBuild",
                    MethodType.methodType(String.class, Player.class, Material.class))
                    .orElse(null);
            if (allowBuild == null) {
                allowBuild = HandleSupport.unreflect(claimClass, "allowBuild", Player.class, Material.class).orElse(null);
            }
            MethodHandle allowAccess = HandleSupport.virtualExact(
                    cache,
                    claimClass,
                    "allowAccess",
                    MethodType.methodType(String.class, Player.class))
                    .orElse(null);
            if (allowAccess == null) {
                allowAccess = HandleSupport.unreflect(claimClass, "allowAccess", Player.class).orElse(null);
            }
            if (instanceGetter == null || dataStoreGetter == null || getClaimAt == null
                    || allowBuild == null || allowAccess == null) {
                return null;
            }
            return new LegacyBackend(bindingId, instanceGetter, dataStoreGetter, getClaimAt, allowBuild, allowAccess);
        }

        @Override
        public boolean allowBuild(Object claim, Player player, Material material) {
            try {
                Object denial = allowBuild.invoke(claim, player, material);
                return denial == null;
            } catch (Throwable ex) {
                throw HandleSupport.rethrow(ex);
            }
        }

        @Override
        public boolean allowAccess(Object claim, Player player) {
            try {
                Object denial = allowAccess.invoke(claim, player);
                return denial == null;
            } catch (Throwable ex) {
                throw HandleSupport.rethrow(ex);
            }
        }
    }
}
