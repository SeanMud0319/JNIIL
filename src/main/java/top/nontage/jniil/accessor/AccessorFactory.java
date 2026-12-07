package top.nontage.jniil.accessor;

import top.nontage.jniil.accessor.internal.AccessorGenerator;
import top.nontage.jniil.exception.AccessorException;

import java.lang.ref.ReferenceQueue;
import java.lang.ref.WeakReference;
import java.util.HashMap;
import java.util.Map;

/**
 * Creates (and caches) generated accessors per target instance.
 *
 * <p>Caching rules:</p>
 * <ul>
 *     <li>Keys are compared by <b>identity</b>: two objects that happen to be {@code equals()} must
 *     never share an accessor, otherwise one would silently read/write the other's fields.</li>
 *     <li>Both the target and the generated accessor are held weakly, so a cached pair disappears as
 *     soon as the application drops its references. (The accessor holds the target, so a strong value
 *     would keep its own key alive forever.)</li>
 * </ul>
 */
public class AccessorFactory {

    private static final ReferenceQueue<Object> TARGET_QUEUE = new ReferenceQueue<Object>();
    private static final Map<InstanceKey, Map<Class<?>, AccessorRef>> CACHE = new HashMap<InstanceKey, Map<Class<?>, AccessorRef>>();

    private AccessorFactory() {
    }

    /**
     * Returns an accessor for {@code instance}, cached per (instance, accessor interface).
     *
     * @param instance          the object whose members the accessor reads, writes or invokes
     * @param accessorInterface interface whose methods are annotated with {@code @Accessor} or
     *                          {@code @Invoker}
     * @return the accessor
     * @throws IllegalArgumentException if an argument is {@code null} or {@code accessorInterface} is not an
     *                                  interface
     * @throws AccessorException        if the interface does not match the target (missing field, static
     *                                  mismatch, setter for a final field, unannotated method) or the
     *                                  accessor class cannot be generated or defined
     */
    public static <T> T getAccessor(Object instance, Class<T> accessorInterface) {
        if (instance == null) {
            throw new IllegalArgumentException("instance cannot be null");
        }
        if (accessorInterface == null) {
            throw new IllegalArgumentException("accessorInterface cannot be null");
        }
        if (!accessorInterface.isInterface()) {
            throw new IllegalArgumentException("Accessor type must be an interface: " + accessorInterface.getName());
        }

        synchronized (CACHE) {
            expungeCollectedTargets();

            Map<Class<?>, AccessorRef> perInterface = CACHE.get(new InstanceKey(instance, null));
            if (perInterface != null) {
                AccessorRef cached = perInterface.get(accessorInterface);
                Object accessor = cached == null ? null : cached.get();
                if (accessor != null) {
                    return accessorInterface.cast(accessor);
                }
            } else {
                perInterface = new HashMap<Class<?>, AccessorRef>();
                CACHE.put(new InstanceKey(instance, TARGET_QUEUE), perInterface);
            }

            Object created = AccessorGenerator.registerAccessor(instance, accessorInterface);
            perInterface.put(accessorInterface, new AccessorRef(created));
            return accessorInterface.cast(created);
        }
    }

    /**
     * Drops cache entries whose target has been garbage collected.
     */
    private static void expungeCollectedTargets() {
        Object collected;
        while ((collected = TARGET_QUEUE.poll()) != null) {
            CACHE.remove(collected);
        }
    }

    /**
     * Weak key with identity semantics ({@link WeakReference} without these would use the target's own
     * {@code equals}/{@code hashCode}).
     */
    private static final class InstanceKey extends WeakReference<Object> {
        private final int hash;

        InstanceKey(Object referent, ReferenceQueue<Object> queue) {
            super(referent, queue);
            this.hash = System.identityHashCode(referent);
        }

        @Override
        public int hashCode() {
            return hash;
        }

        @Override
        public boolean equals(Object other) {
            if (this == other) return true;
            if (!(other instanceof InstanceKey)) return false;
            Object mine = get();
            Object theirs = ((InstanceKey) other).get();
            return mine != null && mine == theirs;
        }
    }

    private static final class AccessorRef extends WeakReference<Object> {
        AccessorRef(Object referent) {
            super(referent);
        }
    }
}
