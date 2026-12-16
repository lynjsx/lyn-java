# Browser Stdlib & Tree-Shaking (`__pe.jv`)

Lyn Java lets you write idiomatic Java collection, string, and math helpers inside reactive JSX and event handlers. During compilation:

1. On the JVM (SSR), methods on `LynBase` execute natively in Java.
2. In the browser, `JavaToJs` maps calls to `__pe.jv.*` helpers defined in `runtime/java.js` and compiled to `runtime/dist/java.json`.
3. `BrowserRuntime.emitJavaHelpers(usedJv)` **tree-shakes** the helper map per page — only the exact helpers referenced by interactive islands on that page are inlined!

## Available Helpers (SSR + Browser Parity)

### Collections & Maps
- `map(list, x -> ...)` — transform every element into a new list
- `filter(list, x -> ...)` — keep matching elements
- `find(list, x -> ...)` — first matching element or `null`
- `any(list, x -> ...)` — `true` if any element matches
- `count(list, x -> ...)` — count elements matching predicate
- `size(x)` / `len(x)` / `isEmpty(x)` — works on `List`, `Map`, and `String`
- `get(obj, key)` / `obj.get(key)` — safe map key or list index lookup
- `concat(list, item)` — return new list with `item` appended
- `sort(list)` / `sort(list, (a, b) -> ...)`, `reverse(list)`, `keys(map)`, `values(map)`
- `sortBy(list, key, desc)` — sort maps by one key: numerically when both values are numbers (or numeric strings), else case-insensitively; stable
- `slice(list, from, to)` — elements `[from, to)`, bounds clamped like JavaScript's `Array.slice`
- `range(from, to)` — the integers `from..to`, both included
- `withKey(map, key, value)` — a copy of the map with one key set (state updates replace a map rather than change it)
- `without(list, item)` — a copy without the elements equal to `item`
- `fieldErrors(err)` — in a `catch` after a server function call, the field → message map of a failed `validate(...)` (empty for other errors)
- `listOf(...)` / `List.of(...)` / `Arrays.asList(...)` → JS `[...]`
- `new ArrayList<>()` / `new LinkedList<>()` → `[]`, `new ArrayList<>(list)` → a copy; `new HashSet<>(list)` → a copy without duplicates
- `new HashMap<>()` / `new LinkedHashMap<>()` / `new TreeMap<>()` → `{}`, `new HashMap<>(map)` → a copy
- `throw new IllegalStateException(msg)` (any `...Exception` or `...Error`) → `throw new Error(msg)`, so `err.getMessage()` works in the `catch`
- `new Date()`, `new URL(...)` and other constructors the browser has stay as they are; any other `new X(...)` is a compile error at its line (`lynj check` reports it), because the browser has no such class
- `mapOf(k1, v1, ...)` / `Map.of(k1, v1, ...)` → JS `{k1: v1, ...}`

### Strings & Comparisons
- `str(x)` / `String.valueOf(x)` — null-safe string conversion
- `num(x)` — parse number (defaults to `0`)
- `truthy(x)` — consistent Java/JS truthiness
- `eq(a, b)` / `a.equals(b)` / `ne(a, b)` — value equality
- `upper(s)`, `lower(s)`, `trim(s)`
- `contains(haystack, needle)`, `startsWith(s, p)`, `endsWith(s, p)`
- `join(sep, list)`, `split(sep, s)`

### Math & Z-Index
- `min(a, b, ...)` / `min(list)`, `max(...)`, `sum(list)` / `sum(list, x -> ...)` — numbers (`Double`/`double` in Java)
- `toInt(x)` — a number truncated to an `int`, `0` for anything that isn't one (form values arrive as strings)
- `ceilDiv(a, b)` — `a / b` rounded up, for page counts
- `Math.max`, `Math.min`, `Math.abs` and the other `Math.*` calls pass through to JavaScript's `Math` unchanged. Casts such as `(int) x` don't translate: use `toInt(x)` in code that runs in the browser.
- `zIndex(layer)`, `zIndexNext(layer)`, `zIndexRelease(layer, val)`

Derived values (a component local computed from state) are computed once per browser update, however many bindings read them, and again after the next state change.

## Tree-Shaking in Action

Inspect the exact helpers and runtime modules emitted for any `.lynj` file via **Lyn Studio** (`/_lyn/studio` → Diagnostics) or the CLI:

```bash
./bin/lynj compile examples/taskboard/ui/pages/index.lynj --js
```

In production, runtime modules (`blocks.js`, `components.js`, `context.js`, `server.js`, `live.js`, `call.js`, `nav.js`) are included **only when used** (`hmr.js` is never loaded), keeping static MPA pages at **0 bytes JS**. In development mode (`dev: true`), all runtime modules plus `hmr.js` are loaded so adding `state()`, `live()`, `call()`, or `context()` during Hot Module Replacement works without a full page reload.
