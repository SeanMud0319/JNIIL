# JNIIL Bootstrap ClassLoader Deployment

## Overview

In modular architectures (OSGi, JPMS, custom classloader isolation), each module has its own ClassLoader. JNIIL injected across module boundaries fails because:

| Scenario                             | Problem                                  |
|--------------------------------------|------------------------------------------|
| Module A has JNIIL, Module B doesn't | `NoClassDefFoundError` in B              |
| Both modules bundle JNIIL            | Two copies loaded → `ClassCastException` |
| Bidirectional injection              | Type mismatch, cannot cast               |

**Root cause:** JNIIL core classes are loaded multiple times by different ClassLoaders.

**Solution:** Put JNIIL core into Bootstrap ClassLoader (parent of all ClassLoaders) → single shared instance across entire JVM.

---

## Bootstrap Flow

```mermaid
flowchart TD
    Start(["Start: Call JNIILBootstrap.install()"]) --> CheckInst{Instrumentation<br/>already set?}
    CheckInst -->|Yes| Done([Complete])
    CheckInst -->|No| NativeAccess["JdkAccess.prepareNativeAccess()<br/>Module.*EnableNativeAccess (JDK24+)<br/>= --enable-native-access"]
    NativeAccess --> Mode{Select Mode}
    
    Mode -->|ATTACH_API| AttachSelf[Dynamic Self-Attach<br/>VirtualMachine.attach]
    Mode -->|NATIVE| NativeGet[Get Instrumentation<br/>via JvmContext]
    
    AttachSelf --> GenAgent[Generate Temp Agent JAR<br/>TempAgent.class]
    GenAgent --> LoadAgent[Load Agent<br/>Obtain Instrumentation]
    LoadAgent --> GotInst[Instrumentation Instance<br/>Acquired]
    NativeGet --> GotInst
    
    GotInst --> LocateJar[Locate JNIIL JAR]
    LocateJar --> LocateDetail["Search Order:<br/>1. CodeSource of JNIILBootstrap.class<br/>2. .m2/repository<br/>3. Gradle cache"]
    
    LocateDetail --> FilterJar[Filter JAR Contents]
    FilterJar --> FilterDetail["Keep:<br/>• functional.MethodInfo<br/>• insn.InsnContext<br/>• functional.internal.*<br/>• annotations.*<br/>• interfaces.*<br/>• monitor.*<br/>• injector.cache.*<br/>• exception.* (except BootstrapException)<br/>• utils.UnsafeUtil / JdkAccess / InjectionUtil / AccessorUtil / DebugUtil<br/>• verify.BytecodeVerifier<br/>• top.nontage.relocated.*<br/><br/>Remove:<br/>• JNIIL, InvokeRedirectInfo (defined explicitly below)<br/>• accessor.*, builder.*, shadow.*<br/>• injector.* (everything else)<br/>• agent.*<br/>• exception.BootstrapException"]
    
    FilterDetail --> AppendBootstrap[instrumentation.appendToBootstrapClassLoaderSearch<br/>Append Filtered JAR]
    
    AppendBootstrap --> DefineCore[Unsafe.defineClass<br/>Define Core Classes to Bootstrap]
    DefineCore --> DefineDetail["Define Classes:<br/>• JNIIL<br/>• JNIIL$InjectionOutputConfig<br/>• MethodInfo<br/>• InsnContext<br/>• InvokeRedirectInfo"]
    
    DefineDetail --> SetInst["Set Instrumentation<br/>JNIIL.setInstrumentation()"]
    
    SetInst --> Verify["Verify & Initialize<br/>JNIILPokaYoke.verifyAndInitialize()"]
    Verify --> Done
    
    Done --> End([End])
```

> `sun.misc.Unsafe` is **no longer patched**: the field/memory access used by JNIIL goes through
> `jdk.internal.misc.Unsafe`, which is reached with a small bridge class that is defined into module
> `jdk.unsupported` at first use (see "Unsafe & Native Access" below).

---

## ClassLoader Architecture Flow

