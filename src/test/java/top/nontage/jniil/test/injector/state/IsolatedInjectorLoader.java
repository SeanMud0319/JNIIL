package top.nontage.jniil.test.injector.state;

import java.net.URL;
import java.net.URLClassLoader;

/**
 * Child-first loader that gives a test its own copy of JNIIL's injector classes, the way a plugin that
 * shades JNIIL into a child-first classloader would.
 *
 * <p>Only the classes that never live in the bootstrap jar are isolated (injector base, the three
 * injectors and the revert package). Everything the bootstrap keeps (cache, MethodInfo, interfaces,
 * annotations, utils...) is delegated, exactly like in a real deployment.</p>
 */
public final class IsolatedInjectorLoader extends URLClassLoader {

    public IsolatedInjectorLoader(URL jniilJar, ClassLoader parent) {
        super(new URL[]{jniilJar}, parent);
    }

    @Override
    protected Class<?> loadClass(String name, boolean resolve) throws ClassNotFoundException {
        if (!isolated(name)) {
            return super.loadClass(name, resolve);
        }
        synchronized (getClassLoadingLock(name)) {
            Class<?> loaded = findLoadedClass(name);
            if (loaded == null) {
                loaded = findClass(name);
            }
            if (resolve) {
                resolveClass(loaded);
            }
            return loaded;
        }
    }

    private static boolean isolated(String name) {
        String p = "top.nontage.jniil.injector.";
        if (!name.startsWith(p)) return false;
        String rest = name.substring(p.length());
        if (rest.startsWith("base.") || rest.startsWith("revert.") || rest.equals("StandardMethodInjector")) {
            return true;
        }
        if (rest.startsWith("functional.")) {
            return !rest.startsWith("functional.internal.")
                    && !rest.equals("functional.MethodInfo")
                    && !rest.equals("functional.InvokeRedirectInfo");
        }
        return rest.startsWith("insn.") && !rest.equals("insn.InsnContext");
    }
}
