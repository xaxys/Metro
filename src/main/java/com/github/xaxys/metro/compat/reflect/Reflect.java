package com.github.xaxys.metro.compat.reflect;

import java.lang.reflect.AccessibleObject;
import java.lang.reflect.Array;
import java.lang.reflect.Constructor;
import java.lang.reflect.Field;
import java.lang.reflect.InvocationTargetException;
import java.lang.reflect.Method;
import java.lang.reflect.Modifier;
import java.util.Arrays;
import java.util.Optional;

/**
 * Small, exception-free reflection helpers. Lookups return {@link Optional} and never throw for
 * missing members; {@link LinkageError}s raised while resolving signatures (for example a parameter
 * type that does not exist on this server) are treated as "absent".
 *
 * <p>Invocation helpers wrap checked reflection failures in {@link ReflectException} whose message is
 * an error code, and rethrow unchecked exceptions thrown by the target unchanged.
 */
public final class Reflect {

    private Reflect() {
    }

    /**
     * Looks up a class without initializing it, using this class's loader.
     *
     * @param name binary class name
     * @return the class or empty
     */
    public static Optional<Class<?>> findClass(String name) {
        return findClass(name, Reflect.class.getClassLoader());
    }

    /**
     * Looks up a class without initializing it.
     *
     * @param name binary class name
     * @param loader loader to use
     * @return the class or empty
     */
    public static Optional<Class<?>> findClass(String name, ClassLoader loader) {
        if (name == null || name.isEmpty()) {
            return Optional.empty();
        }
        try {
            return Optional.of(Class.forName(name, false, loader));
        } catch (ClassNotFoundException | LinkageError absent) {
            return Optional.empty();
        }
    }

    /**
     * @param name binary class name
     * @return true when the class can be loaded
     */
    public static boolean hasClass(String name) {
        return findClass(name).isPresent();
    }

    /**
     * Finds a public method (including inherited ones) with exactly the given parameter types, falling
     * back to declared non-public methods of the class hierarchy (made accessible).
     * For a varargs method pass the array type as last parameter, for example
     * {@code findMethod(spigotClass, "sendMessage", ChatMessageType.class, BaseComponent[].class)}.
     *
     * @param owner class to search
     * @param name method name
     * @param parameterTypes exact parameter types
     * @return the method or empty
     */
    public static Optional<Method> findMethod(Class<?> owner, String name, Class<?>... parameterTypes) {
        if (owner == null || name == null) {
            return Optional.empty();
        }
        try {
            return Optional.of(owner.getMethod(name, parameterTypes));
        } catch (NoSuchMethodException | LinkageError | SecurityException notPublic) {
            // fall through to declared lookup
        }
        Class<?> current = owner;
        while (current != null) {
            try {
                Method method = current.getDeclaredMethod(name, parameterTypes);
                return makeAccessible(method);
            } catch (NoSuchMethodException | LinkageError | SecurityException missing) {
                current = current.getSuperclass();
            }
        }
        return Optional.empty();
    }

    /**
     * Finds a public method by name that can be invoked with arguments of the given types: each
     * parameter must be assignable from the argument type (primitives match their wrappers), and a
     * varargs method also matches when trailing arguments are assignable to its component type.
     * Exact matches win over varargs matches.
     *
     * @param owner class to search
     * @param name method name
     * @param argumentTypes runtime argument types ({@code null} entries match any reference type)
     * @return the method or empty
     */
    public static Optional<Method> findCompatibleMethod(Class<?> owner, String name, Class<?>... argumentTypes) {
        if (owner == null || name == null) {
            return Optional.empty();
        }
        Class<?>[] argTypes = argumentTypes == null ? new Class<?>[0] : argumentTypes;
        Method[] methods;
        try {
            methods = owner.getMethods();
        } catch (LinkageError | SecurityException unreadable) {
            return Optional.empty();
        }
        Method bestFixed = null;
        Class<?>[] bestFixedParams = null;
        Method bestVarargs = null;
        Class<?>[] bestVarargsParams = null;
        for (Method method : methods) {
            if (method.isBridge() || !method.getName().equals(name)) {
                continue;
            }
            Class<?>[] params;
            try {
                params = method.getParameterTypes();
            } catch (LinkageError unresolvable) {
                continue;
            }
            if (matchesFixed(params, argTypes)) {
                if (bestFixed == null || isMoreSpecificFixed(params, bestFixedParams, argTypes)) {
                    bestFixed = method;
                    bestFixedParams = params;
                }
            } else if (method.isVarArgs() && matchesVarargs(params, argTypes)) {
                if (bestVarargs == null || isMoreSpecificVarargs(params, bestVarargsParams, argTypes)) {
                    bestVarargs = method;
                    bestVarargsParams = params;
                }
            }
        }
        if (bestFixed != null) {
            return Optional.of(bestFixed);
        }
        return Optional.ofNullable(bestVarargs);
    }

