package dev.lyn.runtime;

/** Trusted pre-rendered HTML node returned by every .lynj component. */
public final class LynNode {
    private final String html;

    public LynNode(String html) {
        this.html = html == null ? "" : html;
    }

    public String html() { return html; }

    @Override
    public String toString() { return html; }
}
