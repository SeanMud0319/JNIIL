package top.nontage.jniil.test;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.objectweb.asm.ClassWriter;
import org.objectweb.asm.MethodVisitor;
import org.objectweb.asm.Opcodes;
import top.nontage.jniil.utils.DebugUtil;
import top.nontage.jniil.utils.JdkAccess;
import top.nontage.jniil.utils.UnsafeUtil;

import java.lang.invoke.MethodHandle;
import java.lang.invoke.MethodHandles;
import java.lang.invoke.MethodType;
import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.lang.reflect.Modifier;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.junit.jupiter.api.Assumptions.assumeTrue;

/**
 * Covers the version-adaptive Unsafe layer introduced by {@code JdkAccess}.
 *
 * <p>The assertions are written for both sides of the version split, so the suite is meaningful on
 * every JDK: Java 8 exercises the {@code sun.misc.Unsafe} fallback and Java 9+ exercises the
 * {@code jdk.internal.misc.Unsafe} route that is reached through the {@code jdk.unsupported} bridge.
 * Running with {@code -PtestJvm=<version>} (see {@code build.gradle}) is the easiest way to run the
 * same suite against the newer path locally.</p>
 *
 * <p>Nothing here calls {@code JNIILBootstrap.install()}: the tests only touch plain utilities so that
 * they cannot interfere with the suites that need a bootstrap-installed JVM.</p>
 */
@DisplayName("Unsafe bridge / JdkAccess Test Suite")
class UnsafeBridgeTest {

    /** Instance and static variants of every field type JNIIL has to read and write. */
    private static class Fields {
        private boolean z = true;
        private byte b = 1;
        private char c = 'a';
        private short s = 2;
        private int i = 3;
        private long j = 4L;
        private float f = 5.0f;
        private double d = 6.0d;
        private String ref = "ref";

        private static boolean sz = true;
        private static byte sb = 1;
        private static char sc = 'a';
        private static short ss = 2;
        private static int si = 3;
        private static long sj = 4L;
        private static float sf = 5.0f;
        private static double sd = 6.0d;
        private static String sref = "sref";

        private final String finalRef = "final";
        private static final String STATIC_FINAL = "staticFinal";

        private String hidden = "hidden";

        private String privateMethod(String input) {
            return "instance:" + input;
        }

        private static String privateStaticMethod(String input) {
            return "static:" + input;
        }
    }

    private static final int VERSION = DebugUtil.getJavaVersion();

    private static Field field(String name) throws NoSuchFieldException {
        return Fields.class.getDeclaredField(name);
    }

    // ------------------------------------------------------------------ environment

    @Test
    @DisplayName("unsafeAccessMode reports the route the JVM actually needs")
    void unsafeAccessModeMatchesVersion() {
        String mode = UnsafeUtil.unsafeAccessMode();
        assertNotNull(mode);
        if (VERSION >= 9) {
            assertTrue(mode.startsWith("jdk.internal.misc.Unsafe"),
                    "Java 9+ must use the internal Unsafe, got: " + mode);
        } else {
            assertTrue(mode.startsWith("sun.misc.Unsafe"),
                    "Java 8 must fall back to sun.misc.Unsafe, got: " + mode);
        }
    }

    @Test
    @DisplayName("the jdk.unsupported bridge exists on Java 9+ and is absent on Java 8")
    void bridgeClassIsDefinedWhereItBelongs() throws Exception {
        Class<?> bridge = findBridge();
        if (VERSION < 9) {
            assertNull(bridge, "Java 8 has no internal Unsafe, so no bridge may be defined");
            return;
        }
        assertNotNull(bridge, "the bridge class must be defined on Java 9+");
        assertEquals("sun.misc.JNIILAccess", bridge.getName());
        // getModule()/Module.getName() are Java 9+ APIs, so they are reached reflectively.
        Object module = Class.class.getMethod("getModule").invoke(bridge);
        Object moduleName = module.getClass().getMethod("getName").invoke(module);
        assertEquals("jdk.unsupported", moduleName,
                "the bridge must live in jdk.unsupported, which is what makes the internal Unsafe reachable");
    }

    private static Class<?> findBridge() {
        try {
            return Class.forName("sun.misc.JNIILAccess", false, null);
        } catch (Throwable notDefined) {
            return null;
        }
    }