    /**
     * Invokes a method found by {@link #findCompatibleMethod}, packing trailing arguments into the
     * varargs array when needed.
     *
     * @param method the method
     * @param target receiver, null for static methods
     * @param args arguments as they would be written in source
     * @return the result
     */
    public static Object invokeCompatible(Method method, Object target, Object... args) {
        Object[] actual = args == null ? new Object[0] : args;
        Class<?>[] params = method.getParameterTypes();
        if (method.isVarArgs() && !directlyApplicable(params, actual)) {
            actual = packVarargs(params, actual);
        }
        return invoke(method, target, actual);
    }

    /**
     * Invokes a method.
     *
     * @param method the method
     * @param target receiver, null for static methods
     * @param args arguments (varargs already packed)
     * @return the result
     */
    public static Object invoke(Method method, Object target, Object... args) {
        try {
            return method.invoke(target, args);
        } catch (IllegalAccessException | IllegalArgumentException failure) {
            throw new ReflectException("compat.reflect.invoke", failure);
        } catch (InvocationTargetException thrown) {
            throw rethrow(thrown.getCause());
        }
    }

    /**
     * Finds a field in the class hierarchy (made accessible when not public).
     *
     * @param owner class to search
     * @param name field name
     * @return the field or empty
     */
    public static Optional<Field> findField(Class<?> owner, String name) {
        if (owner == null || name == null) {
            return Optional.empty();
        }
        Class<?> current = owner;
        while (current != null) {
            try {
                return makeAccessible(current.getDeclaredField(name));
            } catch (NoSuchFieldException | LinkageError | SecurityException missing) {
                current = current.getSuperclass();
            }
        }
        try {
            return Optional.of(owner.getField(name));
        } catch (NoSuchFieldException | LinkageError | SecurityException missing) {
            return Optional.empty();
        }
    }

    /**
     * Reads a field value.
     *
     * @param field the field
     * @param target receiver, null for static fields
     * @return the value
     */
    public static Object getField(Field field, Object target) {
        try {
            return field.get(target);
        } catch (IllegalAccessException | IllegalArgumentException failure) {
            throw new ReflectException("compat.reflect.field-get", failure);
        }
    }

    /**
     * Writes a non-final field value.
     *
     * @param field the field
     * @param target receiver, null for static fields
     * @param value new value
     */
    public static void setField(Field field, Object target, Object value) {
        if (Modifier.isFinal(field.getModifiers())) {
            throw new ReflectException("compat.reflect.field-final", null);
        }
        try {
            field.set(target, value);
        } catch (IllegalAccessException | IllegalArgumentException failure) {
            throw new ReflectException("compat.reflect.field-set", failure);
        }
    }

    /**
     * Finds a constructor (public or declared, made accessible when needed).
     *
     * @param owner class to search
     * @param parameterTypes exact parameter types
     * @param <T> owner type
     * @return the constructor or empty
     */
    public static <T> Optional<Constructor<T>> findConstructor(Class<T> owner, Class<?>... parameterTypes) {
        if (owner == null) {
            return Optional.empty();
        }
        try {
            return Optional.of(owner.getConstructor(parameterTypes));
        } catch (NoSuchMethodException | LinkageError | SecurityException notPublic) {
            // fall through to declared lookup
        }
        try {
            return makeAccessible(owner.getDeclaredConstructor(parameterTypes));
        } catch (NoSuchMethodException | LinkageError | SecurityException missing) {
            return Optional.empty();
        }
    }

