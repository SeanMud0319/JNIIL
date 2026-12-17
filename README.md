![Maven Central](https://img.shields.io/maven-central/v/top.nontage/jniil?label=Maven%20Central)
![CI](https://github.com/SeanMud0319/JNIIL/actions/workflows/ci.yml/badge.svg)
![License](https://img.shields.io/github/license/seanmud0319/jniil)

# JNIIL - Java Non-intrusive Instrumentation Library

## Overview

JNIIL is a runtime dynamic instrumentation library for Java. It provides powerful bytecode manipulation capabilities
with a clean, developer-friendly API. The library enables runtime method modification, AOP-style method interception,
and zero-overhead reflection replacement.

---

## Java Version Supported

| Version |                                     Status                                     |
|:--------|:------------------------------------------------------------------------------:|
| Java 8  | ![CI](https://github.com/SeanMud0319/JNIIL/actions/workflows/ci.yml/badge.svg) |
| Java 11 | ![CI](https://github.com/SeanMud0319/JNIIL/actions/workflows/ci.yml/badge.svg) |
| Java 17 | ![CI](https://github.com/SeanMud0319/JNIIL/actions/workflows/ci.yml/badge.svg) |
| Java 21 | ![CI](https://github.com/SeanMud0319/JNIIL/actions/workflows/ci.yml/badge.svg) |
| Java 22 | ![CI](https://github.com/SeanMud0319/JNIIL/actions/workflows/ci.yml/badge.svg) |
| Java 25 | ![CI](https://github.com/SeanMud0319/JNIIL/actions/workflows/ci.yml/badge.svg) |
| Java 26 | ![CI](https://github.com/SeanMud0319/JNIIL/actions/workflows/ci.yml/badge.svg) |

## Table of Contents

- [Core Features](#core-features)
- [Installation](#installation)
- [Quick Start](#quick-start)
- [Core Components](#core-components)
    - [Injector](#injector)
        - [StandardMethodInjector](#standardmethodinjector)
        - [InstructionInjector](#instructioninjector)
        - [FunctionalInjector](#functionalinjector)
    - [Monitor](#monitor)
    - [Accessor](#accessor)
- [Additional APIs](#additional-apis)
- [Error Handling](#error-handling)
- [Reverting Injections](#reverting-injections)
- [IntelliJ Plugin](#intellij-plugin)
- [Project Structure](#project-structure)
- [Build & Test](#build--test)
- [License](#license)

---

## Core Features

| Feature      | Description                                                                         |
|--------------|-------------------------------------------------------------------------------------|
| **Inject**   | Dynamically modify method bodies at runtime                                         |
| **Monitor**  | Intercept method entries to retrieve caller and method metadata (AOP-style)         |
| ~~Shadow~~   | ~~Create shadow classes that synchronize with actual runtime classes~~ (Deprecated) |
| **Accessor** | Ultra-high-performance reflection replacement with direct-call speed                |

---

## Installation

### Gradle

```gradle
dependencies {
    implementation("top.nontage:jniil:2.0.2")
}
```

### Maven

```xml

<dependency>
    <groupId>top.nontage</groupId>
    <artifactId>jniil</artifactId>
    <version>2.0.2</version>
</dependency>
```

---

## Quick Start

```java
import top.nontage.jniil.agent.JNIILBootstrap;

public class Main {
    public static void main(String[] args) {
        // Initialization - must be the very first statement
        JNIILBootstrap.install(JNIILBootstrap.MODE.NATIVE);

        // Your code here...
    }
}
```

`JNIILBootstrap.install(...)` must run **before** any other JNIIL class is touched, otherwise the core
classes end up in the wrong classloader and JNIIL aborts with an explanatory error. Keep the class that
calls `install()` free of JNIIL types (no fields, locals or `catch` clauses of JNIIL classes); if
installation fails, `install()` throws a `BootstrapException`, which is an `IllegalStateException`.

### Choosing a mode

| Mode         | Requirements                                                                                                   |
|--------------|----------------------------------------------------------------------------------------------------------------|
| `NATIVE`     | Bundled JVM natives: **Windows x86-64**, **Linux x86-64** and **macOS arm64 (Apple Silicon)** only. No JVM flags needed. |
| `ATTACH_API` | Self-attach must be allowed: `-Djdk.attach.allowAttachSelf=true`. On Java 9+ some JVMs also need the `--add-opens` flags listed in the `JNIILBootstrap` javadoc. |

On any other platform (Intel Macs, Linux arm64, Alpine, minimal JREs) `NATIVE` reports a clear error; use
`ATTACH_API` there, or build `jvm-context` with a native library for that platform.

---

## Core Components

### Injector

Modifies method bodies at runtime. JNIIL provides three types of injectors based on your technical needs.

#### StandardMethodInjector

**Powered by Javassist.** Perfect for line-number-based, straightforward injections. Less suited for highly complex
method structures.

**Example:**

```java
import javassist.CtMethod;
import top.nontage.jniil.annotations.Before;
import top.nontage.jniil.annotations.InjectMethodInfo;
import top.nontage.jniil.interfaces.Injectable;

public class MyInjector implements Injectable {

    @InjectMethodInfo(
            targetType = MyTarget.class,
            targetMethodName = "printInfo"
    )
    @Before
    @Override
    public String getInjectSourceCode(CtMethod ctMethod) {
        return "System.out.println(\"Hello World\");";
    }
}

// Usage
StandardMethodInjector injector = new StandardMethodInjector();
injector.inject(new MyInjector());
```

**When to use:** Simple injections, prefer writing raw Java source strings.

---

#### InstructionInjector

**Fully built on top of ASM.** Allows precise, low-level modifications at any arbitrary bytecode instruction. Requires a
solid understanding of JVM bytecode.

**Example:**

```java
import org.objectweb.asm.tree.*;
import top.nontage.jniil.annotations.At;
import top.nontage.jniil.annotations.InjectMethodInfo;
import top.nontage.jniil.injector.insn.InsnContext;
import top.nontage.jniil.interfaces.InsnInjectable;

import static org.objectweb.asm.Opcodes.*;

public class MyInstructionInjector implements InsnInjectable {

    @InjectMethodInfo(
            targetType = MyTarget.class,
            targetMethodName = "process",
            targetMethodParamTypes = {int.class}
    )
    // Anchor on the first BIPUSH and insert the extra instructions after it.
    @At(opcode = BIPUSH, shiftAfter = true)
    @Override
    public InsnList apply(InsnContext ctx, InsnList insns) {
        // Replaces the pushed constant: push the new value, then drop the old one.
        // (Use type matching IntInsnNode for BIPUSH; VarInsnNode is only for *LOAD/*STORE.)
        insns.add(new IntInsnNode(BIPUSH, 5));
        insns.add(new InsnNode(POP));
        return insns;
    }
}
```

> The `MyTarget` referenced above is your own target class, e.g.
> `class MyTarget { int process(int value) { return value * 2; } }`.

**When to use:** Need precise control over individual bytecode instructions, understand JVM opcodes.

---

#### FunctionalInjector

**(Highly Recommended)** Merges the strengths of both worlds. An event-driven injector that simplifies data extraction
and supports seamless injection points based on either line numbers or specific instruction blocks.

**Example:**

```java
import top.nontage.jniil.annotations.*;
import top.nontage.jniil.injector.functional.MethodInfo;
import top.nontage.jniil.interfaces.FunctionalInjectable;

public class MyHooks implements FunctionalInjectable {

    @InjectMethodInfo(
            targetType = MyTarget.class,
            targetMethodName = "login",
            targetMethodParamTypes = {String.class}
    )
    @Before
    public static void beforeLogin(MethodInfo info) {
        String password = info.getArgument(0);
        System.out.println("Password: " + password);
    }

    @InjectMethodInfo(
            targetType = MyTarget.class,
            targetMethodName = "login",
            targetMethodParamTypes = {String.class}
    )
    @At(line = 24, shiftAfter = true)
    @Capture({"attempts", "matched"})
    public static void atLoginState(MethodInfo info) {
        int attempts = info.getLocal("attempts");
        boolean matched = info.getLocal("matched");
        System.out.println("Attempts: " + attempts + ", Matched: " + matched);
    }
}
```

**When to use:** Recommended for most use cases. Event-driven, easy data extraction, supports flow control.

**Key Features:**

- `@Before` - Method entry interception
- `@After` - Method exit interception
- `@At(line)` - Specific source line interception
- `@At(opcode)` - Specific bytecode instruction interception
- `@Capture` - Extract local variables by name or slot index (`info.getLocal` / `setLocal` throw
  `NoSuchLocalVariableException` for a local that was not captured)
- `info.cancel()` - Cancel method execution
- `info.setReturnValue()` - Override return value (cancelling a method that returns a primitive requires
  a return value, otherwise the target throws `IllegalStateException`)

---

### Monitor

**AOP-style runtime method interception.** Unlike injectors which modify bytecode once at startup, Monitor inserts a
dispatch call at method entry that routes to registered listeners.

**⚠️ Warning:** Do NOT use both Injector and Monitor on the same method. They both modify bytecode and may interfere.

**Example:**

```java
import top.nontage.jniil.monitor.*;

import java.lang.reflect.Executable;
import java.lang.reflect.Method;

public class MonitorDemo {
    public static void registerMonitor() throws Exception {
        Method method = MyTarget.class.getMethod("deposit", int.class);
        InvocationMonitor.register(method, new InvocationListener() {
            @Override
            public void onInvoke(CallerDetail caller, Object target,
                                 Executable method, Object[] args,
                                 InvocationControl control) {
                System.out.println("Deposit: " + args[0]);
                args[0] = Math.min((Integer) args[0], 500); // changes are written back
            }
        });
    }
}
```

**Features:**

- Caller inspection (`CallerDetail`)
- Argument inspection and modification (changes are written back to the real arguments)
- Execution cancellation (`control.cancel()`)
- Return value override (`control.setReturnValue()`, which also implies `cancel()`)
- Constructor interception (`register(Constructor, ...)` / `registerAllConstructors`)
- Pattern matching with `ClassMatcher`
- `InvocationMonitor.unregister(...)` / `InvocationMonitor.reset()`

**Semantics worth knowing:**

- Listener exceptions propagate unchanged to the caller of the intercepted method (an exception from a
  listener replaces the method's normal execution).
- Hooking failures are `MonitorException` (for example the caller cannot be determined) or
  `ClassRedefinitionException` (the JVM refused the hooked class; the class stays unchanged).
- Cancelling a **constructor** cannot undo the allocation: the caller receives a partially initialized
  object.
- Calls made from *inside* a listener are not monitored again (per-thread re-entrancy guard).

---

### Accessor

**Zero-overhead reflection replacement.** Generates ultra-high-performance accessors at runtime with direct-call speed.
In Java versions 8 through 21, arbitrary objects can be accessed directly—even across module boundaries—without issue;
however, in Java 22 and later, architectural changes create conflicts with ClassLoader isolation, preventing access to
objects located in the Bootstrap loader.

**Example:**

```java
import top.nontage.jniil.annotations.Accessor;
import top.nontage.jniil.annotations.Invoker;

public interface UserAccessor {
    @Accessor("name")
    String getName();

    @Accessor("name")
    void setName(String name);

    @Invoker("greet")
    String greet(String greeting);
}

// Usage
UserAccessor accessor = AccessorFactory.getAccessor(target, UserAccessor.class);
String name = accessor.getName();
accessor.setName("Bob");

String result = accessor.greet("Hello");
```

**Key Features:**

- `@Accessor` - Direct field read/write (getter/setter)
- `@Invoker` - Method invocation
- Both annotations can be mixed in the same interface
- Supports instance and static fields/methods via `isStatic` flag
- Can invoke private methods and read inherited fields/methods
- Accessor caching: same instance + interface returns the same accessor; the cache is identity based and
  does not keep the target alive
- Zero reflection overhead - direct-call speed

**Static Access Rules:**

- Interface methods must NOT be static
- Use `isStatic = true` for static fields or methods
- Mismatch between `isStatic` and actual target throws an `AccessorException`
- Generating a setter for a `final` field is rejected (use `UnsafeUtil.forceSet` instead)

**Bootstrap classes (Java 22+):** a target loaded by the bootstrap classloader needs the accessor
interface annotated with `@BootAccessor`, which asks JNIIL to define that interface in the bootstrap
classloader as well.

---

## Additional APIs

| API | Purpose |
|---|---|
| `@Overwrite` | Replace the whole method body (Standard/Functional injector) |
| `@ReplaceCall` | Replace specific method calls inside the target body (`value`, `limit`, `counts`) |
| `@InvokeRedirect` | Redirect one invocation; supports constructor invocations (`new Foo(...)`) with a static hook |
| `@Mutable` / `@Shadow` / `@ShadowOf` / `@ViewOnly` | Shadow subsystem (experimental, see below) |
| `@FillLocalVariableTable` | Add missing local-variable entries before injecting |
| `@InjectClassInfo` | Define a class into a target classloader (requires an explicit anchor) |
| `ClassInjector` | Programmatic version of `@InjectClassInfo`; `injectToBootstrap(...)` copies classes into the bootstrap classloader (dependencies first) |
| `InjectionReverter` / `JNIIL.setStoreRevertByteCode(true)` | Roll back an injection (see [Reverting Injections](#reverting-injections)) |
| `JNIIL.enableClassOutput(dir)` / `enableMethodOutput(dir)` | Dump instrumented classes for debugging |
| `JNIIL.setBytecodeVerifying(false)` / `setAsmVerifyToggle` / `setJvmVerifyToggle` | Bytecode verification switches (an enabled check that fails throws `BytecodeVerifyException`) |
| `JNIIL.setFunctionalVerifyToggle` | Check that the target's classloader can see a Functional hook class |
| `ExprBuilder` | Build Javassist source for Standard injection without string concatenation |

**Shadow subsystem:** deprecated. It is still present in the artifact but unmaintained (no tests), so it
should not be relied upon.

---

## Error Handling

Every JNIIL method throws **unchecked** exceptions only; `inject(...)`, `InjectionReverter.revertInjection`,
`InjectionUtil.getOriginalClassBytes`, `ClassInjector.injectClass` and `ClassInjector.injectToBootstrap` declare no
checked exceptions.

```
JNIILException                         JNIIL could not do what was asked
├─ InjectionException                  an injection, class injection or revert failed
│  ├─ InjectionConfigException         the hook is declared incorrectly
│  ├─ InjectionTargetNotFoundException class / method / anchor / local / thread not found
│  ├─ BytecodeVerifyException          the new bytecode is invalid (verifier or ASM)
│  └─ ClassRedefinitionException       the JVM refused the new bytecode
├─ AccessorException                   an accessor could not be generated
├─ MonitorException                    InvocationMonitor could not hook a method / find the caller
├─ UnsafeAccessException               a low-level UnsafeUtil access failed
└─ NoSuchLocalVariableException        a requested local variable is not available

BootstrapException (extends IllegalStateException)   JNIILBootstrap.install() failed
```

- **A `JNIILException` always means JNIIL failed.** Exceptions thrown by *your* code that JNIIL runs (a
  method invoked through `UnsafeUtil.forceInvoke`, a constructor run by `forceNewInstance`, an
  `InvocationListener`, an injected hook) propagate unchanged, checked ones included.
- **Standard exceptions keep their meaning:** `IllegalArgumentException` for invalid arguments (checked before
  anything changes), `UnsupportedOperationException` for something this configuration or JVM does not offer
  (for example a revert with revert storage off), `IllegalStateException` for use in the wrong state (for
  example `JNIIL.getInstrumentation()` before `install()`).
- **`UnsafeUtil.force*` checks nothing:** `forceGet`/`forceSet`, their `Unsafe` and `Slow` variants and
  `forceInvoke` use the receiver, value and arguments as given, because doing what Java would refuse is
  their purpose. A value of another type or a receiver of another class is written as is; a `null` or too
  small receiver for an instance field can crash the JVM. Arguments a method handle cannot take fail inside
  `invokeWithArguments` (`ClassCastException`, `WrongMethodTypeException`).
- **A failed change leaves no trace:** the class keeps its previous bytecode, and the bytecode cache and revert
  history are unchanged. When one `inject` call applies several hook methods, the ones applied before the
  failure stay applied.
- `BootstrapException` is deliberately **not** a `JNIILException`: it can be thrown before the bootstrap jar
  exists, and loading the JNIIL hierarchy at that point would leave a second copy in the application
  classloader. For the same reason, do not name JNIIL types (including exception types in `catch` clauses) in
  the class that calls `install()`.

The full rules are in the Javadoc of the `top.nontage.jniil.exception` package.

---

## Reverting Injections

```java
JNIIL.setStoreRevertByteCode(true);           // before injecting; keeps one class file per change
injector.inject(new MyHooks());

List<InjectionRecord> history = InjectionRecord.getInjectionHistory(MyTarget.class);
InjectionReverter.revertInjection(history.get(0)); // back to the bytecode from before that injection
```

- A record holds the bytecode the class had **before** that change. Reverting it also drops every later record
  of that class, so older records stay valid and newer ones are gone.
- Every change (all injectors, `InvocationMonitor`, `@FillLocalVariableTable`) goes through one shared bytecode
  cache, so a later change builds on the earlier ones and a retransformation by another agent replays the
  current state instead of losing it.
- With revert storage off, `getInjectionHistory` and `revertInjection` throw `UnsupportedOperationException`.
  A record that is no longer in the history (already reverted, or dropped by an earlier revert) is rejected with
  `IllegalArgumentException`.

---

## IntelliJ Plugin

The `intellij-plugin/` subproject is an IntelliJ IDEA plugin (2024.3 or newer) for code that uses JNIIL:

- **Navigation, completion and rename** for the names JNIIL resolves at runtime: `targetMethodName`,
  `targetTypeInternalName` (including `Outer$Inner`) and `targetMethodParams` of `@InjectMethodInfo`;
  `@Accessor("field")` / `@Invoker("method")`, resolved against the classes the interface is used with in
  `AccessorFactory.getAccessor(target, Iface.class)`; and the field or method names passed to
  `UnsafeUtil.forceInvokeSlow` / `forceGetMH` / `forceSetMH`.
- **`@At` and `@InvokeRedirect` checked against the target's bytecode,** with the same matching rules as the
  runtime (which differ between Standard and Functional/Instruction injection): `identifier` / `target` navigate to
  the called method, accessed field or created class, and complete with what the target method actually contains
  for the configured opcode.
- **Gutter icons in both directions:** from a hook to the method it injects (or to the exact call or line its
  `@At` / `@InvokeRedirect` selects), from an injected method to every hook that injects it, and from that call
  or line in the target's source back to its hooks.
- **Inspections** for mistakes JNIIL would otherwise only report at runtime:
  - a target class, method or overload JNIIL would not find (with a quick fix that selects an existing overload);
  - Functional hooks that are not `public static void`, do not take a single `MethodInfo`, or lack
    `@InjectMethodInfo`; `@Capture` with `@Overwrite`; `InsnInjectable.apply` without `@At`;
  - `@At` / `@InvokeRedirect` that JNIIL rejects or whose anchor matches nothing: both or neither of `line` and
    `opcode`, `LDC_W`/`LDC2_W`, an `identifier` on instructions that never carry one, a line without code, no
    matching instruction, an `ordinal` past the last match, and a redirect compiled to another invoke opcode (with
    a quick fix). The anchor checks need an up-to-date class file of the target: a library class, or project
    code compiled since its last change;
  - JNIIL types used in the class that calls `JNIILBootstrap.install()`.

Build it with `./gradlew :intellij-plugin:buildPlugin` and install the zip from
`intellij-plugin/build/distributions/` via *Settings → Plugins → ⚙ → Install Plugin from Disk*, or try it in a
sandbox IDE with `./gradlew :intellij-plugin:runIde`. Once it is published on the JetBrains Marketplace, IntelliJ
suggests it automatically for projects that depend on `top.nontage:jniil`.

---

## Project Structure

```
intellij-plugin/           # IntelliJ IDEA plugin (separate Gradle subproject, Java 21)
src/
├── main/java/top/nontage/jniil/
│   ├── accessor/          # AccessorFactory and related classes
│   ├── agent/             # JNIILBootstrap - framework initialization
│   ├── annotations/       # @Accessor, @Invoker, @Before, @After, @At, @Capture, ...
│   ├── builder/           # ExprBuilder - Javassist source builder for Standard injection
│   ├── exception/         # JNIILException hierarchy and BootstrapException
│   ├── injector/          # Injector implementations
│   │   ├── functional/    # FunctionalInjector (event-driven)
│   │   ├── insn/          # InstructionInjector (ASM-based)
│   │   ├── cache/         # cross-classloader bytecode cache
│   │   ├── revert/        # InjectionReverter
│   │   └── StandardMethodInjector (Javassist-based)
│   ├── interfaces/        # Injectable, FunctionalInjectable, InsnInjectable
│   ├── monitor/           # InvocationMonitor (AOP-style interception)
│   ├── shadow/            # deprecated shadow subsystem
│   ├── utils/             # Utility classes
│   └── verify/            # BytecodeVerifier
│
└── test/java/top/nontage/jniil/test/
    ├── accessor/          # Accessor tests and targets
    ├── examples/          # Manual demo examples
    ├── injector/          # Injector test implementations
    └── target/            # Target classes for testing
```

---

## Build & Test

### Gradle Tasks

```bash
# Run all tests (the library, plus the IntelliJ plugin when Gradle runs on Java 17+)
./gradlew test

# Run specific component tests
./gradlew testStandard
./gradlew testInstruction
./gradlew testFunctional
./gradlew testAccessor
./gradlew testMonitor      # runs the monitor suite
./gradlew testClassInjector
./gradlew testInjectionUtil
./gradlew testUnsafeUtil
./gradlew testJvmContext
./gradlew testUnsafeBridge   # Unsafe bridge + bootstrap jar filter

# Run the tests on another JVM (the build itself always targets Java 8)
./gradlew test -PtestJvm=8

# Run manual examples (they use MODE.ATTACH_API, so the task adds
# -Djdk.attach.allowAttachSelf=true and the required --add-opens flags)
./gradlew runStandard
./gradlew runInstruction
./gradlew runFunctional
./gradlew runMonitor
./gradlew runAccessor
./gradlew runExample

# Build shadow JAR
./gradlew shadowJar

# IntelliJ plugin (needs a Gradle JVM of 17+; -PskipIntellijPlugin leaves the subproject out)
./gradlew :intellij-plugin:test
./gradlew :intellij-plugin:buildPlugin
./gradlew :intellij-plugin:runIde

# Publish to local Maven repository (requires a Java 11+ launcher)
./gradlew publishToMavenLocal
```

### Requirements

- Java 8 or higher, Gradle 8.0 or higher
- `publishToMavenLocal` needs a Java 11+ Gradle launcher; on a Java 8 launcher that task does not exist

---

## License

Apache License 2.0

---

# 中文版

---

## 概述

JNIIL 是一個 Java 執行時期動態 Instrumentation 函式庫。它提供強大的位元組碼操作能力，並具備乾淨、開發者友善的
API。該函式庫支援執行時期方法修改、AOP 風格的方法攔截，以及零開銷的反射替代方案。

---

## Java 支援版本

| 版本    |                                      狀態                                      |
|:--------|:------------------------------------------------------------------------------:|
| Java 8  | ![CI](https://github.com/SeanMud0319/JNIIL/actions/workflows/ci.yml/badge.svg) |
| Java 11 | ![CI](https://github.com/SeanMud0319/JNIIL/actions/workflows/ci.yml/badge.svg) |
| Java 17 | ![CI](https://github.com/SeanMud0319/JNIIL/actions/workflows/ci.yml/badge.svg) |
| Java 21 | ![CI](https://github.com/SeanMud0319/JNIIL/actions/workflows/ci.yml/badge.svg) |
| Java 22 | ![CI](https://github.com/SeanMud0319/JNIIL/actions/workflows/ci.yml/badge.svg) |
| Java 25 | ![CI](https://github.com/SeanMud0319/JNIIL/actions/workflows/ci.yml/badge.svg) |
| Java 26 | ![CI](https://github.com/SeanMud0319/JNIIL/actions/workflows/ci.yml/badge.svg) |


## 目錄

- [核心功能](#核心功能)
- [安裝](#安裝)
- [快速入門](#快速入門)
- [核心元件](#核心元件)
    - [Injector](#injector-1)
        - [StandardMethodInjector](#standardmethodinjector-1)
        - [InstructionInjector](#instructioninjector-1)
        - [FunctionalInjector](#functionalinjector-1)
    - [Monitor](#monitor-1)
    - [Accessor](#accessor-1)
- [其他 API](#其他-api)
- [錯誤處理](#錯誤處理)
- [還原注入](#還原注入)
- [IntelliJ 插件](#intellij-插件)
- [專案結構](#專案結構)
- [建置與測試](#建置與測試)
- [授權條款](#授權條款)

---

## 核心功能

| 功能         | 說明                                                 |
|--------------|------------------------------------------------------|
| **Inject**   | 動態修改方法本體                                     |
| **Monitor**  | 攔截方法進入點以取得呼叫者與方法中繼資料（AOP 風格） |
| ~~Shadow~~   | ~~建立與實際執行時期類別同步的影子類別~~（已棄用）   |
| **Accessor** | 超高效能反射替代方案，達到直接呼叫速度               |

---

## 安裝

### Gradle

```gradle
dependencies {
    implementation("top.nontage:jniil:2.0.2")
}
```

### Maven

```xml

<dependency>
    <groupId>top.nontage</groupId>
    <artifactId>jniil</artifactId>
    <version>2.0.2</version>
</dependency>
```

---

## 快速入門

```java
import top.nontage.jniil.agent.JNIILBootstrap;

public class Main {
    public static void main(String[] args) {
        // 初始化：必須是 main() 的第一行
        JNIILBootstrap.install(JNIILBootstrap.MODE.NATIVE);

        // 你的程式碼...
    }
}
```

`JNIILBootstrap.install(...)` 必須在任何其他 JNIIL 類別被使用之前執行，否則核心類別會落到錯的
classloader，JNIIL 會直接中止並說明原因。呼叫 `install()` 的類別不要使用 JNIIL 型別（欄位、區域變數或
`catch` 子句都不行）；安裝失敗時 `install()` 會拋出 `BootstrapException`，它是 `IllegalStateException`。

### 模式選擇

| 模式           | 需求                                                                                                          |
|----------------|---------------------------------------------------------------------------------------------------------------|
| `NATIVE`       | 內附原生函式庫只有 **Windows x86-64**、**Linux x86-64** 與 **macOS arm64（Apple Silicon）**，不需要任何 JVM 參數。 |
| `ATTACH_API`   | 需允許 self-attach：`-Djdk.attach.allowAttachSelf=true`；Java 9+ 部分 JVM 還需要 `JNIILBootstrap` javadoc 列出的 `--add-opens`。 |

其他平台（Intel Mac、Linux arm64、Alpine、精簡 JRE）上 `NATIVE` 會直接回報清楚的錯誤，請改用 `ATTACH_API`，或自行
以該平台的原生函式庫建置 `jvm-context`。

---

## 核心元件

### Injector

在執行時期修改方法本體。JNIIL 根據你的技術需求提供三種注入器。

#### StandardMethodInjector

**基於 Javassist。** 非常適合基於行號的簡單注入。不適合處理高度複雜的方法結構。

**範例：**

```java
import javassist.CtMethod;
import top.nontage.jniil.annotations.Before;
import top.nontage.jniil.annotations.InjectMethodInfo;
import top.nontage.jniil.interfaces.Injectable;

public class MyInjector implements Injectable {

    @InjectMethodInfo(
            targetType = MyTarget.class,
            targetMethodName = "printInfo"
    )
    @Before
    @Override
    public String getInjectSourceCode(CtMethod ctMethod) {
        return "System.out.println(\"Hello World\");";
    }
}

// 使用方式
StandardMethodInjector injector = new StandardMethodInjector();
injector.inject(new MyInjector());
```

**適用場景：** 簡單注入，偏好撰寫原始 Java 字串。

---

#### InstructionInjector

**完全基於 ASM。** 允許在任何任意位元組碼指令進行精確的低階修改。需要對 JVM 位元組碼有紮實的理解。

**範例：**

```java
import org.objectweb.asm.tree.*;
import top.nontage.jniil.annotations.At;
import top.nontage.jniil.annotations.InjectMethodInfo;
import top.nontage.jniil.injector.insn.InsnContext;
import top.nontage.jniil.interfaces.InsnInjectable;

import static org.objectweb.asm.Opcodes.*;

public class MyInstructionInjector implements InsnInjectable {

    @InjectMethodInfo(
            targetType = MyTarget.class,
            targetMethodName = "process",
            targetMethodParamTypes = {int.class}
    )
    // 以第一個 BIPUSH 為錨點，把指令插在它後面
    @At(opcode = BIPUSH, shiftAfter = true)
    @Override
    public InsnList apply(InsnContext ctx, InsnList insns) {
        // 取代原本壓入的常數：先壓新值，再丟掉舊值。
        // BIPUSH 屬於 IntInsnNode；VarInsnNode 只能用於 *LOAD/*STORE。
        insns.add(new IntInsnNode(BIPUSH, 5));
        insns.add(new InsnNode(POP));
        return insns;
    }
}
```

> 上述 `MyTarget` 是你自己的目標類別，例如
> `class MyTarget { int process(int value) { return value * 2; } }`。

**適用場景：** 需要精確控制個別位元組碼指令，理解 JVM 運算碼。

---

#### FunctionalInjector

**（強烈推薦）** 融合兩者的優點。事件驅動的注入器，簡化資料提取，並支援基於行號或特定指令區塊的無縫注入點。

**範例：**

```java
import top.nontage.jniil.annotations.*;
import top.nontage.jniil.injector.functional.MethodInfo;
import top.nontage.jniil.interfaces.FunctionalInjectable;

public class MyHooks implements FunctionalInjectable {

    @InjectMethodInfo(
            targetType = MyTarget.class,
            targetMethodName = "login",
            targetMethodParamTypes = {String.class}
    )
    @Before
    public static void beforeLogin(MethodInfo info) {
        String password = info.getArgument(0);
        System.out.println("密碼: " + password);
    }

    @InjectMethodInfo(
            targetType = MyTarget.class,
            targetMethodName = "login",
            targetMethodParamTypes = {String.class}
    )
    @At(line = 24, shiftAfter = true)
    @Capture({"attempts", "matched"})
    public static void atLoginState(MethodInfo info) {
        int attempts = info.getLocal("attempts");
        boolean matched = info.getLocal("matched");
        System.out.println("嘗試次數: " + attempts + ", 是否匹配: " + matched);
    }
}
```

**適用場景：** 推薦大多數使用案例。事件驅動、易於提取資料、支援流程控制。

**主要功能：**

- `@Before` - 方法進入點攔截
- `@After` - 方法出口攔截
- `@At(line)` - 特定原始碼行攔截
- `@At(opcode)` - 特定位元組碼指令攔截
- `@Capture` - 按名稱或 slot 索引提取區域變數（未捕獲的變數，`info.getLocal` / `setLocal` 會拋出
  `NoSuchLocalVariableException`）
- `info.cancel()` - 取消方法執行
- `info.setReturnValue()` - 覆寫回傳值（取消回傳基本型別的方法時必須設定回傳值，否則目標方法會拋出
  `IllegalStateException`）

---

### Monitor

**AOP 風格的執行時期方法攔截。** 與 Injector（在啟動時一次性修改位元組碼）不同，Monitor 在方法進入點插入 dispatch
調用，路由到已註冊的監聽器。

**⚠️ 警告：** 不建議對同一個方法同時使用 Injector 和 Monitor。兩者都會修改位元組碼，可能互相干擾。

**範例：**

```java
import top.nontage.jniil.monitor.*;

import java.lang.reflect.Executable;
import java.lang.reflect.Method;

public class MonitorDemo {
    public static void registerMonitor() throws Exception {
        Method method = MyTarget.class.getMethod("deposit", int.class);
        InvocationMonitor.register(method, new InvocationListener() {
            @Override
            public void onInvoke(CallerDetail caller, Object target,
                                 Executable method, Object[] args,
                                 InvocationControl control) {
                System.out.println("存款: " + args[0]);
                args[0] = Math.min((Integer) args[0], 500); // 修改會寫回真正的參數
            }
        });
    }
}
```

**功能：**

- 呼叫者檢查（`CallerDetail`）
- 參數檢查與修改（修改會寫回真正的參數）
- 執行取消（`control.cancel()`）
- 回傳值覆寫（`control.setReturnValue()`，同時隱含 `cancel()`）
- 建構子攔截（`register(Constructor, ...)` / `registerAllConstructors`）
- 使用 `ClassMatcher` 進行模式匹配
- `InvocationMonitor.unregister(...)` / `InvocationMonitor.reset()`

**需要知道的語意：**

- listener 拋出的例外會原樣傳給被攔截方法的呼叫端（等於取代原本的執行）。
- hook 失敗時拋出 `MonitorException`（例如無法判斷呼叫者）或 `ClassRedefinitionException`（JVM 拒絕被
  hook 的類別；類別維持原狀）。
- 取消（cancel）**建構子**無法回收已配置的物件：呼叫端會拿到「部分初始化」的實例。
- 在 listener 內部呼叫的其他被監控方法不會再次被攔截（per-thread 重入保護）。

---

### Accessor

**零開銷的反射替代方案。** 在執行時期產生超高效能的 accessor，達到直接呼叫速度。 Java 8 ~ 21
可以直接存取任意對象，即使是受到模組化隔離也沒有影響，Java 22 以上則會因為架構問題與 Classloader 隔離有所衝突導致無法存取位於
Bootstrap loader 的對象。

**範例：**

```java
import top.nontage.jniil.annotations.Accessor;
import top.nontage.jniil.annotations.Invoker;

public interface UserAccessor {
    @Accessor("name")
    String getName();

    @Accessor("name")
    void setName(String name);

    @Invoker("greet")
    String greet(String greeting);
}

// 使用方式
UserAccessor accessor = AccessorFactory.getAccessor(target, UserAccessor.class);
String name = accessor.getName();
accessor.setName("Bob");

String result = accessor.greet("Hello");
```

**主要功能：**

- `@Accessor` - 直接欄位讀寫（getter/setter）
- `@Invoker` - 方法呼叫
- 兩個註解可以在同一個介面中混合使用
- 透過 `isStatic` 旗標支援實例和靜態欄位/方法
- 可以呼叫私有方法，也能存取繼承來的欄位/方法
- Accessor 快取：同一實例 + 同一介面會拿到同一個 accessor；快取以 identity 為 key，不會拉住實例
- 零反射開銷 - 直接呼叫速度

**靜態存取規則：**

- 介面方法不能是 `static`
- 靜態欄位或方法使用 `isStatic = true`
- `isStatic` 與實際目標不符時會拋出 `AccessorException`
- 對 `final` 欄位產生 setter 會直接被拒絕（請改用 `UnsafeUtil.forceSet`）

**Bootstrap 類別（Java 22+）：** 目標若由 bootstrap classloader 載入，accessor 介面需要標註
`@BootAccessor`，讓 JNIIL 也把該介面定義進 bootstrap classloader。

---

## 其他 API

| API | 用途 |
|---|---|
| `@Overwrite` | 覆寫整個方法本體（Standard/Functional injector） |
| `@ReplaceCall` | 取代目標方法內指定的呼叫（`value`、`limit`、`counts`） |
| `@InvokeRedirect` | 重導單一呼叫；支援建構子呼叫（`new Foo(...)`），hook 必須是 static |
| `@Mutable` / `@Shadow` / `@ShadowOf` / `@ViewOnly` | shadow 子系統（實驗性，見下） |
| `@FillLocalVariableTable` | 注入前補齊區域變數表 |
| `@InjectClassInfo` | 把類別定義進目標 classloader（必須明確指定 anchor） |
| `ClassInjector` | `@InjectClassInfo` 的程式化版本；`injectToBootstrap(...)` 把類別複製進 bootstrap classloader（被依賴的類別先放） |
| `InjectionReverter` / `JNIIL.setStoreRevertByteCode(true)` | 還原注入（見[還原注入](#還原注入)） |
| `JNIIL.enableClassOutput(dir)` / `enableMethodOutput(dir)` | 匯出注入後的類別以便除錯 |
| `JNIIL.setBytecodeVerifying(false)` / `setAsmVerifyToggle` / `setJvmVerifyToggle` | bytecode 驗證開關（開啟的檢查失敗時拋出 `BytecodeVerifyException`） |
| `JNIIL.setFunctionalVerifyToggle` | 檢查目標的 classloader 看得到 Functional hook 類別 |
| `ExprBuilder` | 不用字串拼接就能產生 Standard 注入用的 Javassist 原始碼 |

**Shadow 子系統：** 已標記為 deprecated。仍存在於發佈物中，但已不維護（沒有測試），不建議依賴。

---

## 錯誤處理

JNIIL 的方法只會拋出 **unchecked** 例外；`inject(...)`、`InjectionReverter.revertInjection`、
`InjectionUtil.getOriginalClassBytes`、`ClassInjector.injectClass`、`ClassInjector.injectToBootstrap` 都不宣告
checked 例外。

```
JNIILException                         JNIIL 無法完成要求的動作
├─ InjectionException                  注入、類別注入或還原失敗
│  ├─ InjectionConfigException         hook 宣告錯誤
│  ├─ InjectionTargetNotFoundException 找不到類別 / 方法 / anchor / 區域變數 / 執行緒
│  ├─ BytecodeVerifyException          新的 bytecode 無效（驗證器或 ASM）
│  └─ ClassRedefinitionException       JVM 拒絕新的 bytecode
├─ AccessorException                   無法產生 accessor
├─ MonitorException                    InvocationMonitor 無法 hook 方法 / 找不到呼叫者
├─ UnsafeAccessException               UnsafeUtil 的底層存取失敗
└─ NoSuchLocalVariableException        要求的區域變數不存在

BootstrapException（繼承 IllegalStateException）   JNIILBootstrap.install() 失敗
```

- **`JNIILException` 一定代表 JNIIL 失敗。** JNIIL 代你執行的**你的**程式碼（透過 `UnsafeUtil.forceInvoke`
  呼叫的方法、`forceNewInstance` 執行的建構子、`InvocationListener`、注入的 hook）拋出的例外會原樣傳出，
  checked 例外也一樣。
- **標準例外維持標準意義：** `IllegalArgumentException` 表示參數無效（在任何修改之前就檢查）、
  `UnsupportedOperationException` 表示此設定或 JVM 不提供該操作（例如未開啟還原儲存時還原）、
  `IllegalStateException` 表示在錯誤的狀態下使用（例如 `install()` 之前呼叫 `JNIIL.getInstrumentation()`）。
- **`UnsafeUtil.force*` 不做任何檢查：** `forceGet`/`forceSet`、它們的 `Unsafe` 與 `Slow` 版本、以及
  `forceInvoke`，都照原樣使用傳入的 receiver、值和參數，因為做 Java 不允許的事正是它們的用途。別的型別的值、
  別的類別的 receiver 都會照寫；實例欄位傳入 `null` 或太小的 receiver 可能讓 JVM 直接崩潰。method handle
  接受不了的參數會在 `invokeWithArguments` 內失敗（`ClassCastException`、`WrongMethodTypeException`）。
- **失敗的修改不留痕跡：** 類別保留原本的 bytecode，bytecode 快取與還原歷史都不變。一次 `inject` 套用多個
  hook 方法時，失敗之前已套用的會保留。
- `BootstrapException` 刻意**不是** `JNIILException`：它可能在 bootstrap jar 存在之前就被拋出，那時載入 JNIIL
  的例外階層會在應用程式 classloader 留下第二份。同理，呼叫 `install()` 的類別不要提到任何 JNIIL 型別
  （包含 `catch` 子句中的例外型別）。

完整規則見 `top.nontage.jniil.exception` 套件的 Javadoc。

---

## 還原注入

```java
JNIIL.setStoreRevertByteCode(true);           // 注入前開啟；每次修改保留一份類別檔
injector.inject(new MyHooks());

List<InjectionRecord> history = InjectionRecord.getInjectionHistory(MyTarget.class);
InjectionReverter.revertInjection(history.get(0)); // 回到該次注入之前的 bytecode
```

- 每筆紀錄保存的是該次修改**之前**的 bytecode。還原某筆紀錄時，該類別在它之後的紀錄也會一併移除，因此較舊的
  紀錄仍然有效，較新的則消失。
- 所有修改（各種 injector、`InvocationMonitor`、`@FillLocalVariableTable`）都經過同一個共享的 bytecode 快取，
  後來的修改會建立在先前的修改之上；其他 agent 觸發 retransform 時會重播目前的狀態，而不是遺失修改。
- 未開啟還原儲存時，`getInjectionHistory` 與 `revertInjection` 會拋出 `UnsupportedOperationException`。
  已不在歷史中的紀錄（已還原過，或被較早的還原一併移除）會以 `IllegalArgumentException` 拒絕。

---

## IntelliJ 插件

`intellij-plugin/` 子專案是給使用 JNIIL 的程式碼用的 IntelliJ IDEA 插件（2024.3 以上）：

- **跳轉、補全與重新命名**，支援 JNIIL 在執行時期才解析的名稱：`@InjectMethodInfo` 的 `targetMethodName`、
  `targetTypeInternalName`（包含 `Outer$Inner`）和 `targetMethodParams`；`@Accessor("field")` / `@Invoker("method")`，
  依照介面在 `AccessorFactory.getAccessor(target, Iface.class)` 中搭配的類別解析；以及傳給
  `UnsafeUtil.forceInvokeSlow` / `forceGetMH` / `forceSetMH` 的欄位或方法名稱。
- **`@At` 與 `@InvokeRedirect` 直接對照目標的 bytecode**，比對規則與執行時期相同（Standard 和 Functional/Instruction
  注入的規則不一樣）：`identifier` / `target` 可以跳到被呼叫的方法、被存取的欄位或被建立的類別，補全時列出目標方法
  在該 opcode 下實際有的內容。
- **雙向 gutter 圖示：** 從 hook 跳到它注入的方法（若有 `@At` / `@InvokeRedirect`，直接跳到它選中的那個呼叫或那一行），
  從被注入的方法跳到所有注入它的 hook，也能從目標原始碼中的那個呼叫或那一行跳回 hook。
- **檢查**，把原本要到執行時期才會發現的錯誤提前標出來：
  - JNIIL 找不到的目標類別、方法或 overload（附 quick fix，可直接選擇現有的 overload）；
  - Functional hook 不是 `public static void`、參數不是單一個 `MethodInfo`，或缺少 `@InjectMethodInfo`；
    `@Capture` 與 `@Overwrite` 同時使用；`InsnInjectable.apply` 缺少 `@At`；
  - JNIIL 會拒絕、或錨點找不到任何東西的 `@At` / `@InvokeRedirect`：`line` 和 `opcode` 同時設定或都沒設定、
    `LDC_W`/`LDC2_W`、在不帶識別名稱的指令上設定 `identifier`、沒有程式碼的行、沒有符合的指令、`ordinal`
    超過最後一個符合項，以及重導的呼叫實際上是另一種 invoke opcode（附 quick fix）。錨點檢查需要目標的最新
    class 檔：library 的類別，或修改後已重新編譯的專案程式碼；
  - 在呼叫 `JNIILBootstrap.install()` 的類別中使用 JNIIL 型別。

用 `./gradlew :intellij-plugin:buildPlugin` 建置，再從 *Settings → Plugins → ⚙ → Install Plugin from Disk* 安裝
`intellij-plugin/build/distributions/` 裡的 zip；也可以用 `./gradlew :intellij-plugin:runIde` 在沙盒 IDE 中試用。
上架 JetBrains Marketplace 之後，IntelliJ 會在專案依賴 `top.nontage:jniil` 時自動建議安裝。

---

## 專案結構

```
intellij-plugin/           # IntelliJ IDEA 插件（獨立的 Gradle 子專案，Java 21）
src/
├── main/java/top/nontage/jniil/
│   ├── accessor/          # AccessorFactory 及相關類別
│   ├── agent/             # JNIILBootstrap - 框架初始化
│   ├── annotations/       # @Accessor, @Invoker, @Before, @After, @At, @Capture, ...
│   ├── builder/           # ExprBuilder - Standard 注入用的 Javassist 原始碼產生器
│   ├── exception/         # JNIILException 例外階層與 BootstrapException
│   ├── injector/          # Injector 實作
│   │   ├── functional/    # FunctionalInjector（事件驅動）
│   │   ├── insn/          # InstructionInjector（基於 ASM）
│   │   ├── cache/         # 跨 classloader 的 bytecode 快取
│   │   ├── revert/        # InjectionReverter
│   │   └── StandardMethodInjector（基於 Javassist）
│   ├── interfaces/        # Injectable、FunctionalInjectable、InsnInjectable
│   ├── monitor/           # InvocationMonitor（AOP 風格攔截）
│   ├── shadow/            # 已 deprecated 的 shadow 子系統
│   ├── utils/             # 工具類別
│   └── verify/            # BytecodeVerifier
│
└── test/java/top/nontage/jniil/test/
    ├── accessor/          # Accessor 測試與目標
    ├── examples/          # 手動示範範例
    ├── injector/          # Injector 測試實作
    └── target/            # 測試用的目標類別
```

---

## 建置與測試

### Gradle 任務

```bash
# 執行所有測試（函式庫，以及 Gradle 在 Java 17+ 上執行時的 IntelliJ 插件）
./gradlew test

# 執行特定元件的測試
./gradlew testStandard
./gradlew testInstruction
./gradlew testFunctional
./gradlew testAccessor
./gradlew testMonitor       # 執行 monitor 測試套件
./gradlew testClassInjector
./gradlew testInjectionUtil
./gradlew testUnsafeUtil
./gradlew testJvmContext
./gradlew testUnsafeBridge   # Unsafe bridge 與 bootstrap jar 過濾

# 在其他 JVM 上執行測試（編譯目標固定是 Java 8）
./gradlew test -PtestJvm=8

# 執行手動範例（使用 MODE.ATTACH_API，任務會自動加上
# -Djdk.attach.allowAttachSelf=true 與必要的 --add-opens）
./gradlew runStandard
./gradlew runInstruction
./gradlew runFunctional
./gradlew runMonitor
./gradlew runAccessor
./gradlew runExample

# 建置 Shadow JAR
./gradlew shadowJar

# IntelliJ 插件（Gradle 需在 Java 17+ 上執行；-PskipIntellijPlugin 會排除這個子專案）
./gradlew :intellij-plugin:test
./gradlew :intellij-plugin:buildPlugin
./gradlew :intellij-plugin:runIde

# 發布到本地 Maven 倉庫（需要 Java 11+ 的 Gradle 啟動 JVM）
./gradlew publishToMavenLocal
```

### 需求

- Java 8 或更高版本、Gradle 8.0 或更高版本
- `publishToMavenLocal` 需要 Java 11+ 的 Gradle 啟動 JVM；在 Java 8 上該任務不存在

---

## 授權條款

Apache License 2.0
