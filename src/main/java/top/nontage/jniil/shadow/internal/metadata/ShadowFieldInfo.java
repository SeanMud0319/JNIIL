package top.nontage.jniil.shadow.internal.metadata;

/**
 * A {@code @Shadow} field and the target field it maps to.
 *
 * <p><b>Internal:</b> not part of the public API; it may change without notice.</p>
 */
public class ShadowFieldInfo {
    public final String targetOwner;
    public final String targetName;
    public final String desc;
    public final boolean isMutable;
    public final boolean isViewOnly;

    public ShadowFieldInfo(String targetOwner, String targetName, String desc, boolean isMutable, boolean isViewOnly) {
        this.targetOwner = targetOwner;
        this.targetName = targetName;
        this.desc = desc;
        this.isMutable = isMutable;
        this.isViewOnly = isViewOnly;
    }
}