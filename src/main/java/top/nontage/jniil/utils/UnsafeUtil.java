package top.nontage.jniil.utils;

import sun.misc.Unsafe;
import sun.reflect.Reflection;
import top.nontage.jniil.exception.UnsafeAccessException;

import java.lang.invoke.MethodHandle;
import java.lang.invoke.MethodHandles;
import java.lang.invoke.MethodType;
import java.lang.invoke.WrongMethodTypeException;
import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.lang.reflect.Modifier;
import java.util.HashSet;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Low-level access that ignores Java access control: private fields, methods and constructors,
 * allocation without a constructor, class definition, and the reflection filters.
 *
 * <h2>Exceptions</h2>
 * <ul>
 *   <li>{@link UnsafeAccessException}: the member could not be resolved, or the underlying
 *       Unsafe/{@code MethodHandle}/{@code VarHandle} operation failed.</li>
 *   <li>{@link IllegalArgumentException}: the arguments cannot be used with the member (wrong count or
 *       type, {@code null} for a primitive, a missing receiver for an instance member). This is checked
 *       before anything runs, so the member is never invoked with bad arguments.</li>
 *   <li>{@link UnsupportedOperationException}: the feature does not exist on this JVM (for example the
 *       {@code VarHandle} methods on Java 8).</li>
 *   <li>Anything thrown by an invoked method or constructor propagates <b>unchanged</b>, including
 *       checked exceptions, exactly as if it had been called directly.</li>
 * </ul>
 */
public class UnsafeUtil {

    /** The {@code sun.misc.Unsafe} singleton (prefer the methods of this class, see {@link JdkAccess}). */
    public static final Unsafe unsafe;
    /** The JDK's fully trusted lookup ({@code MethodHandles.Lookup.IMPL_LOOKUP}). */
    public static final MethodHandles.Lookup IMPL_LOOKUP;

    /** Filter entry that hides every member of a class ({@code "*"}). */
    public static final Set<String> ALL_MEMBERS = new HashSet<>();
    private static final Class<?> VAR_HANDLE_CLASS;
    private static final MethodHandle FIND_VAR_HANDLE_MH;
    private static final MethodHandle FIND_STATIC_VAR_HANDLE_MH;
    private static final Map<FieldKey, Object> VAR_HANDLE_CACHE = new ConcurrentHashMap<>();
    private static final Map<FieldKey, MethodHandle> VAR_HANDLE_GET_CACHE = new ConcurrentHashMap<>();
    private static final Map<FieldKey, MethodHandle> VAR_HANDLE_SET_CACHE = new ConcurrentHashMap<>();

    private static final Map<FieldKey, Field> FIELD_BYPASS_CACHE = new ConcurrentHashMap<>();
    private static final Object FILTER_MAP_LOCK = new Object();

    /**
     * Cache key for field lookups.
     *
     * <p>Keyed by the {@link Class} object instead of its name: two classloaders may define classes
     * with the same binary name, and reusing a {@code Field} (with its memory offset) from the wrong
     * one silently corrupts objects.</p>
     */
    private static final class FieldKey {
        private final Class<?> owner;
        private final String fieldName;
        private final Class<?> fieldType;
        private final boolean isStatic;

        private FieldKey(Class<?> owner, String fieldName, Class<?> fieldType, boolean isStatic) {
            this.owner = owner;
            this.fieldName = fieldName;
            this.fieldType = fieldType;
            this.isStatic = isStatic;
        }

        static FieldKey of(Class<?> owner, String fieldName) {
            return new FieldKey(owner, fieldName, null, false);
        }

        static FieldKey of(Class<?> owner, String fieldName, Class<?> fieldType, boolean isStatic) {
            return new FieldKey(owner, fieldName, fieldType, isStatic);
        }

        @Override
        public boolean equals(Object other) {
            if (this == other) return true;
            if (!(other instanceof FieldKey)) return false;
            FieldKey that = (FieldKey) other;
            return owner == that.owner
                    && isStatic == that.isStatic
                    && fieldType == that.fieldType
                    && fieldName.equals(that.fieldName);
        }

        @Override
        public int hashCode() {
            int result = System.identityHashCode(owner);
            result = 31 * result + fieldName.hashCode();
            result = 31 * result + (fieldType == null ? 0 : System.identityHashCode(fieldType));
            result = 31 * result + (isStatic ? 1 : 0);
            return result;
        }
    }

    static {
        ALL_MEMBERS.add("*");
        try {
            Field f = Unsafe.class.getDeclaredField("theUnsafe");
            f.setAccessible(true);
            unsafe = (Unsafe) f.get(null);
        } catch (Exception e) {
            throw new UnsafeAccessException("Unable to access sun.misc.Unsafe.theUnsafe", e);
        }

        /*
         * On Java 9+ the lookup (and the unrestricted Unsafe behind JdkAccess) is obtained through a
         * small bridge defined in jdk.unsupported, so no command-line flag is needed and the JDK 24+
         * sun.misc.Unsafe memory-access restrictions never apply. Java 8 keeps the legacy route.
         */
        MethodHandles.Lookup lookup;
        try {
            lookup = JdkAccess.resolveImplLookup(unsafe);
            JdkAccess.init(unsafe, lookup);
        } catch (RuntimeException e) {
            throw new UnsafeAccessException("Failed to acquire IMPL_LOOKUP in this JVM", e);
        }
        IMPL_LOOKUP = lookup;
        Class<?> varHandle = null;
        MethodHandle findVarHandleMH = null;
        MethodHandle findStaticVarHandleMH = null;
        try {
            varHandle = Class.forName("java.lang.invoke.VarHandle");
            Method findVarHandle = MethodHandles.Lookup.class.getMethod("findVarHandle", Class.class, String.class, Class.class);
            Method findStaticVarHandle = MethodHandles.Lookup.class.getMethod("findStaticVarHandle", Class.class, String.class, Class.class);
            findVarHandleMH = IMPL_LOOKUP.unreflect(findVarHandle);
            findStaticVarHandleMH = IMPL_LOOKUP.unreflect(findStaticVarHandle);
        } catch (Throwable ignored) {
        }
        VAR_HANDLE_CLASS = varHandle;
        FIND_VAR_HANDLE_MH = findVarHandleMH;
        FIND_STATIC_VAR_HANDLE_MH = findStaticVarHandleMH;
    }

