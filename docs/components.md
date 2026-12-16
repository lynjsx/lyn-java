# Components, State & Reactivity

In `.lynj` files, **Capitalized methods** (`TaskBoard`, `Header`, `Card`) are JSX components, while **lowercase methods** (`listTasks`, `createTask`) are server functions callable via RPC or direct SSR invocation.

## Static Components Ship 0 Bytes JS

Any component that does not declare `state()`, `context()`, `live()`, `call()`, reactive `Page.*`, or `on*` event handlers compiles to a pure server-side HTML renderer:

```java
public LynNode Badge(String label, String tone) {
    return (
        <span class={"badge badge-" + tone}>{label}</span>
    );
}
```

Use it from any other `.lynj` component with standard JSX props:

```java
<Badge label="Java 8+" tone="ok" />
```

## Reactive State (`state()`)

Declare local reactive variables with `state(initialValue)`:

```java
public LynNode SearchBox() {
    String query = state("");
    boolean open = state(false);

    return (
        <div>
            <input value={query} onInput={e -> { query = e.target.value; }} />
            <p>Searching for: {query}</p>
        </div>
    );
}
```

- Initial values are evaluated in Java during SSR and serialized into `<script type="application/json" data-pe-state="i1">`.
- Mutations inside `onClick`, `onInput`, `onChange`, `onSubmit`, `onDrop`, etc. compile to fine-grained DOM updates (text markers `<!--pe:t:N-->`, attribute bindings, and vnode blocks `<!--pe:b:N-->`).
- Event handlers are always camelCase props (`onClick={...}`). An expression on a lowercase `on*` attribute (`onclick={user.bio}`) or on `srcdoc` is a compile error, because it would turn data into inline script or a same-origin document. Computed values for these attributes are also dropped at render time, on the server and in the browser. Literal values written in the source (`srcdoc="<p>Hi</p>"`) are unaffected.
- **Effectively final in SSR**: Because event handlers only emit to JavaScript, state variables stay effectively final inside Java SSR lambdas (`filter(tasks, t -> ...)`).

## Derived Variables

Any local variable referencing a reactive state, context, live, or call variable automatically becomes a reactive derived expression:

```java
List<Map<String, Object>> tasks = live("tasks", listTasks());
String filter = state("all");
List<Map<String, Object>> visible = eq(filter, "all")
    ? tasks
    : filter(tasks, t -> eq(get(t, "priority"), filter));
```

Whenever `tasks` or `filter` changes in the browser, `visible` recomputes automatically.

## Reactive HTTP & Uploads (`call()`)

`call(url, opts)` returns a `LynCall` with 6 reactive members: `.data`, `.status`, `.error`, `.loading`, `.progress` (0–100% upload progress via `XMLHttpRequest`), and `.run(...)`:

```java
LynCall uploader = call("/api/upload", mapOf("method", "POST", "lazy", true));

// Trigger from an input onChange handler:
onChange={e -> {
    Object f = e.target.files[0];
    if (truthy(f)) { uploader.run(f); }
}}
```

You can also pass a Java lambda callback to `call(() -> fetchReport(id))` to track loading/error state for arbitrary server RPC workflows.

## Zero `async`/`await` Server Calls

Calling any server function defined in the file from an event handler compiles automatically to an `async` handler awaiting `__lyn.callServer(fn, args)`:

```java
public Map<String, Object> rename(String id, String name) {
    validate(mapOf("name", name), stringMap("name", "required|min:2"));
    return TaskStore.rename(id, name);
}

// Inside component JSX:
<button onClick={() -> {
    try {
        rename(id, draft);
        editing = false;
    } catch (Exception err) {
        errorMsg = err.getMessage();      // "name must be at least 2 characters"
        problems = fieldErrors(err);      // {"name": "name must be at least 2 characters"}
    }
}}>Save</button>
```

When `validate(...)` rejects the input, `err.getMessage()` is the first problem (with "(and N more errors)" when there are several), and `fieldErrors(err)` maps each field to its message, for showing next to each input: keep it in state (`Map<String, Object> problems = state(new HashMap<String, Object>());`) and render `{str(get(problems, "name"))}`. For any other error, `fieldErrors(err)` is an empty map.

## Z-Index Layer Manager

Avoid z-index wars across modals, drawers, popovers, and toasts using `zIndex()`, `zIndexNext()`, and `zIndexRelease()`:

- Semantic base layers: `base` (0), `dropdown` (1000), `sticky` (1100), `overlay` (1200), `modal` (1300), `popover` (1400), `toast` (1500), `tooltip` (1600).

```java
int modalZ = state(1301);

<button onClick={() -> { modalZ = zIndexNext("modal"); open = true; }}>Open</button>
<div class="modal" style={"z-index:" + modalZ}>...</div>
<button onClick={() -> { zIndexRelease("modal", modalZ); open = false; }}>Close</button>
```