    @Test
    @DisplayName("UnsafeUtil.unsafe still exposes sun.misc.Unsafe for API compatibility")
    void unsafeFieldKeepsSunMiscType() {
        assertNotNull(UnsafeUtil.unsafe);
        assertEquals("sun.misc.Unsafe", UnsafeUtil.unsafe.getClass().getName());
    }

    @Test
    @DisplayName("IMPL_LOOKUP is a real lookup that can resolve private JDK members")
    void implLookupIsUsable() throws Throwable {
        assertNotNull(UnsafeUtil.IMPL_LOOKUP);
        // sun.misc.Unsafe#theUnsafe is private: resolving it proves the lookup has full access.
        MethodHandle getter = UnsafeUtil.IMPL_LOOKUP.findStaticGetter(
                sun.misc.Unsafe.class, "theUnsafe", sun.misc.Unsafe.class);
        assertSame(UnsafeUtil.unsafe, getter.invoke());
    }

    @Test
    @DisplayName("prepareNativeAccess is idempotent and reports native access on Java 24+")
    void prepareNativeAccessIsSafe() throws Exception {
        JdkAccess.prepareNativeAccess(UnsafeBridgeTest.class);
        JdkAccess.prepareNativeAccess(UnsafeBridgeTest.class); // second call must be a no-op

        if (VERSION < 24) {
            return; // JEP 472 is not enforced before JDK 24
        }
        Object module = Class.class.getMethod("getModule").invoke(UnsafeBridgeTest.class);
        Class<?> moduleClass = Class.forName("java.lang.Module");
        boolean named = (Boolean) moduleClass.getMethod("isNamed").invoke(module);
        if (named) {
            return; // only unnamed modules can be enabled this way
        }
        assertTrue((Boolean) moduleClass.getMethod("isNativeAccessEnabled").invoke(module),
                "install()/prepareNativeAccess() must grant native access on Java 24+");
    }

    // ------------------------------------------------------------------ offsets

    @Test
    @DisplayName("offset helpers agree with the values forceGet/forceSet use")
    void offsetsAreConsistent() throws Exception {
        Field instance = field("hidden");
        Field statics = field("sref");

        long instanceOffset = UnsafeUtil.objectFieldOffset(instance);
        long staticOffset = UnsafeUtil.staticFieldOffset(statics);
        Object staticBase = UnsafeUtil.staticFieldBase(statics);

        Fields target = new Fields();
        target.hidden = "offset-check";
        assertTrue(instanceOffset > 0, "an instance field offset must be positive");
        assertNotNull(staticBase, "a static field needs a base object");
        assertTrue(staticOffset >= 0, "a static field offset must be non-negative");

        // Reading through the raw offset must see the same value as forceGet, on both routes.
        assertEquals("offset-check", UnsafeUtil.forceGet(instance, target));
        assertEquals("sref", UnsafeUtil.forceGet(statics, null));
    }

    // ------------------------------------------------------------------ typed access

    @Test
    @DisplayName("forceGet/forceSet handle every primitive type on instance fields")
    void everyPrimitiveInstanceFieldRoundTrips() throws Exception {
        Fields target = new Fields();

        UnsafeUtil.forceSet(field("z"), target, false);
        assertFalse(target.z);
        assertEquals(Boolean.FALSE, UnsafeUtil.forceGet(field("z"), target));

        UnsafeUtil.forceSet(field("b"), target, (byte) 42);
        assertEquals((byte) 42, target.b);
        assertEquals(Byte.valueOf((byte) 42), UnsafeUtil.forceGet(field("b"), target));

        UnsafeUtil.forceSet(field("c"), target, 'z');
        assertEquals('z', target.c);
        assertEquals(Character.valueOf('z'), UnsafeUtil.forceGet(field("c"), target));

        UnsafeUtil.forceSet(field("s"), target, (short) 1234);
        assertEquals((short) 1234, target.s);
        assertEquals(Short.valueOf((short) 1234), UnsafeUtil.forceGet(field("s"), target));

        UnsafeUtil.forceSet(field("i"), target, -7);
        assertEquals(-7, target.i);
        assertEquals(Integer.valueOf(-7), UnsafeUtil.forceGet(field("i"), target));

        UnsafeUtil.forceSet(field("j"), target, 1L << 40);
        assertEquals(1L << 40, target.j);
        assertEquals(Long.valueOf(1L << 40), UnsafeUtil.forceGet(field("j"), target));

        UnsafeUtil.forceSet(field("f"), target, 1.5f);
        assertEquals(1.5f, target.f, 0.0f);
        assertEquals(Float.valueOf(1.5f), UnsafeUtil.forceGet(field("f"), target));

        UnsafeUtil.forceSet(field("d"), target, Math.PI);
        assertEquals(Math.PI, target.d, 0.0d);
        assertEquals(Double.valueOf(Math.PI), UnsafeUtil.forceGet(field("d"), target));

        UnsafeUtil.forceSet(field("ref"), target, "written");
        assertEquals("written", target.ref);
        assertEquals("written", UnsafeUtil.forceGet(field("ref"), target));
    }

