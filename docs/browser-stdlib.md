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
- `new HashMap<>()` / `new LinkedHashMap<>()` / `new TreeMap<>()` → `{}`, `new HashMap<>(map)` / `new LinkedHashMap<>(map)` → a copy in `map`'s key order, `new TreeMap<>(map)` → a copy with its keys sorted as `String.compareTo` sorts them
- `throw new IllegalStateException(msg)` (any `...Exception` or `...Error`) → `throw new Error(msg)`, so `err.getMessage()` works in the `catch`
- `new Date()`, `new URL(...)` and other constructors the browser has stay as they are; any other `new X(...)` is a compile error at its line (`lynj check` reports it), because the browser has no such class
- `mapOf(k1, v1, ...)` / `Map.of(k1, v1, ...)` → a JS object with the keys in the order written (see [Java in the browser](#java-in-the-browser))

### Strings & Comparisons
- `str(x)` / `String.valueOf(x)` — null-safe string conversion, as Java writes values: `[1, a]` for a list, `{k=v}` for a map, `1.0E-4` for a double
- `num(x)` — parse a number as `Double.parseDouble` does (`"1e3"`, `" 2 "`, `"1.5d"`, `"NaN"`), `0` for anything else (`"0x10"`, `""`, `true`)
- `truthy(x)` — consistent Java/JS truthiness
- `eq(a, b)` / `a.equals(b)` / `ne(a, b)` — `Objects.equals` (lists item by item, maps by their entries in any order), or the same `String.valueOf`. In the browser an object that isn't data (an element, an event, a `Date`, a `Set`) equals itself only, and the map helpers pass it through as it is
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

## Java in the browser

The same code runs on the JVM for the first render and in the browser afterwards. `ParityTest` runs a set of fixtures
both ways (`bin/test`) and compares the results with each map key's type and place and each number's kind kept.

**Map key order.** `mapOf(...)`, `withKey(...)`, `fieldErrors(...)` and every map the server parses from JSON are
`LinkedHashMap`s: their keys stay in the order they were added. The browser keeps that order too, integer-like keys
included: `mapOf("b", 1, "10", 2, "2", 3)` loops as `b, 10, 2` in both (a plain JavaScript object would list `2, 10, b`).
State, server function results, live updates and context keep the key order the server wrote, and what the browser
sends back keeps the order it has. In the browser a new key goes last, a key set again keeps its place, and a key
removed and added again goes last, as `LinkedHashMap.put` and `remove` do.

The server decides the order of maps it builds itself: a `HashMap` lists its keys in hash order, a `TreeMap` sorted,
`Map.of(...)` in an order that changes from one JVM run to the next. The browser keeps whatever order the server sent,
but the maps browser code builds keep insertion order: `new HashMap<>(m)` copies `m` in its order where the server's
copy is in hash order, and `Map.of(...)` keeps the order written. Use `mapOf(...)` or `LinkedHashMap` for maps whose
order matters.

**Map keys are strings.** `mapOf` keys are `String.valueOf` of what you pass (`mapOf(1, "a")` has the key `"1"`, as in the
browser), and JSON has string keys only. A `Map<Integer, ...>` built on the server becomes string keys in the browser;
`get(m, 1)` finds the key `"1"` on both sides.

**Numbers.** The browser has one kind of number, so these differ from Java:

- A whole-number `double` is an int in the browser: JSON writes Java's `2.0` as `2`, so `str(2.0)` and `"n=" + 1.0` are
  `"2"` and `"n=1"` in the browser, `"2.0"` and `"n=1.0"` on the server, and `eq(1, 1.0)` is true in the browser only.
  Doubles with a fraction (`0.1 + 0.2`, `1.5E-4`, `1.23456785E7`), `NaN`, `Infinity` and `-0.0` print as Java prints them.
- Java's int arithmetic: `7 / 2` of two ints is `3` on the server and `3.5` in the browser, and an `int` past
  `2147483647` wraps around on the server only. Use `toInt(a / b)` (or `ceilDiv`) where an int result matters.
- A `long` past 2^53 (9007199254740992) loses its last digits in the browser: send ids that large as strings.
- `+` with a string is JavaScript's: `"x" + list` is `"x1,2"` in the browser; `str(list)` writes `[1, 2]` on both sides.



Inspect the exact helpers and runtime modules emitted for any `.lynj` file via **Lyn Studio** (`/_lyn/studio` → Diagnostics) or the CLI:

```bash
./bin/lynj compile examples/taskboard/ui/pages/index.lynj --js
```

In production, runtime modules (`blocks.js`, `components.js`, `context.js`, `server.js`, `live.js`, `call.js`, `nav.js`) are included **only when used** (`hmr.js` is never loaded), keeping static MPA pages at **0 bytes JS**. In development mode (`dev: true`), all runtime modules plus `hmr.js` are loaded so adding `state()`, `live()`, `call()`, or `context()` during Hot Module Replacement works without a full page reload.