```mermaid
flowchart LR
    subgraph Phase1["Phase 1: Startup"]
        A[JNIILBootstrap<br/>Loaded by AppClassLoader]
    end
    
    subgraph Phase2["Phase 2: JAR Filtering & Appending"]
        D[Original JNIIL JAR]
        E[Filter<br/>Remove Non-Core Classes]
        F[Filtered JAR]
        G[appendToBootstrap<br/>ClassLoaderSearch]
    end
    
    subgraph Phase3["Phase 3: Core Definition"]
        B[Unsafe.defineClass<br/>Define JNIIL Core Classes]
        C[Classes Enter<br/>Bootstrap ClassLoader]
    end
    
    subgraph Phase4["Phase 4: Final State"]
        H[Bootstrap ClassLoader]
        I[AppClassLoader]
        J[Module A<br/>ClassLoader]
        K[Module B<br/>ClassLoader]
    end
    
    A --> D
    D --> E --> F --> G
    G --> B
    B --> C
    C --> H
    H -->|Share Core| I
    H -->|Share Core| J
    H -->|Share Core| K
    
    I -.->|Load Non-Core<br/>accessor, injector, agent, ...| D
```

---

## ClassLoader Responsibility Matrix

```mermaid
flowchart TB
    subgraph Bootstrap["Bootstrap ClassLoader (Shared)"]
        B1["JDK Core Classes<br/>(java.*, javax.*, sun.*)"]
        B2["JNIIL Core Classes<br/>(Defined via Unsafe)"]
        B3["functional.internal.*"]
        B4["annotations.*, interfaces.*"]
        B5["monitor.*, injector.cache.*, exception.*<br/>UnsafeUtil, InjectionUtil, BytecodeVerifier, ..."]
        B6["top.nontage.relocated.*<br/>(Relocated ASM)"]
        B7["javassist.*, org.objectweb.*"]
    end
    
    subgraph App["App / System ClassLoader"]
        A1["Application Code"]
        A2["accessor.*"]
        A3["injector.* (non-functional)"]
        A4["agent.*, builder.*, shadow.*<br/>utils.* not listed in Bootstrap"]
        A5["Other Dependencies"]
    end
    
    subgraph ModuleA["Module A ClassLoader"]
        M1["Module A Business Code"]
        M2["JNIIL Core ← References from Bootstrap"]
        M3["Module A's Own JNIIL<br/>Non-Core Classes (if bundled)"]
    end
    
    subgraph ModuleB["Module B ClassLoader"]
        N1["Module B Business Code"]
        N2["JNIIL Core ← References from Bootstrap"]
        N3["Module B's Own JNIIL<br/>Non-Core Classes (if bundled)"]
    end
    
    Bootstrap -.->|Shared| ModuleA
    Bootstrap -.->|Shared| ModuleB
    Bootstrap -->|Parent| App
```

---

## Key Design Decisions Flowchart

```mermaid
flowchart LR
    subgraph Problem["Root Problem"]
        P1["Multiple ClassLoaders<br/>Load JNIIL Independently"]
        P2["Type Mismatch<br/>ClassCastException"]
    end
    
    subgraph Solution["Solution Strategy"]
        S1["Unsafe.defineClass()<br/>Pre-define to Bootstrap"]
        S2["Filter JAR<br/>Keep Only Core Classes"]
        S3["appendToBootstrap<br/>ClassLoaderSearch"]
    end
    
    subgraph Result["Final Result"]
        R1["Single JNIIL Instance<br/>Shared Across All ClassLoaders"]
        R2["Cross-Module Injection<br/>Type Consistency Guaranteed"]
    end
    
    P1 --> P2
    P2 --> S1 --> S2 --> S3
    S3 --> R1 --> R2
```

---

## What's in Each ClassLoader

The single source of truth is `BootstrapJarBuilder.shouldKeepClass(...)` (which classes enter the
filtered bootstrap jar) plus the explicit `Unsafe.defineClass(...)` list in `JNIILBootstrap`.

### Bootstrap ClassLoader