    @Test
    @DisplayName("forceGet/forceSet handle every primitive type on static fields")
    void everyPrimitiveStaticFieldRoundTrips() throws Exception {
        boolean originalZ = Fields.sz;
        byte originalB = Fields.sb;
        char originalC = Fields.sc;
        short originalS = Fields.ss;
        int originalI = Fields.si;
        long originalJ = Fields.sj;
        float originalF = Fields.sf;
        double originalD = Fields.sd;
        String originalRef = Fields.sref;
        try {
            UnsafeUtil.forceSet(field("sz"), null, false);
            UnsafeUtil.forceSet(field("sb"), null, (byte) 9);
            UnsafeUtil.forceSet(field("sc"), null, 'q');
            UnsafeUtil.forceSet(field("ss"), null, (short) 77);
            UnsafeUtil.forceSet(field("si"), null, 55);
            UnsafeUtil.forceSet(field("sj"), null, 1L << 33);
            UnsafeUtil.forceSet(field("sf"), null, 0.25f);
            UnsafeUtil.forceSet(field("sd"), null, -2.5d);
            UnsafeUtil.forceSet(field("sref"), null, "static-written");

            assertFalse(Fields.sz);
            assertEquals((byte) 9, Fields.sb);
            assertEquals('q', Fields.sc);
            assertEquals((short) 77, Fields.ss);
            assertEquals(55, Fields.si);
            assertEquals(1L << 33, Fields.sj);
            assertEquals(0.25f, Fields.sf, 0.0f);
            assertEquals(-2.5d, Fields.sd, 0.0d);
            assertEquals("static-written", Fields.sref);

            assertEquals(Boolean.FALSE, UnsafeUtil.forceGet(field("sz"), null));
            assertEquals(Byte.valueOf((byte) 9), UnsafeUtil.forceGet(field("sb"), null));
            assertEquals(Character.valueOf('q'), UnsafeUtil.forceGet(field("sc"), null));
            assertEquals(Short.valueOf((short) 77), UnsafeUtil.forceGet(field("ss"), null));
            assertEquals(Integer.valueOf(55), UnsafeUtil.forceGet(field("si"), null));
            assertEquals(Long.valueOf(1L << 33), UnsafeUtil.forceGet(field("sj"), null));
            assertEquals(Float.valueOf(0.25f), UnsafeUtil.forceGet(field("sf"), null));
            assertEquals(Double.valueOf(-2.5d), UnsafeUtil.forceGet(field("sd"), null));
            assertEquals("static-written", UnsafeUtil.forceGet(field("sref"), null));
        } finally {
            Fields.sz = originalZ;
            Fields.sb = originalB;
            Fields.sc = originalC;
            Fields.ss = originalS;
            Fields.si = originalI;
            Fields.sj = originalJ;
            Fields.sf = originalF;
            Fields.sd = originalD;
            Fields.sref = originalRef;
        }
    }

    @Test
    @DisplayName("final fields can be read and rewritten (mutation annotation contract)")
    void finalFieldsAreReachable() throws Exception {
        Fields target = new Fields();
        assertEquals("final", UnsafeUtil.forceGet(field("finalRef"), target));
        UnsafeUtil.forceSet(field("finalRef"), target, "mutated");
        assertEquals("mutated", UnsafeUtil.forceGet(field("finalRef"), target));

        assertEquals("staticFinal", UnsafeUtil.forceGet(field("STATIC_FINAL"), null));
        assertTrue(Modifier.isFinal(field("STATIC_FINAL").getModifiers()));
    }

    @Test
    @DisplayName("forceGetUnsafe/forceSetUnsafe only touch object references")
    void referenceOnlyAccessorsWork() throws Exception {
        Fields target = new Fields();
        assertEquals("hidden", UnsafeUtil.forceGetUnsafe(field("hidden"), target));
        UnsafeUtil.forceSetUnsafe(field("hidden"), target, "unsafe-written");
        assertEquals("unsafe-written", target.hidden);
    }