    private UnsafeUtil() {
    }

    @SuppressWarnings("unchecked")
    private static <T> T getAny(Class<T> type, Object base, long offset) {
        if (type == boolean.class) return (T) (Boolean) JdkAccess.getBoolean(base, offset);
        if (type == byte.class) return (T) (Byte) JdkAccess.getByte(base, offset);
        if (type == short.class) return (T) (Short) JdkAccess.getShort(base, offset);
        if (type == int.class) return (T) (Integer) JdkAccess.getInt(base, offset);
        if (type == long.class) return (T) (Long) JdkAccess.getLong(base, offset);
        if (type == float.class) return (T) (Float) JdkAccess.getFloat(base, offset);
        if (type == double.class) return (T) (Double) JdkAccess.getDouble(base, offset);
        if (type == char.class) return (T) (Character) JdkAccess.getChar(base, offset);
        return (T) JdkAccess.getObject(base, offset);
    }

    private static void setAny(Class<?> type, Object base, long offset, Object value) {
        if (type == boolean.class) JdkAccess.putBoolean(base, offset, (boolean) value);
        else if (type == byte.class) JdkAccess.putByte(base, offset, (byte) value);
        else if (type == short.class) JdkAccess.putShort(base, offset, (short) value);
        else if (type == int.class) JdkAccess.putInt(base, offset, (int) value);
        else if (type == long.class) JdkAccess.putLong(base, offset, (long) value);
        else if (type == float.class) JdkAccess.putFloat(base, offset, (float) value);
        else if (type == double.class) JdkAccess.putDouble(base, offset, (double) value);
        else if (type == char.class) JdkAccess.putChar(base, offset, (char) value);
        else JdkAccess.putObject(base, offset, value);
    }

    /**
     * Reads a field by name, also when it is hidden by the reflection filter. Slower than
     * {@link #forceGet(Field, Object)} on the first call because it temporarily removes the field from the
     * filter; the resolved field is cached.
     *
     * @param c    declaring class
     * @param name field name
     * @param obj  receiver, ignored (may be {@code null}) for a static field
     * @throws UnsafeAccessException    if the field does not exist or cannot be read
     * @throws IllegalArgumentException if {@code obj} is not a valid receiver for an instance field
     */
    @SuppressWarnings("unused")
    public static <T> T forceGetSlow(Class<?> c, String name, Object obj) {
        FieldKey cacheKey = FieldKey.of(c, name);
        Field field = FIELD_BYPASS_CACHE.get(cacheKey);

        if (field == null) {
            field = findFieldWithBypass(c, name);
            FIELD_BYPASS_CACHE.put(cacheKey, field);
        }

        return forceGet(field, obj);
    }

    /**
     * Writes a field by name, also when it is hidden by the reflection filter (see
     * {@link #forceGetSlow(Class, String, Object)}).
     *
     * @throws UnsafeAccessException    if the field does not exist or cannot be written
     * @throws IllegalArgumentException if {@code obj} is not a valid receiver, or {@code value} does not fit
     *                                  the field type
     */
    @SuppressWarnings("unused")
    public static void forceSetSlow(Class<?> c, String name, Object obj, Object value) {
        FieldKey cacheKey = FieldKey.of(c, name);
        Field field = FIELD_BYPASS_CACHE.get(cacheKey);

        if (field == null) {
            field = findFieldWithBypass(c, name);
            FIELD_BYPASS_CACHE.put(cacheKey, field);
        }

        forceSet(field, obj, value);
    }

    /**
     * Invokes a method by name and type, ignoring access control.
     *
     * <p>A {@code null} receiver or a {@link Class} receiver selects a static method; any other receiver
     * selects an instance method on it.</p>
     *
     * @param declaringClass class that declares the method
     * @param methodName     method name
     * @param methodType     return and parameter types
     * @param receiver       instance, or {@code null}/a {@code Class} for a static method
     * @param args           arguments
     * @return the method's result ({@code null} for {@code void})
     * @throws UnsafeAccessException    if the method does not exist
     * @throws IllegalArgumentException if the arguments do not match {@code methodType}
     */
    @SuppressWarnings("UnusedReturnValue")
    public static Object forceInvokeSlow(Class<?> declaringClass, String methodName, MethodType methodType, Object receiver, Object... args) {
        boolean isStatic = receiver == null || receiver instanceof Class;
        MethodHandle mh;
        try {
            mh = isStatic
                    ? IMPL_LOOKUP.findStatic(declaringClass, methodName, methodType)
                    : IMPL_LOOKUP.findVirtual(declaringClass, methodName, methodType);
        } catch (ReflectiveOperationException e) {
            throw new UnsafeAccessException("Cannot resolve " + (isStatic ? "static " : "") + "method "
                    + declaringClass.getName() + "." + methodName + methodType, e);
        }
        return invokeTarget(mh, isStatic ? args : prepend(receiver, args), declaringClass.getName() + "." + methodName);
    }


