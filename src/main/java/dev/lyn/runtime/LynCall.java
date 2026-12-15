package dev.lyn.runtime;

/** Reactive 6-slot call() handle mirrored cleanly between Java SSR and browser runtime/call.js. */
public final class LynCall {
    public Object data = null;
    public String status = "idle";
    public String error = null;
    public boolean loading = false;
    public int progress = 0;

    public Object run(Object... args) {
        return null;
    }
}