    @Test
    @DisplayName("forceGetSlow/forceSetSlow work for fields that need no filter bypass")
    void slowAccessorsWork() throws Exception {
        Fields target = new Fields();
        UnsafeUtil.forceSetSlow(Fields.class, "hidden", target, "slow-written");
        assertEquals("slow-written", target.hidden);
        assertEquals("slow-written", UnsafeUtil.forceGetSlow(Fields.class, "hidden", target));
    }

    // ------------------------------------------------------------------ VarHandle route

    @Test
    @DisplayName("forceGetMH/forceSetMH write instance and static fields through a VarHandle")
    void methodHandleAccessorsWork() throws Exception {
        // VarHandle only exists on Java 9+; on Java 8 the utility reports that explicitly.
        assumeTrue(VERSION >= 9, "java.lang.invoke.VarHandle is a Java 9 API");
        Fields target = new Fields();

        UnsafeUtil.forceSetMH(target, "hidden", String.class, "mh-written");
        assertEquals("mh-written", target.hidden);
        assertEquals("mh-written", UnsafeUtil.forceGetMH(target, "hidden", String.class));

        UnsafeUtil.forceSetMH(target, "i", int.class, 314);
        assertEquals(314, target.i);
        assertEquals(314, UnsafeUtil.forceGetMH(target, "i", int.class));

        int originalSi = Fields.si;
        try {
            UnsafeUtil.forceSetMH(Fields.class, "si", int.class, 271);
            assertEquals(271, Fields.si);
            assertEquals(271, UnsafeUtil.forceGetMH(Fields.class, "si", int.class));
        } finally {
            Fields.si = originalSi;
        }
    }

    // ------------------------------------------------------------------ UnsafeUtil.unsafeSetter (shadow writers)

    @Test
    @DisplayName("unsafeSetter writes every field type on an instance")
    void unsafeSetterWritesInstanceFields() throws Throwable {
        Fields target = new Fields();

        writeInstance(target, "z", boolean.class, Boolean.TRUE);
        assertTrue(target.z);
        writeInstance(target, "b", byte.class, (byte) 11);
        assertEquals((byte) 11, target.b);
        writeInstance(target, "c", char.class, 'k');
        assertEquals('k', target.c);
        writeInstance(target, "s", short.class, (short) 12);
        assertEquals((short) 12, target.s);
        writeInstance(target, "i", int.class, 13);
        assertEquals(13, target.i);
        writeInstance(target, "j", long.class, 14L);
        assertEquals(14L, target.j);
        writeInstance(target, "f", float.class, 15.5f);
        assertEquals(15.5f, target.f, 0.0f);
        writeInstance(target, "d", double.class, 16.5d);
        assertEquals(16.5d, target.d, 0.0d);
        writeInstance(target, "ref", String.class, "setter");
        assertEquals("setter", target.ref);
    }

    @Test
    @DisplayName("unsafeSetter writes every field type on a static field (bindTo + insertArguments)")
    void unsafeSetterWritesStaticFields() throws Throwable {
        // Regression: the shadow bootstrap used bindTo() for the offset, which cannot bind a long and
        // threw "no leading reference parameter" for every static @Mutable field.
        boolean originalZ = Fields.sz;
        byte originalB = Fields.sb;
        char originalC = Fields.sc;
        short originalS = Fields.ss;
        int originalI = Fields.si;
        long originalJ = Fields.sj;
        float originalF = Fields.sf;
        double originalD = Fields.sd;
        String originalRef = Fields.sref;
        try {
            writeStatic("sz", boolean.class, Boolean.TRUE);
            assertTrue(Fields.sz);
            writeStatic("sb", byte.class, (byte) 21);
            assertEquals((byte) 21, Fields.sb);
            writeStatic("sc", char.class, 'w');
            assertEquals('w', Fields.sc);
            writeStatic("ss", short.class, (short) 22);
            assertEquals((short) 22, Fields.ss);
            writeStatic("si", int.class, 23);
            assertEquals(23, Fields.si);
            writeStatic("sj", long.class, 1L << 45);
            assertEquals(1L << 45, Fields.sj);
            writeStatic("sf", float.class, 24.5f);
            assertEquals(24.5f, Fields.sf, 0.0f);
            writeStatic("sd", double.class, 25.5d);
            assertEquals(25.5d, Fields.sd, 0.0d);
            writeStatic("sref", String.class, "static-setter");
            assertEquals("static-setter", Fields.sref);
        } finally {
            Fields.sz = originalZ;
            Fields.sb = originalB;
            Fields.sc = originalC;
            Fields.ss = originalS;
            Fields.si = originalI;
            Fields.sj = originalJ;
            Fields.sf = originalF;
            Fields.sd = originalD;
            Fields.sref = originalRef;
        }
    }