    /**
     * Rejects receivers that would make Unsafe read or write outside the object: a raw offset applied to
     * {@code null} or to an unrelated object is a JVM crash, not an exception.
     */
    private static void checkReceiver(Field field, Object obj) {
        if (Modifier.isStatic(field.getModifiers())) return;
        if (obj == null) {
            throw new IllegalArgumentException("Field " + describe(field)
                    + " is an instance field; a receiver is required");
        }
        if (!field.getDeclaringClass().isInstance(obj)) {
            throw new IllegalArgumentException("Receiver of type " + obj.getClass().getName()
                    + " does not declare field " + describe(field));
        }
    }

    private static void checkValue(Field field, Object value) {
        Class<?> type = field.getType();
        boolean fits = type.isPrimitive()
                ? value != null && wrap(type).isInstance(value)
                : value == null || type.isInstance(value);
        if (!fits) {
            throw new IllegalArgumentException("Cannot store " + (value == null ? "null" : value.getClass().getName())
                    + " in field " + describe(field) + " of type " + type.getName());
        }
    }

    private static String describe(Field field) {
        return field.getDeclaringClass().getName() + "." + field.getName();
    }

    /**
     * Reads a field through Unsafe, ignoring access control and {@code final}.
     *
     * @param field the field
     * @param obj   receiver, ignored (may be {@code null}) for a static field
     * @return the value, boxed for primitive fields
     * @throws IllegalArgumentException if {@code obj} is not a valid receiver for an instance field
     * @throws UnsafeAccessException    if the Unsafe read fails
     */
    @SuppressWarnings("unchecked")
    public static <T> T forceGet(Field field, Object obj) {
        checkReceiver(field, obj);
        try {
            Class<?> type = field.getType();
            if (Modifier.isStatic(field.getModifiers())) {
                Object base = JdkAccess.staticFieldBase(field);
                long offset = JdkAccess.staticFieldOffset(field);
                return (T) getAny(type, base, offset);
            } else {
                long offset = JdkAccess.objectFieldOffset(field);
                return (T) getAny(type, obj, offset);
            }
        } catch (RuntimeException e) {
            throw new UnsafeAccessException("Failed to read field " + describe(field), e.getCause() == null ? e : e.getCause());
        }
    }

    /**
     * Writes a field through Unsafe, ignoring access control and {@code final}.
     *
     * @param field the field
     * @param obj   receiver, ignored (may be {@code null}) for a static field
     * @param value new value, boxed for primitive fields
     * @throws IllegalArgumentException if {@code obj} is not a valid receiver, or {@code value} does not fit
     *                                  the field type
     * @throws UnsafeAccessException    if the Unsafe write fails
     */
    public static void forceSet(Field field, Object obj, Object value) {
        checkReceiver(field, obj);
        checkValue(field, value);
        try {
            if (Modifier.isStatic(field.getModifiers())) {
                Object base = JdkAccess.staticFieldBase(field);
                long offset = JdkAccess.staticFieldOffset(field);
                setAny(field.getType(), base, offset, value);
            } else {
                long offset = JdkAccess.objectFieldOffset(field);
                setAny(field.getType(), obj, offset, value);
            }
        } catch (RuntimeException e) {
            throw new UnsafeAccessException("Failed to write field " + describe(field), e.getCause() == null ? e : e.getCause());
        }
    }

    /**
     * Reads a reference field with {@code getObject}, without boxing logic. Only for fields of a
     * reference type; use {@link #forceGet(Field, Object)} for primitives.
     *
     * @throws IllegalArgumentException if the field is primitive or {@code obj} is not a valid receiver
     * @throws UnsafeAccessException    if the Unsafe read fails
     */
    @SuppressWarnings("unused")
    public static Object forceGetUnsafe(Field field, Object obj) {
        checkReference(field);
        checkReceiver(field, obj);
        try {
            if (Modifier.isStatic(field.getModifiers())) {
                Object base = JdkAccess.staticFieldBase(field);
                long offset = JdkAccess.staticFieldOffset(field);
                return JdkAccess.getObject(base, offset);
            } else {
                long offset = JdkAccess.objectFieldOffset(field);
                return JdkAccess.getObject(obj, offset);
            }
        } catch (RuntimeException e) {
            throw new UnsafeAccessException("Failed to read field " + describe(field), e.getCause() == null ? e : e.getCause());
        }
    }

    private static void checkReference(Field field) {
        if (field.getType().isPrimitive()) {
            throw new IllegalArgumentException("Field " + describe(field) + " is primitive ("
                    + field.getType().getName() + "); use forceGet/forceSet");
        }
    }

    /**
     * Writes a reference field with {@code putObject}. Only for fields of a reference type; use
     * {@link #forceSet(Field, Object, Object)} for primitives.
     *
     * @throws IllegalArgumentException if the field is primitive, {@code obj} is not a valid receiver, or
     *                                  {@code value} does not fit the field type
     * @throws UnsafeAccessException    if the Unsafe write fails
     */
    @SuppressWarnings("unused")
    public static void forceSetUnsafe(Field field, Object obj, Object value) {
        checkReference(field);
        checkReceiver(field, obj);
        checkValue(field, value);
        try {
            if (Modifier.isStatic(field.getModifiers())) {
                Object base = JdkAccess.staticFieldBase(field);
                long offset = JdkAccess.staticFieldOffset(field);
                JdkAccess.putObject(base, offset, value);
            } else {
                long offset = JdkAccess.objectFieldOffset(field);
                JdkAccess.putObject(obj, offset, value);
            }
        } catch (RuntimeException e) {
            throw new UnsafeAccessException("Failed to write field " + describe(field), e.getCause() == null ? e : e.getCause());
        }
    }