    /**
     * Invokes a constructor.
     *
     * @param constructor the constructor
     * @param args arguments
     * @param <T> instance type
     * @return the new instance
     */
    public static <T> T newInstance(Constructor<T> constructor, Object... args) {
        try {
            return constructor.newInstance(args);
        } catch (InstantiationException | IllegalAccessException | IllegalArgumentException failure) {
            throw new ReflectException("compat.reflect.instantiate", failure);
        } catch (InvocationTargetException thrown) {
            throw rethrow(thrown.getCause());
        }
    }

    /**
     * Loads a class by name, checks that it implements {@code type} and creates it through its public
     * no-argument constructor. Used to load version-specific implementations from optional source sets
     * that the main code cannot reference directly.
     *
     * <p>{@link LinkageError}s raised while loading, linking or constructing the target class propagate
     * unchanged so callers such as {@link VersionedDispatcher} can fall back to another binding.
     *
     * @param className binary class name
     * @param type expected supertype
     * @param <T> expected supertype
     * @return the new instance
     * @throws ReflectException when the class is missing, of the wrong type, or cannot be instantiated
     */
    public static <T> T instantiate(String className, Class<T> type) {
        if (className == null || className.isEmpty()) {
            throw new ReflectException("compat.reflect.class-missing", null);
        }
        ClassLoader loader = type.getClassLoader();
        if (loader == null) {
            loader = Reflect.class.getClassLoader();
        }
        Class<?> cls;
        try {
            cls = Class.forName(className, true, loader);
        } catch (ClassNotFoundException missing) {
            throw new ReflectException("compat.reflect.class-missing", missing);
        }
        if (!type.isAssignableFrom(cls)) {
            throw new ReflectException("compat.reflect.class-type", null);
        }
        try {
            Constructor<?> constructor = cls.getConstructor();
            return type.cast(constructor.newInstance());
        } catch (NoSuchMethodException | InstantiationException | IllegalAccessException failure) {
            throw new ReflectException("compat.reflect.instantiate", failure);
        } catch (InvocationTargetException thrown) {
            throw rethrow(thrown.getCause());
        }
    }

    /**
     * Boxes a primitive type, returns other types unchanged.
     *
     * @param type any type
     * @return the wrapper type for primitives
     */
    public static Class<?> wrap(Class<?> type) {
        if (!type.isPrimitive()) {
            return type;
        }
        if (type == int.class) {
            return Integer.class;
        }
        if (type == long.class) {
            return Long.class;
        }
        if (type == boolean.class) {
            return Boolean.class;
        }
        if (type == double.class) {
            return Double.class;
        }
        if (type == float.class) {
            return Float.class;
        }
        if (type == short.class) {
            return Short.class;
        }
        if (type == byte.class) {
            return Byte.class;
        }
        if (type == char.class) {
            return Character.class;
        }
        return Void.class;
    }

    private static boolean assignable(Class<?> param, Class<?> arg) {
        if (arg == null) {
            return !param.isPrimitive();
        }
        return wrap(param).isAssignableFrom(wrap(arg));
    }

    private static boolean matchesFixed(Class<?>[] params, Class<?>[] args) {
        if (params.length != args.length) {
            return false;
        }
        for (int i = 0; i < params.length; i++) {
            if (!assignable(params[i], args[i])) {
                return false;
            }
        }
        return true;
    }

    private static boolean matchesVarargs(Class<?>[] params, Class<?>[] args) {
        int fixed = params.length - 1;
        if (args.length < fixed) {
            return false;
        }
        for (int i = 0; i < fixed; i++) {
            if (!assignable(params[i], args[i])) {
                return false;
            }
        }
        Class<?> component = params[fixed].getComponentType();
        for (int i = fixed; i < args.length; i++) {
            if (!assignable(component, args[i])) {
                return false;
            }
        }
        return true;
    }

