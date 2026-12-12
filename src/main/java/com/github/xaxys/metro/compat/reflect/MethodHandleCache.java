package com.github.xaxys.metro.compat.reflect;

import java.lang.invoke.MethodHandle;
import java.lang.invoke.MethodHandles;
import java.lang.invoke.MethodType;
import java.util.Arrays;
import java.util.Objects;
import java.util.Optional;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ConcurrentMap;

/**
 * Thread-safe cache of resolved {@link MethodHandle}s. Both hits and misses are cached, so a probe for
 * a member that does not exist on this server costs one lookup per process.
 *
 * <pre>{@code
 * MethodHandleCache cache = new MethodHandleCache();
 * Optional<MethodHandle> isWaxed = cache.virtual(signClass, "isWaxed", MethodType.methodType(boolean.class));
 * }</pre>
 */
public final class MethodHandleCache {

    private enum Kind {
        VIRTUAL,
        STATIC,
        CONSTRUCTOR,
        GETTER,
        STATIC_GETTER,
        SETTER,
        STATIC_SETTER
    }

    private final MethodHandles.Lookup lookup;
    private final ConcurrentMap<Key, Optional<MethodHandle>> handles = new ConcurrentHashMap<>();

    /** Uses {@link MethodHandles#publicLookup()}: only public members are resolved. */
    public MethodHandleCache() {
        this(MethodHandles.publicLookup());
    }

    public MethodHandleCache(MethodHandles.Lookup lookup) {
        this.lookup = Objects.requireNonNull(lookup, "lookup");
    }

    /**
     * Resolves an instance method.
     *
     * @param owner declaring or inheriting class
     * @param name method name
     * @param type method type without the receiver
     * @return the handle or empty
     */
    public Optional<MethodHandle> virtual(Class<?> owner, String name, MethodType type) {
        return resolve(new Key(Kind.VIRTUAL, owner, name, type));
    }

    /**
     * Resolves a static method.
     *
     * @param owner declaring class
     * @param name method name
     * @param type method type
     * @return the handle or empty
     */
    public Optional<MethodHandle> staticMethod(Class<?> owner, String name, MethodType type) {
        return resolve(new Key(Kind.STATIC, owner, name, type));
    }

    /**
     * Resolves a constructor.
     *
     * @param owner class to construct
     * @param type constructor type, return type must be {@code void}
     * @return the handle or empty
     */
    public Optional<MethodHandle> constructor(Class<?> owner, MethodType type) {
        return resolve(new Key(Kind.CONSTRUCTOR, owner, "<init>", type));
    }

    /**
     * Resolves an instance field getter.
     *
     * @param owner declaring class
     * @param name field name
     * @param fieldType field type
     * @return the handle or empty
     */
    public Optional<MethodHandle> getter(Class<?> owner, String name, Class<?> fieldType) {
        return resolve(new Key(Kind.GETTER, owner, name, MethodType.methodType(fieldType)));
    }

    /**
     * Resolves a static field getter.
     *
     * @param owner declaring class
     * @param name field name
     * @param fieldType field type
     * @return the handle or empty
     */
    public Optional<MethodHandle> staticGetter(Class<?> owner, String name, Class<?> fieldType) {
        return resolve(new Key(Kind.STATIC_GETTER, owner, name, MethodType.methodType(fieldType)));
    }

    /**
     * Resolves an instance field setter.
     *
     * @param owner declaring class
     * @param name field name
     * @param fieldType field type
     * @return the handle or empty
     */
    public Optional<MethodHandle> setter(Class<?> owner, String name, Class<?> fieldType) {
        return resolve(new Key(Kind.SETTER, owner, name, MethodType.methodType(void.class, fieldType)));
    }

    /**
     * Resolves a static field setter.
     *
     * @param owner declaring class
     * @param name field name
     * @param fieldType field type
     * @return the handle or empty
     */
    public Optional<MethodHandle> staticSetter(Class<?> owner, String name, Class<?> fieldType) {
        return resolve(new Key(Kind.STATIC_SETTER, owner, name, MethodType.methodType(void.class, fieldType)));
    }

    /** @return number of cached lookups (hits and misses) */
    public int size() {
        return handles.size();
    }

    /** Drops every cached lookup. */
    public void clear() {
        handles.clear();
    }

    private Optional<MethodHandle> resolve(Key key) {
        Optional<MethodHandle> cached = handles.get(key);
        if (cached != null) {
            return cached;
        }
        Optional<MethodHandle> resolved = lookupHandle(key);
        Optional<MethodHandle> previous = handles.putIfAbsent(key, resolved);
        return previous != null ? previous : resolved;
    }

    private Optional<MethodHandle> lookupHandle(Key key) {
        try {
            switch (key.kind) {
                case VIRTUAL:
                    return Optional.of(lookup.findVirtual(key.owner, key.name, key.type));
                case STATIC:
                    return Optional.of(lookup.findStatic(key.owner, key.name, key.type));
                case CONSTRUCTOR:
                    return Optional.of(lookup.findConstructor(key.owner, key.type));
                case GETTER:
                    return Optional.of(lookup.findGetter(key.owner, key.name, key.type.returnType()));
                case STATIC_GETTER:
                    return Optional.of(lookup.findStaticGetter(key.owner, key.name, key.type.returnType()));
                case SETTER:
                    return Optional.of(lookup.findSetter(key.owner, key.name, key.type.parameterType(0)));
                case STATIC_SETTER:
                    return Optional.of(lookup.findStaticSetter(key.owner, key.name, key.type.parameterType(0)));
                default:
                    return Optional.empty();
            }
        } catch (NoSuchMethodException | NoSuchFieldException | IllegalAccessException | LinkageError
                | SecurityException absent) {
            return Optional.empty();
        }
    }

    private static final class Key {
        private final Kind kind;
        private final Class<?> owner;
        private final String name;
        private final MethodType type;
        private final int hash;

        Key(Kind kind, Class<?> owner, String name, MethodType type) {
            this.kind = kind;
            this.owner = Objects.requireNonNull(owner, "owner");
            this.name = Objects.requireNonNull(name, "name");
            this.type = Objects.requireNonNull(type, "type");
            this.hash = Arrays.hashCode(new Object[] {kind, owner, name, type});
        }

        @Override
        public boolean equals(Object obj) {
            if (this == obj) {
                return true;
            }
            if (!(obj instanceof Key)) {
                return false;
            }
            Key other = (Key) obj;
            return kind == other.kind
                    && owner == other.owner
                    && name.equals(other.name)
                    && type.equals(other.type);
        }

        @Override
        public int hashCode() {
            return hash;
        }
    }
}
