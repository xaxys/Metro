package com.github.xaxys.metro.compat;

import com.github.xaxys.metro.compat.reflect.Reflect;
import com.github.xaxys.metro.compat.reflect.ReflectException;
import com.github.xaxys.metro.compat.reflect.SelectionContext;
import com.github.xaxys.metro.compat.reflect.SemanticVersion;
import com.github.xaxys.metro.compat.reflect.VersionedDispatcher;
import java.lang.invoke.MethodHandle;
import java.lang.invoke.MethodHandles;
import java.lang.invoke.MethodType;
import java.lang.reflect.Constructor;
import java.lang.reflect.InvocationTargetException;
import java.lang.reflect.Method;
import java.util.Collections;
import java.util.Objects;
import java.util.Optional;
import java.util.UUID;
import java.util.function.BiConsumer;
import java.util.function.BooleanSupplier;
import org.bukkit.entity.Player;
import org.bukkit.event.Listener;
import org.bukkit.plugin.Plugin;

/**
 * Version-portable player locale detection across MC 1.11.2 through 26.x.
 *
 * <ul>
 *   <li>MC 1.12+: reads {@code Player#getLocale()} via cached {@link MethodHandle} and registers
 *       the isolated {@link PlayerLocaleChangeListener} when {@code PlayerLocaleChangeEvent} is
 *       present.</li>
 *   <li>MC 1.11.2: falls back via {@link VersionedDispatcher} and cached {@link MethodHandle}s to
 *       {@code player.spigot().getLocale()} and skips registering {@code PlayerLocaleChangeEvent}.</li>
 * </ul>
 */
public final class LocaleCompat {

    public static final String PLAYER_LOCALE_EVENT_CLASS = "org.bukkit.event.player.PlayerLocaleChangeEvent";
    public static final String LOCALE_LISTENER_CLASS = "com.github.xaxys.metro.compat.PlayerLocaleChangeListener";

    private static final String PLAYER_CLASS = "org.bukkit.entity.Player";
    private static final String PLAYER_SPIGOT_CLASS = "org.bukkit.entity.Player$Spigot";

    private final SelectionContext selectionContext;
    private final VersionedDispatcher<LocaleReader> dispatcher;

    public LocaleCompat(SelectionContext selectionContext) {
        this(selectionContext, createDispatcher());
    }

    LocaleCompat(SelectionContext selectionContext, VersionedDispatcher<LocaleReader> dispatcher) {
        this.selectionContext = Objects.requireNonNull(selectionContext, "selectionContext");
        this.dispatcher = Objects.requireNonNull(dispatcher, "dispatcher");
        this.dispatcher.resolve(this.selectionContext);
    }

    /** Creates a default capability-probed instance (suitable for unit tests and standalone resolvers). */
    public static LocaleCompat createDefault() {
        SelectionContext ctx = SelectionContext.of((SemanticVersion) null, Collections.<String, String>emptyMap());
        return new LocaleCompat(ctx, createDispatcher());
    }

    /**
     * Builds the dispatcher selecting between {@code Player#getLocale()} (1.12+),
     * {@code player.spigot().getLocale()} (1.11.2), and a safe no-op fallback.
     */
    public static VersionedDispatcher<LocaleReader> createDispatcher() {
        return VersionedDispatcher.<LocaleReader>builder("player-locale")
                .candidate("bukkit-get-locale")
                .requireMethod(PLAYER_CLASS, "getLocale")
                .factory(LocaleCompat::createBukkitLocaleReader)
                .add()
                .candidate("spigot-get-locale")
                .probe(LocaleCompat::hasSpigotGetLocale)
                .factory(LocaleCompat::createSpigotLocaleReader)
                .add()
                .fallback("locale-noop", () -> player -> null)
                .build();
    }

    /** Reads the raw client locale string for {@code player}, or {@code null} if unavailable. */
    public String getLocale(Player player) {
        if (player == null) {
            return null;
        }
        Optional<LocaleReader> reader = dispatcher.resolve(selectionContext);
        if (!reader.isPresent()) {
            return null;
        }
        LocaleReader active = reader.get();
        try {
            return active.read(player);
        } catch (LinkageError error) {
            Optional<LocaleReader> fallback = dispatcher.fallbackOnLinkageError(active, selectionContext, error);
            return fallback.isPresent() ? fallback.get().read(player) : null;
        }
    }

    /**
     * Registers an isolated {@code PlayerLocaleChangeEvent} listener when the event class exists
     * (MC 1.12+); returns empty on MC 1.11.2 without ever loading {@code PlayerLocaleChangeEvent}.
     */
    public Optional<Listener> registerLocaleChangeListener(
            Plugin plugin,
            BiConsumer<UUID, String> onLocaleChange) {
        return registerLocaleChangeListener(
                plugin, onLocaleChange, () -> Reflect.hasClass(PLAYER_LOCALE_EVENT_CLASS));
    }