- JDK core classes (`java.*`, `javax.*`, `sun.*`)
- Defined explicitly via `Unsafe.defineClass`:
  - `top.nontage.jniil.JNIIL`
  - `top.nontage.jniil.JNIIL$InjectionOutputConfig`
  - `top.nontage.jniil.injector.functional.MethodInfo`
  - `top.nontage.jniil.injector.functional.InvokeRedirectInfo`
  - `top.nontage.jniil.injector.insn.InsnContext`
- From the filtered jar:
  - `top.nontage.jniil.injector.functional.internal.*`
  - `top.nontage.jniil.annotations.*`
  - `top.nontage.jniil.interfaces.*`
  - `top.nontage.jniil.monitor.*` (monitor has to reach bootstrap-loaded classes)
  - `top.nontage.jniil.injector.cache.*` (the shared bytecode cache, per-class locks and revert history
    used by every injector, `InvocationMonitor` and `InjectionReverter`; the data itself lives in a
    hidden class defined in a parent-less loader, so it is shared even by separate copies of JNIIL)
  - `top.nontage.jniil.exception.*` except `BootstrapException`
  - `top.nontage.jniil.utils.UnsafeUtil`, `JdkAccess`, `InjectionUtil`, `AccessorUtil`, `DebugUtil`
  - `top.nontage.jniil.verify.BytecodeVerifier`
  - `top.nontage.relocated.*` (relocated ASM/Javassist in the published jar)

> Note: the `utils`/`verify`/`exception`/`injector.cache` entries are transitive dependencies of
> `monitor` and of the injected `ClassLoader` hook, so they must live in bootstrap as well.

### Unsafe & Native Access (Java 9+, JDK 24+)

JDK 23 deprecated the memory-access methods of `sun.misc.Unsafe` and JDK 24 can deny them outright
(`--sun-misc-unsafe-memory-access=deny`); JDK 24 also restricts native library loading
(`--enable-native-access`, JEP 472). JNIIL therefore never patches `sun.misc.Unsafe` (the old
`UnsafeTransformer` is gone) and needs no start-up flag:

1. `JdkAccess` calls `MethodHandles.privateLookupIn(sun.misc.Unsafe.class, lookup())`. That works
   without any flag because `jdk.unsupported` opens `sun.misc` unconditionally.
2. Through that lookup it defines `sun.misc.JNIILAccess` — a two-method bridge — into module
   `jdk.unsupported`. The bridge is the only code allowed to call
   `jdk.internal.misc.Unsafe.getUnsafe()` (a qualified export from `java.base`), and it reads
   `MethodHandles.Lookup.IMPL_LOOKUP` with the internal Unsafe, so the reflective field filter is
   never touched.
3. Every offset/read/write JNIIL performs (`objectFieldOffset`, `staticFieldBase/Offset`,
   `allocateInstance`, `getX`/`putX`, `defineClass`) is dispatched to the internal Unsafe through
   cached `MethodHandle`s built from `IMPL_LOOKUP`, which skips the module access checks.
4. `install()` grants native access before anything loads `JvmContext`'s native library, using
   `Module.*EnableNativeAccessToAllUnnamed()` (JDK 24+), the programmatic equivalent of
   `--enable-native-access=ALL-UNNAMED`.

Java 8 has no internal Unsafe and no such restrictions, so `UnsafeUtil.unsafe` keeps exposing
`sun.misc.Unsafe` there (and on 9+ as well, for API compatibility) — only JNIIL's own field access is
routed through the internal implementation. `UnsafeUtil.unsafeAccessMode()` reports which route is
active.

Verified on JDK 26 with `--sun-misc-unsafe-memory-access=deny --illegal-native-access=deny`:
`install()` succeeds, field access works, and neither the JEP 471 nor the JEP 472 warning is printed.
Before the rewrite, `--sun-misc-unsafe-memory-access=deny` failed while acquiring `IMPL_LOOKUP`
(`UnsupportedOperationException: staticFieldOffset`) and `--illegal-native-access=deny` made
`MODE.NATIVE` unusable.

### `MODE.NATIVE` and `JAVA_HOME`

