package top.nontage.jniil.intellij;

import com.intellij.openapi.util.IconLoader;

import javax.swing.Icon;

/** Gutter icons. Distinct from the platform's implements/overrides arrows, which share a gutter line. */
public final class JniilIcons {
    /** On a hook: goes to the method it injects. */
    public static final Icon HOOK = IconLoader.getIcon("/icons/hook.svg", JniilIcons.class);
    /** On an injected method: goes to its hooks. */
    public static final Icon INJECTED = IconLoader.getIcon("/icons/injected.svg", JniilIcons.class);

    private JniilIcons() {
    }
}
