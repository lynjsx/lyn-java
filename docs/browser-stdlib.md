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
- `sort(list)`, `reverse(list)`, `keys(map)`, `values(map)`
- `listOf(...)` / `List.of(...)` / `Arrays.asList(...)` → JS `[...]`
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
- `min(list)`, `max(list)`, `sum(list)`
- `zIndex(layer)`, `zIndexNext(layer)`, `zIndexRelease(layer, val)`

## Tree-Shaking in Action

Inspect the exact helpers and runtime modules emitted for any `.lynj` file via **Lyn Studio** (`/_lyn/studio` → Diagnostics) or the CLI:

```bash
./bin/lynj compile examples/taskboard/ui/pages/index.lynj --js
```

Runtime modules (`blocks.js`, `components.js`, `context.js`, `server.js`, `live.js`, `call.js`, `nav.js`, `hmr.js`) are similarly included **only when used**, keeping static pages at **0 bytes JS**.
