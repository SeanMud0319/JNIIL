package top.nontage.jniil.builder;

/** A list of Javassist parameter references ({@code $1}, {@code $2}, ...) passed to a hook call. */
public class MethodParams {

    private final int[] slots;

    private MethodParams(int[] slots) {
        this.slots = slots;
    }

    /** @return the parameters {@code $start} to {@code $end}, both inclusive */
    public static MethodParams range(int start, int end) {
        int[] s = new int[end - start + 1];
        for (int i = 0; i < s.length; i++) s[i] = start + i;
        return new MethodParams(s);
    }

    /** @return exactly the given parameter numbers, in this order */
    public static MethodParams of(int... indices) {
        return new MethodParams(indices);
    }

    /**
     * @return the parameter number at {@code index} in this list
     * @throws ArrayIndexOutOfBoundsException if {@code index} is outside the list
     */
    public int getSlot(int index) {
        return slots[index];
    }

    /** @return the parameters as a comma-separated argument list, e.g. {@code $1, $2} */
    public String build() {
        StringBuilder sb = new StringBuilder();
        for (int i = 0; i < slots.length; i++) {
            if (i > 0) sb.append(", ");
            sb.append("$").append(slots[i]);
        }
        return sb.toString();
    }
}
