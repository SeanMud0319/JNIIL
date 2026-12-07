package top.nontage.jniil.monitor;

import java.lang.annotation.Annotation;
import java.lang.reflect.Constructor;
import java.lang.reflect.Method;
import java.util.ArrayList;
import java.util.List;
import java.util.function.Predicate;

/**
 * Selects classes by name, and methods/constructors within them, for {@link InvocationMonitor}.
 *
 * <p>Created with {@link InvocationMonitor#matchClass(String)}. The filters combine with AND, in the order
 * they are called:</p>
 * <ul>
 *   <li><b>Methods</b> are all selected by default; each {@code method*} / {@code skip*} call narrows the
 *   selection, {@link #allMethods()} resets it.</li>
 *   <li><b>Constructors</b> are not selected by default. The first {@code constructor*} call (or
 *   {@link #allConstructors()}) selects them, further calls narrow the selection, and
 *   {@link #skipConstructors()} deselects them again.</li>
 * </ul>
 */
public class ClassMatcher {

    private final String pattern;
    private Predicate<Method> methodFilter = m -> true;
    /** Narrowing conditions; only consulted while {@link #constructorsSelected} is true. */
    private Predicate<Constructor<?>> constructorFilter = c -> true;
    private boolean constructorsSelected = false;
    private final List<InvocationListener> listeners = new ArrayList<>();

    /**
     * @param pattern a binary class name ({@code com.example.Foo}), a package ({@code com.example.*}, direct
     *                members only), a package tree ({@code com.example.**}) or {@code *} for every class
     */
    public ClassMatcher(String pattern) {
        this.pattern = pattern;
    }

    /** @return whether {@code className} (binary or internal form) matches the pattern */
    public boolean matches(String className) {
        String internalName = className.replace('.', '/');
        String normalizedPattern = pattern.replace('.', '/');

        if (normalizedPattern.equals("*")) return true;
        if (normalizedPattern.endsWith("/**")) {
            String prefix = normalizedPattern.substring(0, normalizedPattern.length() - 2);
            return internalName.startsWith(prefix);
        }
        if (normalizedPattern.endsWith("/*")) {
            String prefix = normalizedPattern.substring(0, normalizedPattern.length() - 1);
            String packagePart = internalName.substring(0, internalName.lastIndexOf('/') + 1);
            return packagePart.equals(prefix);
        }
        return internalName.equals(normalizedPattern);
    }

    /** @return whether the method filters select {@code method} */
    public boolean matchesMethod(Method method) {
        return methodFilter.test(method);
    }

    /** @return whether constructors are selected and the constructor filters accept {@code constructor} */
    public boolean matchesConstructor(Constructor<?> constructor) {
        return constructorsSelected && constructorFilter.test(constructor);
    }

    private ClassMatcher narrowConstructors(Predicate<Constructor<?>> condition) {
        constructorsSelected = true;
        constructorFilter = constructorFilter.and(condition);
        return this;
    }

    /** Selects methods named {@code name}. */
    public ClassMatcher methodName(String name) {
        this.methodFilter = this.methodFilter.and(m -> m.getName().equals(name));
        return this;
    }

    /** Selects methods whose name starts with {@code prefix}. */
    public ClassMatcher methodNameStartsWith(String prefix) {
        this.methodFilter = this.methodFilter.and(m -> m.getName().startsWith(prefix));
        return this;
    }

    /** Selects methods whose name ends with {@code suffix}. */
    public ClassMatcher methodNameEndsWith(String suffix) {
        this.methodFilter = this.methodFilter.and(m -> m.getName().endsWith(suffix));
        return this;
    }

    /** Selects methods whose name contains {@code infix}. */
    public ClassMatcher methodNameContains(String infix) {
        this.methodFilter = this.methodFilter.and(m -> m.getName().contains(infix));
        return this;
    }

    /** Selects methods returning exactly {@code returnType}. */
    public ClassMatcher returnType(Class<?> returnType) {
        this.methodFilter = this.methodFilter.and(m -> m.getReturnType().equals(returnType));
        return this;
    }

    /** Selects {@code void} methods. */
    public ClassMatcher returnTypeVoid() {
        this.methodFilter = this.methodFilter.and(m -> m.getReturnType() == void.class);
        return this;
    }

    /** Selects methods with exactly these parameter types. */
    public ClassMatcher methodParameterTypes(Class<?>... paramTypes) {
        this.methodFilter = this.methodFilter.and(m -> {
            Class<?>[] actualParams = m.getParameterTypes();
            if (actualParams.length != paramTypes.length) return false;
            for (int i = 0; i < paramTypes.length; i++) {
                if (!actualParams[i].equals(paramTypes[i])) return false;
            }
            return true;
        });
        return this;
    }

    /** Selects methods with {@code count} parameters. */
    public ClassMatcher methodParameterCount(int count) {
        this.methodFilter = this.methodFilter.and(m -> m.getParameterCount() == count);
        return this;
    }

    /** Selects methods that have at least one parameter of exactly {@code targetType}. */
    public ClassMatcher methodContainsParameterType(Class<?> targetType) {
        this.methodFilter = this.methodFilter.and(m -> {
            for (Class<?> param : m.getParameterTypes()) {
                if (param.equals(targetType)) {
                    return true;
                }
            }
            return false;
        });
        return this;
    }