    Optional<Listener> registerLocaleChangeListener(
            Plugin plugin,
            BiConsumer<UUID, String> onLocaleChange,
            BooleanSupplier eventPresent) {
        Objects.requireNonNull(plugin, "plugin");
        Objects.requireNonNull(onLocaleChange, "onLocaleChange");
        Objects.requireNonNull(eventPresent, "eventPresent");
        if (!eventPresent.getAsBoolean()) {
            return Optional.empty();
        }
        try {
            ClassLoader loader = LocaleCompat.class.getClassLoader();
            if (loader == null) {
                loader = Reflect.class.getClassLoader();
            }
            Class<?> listenerClass = Class.forName(LOCALE_LISTENER_CLASS, true, loader);
            Constructor<?> ctor = listenerClass.getConstructor(BiConsumer.class);
            Listener listener = Listener.class.cast(ctor.newInstance(onLocaleChange));
            plugin.getServer().getPluginManager().registerEvents(listener, plugin);
            return Optional.of(listener);
        } catch (LinkageError | ClassNotFoundException | NoSuchMethodException
                | InstantiationException | IllegalAccessException | InvocationTargetException absent) {
            return Optional.empty();
        }
    }

    /** @return underlying dispatcher for diagnostics */
    public VersionedDispatcher<LocaleReader> dispatcher() {
        return dispatcher;
    }

    static boolean hasSpigotGetLocale() {
        Optional<Class<?>> spigotClass = Reflect.findClass(PLAYER_SPIGOT_CLASS);
        return spigotClass.isPresent()
                && Reflect.findMethod(Player.class, "spigot").isPresent()
                && Reflect.findMethod(spigotClass.get(), "getLocale").isPresent();
    }

    static LocaleReader createBukkitLocaleReader() {
        MethodHandle handle = findVirtualNoArgs(Player.class, "getLocale", String.class);
        if (handle == null) {
            return null;
        }
        return new MethodHandleLocaleReader(handle);
    }

    static LocaleReader createSpigotLocaleReader() {
        Class<?> spigotClass = Reflect.findClass(PLAYER_SPIGOT_CLASS).orElse(null);
        if (spigotClass == null) {
            return null;
        }
        MethodHandle spigotHandle = findVirtualNoArgs(Player.class, "spigot", spigotClass);
        MethodHandle localeHandle = findVirtualNoArgs(spigotClass, "getLocale", String.class);
        if (spigotHandle == null || localeHandle == null) {
            return null;
        }
        return new SpigotLocaleReader(spigotHandle, localeHandle);
    }

    private static MethodHandle findVirtualNoArgs(Class<?> owner, String methodName, Class<?> returnType) {
        try {
            return MethodHandles.publicLookup()
                    .findVirtual(owner, methodName, MethodType.methodType(returnType))
                    .asFixedArity();
        } catch (NoSuchMethodException | IllegalAccessException | LinkageError ignored) {
            Optional<Method> method = Reflect.findMethod(owner, methodName);
            if (!method.isPresent()) {
                return null;
            }
            try {
                return MethodHandles.publicLookup().unreflect(method.get()).asFixedArity();
            } catch (IllegalAccessException | LinkageError failed) {
                return null;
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
        return new ReflectException("compat.locale.invoke", error);
    }

    /** Strategy reading a player's client locale string. */
    @FunctionalInterface
    public interface LocaleReader {
        String read(Player player);
    }

    private static final class MethodHandleLocaleReader implements LocaleReader {
        private final MethodHandle getLocale;

        private MethodHandleLocaleReader(MethodHandle getLocale) {
            this.getLocale = getLocale;
        }

        @Override
        public String read(Player player) {
            try {
                Object result = getLocale.invoke(player);
                return result instanceof String ? (String) result : null;
            } catch (Throwable ex) {
                throw rethrow(ex);
            }
        }
    }

    private static final class SpigotLocaleReader implements LocaleReader {
        private final MethodHandle spigotGetter;
        private final MethodHandle localeGetter;

        private SpigotLocaleReader(MethodHandle spigotGetter, MethodHandle localeGetter) {
            this.spigotGetter = spigotGetter;
            this.localeGetter = localeGetter;
        }

        @Override
        public String read(Player player) {
            try {
                Object spigot = spigotGetter.invoke(player);
                if (spigot == null) {
                    return null;
                }
                Object result = localeGetter.invoke(spigot);
                return result instanceof String ? (String) result : null;
            } catch (Throwable ex) {
                throw rethrow(ex);
            }
        }
    }
}
