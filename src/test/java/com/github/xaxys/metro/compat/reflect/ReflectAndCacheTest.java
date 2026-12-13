package com.github.xaxys.metro.compat.reflect;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.lang.invoke.MethodHandle;
import java.lang.invoke.MethodType;
import java.lang.reflect.Constructor;
import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.util.Optional;
import org.junit.jupiter.api.Test;

class ReflectAndCacheTest {

    public static class BaseTarget {
        public static String staticTag = "init";
        public String label;
        private int secret = 41;
        private final int immutable = 7;

        public BaseTarget() {
            this("default");
        }

        public BaseTarget(String label) {
            this.label = label;
        }

        public String join(String prefix, String... parts) {
            StringBuilder sb = new StringBuilder(prefix);
            for (String part : parts) {
                sb.append(':').append(part);
            }
            return sb.toString();
        }

        public String overloaded(String a) {
            return "exact:" + a;
        }

        public String overloaded(String... args) {
            return "varargs:" + args.length;
        }

        public int add(int a, int b) {
            return a + b;
        }

        public static int square(int n) {
            return n * n;
        }

        private int hiddenValue() {
            return secret;
        }
    }

    public static final class SubTarget extends BaseTarget {
        public SubTarget() {
            super("sub");
        }
    }

    public static final class LinkageFailingTarget {
        public LinkageFailingTarget() {
            throw new NoClassDefFoundError("simulated/MissingApi");
        }
    }

    public static class GenericBase<T> {
        public T echo(T value) {
            return value;
        }
    }

    public static final class OverloadTarget extends GenericBase<String> {
        public String describe(Object value) {
            return "object:" + value;
        }

        public String describe(CharSequence value) {
            return "charseq:" + value;
        }

        public String describe(String value) {
            return "string:" + value;
        }

        public String collect(Object... values) {
            return "objects:" + values.length;
        }

        public String collect(String... values) {
            return "strings:" + values.length;
        }

        @Override
        public String echo(String value) {
            return "sub:" + value;
        }
    }

    @Test
    void findsClassesAndMethodsIncludingVarargsAndInheritedPrivateMembers() {
        assertTrue(Reflect.hasClass(SubTarget.class.getName()));
        assertFalse(Reflect.hasClass("com.github.xaxys.metro.compat.DoesNotExist"));
        assertFalse(Reflect.findClass(null).isPresent());

        // Varargs lookup via array type
        Optional<Method> varargsExact = Reflect.findMethod(SubTarget.class, "join", String.class, String[].class);
        assertTrue(varargsExact.isPresent());
        SubTarget target = new SubTarget();
        assertEquals("p:a:b", Reflect.invoke(varargsExact.get(), target, "p", new String[] {"a", "b"}));

        // Compatible lookup for 0, 1, 2 varargs arguments and pre-packed array
        Optional<Method> joinZero = Reflect.findCompatibleMethod(SubTarget.class, "join", String.class);
        assertTrue(joinZero.isPresent());
        assertEquals("p", Reflect.invokeCompatible(joinZero.get(), target, "p"));

        Optional<Method> joinTwo = Reflect.findCompatibleMethod(SubTarget.class, "join",
                String.class, String.class, String.class);
        assertTrue(joinTwo.isPresent());
        assertEquals("p:x:y", Reflect.invokeCompatible(joinTwo.get(), target, "p", "x", "y"));
        assertEquals("p:x:y", Reflect.invokeCompatible(joinTwo.get(), target, "p", new String[] {"x", "y"}));

        // Exact overload wins over varargs overload
        Optional<Method> exactOverload = Reflect.findCompatibleMethod(SubTarget.class, "overloaded", String.class);
        assertTrue(exactOverload.isPresent());
        assertEquals("exact:hi", Reflect.invokeCompatible(exactOverload.get(), target, "hi"));

        Optional<Method> varargsOverload = Reflect.findCompatibleMethod(SubTarget.class, "overloaded",
                String.class, String.class);
        assertTrue(varargsOverload.isPresent());
        assertEquals("varargs:2", Reflect.invokeCompatible(varargsOverload.get(), target, "a", "b"));

        // Primitive/wrapper matching
        Optional<Method> add = Reflect.findCompatibleMethod(SubTarget.class, "add", Integer.class, int.class);
        assertTrue(add.isPresent());
        assertEquals(9, Reflect.invokeCompatible(add.get(), target, 4, 5));

        // Inherited private method and field
        Optional<Method> hidden = Reflect.findMethod(SubTarget.class, "hiddenValue");
        assertTrue(hidden.isPresent());
        assertEquals(41, Reflect.invoke(hidden.get(), target));

        Optional<Field> secret = Reflect.findField(SubTarget.class, "secret");
        assertTrue(secret.isPresent());
        assertEquals(41, Reflect.getField(secret.get(), target));
        Reflect.setField(secret.get(), target, 99);
        assertEquals(99, Reflect.invoke(hidden.get(), target));

        // Final field write rejected with error code
        Optional<Field> immutable = Reflect.findField(SubTarget.class, "immutable");
        assertTrue(immutable.isPresent());
        ReflectException ex = assertThrows(ReflectException.class,
                () -> Reflect.setField(immutable.get(), target, 12));
        assertEquals("compat.reflect.field-final", ex.code());
    }

