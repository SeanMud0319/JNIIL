package top.nontage.jniil.test.injector.state;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;

/**
 * Records which pieces of code ran, so tests can check that every injection on a class is still alive.
 *
 * <p>Plain class without any JNIIL dependency: the targets and the generated hooks both call it.</p>
 */
public final class StateTrace {
    private static final List<String> EVENTS = Collections.synchronizedList(new ArrayList<String>());

    private StateTrace() {
    }

    public static void add(String event) {
        EVENTS.add(event);
    }

    public static List<String> snapshot() {
        synchronized (EVENTS) {
            return new ArrayList<>(EVENTS);
        }
    }

    public static void clear() {
        EVENTS.clear();
    }
}