    /**
     * {@link #forceGetUnsafe(Field, Object)} by field name, also for fields hidden by the reflection
     * filter.
     *
     * @throws UnsafeAccessException    if the field does not exist or cannot be read
     * @throws IllegalArgumentException see {@link #forceGetUnsafe(Field, Object)}
     */
    @SuppressWarnings("unused")
    public static Object forceGetUnsafeSlow(Class<?> c, String name, Object obj) {
        FieldKey cacheKey = FieldKey.of(c, name);
        Field field = FIELD_BYPASS_CACHE.get(cacheKey);

        if (field == null) {
            field = findFieldWithBypass(c, name);
            FIELD_BYPASS_CACHE.put(cacheKey, field);
        }

        return forceGetUnsafe(field, obj);
    }

    /**
     * {@link #forceSetUnsafe(Field, Object, Object)} by field name, also for fields hidden by the
     * reflection filter.
     *
     * @throws UnsafeAccessException    if the field does not exist or cannot be written
     * @throws IllegalArgumentException see {@link #forceSetUnsafe(Field, Object, Object)}
     */
    @SuppressWarnings("unused")
    public static void forceSetUnsafeSlow(Class<?> c, String name, Object obj, Object value) {
        FieldKey cacheKey = FieldKey.of(c, name);
        Field field = FIELD_BYPASS_CACHE.get(cacheKey);

        if (field == null) {
            field = findFieldWithBypass(c, name);
            FIELD_BYPASS_CACHE.put(cacheKey, field);
        }

        forceSetUnsafe(field, obj, value);
    }

    /**
     * Writes a field through a {@code VarHandle} (Java 9+).
     *
     * @param instanceOrClass the receiver for an instance field, or the declaring {@code Class} for a
     *                        static field
     * @param fieldName       field name
     * @param fieldType       exact field type
     * @param value           new value
     * @throws UnsupportedOperationException if {@code VarHandle} does not exist on this JVM (Java 8)
     * @throws IllegalArgumentException      if {@code instanceOrClass} is {@code null} or {@code value} does
     *                                       not fit {@code fieldType}
     * @throws UnsafeAccessException         if the field does not exist with that type
     */
    public static void forceSetMH(Object instanceOrClass, String fieldName, Class<?> fieldType, Object value) {
        if (FIND_VAR_HANDLE_MH == null) {
            throw new UnsupportedOperationException("VarHandle is not available on this JVM (Java "
                    + DebugUtil.getJavaVersion() + "); use forceSet instead");
        }
        if (instanceOrClass == null) {
            throw new IllegalArgumentException("forceSetMH needs an instance or the declaring class");
        }
        Class<?> clazz = (instanceOrClass instanceof Class) ? (Class<?>) instanceOrClass : instanceOrClass.getClass();
        try {
            boolean isStatic = instanceOrClass instanceof Class;
            FieldKey cacheKey = FieldKey.of(clazz, fieldName, fieldType, isStatic);

            MethodHandle setMH = VAR_HANDLE_SET_CACHE.get(cacheKey);
            if (setMH == null) {
                Object vh;
                if (isStatic) {
                    vh = FIND_STATIC_VAR_HANDLE_MH.invoke(IMPL_LOOKUP, clazz, fieldName, fieldType);
                    setMH = IMPL_LOOKUP.findVirtual(
                            VAR_HANDLE_CLASS,
                            "set",
                            MethodType.methodType(void.class, fieldType.isPrimitive() ? fieldType : Object.class)
                    );
                } else {
                    vh = FIND_VAR_HANDLE_MH.invoke(IMPL_LOOKUP, clazz, fieldName, fieldType);
                    Class<?> valueType = fieldType.isPrimitive() ? fieldType : Object.class;
                    setMH = IMPL_LOOKUP.findVirtual(
                            VAR_HANDLE_CLASS,
                            "set",
                            MethodType.methodType(void.class, Object.class, valueType)
                    );
                }
                VAR_HANDLE_CACHE.put(cacheKey, vh);
                VAR_HANDLE_SET_CACHE.put(cacheKey, setMH);
            }

            Object vh = VAR_HANDLE_CACHE.get(cacheKey);
            if (isStatic) {
                setMH.invoke(vh, value);
            } else {
                setMH.invoke(vh, instanceOrClass, value);
            }
        } catch (ClassCastException | WrongMethodTypeException | NullPointerException e) {
            throw new IllegalArgumentException("Cannot store " + (value == null ? "null" : value.getClass().getName())
                    + " in field " + clazz.getName() + "." + fieldName + " of type " + fieldType.getName(), e);
        } catch (Throwable e) {
            throw new UnsafeAccessException("Failed to write field " + clazz.getName() + "." + fieldName
                    + " through a VarHandle", e);
        }
    }