    /** Selects methods that have at least one parameter of exactly one of {@code targetTypes}. */
    public ClassMatcher methodContainsAnyParameterType(Class<?>... targetTypes) {
        this.methodFilter = this.methodFilter.and(m -> {
            for (Class<?> param : m.getParameterTypes()) {
                for (Class<?> target : targetTypes) {
                    if (param.equals(target)) {
                        return true;
                    }
                }
            }
            return false;
        });
        return this;
    }

    /** Selects methods annotated with {@code annotation} (runtime retention required). */
    public ClassMatcher annotatedWith(Class<? extends Annotation> annotation) {
        this.methodFilter = this.methodFilter.and(m -> m.isAnnotationPresent(annotation));
        return this;
    }

    /** Selects every declared method, discarding earlier method filters. */
    public ClassMatcher allMethods() {
        this.methodFilter = m -> true;
        return this;
    }

    /** Excludes methods named {@code name}. */
    public ClassMatcher skipMethodName(String name) {
        this.methodFilter = this.methodFilter.and(m -> !m.getName().equals(name));
        return this;
    }

    /** Excludes methods whose name starts with {@code prefix}. */
    public ClassMatcher skipMethodNameStartsWith(String prefix) {
        this.methodFilter = this.methodFilter.and(m -> !m.getName().startsWith(prefix));
        return this;
    }

    /** Excludes methods whose name ends with {@code suffix}. */
    public ClassMatcher skipMethodNameEndsWith(String suffix) {
        this.methodFilter = this.methodFilter.and(m -> !m.getName().endsWith(suffix));
        return this;
    }

    /** Excludes methods whose name contains {@code infix}. */
    public ClassMatcher skipMethodNameContains(String infix) {
        this.methodFilter = this.methodFilter.and(m -> !m.getName().contains(infix));
        return this;
    }

    /** Excludes methods returning exactly {@code returnType}. */
    public ClassMatcher skipReturnType(Class<?> returnType) {
        this.methodFilter = this.methodFilter.and(m -> !m.getReturnType().equals(returnType));
        return this;
    }

    /** Excludes methods with exactly these parameter types. */
    public ClassMatcher skipMethodParameterTypes(Class<?>... paramTypes) {
        this.methodFilter = this.methodFilter.and(m -> {
            Class<?>[] actualParams = m.getParameterTypes();
            // Only an exact parameter-type match is skipped; anything else stays selected.
            if (actualParams.length != paramTypes.length) return true;
            for (int i = 0; i < paramTypes.length; i++) {
                if (!actualParams[i].equals(paramTypes[i])) return true;
            }
            return false;
        });
        return this;
    }

    /** Excludes methods annotated with {@code annotation}. */
    public ClassMatcher skipAnnotatedWith(Class<? extends Annotation> annotation) {
        this.methodFilter = this.methodFilter.and(m -> !m.isAnnotationPresent(annotation));
        return this;
    }

    /** Selects constructors with exactly these parameter types. */
    public ClassMatcher constructorParameterTypes(Class<?>... paramTypes) {
        return narrowConstructors(c -> {
            Class<?>[] actualParams = c.getParameterTypes();
            if (actualParams.length != paramTypes.length) return false;
            for (int i = 0; i < paramTypes.length; i++) {
                if (!actualParams[i].equals(paramTypes[i])) return false;
            }
            return true;
        });
    }

    /** Selects constructors with {@code count} parameters. */
    public ClassMatcher constructorParameterCount(int count) {
        return narrowConstructors(c -> c.getParameterCount() == count);
    }

    /** Selects constructors that have at least one parameter of exactly {@code targetType}. */
    public ClassMatcher constructorContainsParameterType(Class<?> targetType) {
        return narrowConstructors(c -> {
            for (Class<?> param : c.getParameterTypes()) {
                if (param.equals(targetType)) {
                    return true;
                }
            }
            return false;
        });
    }

    /** Selects every constructor, discarding earlier constructor filters. */
    public ClassMatcher allConstructors() {
        this.constructorFilter = c -> true;
        this.constructorsSelected = true;
        return this;
    }

    /** Deselects every constructor, discarding earlier constructor filters. */
    public ClassMatcher skipConstructors() {
        this.constructorFilter = c -> true;
        this.constructorsSelected = false;
        return this;
    }

    /**
     * Excludes constructors with exactly these parameter types. Does not select constructors by itself:
     * combine it with {@link #allConstructors()} or another {@code constructor*} filter.
     */
    public ClassMatcher skipConstructorParameterTypes(Class<?>... paramTypes) {
        this.constructorFilter = this.constructorFilter.and(c -> {
            Class<?>[] actualParams = c.getParameterTypes();
            // Only an exact parameter-type match is skipped; anything else stays selected.
            if (actualParams.length != paramTypes.length) return true;
            for (int i = 0; i < paramTypes.length; i++) {
                if (!actualParams[i].equals(paramTypes[i])) return true;
            }
            return false;
        });
        return this;
    }

    /**
     * Adds a listener for every selected method/constructor of every matching class (registered when
     * {@link InvocationMonitor#applyMatchersToClass(Class)} sees the class).
     */
    public ClassMatcher withListener(InvocationListener listener) {
        this.listeners.add(listener);
        return this;
    }

    /** @return the listeners added with {@link #withListener} (live list) */
    public List<InvocationListener> getListeners() {
        return listeners;
    }
}