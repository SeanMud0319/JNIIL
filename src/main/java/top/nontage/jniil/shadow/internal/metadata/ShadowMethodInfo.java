package top.nontage.jniil.shadow.internal.metadata;

/**
 * A {@code @Shadow} method and the target method it maps to.
 *
 * <p><b>Internal:</b> not part of the public API; it may change without notice.</p>
 */
public class ShadowMethodInfo {
    public final String targetOwner;
    public final String targetName;
    public final String desc;

    public ShadowMethodInfo(String targetOwner, String targetName, String desc) {
        this.targetOwner = targetOwner;
        this.targetName = targetName;
        this.desc = desc;
    }
}