    /**
     * Reads a field through a {@code VarHandle} (Java 9+).
     *
     * @param instanceOrClass the receiver for an instance field, or the declaring {@code Class} for a
     *                        static field
     * @param fieldName       field name
     * @param fieldType       exact field type
     * @return the value, boxed for primitive fields
     * @throws UnsupportedOperationException if {@code VarHandle} does not exist on this JVM (Java 8)
     * @throws IllegalArgumentException      if {@code instanceOrClass} is {@code null}
     * @throws UnsafeAccessException         if the field does not exist with that type
     */
    @SuppressWarnings("unused")
    public static Object forceGetMH(Object instanceOrClass, String fieldName, Class<?> fieldType) {
        if (FIND_VAR_HANDLE_MH == null) {
            throw new UnsupportedOperationException("VarHandle is not available on this JVM (Java "
                    + DebugUtil.getJavaVersion() + "); use forceGet instead");
        }
        if (instanceOrClass == null) {
            throw new IllegalArgumentException("forceGetMH needs an instance or the declaring class");
        }
        Class<?> clazz = (instanceOrClass instanceof Class) ? (Class<?>) instanceOrClass : instanceOrClass.getClass();
        try {
            boolean isStatic = instanceOrClass instanceof Class;
            FieldKey cacheKey = FieldKey.of(clazz, fieldName, fieldType, isStatic);

            MethodHandle getMH = VAR_HANDLE_GET_CACHE.get(cacheKey);
            if (getMH == null) {
                Object vh;
                if (isStatic) {
                    vh = FIND_STATIC_VAR_HANDLE_MH.invoke(IMPL_LOOKUP, clazz, fieldName, fieldType);
                    getMH = IMPL_LOOKUP.findVirtual(
                            VAR_HANDLE_CLASS,
                            "get",
                            MethodType.methodType(Object.class)
                    );
                } else {
                    vh = FIND_VAR_HANDLE_MH.invoke(IMPL_LOOKUP, clazz, fieldName, fieldType);
                    getMH = IMPL_LOOKUP.findVirtual(
                            VAR_HANDLE_CLASS,
                            "get",
                            MethodType.methodType(Object.class, Object.class)
                    );
                }
                VAR_HANDLE_CACHE.put(cacheKey, vh);
                VAR_HANDLE_GET_CACHE.put(cacheKey, getMH);
            }

            Object vh = VAR_HANDLE_CACHE.get(cacheKey);
            if (isStatic) {
                return getMH.invoke(vh);
            } else {
                return getMH.invoke(vh, instanceOrClass);
            }
        } catch (Throwable e) {
            throw new UnsafeAccessException("Failed to read field " + clazz.getName() + "." + fieldName
                    + " through a VarHandle", e);
        }
    }

    /**
     * Invokes a method, ignoring access control.
     *
     * @param method the method
     * @param obj    receiver, ignored (may be {@code null}) for a static method
     * @param args   arguments
     * @return the method's result ({@code null} for {@code void})
     * @throws UnsafeAccessException    if the method cannot be resolved through {@code IMPL_LOOKUP}
     * @throws IllegalArgumentException if {@code obj} or {@code args} do not match the method
     */
    public static Object forceInvoke(Method method, Object obj, Object... args) {
        MethodType type = MethodType.methodType(method.getReturnType(), method.getParameterTypes());
        boolean isStatic = Modifier.isStatic(method.getModifiers());
        String name = method.getDeclaringClass().getName() + "." + method.getName();
        MethodHandle mh;
        try {
            mh = isStatic
                    ? IMPL_LOOKUP.findStatic(method.getDeclaringClass(), method.getName(), type)
                    : IMPL_LOOKUP.findVirtual(method.getDeclaringClass(), method.getName(), type);
        } catch (ReflectiveOperationException e) {
            throw new UnsafeAccessException("Cannot resolve method " + name + type, e);
        }
        if (!isStatic && (obj == null || !method.getDeclaringClass().isInstance(obj))) {
            throw new IllegalArgumentException("Method " + name + " is an instance method; the receiver "
                    + (obj == null ? "is null" : "of type " + obj.getClass().getName() + " does not declare it"));
        }
        return invokeTarget(mh, isStatic ? args : prepend(obj, args), name);
    }

    /**
     * Checks the arguments against the handle's type, then invokes it. Everything the target throws
     * propagates unchanged; argument problems are reported before the target runs.
     */
    private static Object invokeTarget(MethodHandle mh, Object[] args, String name) {
        Object[] actual = args == null ? new Object[0] : args;
        if (!mh.isVarargsCollector()) {
            checkArguments(mh.type(), actual, name);
        }
        try {
            return mh.invokeWithArguments(actual);
        } catch (Throwable t) {
            throw UnsafeUtil.<RuntimeException>sneakyThrow(t);
        }
    }

    private static void checkArguments(MethodType type, Object[] args, String name) {
        if (type.parameterCount() != args.length) {
            throw new IllegalArgumentException(name + " expects " + type.parameterCount()
                    + " argument(s) " + type + " but got " + args.length);
        }
        for (int i = 0; i < args.length; i++) {
            Class<?> p = type.parameterType(i);
            Object a = args[i];
            boolean ok = p.isPrimitive()
                    ? a != null && widens(primitiveOf(a.getClass()), p)
                    : a == null || p.isInstance(a);
            if (!ok) {
                throw new IllegalArgumentException("Argument " + i + " of " + name + type + " must be "
                        + p.getName() + " but was " + (a == null ? "null" : a.getClass().getName()));
            }
        }
    }

    @SuppressWarnings("unchecked")
    private static <E extends Throwable> E sneakyThrow(Throwable t) throws E {
        throw (E) t;
    }

