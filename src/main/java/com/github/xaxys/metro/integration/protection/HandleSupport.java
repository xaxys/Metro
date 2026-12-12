package com.github.xaxys.metro.integration.protection;

import java.lang.invoke.MethodHandle;
import java.lang.invoke.MethodHandles;
import java.lang.invoke.MethodType;
import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.util.Optional;

import com.github.xaxys.metro.compat.reflect.MethodHandleCache;
import com.github.xaxys.metro.compat.reflect.Reflect;
import com.github.xaxys.metro.compat.reflect.ReflectException;

/**
 * Package-private reflection/MethodHandle binding helpers shared by protection hooks.
 * <p>
 * Every lookup here is meant to run ONCE during hook initialization and be stored in
 * {@code final} {@link MethodHandle} fields -- never called per protection check.
 */
final class HandleSupport {

    private static final MethodHandles.Lookup PUBLIC_LOOKUP = MethodHandles.publicLookup();
    private static final MethodHandles.Lookup LOCAL_LOOKUP = MethodHandles.lookup();

    private HandleSupport() {
    }

    static Optional<MethodHandle> virtualExact(
            MethodHandleCache cache,
            Class<?> owner,
            String name,
            MethodType type) {
        Optional<MethodHandle> cached = cache.virtual(owner, name, type);
        if (cached.isPresent()) {
            return Optional.of(cached.get().asFixedArity());
        }
        return Optional.empty();
    }

    static Optional<MethodHandle> staticExact(
            MethodHandleCache cache,
            Class<?> owner,
            String name,
            MethodType type) {
        Optional<MethodHandle> cached = cache.staticMethod(owner, name, type);
        if (cached.isPresent()) {
            return Optional.of(cached.get().asFixedArity());
        }
        return Optional.empty();
    }

    static Optional<MethodHandle> constructorExact(
            MethodHandleCache cache,
            Class<?> owner,
            MethodType type) {
        Optional<MethodHandle> cached = cache.constructor(owner, type);
        if (cached.isPresent()) {
            return Optional.of(cached.get().asFixedArity());
        }
        return Optional.empty();
    }

    /**
     * Resolves a method by exact parameter types (independent of covariant return type) into a
     * fixed-arity {@link MethodHandle}.
     */
    static Optional<MethodHandle> unreflect(Class<?> owner, String name, Class<?>... paramTypes) {
        Optional<Method> method = Reflect.findMethod(owner, name, paramTypes);
        if (!method.isPresent()) {
            return Optional.empty();
        }
        return unreflectMethod(method.get());
    }

    static Optional<MethodHandle> unreflectMethod(Method method) {
        try {
            return Optional.of(PUBLIC_LOOKUP.unreflect(method).asFixedArity());
        } catch (IllegalAccessException | LinkageError ignored) {
            try {
                return Optional.of(LOCAL_LOOKUP.unreflect(method).asFixedArity());
            } catch (IllegalAccessException | LinkageError failed) {
                return Optional.empty();
            }
        }
    }

    static Optional<MethodHandle> fieldGetter(Class<?> owner, String fieldName) {
        Optional<Field> field = Reflect.findField(owner, fieldName);
        if (!field.isPresent()) {
            return Optional.empty();
        }
        try {
            return Optional.of(PUBLIC_LOOKUP.unreflectGetter(field.get()));
        } catch (IllegalAccessException | LinkageError ignored) {
            try {
                return Optional.of(LOCAL_LOOKUP.unreflectGetter(field.get()));
            } catch (IllegalAccessException | LinkageError failed) {
                return Optional.empty();
            }
        }
    }

    static Optional<Object> staticFieldValue(Class<?> owner, String fieldName) {
        Optional<Field> field = Reflect.findField(owner, fieldName);
        if (!field.isPresent()) {
            return Optional.empty();
        }
        try {
            return Optional.ofNullable(Reflect.getField(field.get(), null));
        } catch (RuntimeException | LinkageError failed) {
            return Optional.empty();
        }
    }

    static Optional<Object> enumConstant(Class<?> enumClass, String constantName) {
        if (enumClass == null || constantName == null || !enumClass.isEnum()) {
            return Optional.empty();
        }
        Object[] constants = enumClass.getEnumConstants();
        if (constants == null) {
            return Optional.empty();
        }
        for (Object constant : constants) {
            if (((Enum<?>) constant).name().equals(constantName)) {
                return Optional.of(constant);
            }
        }
        for (Object constant : constants) {
            if (((Enum<?>) constant).name().equalsIgnoreCase(constantName)) {
                return Optional.of(constant);
            }
        }
        return Optional.empty();
    }

    static RuntimeException rethrow(Throwable error) {
        if (error instanceof RuntimeException) {
            return (RuntimeException) error;
        }
        if (error instanceof Error) {
            throw (Error) error;
        }
        return new ReflectException("integration.protection.invoke", error);
    }
}