`jvm-context` loads `libinstrument` from the directory of the running JVM first and only then from
`JAVA_HOME`. With `jvm-context` 1.0.0 and 1.1.0, JNIIL's CI still saw `Agent_OnAttach` fail with `-2` on
Linux when the test JVM (the Java 8 toolchain) differed from `JAVA_HOME`, and JNIIL then reported
`MODE.NATIVE is not available on this platform (…)`.

`jvm-context` 1.1.1 (used since JNIIL 2.0.2) ships libraries built by CI. Its CI tests every platform and
Java version with `JAVA_HOME` pointing at a different JDK than the test JVM, and its Linux search also
covers a Java 8 started through `jre/bin/java`.

- JNIIL's own test suite still runs on the JVM that runs Gradle instead of on the Java 8 toolchain
  (`build.gradle` sets `javaLauncher` to the Gradle JVM); the compiled output still targets Java 8.
- If `install()` still reports `-2`, start the process with `JAVA_HOME` pointing at the JDK that runs it,
  or use `MODE.ATTACH_API` (needs `-Djdk.attach.allowAttachSelf=true`).

### Default / App ClassLoader

- `top.nontage.jniil.accessor.*`
- `top.nontage.jniil.injector.*` (everything except the classes listed above)
- `top.nontage.jniil.agent.*`
- `top.nontage.jniil.builder.*`, `top.nontage.jniil.shadow.*`
- the other `top.nontage.jniil.utils.*` classes
- `top.nontage.jniil.exception.BootstrapException`
- Application code and dependencies

### Module ClassLoaders (A, B, ...)

- Module-specific code
- References JNIIL core from Bootstrap (shared)
- Own copy of JNIIL non-core classes if bundled

---

## Key Design Decisions

### Why is the filtered JAR appended **before** the core classes are defined?

`appendToBootstrapClassLoaderSearch()` only affects **future** class loading: the bootstrap loader can
only find the JNIIL classes once the jar is on its search path. After that, `Unsafe.defineClass()` is
used for the handful of core classes so that a copy loaded earlier by a child ClassLoader cannot win.

### Why is `BootstrapException` not in the bootstrap jar?

`install()` can fail before `appendToBootstrapClassLoaderSearch()` has run. Throwing or catching a
`JNIILException` at that point would make the application loader load the whole exception hierarchy
itself; after the jar is appended, the bootstrap loader has its own copies, and `catch (InjectionException e)`
in application code would no longer match what JNIIL throws. So `BootstrapException` extends
`IllegalStateException` (a JDK type) and is excluded from the jar, and `JNIILBootstrap`,
`LibraryJarFinder` and `JdkAccess` never refer to other JNIIL exception types.

The same rule applies to application code: the class that calls `install()` must not name JNIIL types
(fields, locals, `catch` clauses), because the verifier may load them while loading that class, before
`install()` runs. `JNIILPokaYoke` detects such a copy afterwards and fails with a `BootstrapException`
that names the class.

### Why `inject(Object)` instead of `inject(Injectable)`?

If parameter is `Injectable`, method signature resolution requires loading the `Injectable` interface. In Bootstrap environment, `Injectable` may not be in Bootstrap's search path → `NoClassDefFoundError`. Using `Object` defers type checking until method body executes.

### Should `Instrumentation` be cached in a static field?

No. Every class fetches it through `JNIIL.getInstrumentation()` at the point of use (the injectors,
`InvocationMonitor`, `InjectionReverter`, `LocalVariableTableFiller` and `ShadowTransformer` each have a
small `inst()` helper). A `static final` field would be initialized together with its class; if that
happens before `install()` succeeded (for example between a failed and a retried install),
`getInstrumentation()` throws `IllegalStateException` and the JVM marks the class as unusable for the rest
of its life (`NoClassDefFoundError` on every later use).

---

## Summary

- **Problem:** Multiple ClassLoaders → Multiple JNIIL copies → Type mismatch
- **Solution:** Put JNIIL core in Bootstrap → Single shared instance
- **How:** `Unsafe.defineClass()` + Filtered JAR + `appendToBootstrapClassLoaderSearch()`
- **Result:** All ClassLoaders share the same JNIIL core
- **Key:** `install()` must be called **BEFORE** any JNIIL API usage