    private static Class<?> wrap(Class<?> primitive) {
        return MethodType.methodType(primitive).wrap().returnType();
    }

    private static Class<?> primitiveOf(Class<?> wrapper) {
        return MethodType.methodType(wrapper).unwrap().returnType();
    }

    /** Java's primitive identity and widening conversions (JLS 5.1.2), which invokeWithArguments applies. */
    private static boolean widens(Class<?> from, Class<?> to) {
        if (!from.isPrimitive()) return false;
        if (from == to) return true;
        if (from == boolean.class || to == boolean.class || to == char.class) return false;
        if (from == char.class) return to == int.class || to == long.class || to == float.class || to == double.class;
        String order = "BSIJFD";
        int f = order.indexOf(descriptorChar(from));
        int t = order.indexOf(descriptorChar(to));
        return f >= 0 && t > f;
    }

    private static char descriptorChar(Class<?> primitive) {
        if (primitive == byte.class) return 'B';
        if (primitive == short.class) return 'S';
        if (primitive == int.class) return 'I';
        if (primitive == long.class) return 'J';
        if (primitive == float.class) return 'F';
        if (primitive == double.class) return 'D';
        return '?';
    }

    /**
     * Hides fields of {@code containingClass} from reflection by adding them to the JDK's field filter.
     *
     * @param fieldNames names to hide, or {@link #ALL_MEMBERS}
     * @throws UnsupportedOperationException if this JVM's filter cannot be modified
     */
    @SuppressWarnings("unused")
    public static void registerFieldsToFilter(Class<?> containingClass, Set<String> fieldNames) {
        registerFilterInternal(containingClass, fieldNames, "registerFieldsToFilter");
    }

    /**
     * Hides methods of {@code containingClass} from reflection by adding them to the JDK's method filter.
     *
     * @param methodNames names to hide, or {@link #ALL_MEMBERS}
     * @throws UnsupportedOperationException if this JVM's filter cannot be modified
     */
    @SuppressWarnings("unused")
    public static void registerMethodsToFilter(Class<?> containingClass, Set<String> methodNames) {
        registerFilterInternal(containingClass, methodNames, "registerMethodsToFilter");
    }

    /**
     * Creates an instance, preferring the real constructor with the given parameters.
     *
     * <p>If <b>no constructor with exactly these parameter types exists</b>, this falls back to
     * {@link Unsafe#allocateInstance(Class)} and copies the arguments into the first matching declared
     * instance fields <b>in declaration order</b>. The fallback is a best effort: field initializers and
     * the constructor body never run, so the returned object may be partially initialized. Prefer a real
     * constructor whenever one exists.</p>
     *
     * <p>When the constructor exists, it is the only path: an exception thrown by its body propagates
     * unchanged and no fallback instance is created.</p>
     *
     * @param clazz          class to instantiate
     * @param parameterTypes constructor parameter types
     * @param args           constructor arguments
     * @return the new instance
     * @throws IllegalArgumentException if the constructor exists but {@code args} do not match it, or
     *                                  {@code clazz} cannot be instantiated (abstract class, interface)
     * @throws UnsafeAccessException    if the fallback allocation fails
     */
    public static Object forceNewInstance(Class<?> clazz, Class<?>[] parameterTypes, Object... args) {
        MethodHandle constructor;
        try {
            constructor = IMPL_LOOKUP.findConstructor(clazz, MethodType.methodType(void.class, parameterTypes));
        } catch (ReflectiveOperationException noConstructor) {
            return allocateAndFill(clazz, args);
        }
        return invokeTarget(constructor, args, clazz.getName() + ".<init>");
    }

    private static Object allocateAndFill(Class<?> clazz, Object[] args) {
        Object instance = forceAllocateInstance(clazz);
        if (args != null && args.length > 0) {
            Field[] fields = clazz.getDeclaredFields();
            for (int i = 0; i < args.length && i < fields.length; i++) {
                Field field = fields[i];
                Object arg = args[i];
                if (arg != null && !Modifier.isStatic(field.getModifiers())
                        && wrapIfPrimitive(field.getType()).isInstance(arg)) {
                    forceSet(field, instance, arg);
                }
            }
        }
        return instance;
    }

    private static Class<?> wrapIfPrimitive(Class<?> type) {
        return type.isPrimitive() ? wrap(type) : type;
    }

    /**
     * Allocates an instance without running any constructor or field initializer.
     *
     * @param clazz class to instantiate
     * @return the new, zero-initialized instance
     * @throws IllegalArgumentException if {@code clazz} is abstract, an interface, an array or a primitive
     * @throws UnsafeAccessException    if the Unsafe allocation fails
     */
    public static Object forceAllocateInstance(Class<?> clazz) {
        try {
            return JdkAccess.allocateInstance(clazz);
        } catch (InstantiationException e) {
            throw new IllegalArgumentException("Cannot allocate an instance of " + clazz.getName()
                    + " (abstract class, interface, array or primitive)", e);
        } catch (RuntimeException e) {
            throw unsafeFailure("allocateInstance(" + clazz.getName() + ")", e);
        }
    }

