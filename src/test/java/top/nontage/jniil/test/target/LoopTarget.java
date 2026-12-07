package top.nontage.jniil.test.target;

/** A method whose hook point sits inside a loop, so every path into the loop header must agree on the stack. */
public class LoopTarget {

    public int sum(int n) {
        int total = 0;
        for (int i = 0; i < n; i++) {
            total += step(i);
        }
        return total;
    }

    private static int step(int i) {
        return i;
    }
}