    private static boolean isMoreSpecificFixed(Class<?>[] candidate, Class<?>[] current, Class<?>[] argTypes) {
        boolean candAtLeast = isAtLeastAsSpecific(candidate, current);
        boolean currAtLeast = isAtLeastAsSpecific(current, candidate);
        if (candAtLeast && !currAtLeast) {
            return true;
        }
        if (currAtLeast && !candAtLeast) {
            return false;
        }
        return exactMatches(candidate, argTypes) > exactMatches(current, argTypes);
    }

    private static boolean isMoreSpecificVarargs(Class<?>[] candidate, Class<?>[] current, Class<?>[] argTypes) {
        int len = Math.max(argTypes.length, Math.max(candidate.length, current.length));
        Class<?>[] candExpanded = expandVarargs(candidate, len);
        Class<?>[] currExpanded = expandVarargs(current, len);
        boolean candAtLeast = isAtLeastAsSpecific(candExpanded, currExpanded);
        boolean currAtLeast = isAtLeastAsSpecific(currExpanded, candExpanded);
        if (candAtLeast && !currAtLeast) {
            return true;
        }
        if (currAtLeast && !candAtLeast) {
            return false;
        }
        int exactDiff = exactMatches(candExpanded, argTypes) - exactMatches(currExpanded, argTypes);
        if (exactDiff != 0) {
            return exactDiff > 0;
        }
        return candidate.length > current.length;
    }

    private static Class<?>[] expandVarargs(Class<?>[] params, int length) {
        Class<?>[] expanded = new Class<?>[length];
        int fixed = params.length - 1;
        Class<?> component = params[fixed].getComponentType();
        for (int i = 0; i < length; i++) {
            expanded[i] = i < fixed ? params[i] : component;
        }
        return expanded;
    }

    private static boolean isAtLeastAsSpecific(Class<?>[] candidate, Class<?>[] current) {
        for (int i = 0; i < candidate.length; i++) {
            if (!wrap(current[i]).isAssignableFrom(wrap(candidate[i]))) {
                return false;
            }
        }
        return true;
    }

    private static int exactMatches(Class<?>[] params, Class<?>[] argTypes) {
        int count = 0;
        int limit = Math.min(params.length, argTypes.length);
        for (int i = 0; i < limit; i++) {
            if (argTypes[i] != null && params[i] == argTypes[i]) {
                count++;
            }
        }
        return count;
    }

    private static boolean directlyApplicable(Class<?>[] params, Object[] args) {
        if (params.length != args.length) {
            return false;
        }
        Object last = args[args.length - 1];
        return last == null || params[params.length - 1].isInstance(last);
    }

    private static Object[] packVarargs(Class<?>[] params, Object[] args) {
        int fixed = params.length - 1;
        if (args.length < fixed) {
            throw new ReflectException("compat.reflect.arity", null);
        }
        Class<?> component = params[fixed].getComponentType();
        int extra = args.length - fixed;
        Object array = Array.newInstance(component, extra);
        try {
            for (int i = 0; i < extra; i++) {
                Array.set(array, i, args[fixed + i]);
            }
        } catch (IllegalArgumentException failure) {
            throw new ReflectException("compat.reflect.invoke", failure);
        }
        Object[] packed = Arrays.copyOf(args, params.length, Object[].class);
        packed[fixed] = array;
        return packed;
    }

    private static <M extends AccessibleObject> Optional<M> makeAccessible(M member) {
        try {
            member.setAccessible(true);
            return Optional.of(member);
        } catch (RuntimeException inaccessible) {
            return Optional.empty();
        }
    }

    private static RuntimeException rethrow(Throwable cause) {
        if (cause instanceof RuntimeException) {
            return (RuntimeException) cause;
        }
        if (cause instanceof Error) {
            throw (Error) cause;
        }
        return new ReflectException("compat.reflect.target", cause);
    }
}