    /**
     * Defines a class in the given loader (or in the bootstrap loader when {@code loader} is null).
     *
     * <p>{@code jdk.internal.misc.Unsafe#defineClass} is preferred on Java 9+ because the sun.misc
     * variant is part of the set that JDK 23+ deprecates and JDK 24+ can deny.</p>
     *
     * @param name   binary name of the class
     * @param loader owning loader, {@code null} for the bootstrap loader
     * @param bytes  class file bytes
     * @return the defined class
     * @throws UnsafeAccessException if the JVM rejects the definition (a {@code LinkageError} such as a
     *                               duplicate definition or {@code ClassFormatError} is the cause)
     */
    public static Class<?> defineClass(String name, ClassLoader loader, byte[] bytes) {
        try {
            return JdkAccess.defineClass(name, bytes, loader);
        } catch (RuntimeException | LinkageError e) {
            throw unsafeFailure("defineClass(" + name + ")", e);
        }
    }

    /**
     * {@link JdkAccess} reports failures as plain {@code RuntimeException}s wrapping the JDK's exception:
     * it runs before the bootstrap jar is appended and therefore must not reference any JNIIL class.
     * This translates them at the public boundary.
     */
    private static UnsafeAccessException unsafeFailure(String operation, Throwable t) {
        Throwable cause = (t instanceof RuntimeException && t.getClass() == RuntimeException.class && t.getCause() != null)
                ? t.getCause() : t;
        return new UnsafeAccessException("Unsafe." + operation + " failed via " + JdkAccess.mode() + ": " + cause, cause);
    }

    private static Object[] prepend(Object first, Object[] rest) {
        Object[] result = new Object[rest.length + 1];
        result[0] = first;
        System.arraycopy(rest, 0, result, 1, rest.length);
        return result;
    }

    private static void registerFilterInternal(Class<?> containingClass, Set<String> names, String methodName) {
        try {
            Class<?> c = Class.forName("jdk.internal.reflect.Reflection");
            int javaVersion = DebugUtil.getJavaVersion();

            if (javaVersion >= 9) {
                forceInvokeSlow(c, methodName, MethodType.methodType(void.class, Class.class, Set.class), null, containingClass, names);
            } else {
                String[] namesArray = names.toArray(new String[0]);
                if (methodName.contains("Fields")) {
                    Reflection.registerFieldsToFilter(containingClass, namesArray);
                } else {
                    Reflection.registerMethodsToFilter(containingClass, namesArray);
                }
            }
        } catch (Throwable e) {
            throw new UnsupportedOperationException("Failed to register filter (" + methodName + "). Your Java version may not support this feature. Version: " + DebugUtil.getJavaVersion(), e);
        }
    }

    private static Field findFieldWithBypass(Class<?> c, String name) {
        try {
            return c.getDeclaredField(name);
        } catch (NoSuchFieldException e) {
            return bypassFieldFilter(c, name, e);
        }
    }

    private static Field bypassFieldFilter(Class<?> c, String name, NoSuchFieldException original) {
        try {
            int javaVersion = DebugUtil.getJavaVersion();
            Class<?> reflectionClass = (javaVersion >= 9)
                    ? Class.forName("jdk.internal.reflect.Reflection")
                    : Reflection.class;

            MethodHandle getter = IMPL_LOOKUP.findStaticGetter(reflectionClass, "fieldFilterMap", Map.class);
            @SuppressWarnings("unchecked")
            Map<Class<?>, Object> filterMap = (Map<Class<?>, Object>) getter.invoke();

            Object filterValue = filterMap == null ? null : filterMap.get(c);
            if (filterValue == null) {
                throw notFound(c, name, original);
            }

            return modifyFilterAndGetField(c, name, filterMap, filterValue, original);

        } catch (UnsafeAccessException e) {
            throw e;
        } catch (Throwable ex) {
            throw new UnsafeAccessException("Failed to bypass the reflection filter for field "
                    + c.getName() + "." + name, ex);
        }
    }

    private static Field modifyFilterAndGetField(Class<?> c, String name, Map<Class<?>, Object> filterMap,
                                                 Object filterValue, NoSuchFieldException original) {
        synchronized (FILTER_MAP_LOCK) {
            if (filterValue instanceof String[]) {
                String[] filtered = (String[]) filterValue;
                if (!arrayContains(filtered, name)) {
                    throw notFound(c, name, original);
                }
                String[] newFiltered = arrayRemove(filtered, name);
                filterMap.put(c, newFiltered);
                return getFieldAndRestore(c, name, filterMap, filtered);
            }

            if (filterValue instanceof Set) {
                @SuppressWarnings("unchecked")
                Set<String> filteredSet = (Set<String>) filterValue;
                if (!filteredSet.contains(name)) {
                    throw notFound(c, name, original);
                }
                Set<String> newSet = new HashSet<>(filteredSet);
                newSet.remove(name);
                filterMap.put(c, newSet);
                return getFieldAndRestore(c, name, filterMap, filteredSet);
            }

            throw new UnsafeAccessException("Unsupported reflection filter type " + filterValue.getClass().getName()
                    + " while looking up " + c.getName() + "." + name, original);
        }
    }

    private static Field getFieldAndRestore(Class<?> c, String name, Map<Class<?>, Object> filterMap, Object restoreValue) {
        try {
            clearReflectionData(c);
            return c.getDeclaredField(name);
        } catch (NoSuchFieldException e) {
            throw new UnsafeAccessException("Field " + c.getName() + "." + name
                    + " is still not visible after removing it from the reflection filter", e);
        } finally {
            filterMap.put(c, restoreValue);
            // clear cache again, (apply restore)
            clearReflectionData(c);
        }
    }

    private static UnsafeAccessException notFound(Class<?> c, String name, NoSuchFieldException original) {
        return new UnsafeAccessException("Field " + c.getName() + "." + name
                + " does not exist (it is neither declared nor hidden by the reflection filter)", original);
    }

