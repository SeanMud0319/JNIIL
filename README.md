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
    implementation("top.nontage:jniil:1.2.0")
}
```

### Maven

```xml

<dependency>
    <groupId>top.nontage</groupId>
    <artifactId>jniil</artifactId>
    <version>1.2.0</version>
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
classes end up in the wrong classloader and JNIIL aborts with an explanatory error.

### Choosing a mode

| Mode         | Requirements                                                                                                   |
|--------------|----------------------------------------------------------------------------------------------------------------|
| `NATIVE`     | Bundled JVM natives: **Windows x86-64** and **Linux x86-64** only. No JVM flags needed.                        |
| `ATTACH_API` | Self-attach must be allowed: `-Djdk.attach.allowAttachSelf=true`. On Java 9+ some JVMs also need the `--add-opens` flags listed in the `JNIILBootstrap` javadoc. |

On any other platform (macOS, ARM, Alpine, minimal JREs) `NATIVE` reports a clear error; use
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
- `@Capture` - Extract local variables by name or slot index
- `info.cancel()` - Cancel method execution
- `info.setReturnValue()` - Override return value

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

- Listener exceptions propagate to the caller of the intercepted method (a `RuntimeException` from a
  listener replaces the method's normal execution).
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
- Mismatch between `isStatic` and actual target throws an exception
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
| `ClassInjector` | Programmatic version of `@InjectClassInfo` |
| `InjectionReverter` / `JNIIL.setStoreRevertByteCode(true)` | Roll back an injection |
| `JNIIL.enableClassOutput(dir)` / `enableMethodOutput(dir)` | Dump instrumented classes for debugging |
| `JNIIL.setBytecodeVerifying(false)` / `setAsmVerifyToggle` / `setJvmVerifyToggle` | Bytecode verification switches |

**Shadow subsystem:** still present in the artifact but unmaintained/experimental (no tests, no
documentation), so it should not be relied upon.

---

## Project Structure

```
src/
├── main/java/top/nontage/jniil/
│   ├── accessor/          # AccessorFactory and related classes
│   ├── agent/             # JNIILBootstrap - framework initialization
│   ├── annotations/       # @Accessor, @Invoker, @Before, @After, @At, @Capture, ...
│   ├── injector/          # Injector implementations
│   │   ├── functional/    # FunctionalInjector (event-driven)
│   │   ├── insn/          # InstructionInjector (ASM-based)
│   │   ├── cache/         # cross-classloader bytecode cache
│   │   ├── revert/        # InjectionReverter
│   │   └── StandardMethodInjector (Javassist-based)
│   ├── monitor/           # InvocationMonitor (AOP-style interception)
│   ├── shadow/            # experimental shadow subsystem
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
# Run all tests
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
    implementation("top.nontage:jniil:1.2.0")
}
```

### Maven

```xml

<dependency>
    <groupId>top.nontage</groupId>
    <artifactId>jniil</artifactId>
    <version>1.2.0</version>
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
classloader，JNIIL 會直接中止並說明原因。

### 模式選擇

| 模式           | 需求                                                                                                          |
|----------------|---------------------------------------------------------------------------------------------------------------|
| `NATIVE`       | 內附原生函式庫只有 **Windows x86-64** 與 **Linux x86-64**，不需要任何 JVM 參數。                              |
| `ATTACH_API`   | 需允許 self-attach：`-Djdk.attach.allowAttachSelf=true`；Java 9+ 部分 JVM 還需要 `JNIILBootstrap` javadoc 列出的 `--add-opens`。 |

其他平台（macOS、ARM、Alpine、精簡 JRE）上 `NATIVE` 會直接回報清楚的錯誤，請改用 `ATTACH_API`，或自行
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
- `@Capture` - 按名稱或 slot 索引提取區域變數
- `info.cancel()` - 取消方法執行
- `info.setReturnValue()` - 覆寫回傳值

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

- listener 拋出的例外會傳給被攔截方法的呼叫端（等於取代原本的執行）。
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
- `isStatic` 與實際目標不符時會拋出例外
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
| `ClassInjector` | `@InjectClassInfo` 的程式化版本 |
| `InjectionReverter` / `JNIIL.setStoreRevertByteCode(true)` | 還原注入 |
| `JNIIL.enableClassOutput(dir)` / `enableMethodOutput(dir)` | 匯出注入後的類別以便除錯 |
| `JNIIL.setBytecodeVerifying(false)` / `setAsmVerifyToggle` / `setJvmVerifyToggle` | bytecode 驗證開關 |

**Shadow 子系統：** 仍存在於發佈物中，但屬於未維護的實驗性功能（沒有測試、沒有文件），不建議依賴。

---

## 專案結構

```
src/
├── main/java/top/nontage/jniil/
│   ├── accessor/          # AccessorFactory 及相關類別
│   ├── agent/             # JNIILBootstrap - 框架初始化
│   ├── annotations/       # @Accessor, @Invoker, @Before, @After, @At, @Capture, ...
│   ├── injector/          # Injector 實作
│   │   ├── functional/    # FunctionalInjector（事件驅動）
│   │   ├── insn/          # InstructionInjector（基於 ASM）
│   │   ├── cache/         # 跨 classloader 的 bytecode 快取
│   │   ├── revert/        # InjectionReverter
│   │   └── StandardMethodInjector（基於 Javassist）
│   ├── monitor/           # InvocationMonitor（AOP 風格攔截）
│   ├── shadow/            # 實驗性 shadow 子系統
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
# 執行所有測試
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

# 發布到本地 Maven 倉庫（需要 Java 11+ 的 Gradle 啟動 JVM）
./gradlew publishToMavenLocal
```

### 需求

- Java 8 或更高版本、Gradle 8.0 或更高版本
- `publishToMavenLocal` 需要 Java 11+ 的 Gradle 啟動 JVM；在 Java 8 上該任務不存在

---

## 授權條款

Apache License 2.0