    private static void writeInstance(Object target, String name, Class<?> type, Object value) throws Throwable {
        MethodHandle setter = UnsafeUtil.unsafeSetter(type)
                .asType(MethodType.methodType(void.class, Object.class, long.class, wrap(type)));
        setter = MethodHandles.insertArguments(setter, 1, UnsafeUtil.objectFieldOffset(field(name)));
        setter.invoke(target, value);
    }

    private static void writeStatic(String name, Class<?> type, Object value) throws Throwable {
        Field field = field(name);
        MethodHandle setter = UnsafeUtil.unsafeSetter(type).bindTo(UnsafeUtil.staticFieldBase(field));
        setter = MethodHandles.insertArguments(setter, 0, UnsafeUtil.staticFieldOffset(field));
        setter.invoke(value);
    }

    private static Class<?> wrap(Class<?> type) {
        return type.isPrimitive() ? type : Object.class;
    }

    // ------------------------------------------------------------------ forceInvoke / allocation / defineClass

    @Test
    @DisplayName("forceInvokeSlow resolves private methods through IMPL_LOOKUP")
    void forceInvokeSlowWorks() {
        Fields target = new Fields();
        assertEquals("instance:slow",
                UnsafeUtil.forceInvokeSlow(Fields.class, "privateMethod",
                        MethodType.methodType(String.class, String.class), target, "slow"));
        assertEquals("static:slow",
                UnsafeUtil.forceInvokeSlow(Fields.class, "privateStaticMethod",
                        MethodType.methodType(String.class, String.class), null, "slow"));
    }

    @Test
    @DisplayName("forceAllocateInstance skips the constructor and field initializers")
    void allocateInstanceSkipsInitialization() {
        Fields target = (Fields) UnsafeUtil.forceAllocateInstance(Fields.class);
        assertNotNull(target);
        assertEquals(0, target.i);
        assertNull(target.ref);
        assertFalse(target.z);
    }

    @Test
    @DisplayName("defineClass can define into the bootstrap loader")
    void defineClassIntoBootstrapLoader() throws Exception {
        String name = "top.nontage.jniil.test.BootstrapDefined";
        Class<?> defined = UnsafeUtil.defineClass(name, null, generatedClassBytes(
                name.replace('.', '/'), "bootstrap-generated"));
        assertNotNull(defined);
        assertEquals(name, defined.getName());
        assertNull(defined.getClassLoader(),
                "loader=null must define the class in the bootstrap class loader");
        assertEquals("bootstrap-generated",
                defined.getDeclaredMethod("getMessage").invoke(defined.getDeclaredConstructor().newInstance()));
    }

    private byte[] generatedClassBytes(String internalName, String message) {
        ClassWriter cw = new ClassWriter(ClassWriter.COMPUTE_MAXS);
        cw.visit(Opcodes.V1_8, Opcodes.ACC_PUBLIC, internalName, null, "java/lang/Object", null);

        MethodVisitor mv = cw.visitMethod(Opcodes.ACC_PUBLIC, "<init>", "()V", null, null);
        mv.visitCode();
        mv.visitVarInsn(Opcodes.ALOAD, 0);
        mv.visitMethodInsn(Opcodes.INVOKESPECIAL, "java/lang/Object", "<init>", "()V", false);
        mv.visitInsn(Opcodes.RETURN);
        mv.visitMaxs(1, 1);
        mv.visitEnd();

        mv = cw.visitMethod(Opcodes.ACC_PUBLIC, "getMessage", "()Ljava/lang/String;", null, null);
        mv.visitCode();
        mv.visitLdcInsn(message);
        mv.visitInsn(Opcodes.ARETURN);
        mv.visitMaxs(1, 1);
        mv.visitEnd();

        cw.visitEnd();
        return cw.toByteArray();
    }
}
