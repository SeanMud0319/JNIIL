package top.nontage.jniil.injector.revert;

import top.nontage.jniil.JNIIL;
import top.nontage.jniil.injector.base.AbstractMethodInjector;

import java.lang.ref.WeakReference;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.List;

/**
 * Represents a historical snapshot of a class's bytecode captured during the injection process.
 *
 * <p>This record is used by the {@link InjectionReverter} to roll back changes made to a class
 * by restoring it to a previously captured state. Each record tracks the original bytecode
 * and the order in which the injection occurred.</p>
 */
public class InjectionRecord {
    /** The class type that was modified. */
    private final WeakReference<Class<?>> type;

    /** Binary name of {@link #type}, kept for diagnostics after the class was unloaded. */
    private final String typeName;

    /** The raw bytecode of the class captured before or after a specific injection. */
    private final byte[] bytecode;

    /** The sequence index of this injection record. */
    private final int count;

    /**
     * Constructs a new InjectionRecord.
     *
     * @param type     The class associated with this injection.
     * @param bytecode The bytecode state to be stored.
     * @param count    The chronological order or iteration count of this injection.
     */
    public InjectionRecord(Class<?> type, byte[] bytecode, int count) {
        if (type == null) throw new IllegalArgumentException("type cannot be null");
        if (bytecode == null) throw new IllegalArgumentException("bytecode cannot be null");
        // Weak: the history must not keep a plugin's classloader alive after the plugin is unloaded.
        this.type = new WeakReference<Class<?>>(type);
        this.typeName = type.getName();
        this.bytecode = Arrays.copyOf(bytecode, bytecode.length);
        this.count = count;
    }

    /**
     * @return The class type associated with this record, or {@code null} once that class (and its
     * classloader) has been unloaded.
     */
    public Class<?> getType() {
        return type.get();
    }

    /** @return The binary name of the recorded class, available even after it was unloaded. */
    public String getTypeName() {
        return typeName;
    }

    /** @return The stored bytecode array. */
    public byte[] getBytecode() {
        return Arrays.copyOf(bytecode, bytecode.length);
    }

    /** @return The historical count/sequence index of this injection. */
    public int getCount() {
        return count;
    }

    /**
     * Retrieves the list of injection history records for a specific class.
     *
     * @param clazz The target class to look up.
     * @return A list of {@link InjectionRecord} for the given class.
     * @throws UnsupportedOperationException if {@code JNIIL.isStoreRevertByteCode()} is false.
     */
    public static List<InjectionRecord> getInjectionHistory(Class<?> clazz) {
        AbstractMethodInjector.requireRevertStorage();

        List<InjectionRecord> history = AbstractMethodInjector.getInjectionRecords().get(clazz);
        if (history == null) {
            return Collections.emptyList();
        }
        // Snapshot: the live list is appended to while injections happen.
        return Collections.unmodifiableList(new ArrayList<>(history));
    }
}