    @Test
    void prefersMostSpecificOverloadSkipsBridgesAndWrapsVarargsTypeMismatch() {
        OverloadTarget target = new OverloadTarget();

        // Most specific fixed overload wins over Object and CharSequence
        Optional<Method> describeString = Reflect.findCompatibleMethod(OverloadTarget.class, "describe", String.class);
        assertTrue(describeString.isPresent());
        assertEquals(String.class, describeString.get().getParameterTypes()[0]);
        assertEquals("string:metro", Reflect.invokeCompatible(describeString.get(), target, "metro"));

        Optional<Method> describeBuilder = Reflect.findCompatibleMethod(OverloadTarget.class, "describe",
                StringBuilder.class);
        assertTrue(describeBuilder.isPresent());
        assertEquals(CharSequence.class, describeBuilder.get().getParameterTypes()[0]);
        assertEquals("charseq:sb", Reflect.invokeCompatible(describeBuilder.get(), target, new StringBuilder("sb")));

        Optional<Method> describeInt = Reflect.findCompatibleMethod(OverloadTarget.class, "describe", Integer.class);
        assertTrue(describeInt.isPresent());
        assertEquals(Object.class, describeInt.get().getParameterTypes()[0]);
        assertEquals("object:42", Reflect.invokeCompatible(describeInt.get(), target, 42));

        // Most specific varargs overload wins over Object...
        Optional<Method> collectStrings = Reflect.findCompatibleMethod(OverloadTarget.class, "collect",
                String.class, String.class);
        assertTrue(collectStrings.isPresent());
        assertEquals(String[].class, collectStrings.get().getParameterTypes()[0]);
        assertEquals("strings:2", Reflect.invokeCompatible(collectStrings.get(), target, "a", "b"));

        // Bridge method echo(Object) is skipped in favour of concrete echo(String)
        Optional<Method> echo = Reflect.findCompatibleMethod(OverloadTarget.class, "echo", String.class);
        assertTrue(echo.isPresent());
        assertFalse(echo.get().isBridge());
        assertEquals(String.class, echo.get().getParameterTypes()[0]);
        assertEquals("sub:ok", Reflect.invokeCompatible(echo.get(), target, "ok"));

        // Mismatched varargs element wraps Array.set IllegalArgumentException into ReflectException
        ReflectException mismatch = assertThrows(ReflectException.class,
                () -> Reflect.invokeCompatible(collectStrings.get(), target, "a", 123));
        assertEquals("compat.reflect.invoke", mismatch.code());

        // Passing a typed subtype array (String[]) to an Object... varargs method must not throw ArrayStoreException
        Optional<Method> collectObjects = Reflect.findMethod(OverloadTarget.class, "collect", Object[].class);
        assertTrue(collectObjects.isPresent());
        String[] typedArgs = new String[] {"x", "y"};
        assertEquals("objects:2", Reflect.invokeCompatible(collectObjects.get(), target, (Object[]) typedArgs));

        Optional<Method> joinMethod = Reflect.findMethod(BaseTarget.class, "join", String.class, String[].class);
        assertTrue(joinMethod.isPresent());
        BaseTarget baseTarget = new BaseTarget();
        String[] joinTypedArgs = new String[] {"head", "tail1", "tail2"};
        assertEquals("head:tail1:tail2",
                Reflect.invokeCompatible(joinMethod.get(), baseTarget, (Object[]) joinTypedArgs));
    }

