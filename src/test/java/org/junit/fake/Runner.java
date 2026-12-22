package org.junit.fake;

import java.util.function.BooleanSupplier;

/** Stands for a test runner in the call stack. */
public final class Runner {
    private Runner() {}

    public static boolean ask(BooleanSupplier what) {
        boolean answer = what.getAsBoolean();
        return answer;
    }
}
