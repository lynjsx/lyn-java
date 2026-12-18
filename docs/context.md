# Shared Context (`context()`)

Share reactive state across sibling and deeply nested `.lynj` components without prop drilling using `context(key, defaultValue)`.

## Defining & Consuming Shared Context

```java
// ui/components/ThemeToggle.lynj
public LynNode ThemeToggle() {
    String theme = context("theme", "dark");

    return (
        <button onClick={() -> {
            theme = eq(theme, "dark") ? "light" : "dark";
        }}>
            Theme: {upper(theme)}
        </button>
    );
}
```

```java
// ui/components/HeaderBanner.lynj
public LynNode HeaderBanner() {
    String theme = context("theme", "dark");

    return (
        <div class={"banner theme-" + theme}>
            Current theme: <strong>{theme}</strong>
        </div>
    );
}
```

## Server Context from `src/AppSetup` (`LynContext`)

```java
// src/AppSetup.java
LynContext.set("locale", "fr");                                        // context("locale", "en") starts from "fr"
LynContext.define("plan", () -> billing.planOf(LynAuth.user()));       // computed once per request, when first read
LynContext.set("stripeKey", LynEnv.require("STRIPE_SECRET")).serverOnly();
LynContext.define("metrics", Metrics::now).allow("Admin*");            // or .guard(component -> ...)
```

```java
String plan = String.valueOf(LynContext.get("plan", "free"));          // any component or server function
```

`context(key, ...)` of a server-only key, or in a component the policy doesn't allow, is a 403, so the value never reaches a browser.

## How It Works

1. **Server-Side Rendering (Java)**: `ComponentContext` holds a per-request `ContextStore`. The first component that calls `context("theme", "dark")` initializes the key if unset; subsequent components in the same request read the same value.
2. **Client-Side Hydration (`runtime/context.js`)**: Any component declaring `context(...)` automatically pulls in the tiny `context.js` runtime module (tree-shaken out for pages that don't use context).
3. **Reactive Sync**: Mutating `theme` in `ThemeToggle` notifies every mounted island subscribed to `"theme"`, immediately updating `HeaderBanner` in the DOM.

## Best Practices

- Keep shared context keys short and domain-scoped (`"theme"`, `"cartCount"`, `"activeOrg"`).
- Store JSON-serializable values (strings, numbers, booleans, lists, maps) so SSR hydration matches client state cleanly.
- Use `live()` instead of `context()` when state must sync across **multiple browser tabs or users**.
