package top.nontage.jniil.injector.revert;

import top.nontage.jniil.JNIIL;
import top.nontage.jniil.exception.ClassRedefinitionException;
import top.nontage.jniil.injector.base.AbstractMethodInjector;
import top.nontage.jniil.injector.cache.InjectionCacheProxy;

import java.lang.instrument.Instrumentation;
import java.lang.instrument.UnmodifiableClassException;

/**
 * Utility for reverting class bytecode modifications.
 * * <p><b>WARNING: Use of this class is discouraged.</b></p>
 * * <p>While this reverter allows rolling back bytecode changes, it poses significant risks:
 * <ul>
 * <li><b>Instruction Offset Shifts:</b> Repeatedly re-injecting and reverting can lead to
 * inconsistent instruction offsets, making subsequent {@code @At} injections (based on
 * line numbers or ordinals) unreliable or impossible.</li>
 * <li><b>State Inconsistency:</b> It only restores the bytecode structure; it cannot
 * revert the actual runtime memory state or static variables modified by the injected code.</li>
 * <li><b>JVM Stability:</b> Frequent class retransformation increases the likelihood of
 * {@code VerifyError} and may trigger edge cases in the JVM's class-loading subsystem.</li>
 * </ul>
 * * <p><b>Recommendation:</b> It is highly recommended to design your application to use
 * permanent injections. If you must toggle logic, consider using a runtime flag or
 * conditional branches within your injected bytecode rather than modifying the class structure.</p>
 */
public class InjectionReverter {
    /**
     * The JVM's {@link Instrumentation}, looked up on every use.
     *
     * <p>Not cached in a {@code static final} field: that field is initialized when this class is, and
     * if that happens before {@code JNIILBootstrap.install()} succeeded (for example between a failed and a
     * retried install), {@code JNIIL.getInstrumentation()} throws and the JVM marks the whole class as
     * unusable for the rest of its life.</p>
     */
    private static Instrumentation inst() {
        return JNIIL.getInstrumentation();
    }

    /**
     * Reverts a class to the state represented by the provided {@link InjectionRecord}.
     *
     * <p>The class gets the bytecode it had right <b>before</b> the injection the record describes. That
     * record and every later one are dropped from the history, so a record can be applied only once and
     * the injections after it cannot be reapplied from the history.</p>
     *
     * @param record The historical record of the class to be restored.
     * @throws IllegalArgumentException      If the record is {@code null}, its class was unloaded, it has no
     *                                       bytecode, or it is no longer part of the history (an earlier
     *                                       revert went past it).
     * @throws UnsupportedOperationException If JNIIL revert storage is not enabled.
     * @throws ClassRedefinitionException    If the JVM rejects the bytecode; the class, the cache and the
     *                                       history are left unchanged.
     */
    public static void revertInjection(InjectionRecord record) {
        if (record == null) {
            throw new IllegalArgumentException("InjectionRecord cannot be null");
        }

        AbstractMethodInjector.requireRevertStorage();

        Class<?> clazz = record.getType();
        if (clazz == null) {
            throw new IllegalArgumentException("Class " + record.getTypeName() + " has been unloaded");
        }
        byte[] bytes = record.getBytecode();

        if (bytes == null || bytes.length == 0) {
            throw new IllegalArgumentException("Bytecode is null or empty");
        }

        synchronized (InjectionCacheProxy.lockFor(clazz)) {
            if (!AbstractMethodInjector.isInHistory(record)) {
                throw new IllegalArgumentException("Record #" + record.getCount() + " of " + record.getTypeName()
                        + " is not part of the current history (it was already reverted past)");
            }
            apply(clazz, bytes);
            // The injections recorded from this point on are gone now.
            AbstractMethodInjector.trimInjectionHistory(record);
        }
    }

    private static void apply(Class<?> clazz, byte[] bytes) {

        // The replay transformer serves the cache, so the reverted bytes go there first; that also keeps
        // the revert in place across later external retransforms. Put the cache back if the JVM refuses.
        InjectionCacheProxy.ensureReplayTransformer(inst());
        byte[] previous = InjectionCacheProxy.get(clazz);
        InjectionCacheProxy.put(clazz, bytes);
        try {
            inst().retransformClasses(clazz);
        } catch (UnmodifiableClassException | RuntimeException | LinkageError e) {
            InjectionCacheProxy.restore(clazz, previous);
            throw new ClassRedefinitionException(clazz, e);
        }
    }
}