    private static void clearReflectionData(Class<?> c) {
        try {
            Field rdField = Class.class.getDeclaredField("reflectionData");
            long offset = JdkAccess.objectFieldOffset(rdField);
            JdkAccess.putObject(c, offset, null);
        } catch (NoSuchFieldException ignored) {

        }
    }

    // ---------------------------------------------------------------- version-adaptive Unsafe helpers

    /**
     * @return the field offset, read through {@code jdk.internal.misc.Unsafe} on Java 9+ so that the
     * JDK 24+ {@code --sun-misc-unsafe-memory-access} restriction does not apply
     * @throws UnsafeAccessException if the Unsafe call fails
     */
    public static long objectFieldOffset(Field field) {
        try {
            return JdkAccess.objectFieldOffset(field);
        } catch (RuntimeException e) {
            throw unsafeFailure("objectFieldOffset(" + field + ")", e);
        }
    }

    /**
     * @return the static field offset, read through {@code jdk.internal.misc.Unsafe} on Java 9+
     * @throws UnsafeAccessException if the Unsafe call fails
     */
    public static long staticFieldOffset(Field field) {
        try {
            return JdkAccess.staticFieldOffset(field);
        } catch (RuntimeException e) {
            throw unsafeFailure("staticFieldOffset(" + field + ")", e);
        }
    }

    /**
     * @return the static field base, read through {@code jdk.internal.misc.Unsafe} on Java 9+
     * @throws UnsafeAccessException if the Unsafe call fails
     */
    public static Object staticFieldBase(Field field) {
        try {
            return JdkAccess.staticFieldBase(field);
        } catch (RuntimeException e) {
            throw unsafeFailure("staticFieldBase(" + field + ")", e);
        }
    }

    /**
     * Returns a {@code void (Object base, long offset, value)} writer for the given field type.
     *
     * <p>Used by the shadow subsystem, which has to write {@code @Mutable} fields without going
     * through a {@code VarHandle}. The handle writes with the deepest available Unsafe, so it keeps
     * working on JVMs that deny {@code sun.misc.Unsafe} memory access.</p>
     */
    public static MethodHandle unsafeSetter(Class<?> valueType) throws NoSuchMethodException, IllegalAccessException {
        String name = valueType.isPrimitive() ? "put" + capitalize(valueType.getName()) : "putObject";
        Class<?> parameterType = valueType.isPrimitive() ? valueType : Object.class;
        return IMPL_LOOKUP.findStatic(UnsafeUtil.class, name,
                MethodType.methodType(void.class, Object.class, long.class, parameterType));
    }

    private static String capitalize(String name) {
        return Character.toUpperCase(name.charAt(0)) + name.substring(1);
    }

    // Writer overloads used by unsafeSetter(); they are looked up by name, so the primitive parameter
    // type has to stay identical to the field type. They write raw memory: base and offset must come from
    // staticFieldBase/staticFieldOffset/objectFieldOffset of a field of exactly that type. A failing
    // Unsafe call throws UnsafeAccessException.

    public static void putBoolean(Object base, long offset, boolean value) {
        try {
            JdkAccess.putBoolean(base, offset, value);
        } catch (RuntimeException e) {
            throw unsafeFailure("putBoolean", e);
        }
    }

    public static void putByte(Object base, long offset, byte value) {
        try {
            JdkAccess.putByte(base, offset, value);
        } catch (RuntimeException e) {
            throw unsafeFailure("putByte", e);
        }
    }

    public static void putChar(Object base, long offset, char value) {
        try {
            JdkAccess.putChar(base, offset, value);
        } catch (RuntimeException e) {
            throw unsafeFailure("putChar", e);
        }
    }

    public static void putShort(Object base, long offset, short value) {
        try {
            JdkAccess.putShort(base, offset, value);
        } catch (RuntimeException e) {
            throw unsafeFailure("putShort", e);
        }
    }

    public static void putInt(Object base, long offset, int value) {
        try {
            JdkAccess.putInt(base, offset, value);
        } catch (RuntimeException e) {
            throw unsafeFailure("putInt", e);
        }
    }

    public static void putLong(Object base, long offset, long value) {
        try {
            JdkAccess.putLong(base, offset, value);
        } catch (RuntimeException e) {
            throw unsafeFailure("putLong", e);
        }
    }

    public static void putFloat(Object base, long offset, float value) {
        try {
            JdkAccess.putFloat(base, offset, value);
        } catch (RuntimeException e) {
            throw unsafeFailure("putFloat", e);
        }
    }

    public static void putDouble(Object base, long offset, double value) {
        try {
            JdkAccess.putDouble(base, offset, value);
        } catch (RuntimeException e) {
            throw unsafeFailure("putDouble", e);
        }
    }

    public static void putObject(Object base, long offset, Object value) {
        try {
            JdkAccess.putObject(base, offset, value);
        } catch (RuntimeException e) {
            throw unsafeFailure("putObject", e);
        }
    }

    /**
     * @return a one-line description of the Unsafe access route in use (diagnostics only)
     */
    public static String unsafeAccessMode() {
        return JdkAccess.mode();
    }

    private static boolean arrayContains(String[] array, String target) {
        for (String s : array) {
            if (s.equals(target)) return true;
        }
        return false;
    }

    private static String[] arrayRemove(String[] array, String target) {
        String[] result = new String[array.length - 1];
        int idx = 0;
        for (String s : array) {
            if (!s.equals(target)) {
                result[idx++] = s;
            }
        }
        return result;
    }
}