    @Test
    void constructsAndPropagatesLinkageErrorUnchanged() {
        Optional<Constructor<BaseTarget>> ctor = Reflect.findConstructor(BaseTarget.class, String.class);
        assertTrue(ctor.isPresent());
        BaseTarget constructed = Reflect.newInstance(ctor.get(), "metro");
        assertEquals("metro", constructed.label);

        BaseTarget instantiated = Reflect.instantiate(SubTarget.class.getName(), BaseTarget.class);
        assertEquals("sub", instantiated.label);

        assertThrows(NoClassDefFoundError.class,
                () -> Reflect.instantiate(LinkageFailingTarget.class.getName(), Object.class));

        ReflectException wrongType = assertThrows(ReflectException.class,
                () -> Reflect.instantiate(SubTarget.class.getName(), String.class));
        assertEquals("compat.reflect.class-type", wrongType.code());
    }

    @Test
    void cachesMethodHandleHitsAndMisses() throws Throwable {
        MethodHandleCache cache = new MethodHandleCache();
        Optional<MethodHandle> add1 = cache.virtual(BaseTarget.class, "add",
                MethodType.methodType(int.class, int.class, int.class));
        Optional<MethodHandle> add2 = cache.virtual(BaseTarget.class, "add",
                MethodType.methodType(int.class, int.class, int.class));
        assertTrue(add1.isPresent());
        assertSame(add1.get(), add2.get());
        assertEquals(7, (int) add1.get().invokeExact(new BaseTarget(), 3, 4));

        Optional<MethodHandle> square = cache.staticMethod(BaseTarget.class, "square",
                MethodType.methodType(int.class, int.class));
        assertTrue(square.isPresent());
        assertEquals(25, (int) square.get().invokeExact(5));

        Optional<MethodHandle> ctor = cache.constructor(BaseTarget.class,
                MethodType.methodType(void.class, String.class));
        assertTrue(ctor.isPresent());
        BaseTarget created = (BaseTarget) ctor.get().invokeExact("cached");
        assertEquals("cached", created.label);

        Optional<MethodHandle> getter = cache.getter(BaseTarget.class, "label", String.class);
        Optional<MethodHandle> setter = cache.setter(BaseTarget.class, "label", String.class);
        assertTrue(getter.isPresent());
        assertTrue(setter.isPresent());
        setter.get().invokeExact(created, "updated");
        assertEquals("updated", (String) getter.get().invokeExact(created));

        Optional<MethodHandle> staticGetter = cache.staticGetter(BaseTarget.class, "staticTag", String.class);
        Optional<MethodHandle> staticSetter = cache.staticSetter(BaseTarget.class, "staticTag", String.class);
        assertTrue(staticGetter.isPresent());
        assertTrue(staticSetter.isPresent());
        staticSetter.get().invokeExact("next");
        assertEquals("next", (String) staticGetter.get().invokeExact());

        Optional<MethodHandle> missing = cache.virtual(BaseTarget.class, "nonExistent",
                MethodType.methodType(void.class));
        assertFalse(missing.isPresent());
        assertEquals(8, cache.size());

        cache.clear();
        assertEquals(0, cache.size());
    }
}
