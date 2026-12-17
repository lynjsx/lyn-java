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

A local that references no state (`List<String> ids = loadIds();`, `String label = "Total";`) and that the island's
markup or handlers use is computed once, on the server, and sent to the browser with the island's state. It doesn't
change in the browser unless a handler assigns it. Its value must be data (text, numbers, booleans, lists, maps):

```java
public LynNode Parity() {
    List<String> ids = parityIds();                     // a server call, made once while rendering
    int round = state(0);
    return (
        <div>
            <button onClick={() -> { round = round + 1; }}>Again</button>
            <ul>{map(ids, id -> (<li>{id + " #" + round}</li>))}</ul>
        </div>
    );
}
```

## Children

Markup between a component's tags arrives in its `children` parameter, which is a `LynNode` (several elements and text
included):

```java
public LynNode Card(String title, LynNode children) {
    return (<section class="card"><h2>{title}</h2>{children}</section>);
}

<Card title="Totals"><p>3 open</p><p>2 done</p></Card>
<Card title="Note">plain text works too</Card>
```

`children={...}` as a prop works the same way. A layout reads it as `props.get("children")` (see [Pages](pages.md)).

## What JSX Renders

- `{text}` and `{number}` render as text, escaped; `{null}` renders nothing.
- `{true}` and `{false}` render nothing, so `{open && "Open"}`-style conditions don't print `false`. Write `{str(flag)}`
  to show `true` or `false`.
- `{list}` of nodes renders each one; `{node}` (a `LynNode`) renders as it is.
- Numbers keep the text the server wrote until their value changes: a whole `double` is `3.0` in Java, where the
  browser would write `3`, and a `long` past 2^53 (9007199254740993) is one the browser can only hold rounded
  (9007199254740992). The browser writes a number its own way once its value changes. Text that is not just the
  number, such as `{"w=" + whole}`, is written as the browser writes it at the island's first update; set
  `__lyn.keepServerText = true` in a script between the runtime's `lyn.js` and the components' code to keep all the
  server's text until its value changes. In a condition or a list, values next to each other or to static text
  (`{a}{b}`, `{price}/{big}`, `n={n}`) are one piece of text in the server's HTML: the browser writes that text its
  own way when the page loads (each value once), with `keepServerText` too.
- `key={...}` on the elements a `map(...)` returns gives each row an identity: when the list changes order, each row's
  element moves with its data instead of being rewritten, so inputs keep what was typed, their focus and their caret.
  The `key` attribute itself is not in the HTML. Keys must be unique within the list (text or numbers); without keys,
  rows are matched by position.
- Rows placed directly in a `<table>` (`<table>{map(rows, r -> (<tr>...</tr>))}</table>`) are put in a `<tbody>`, as
  the browser's HTML parser would, so updates find them.

## Components in markup the browser renders

Lyn Java renders components on the server only. A component inside markup the browser renders again when state
changes (a condition, a `map(...)` or another `{...}` expression of a component with state) is a compile error at its
line, for `lynj check`, `lynj compile` and `lynj serve`:

```java
{open ? (<Badge label="new" />) : null}   // error: <Badge> is inside markup the browser renders
```

Write its markup inline (`{open ? (<b class="badge">new</b>) : null}`), or move the state the markup depends on into
the component and put it outside any `{...}`: a component with state of its own is an island that updates itself.
(A component without state, outside any `{...}`, is rendered once on the server: its props don't follow the state
of the component around it.)

## Reactive HTTP & Uploads (`call()`)

`call(url, opts)` returns a `LynCall` with these reactive members, and `.run(...)`:

| Member | Type | What it is |
|---|---|---|
| `.data` | `Object` | The last successful response (JSON parsed), or what the callback returned |
| `.status` | `String` | `"idle"`, `"loading"`, `"success"` or `"error"` |
| `.error` | `String` | The failure's message (a JSON body's `"error"` or `"message"`), `null` otherwise |
| `.loading` | `boolean` | `true` while a call is running |
| `.progress` | `int` | 0–100% upload progress (via `XMLHttpRequest`) |
| `.errorData` | `Object` | What a failed response said beyond its message: its `"data"`, or `{"errors": ...}` when it has `"errors"`. For a `422` from `validate(...)` that is `{"errors": {field: message}}`. `null` when a call starts, on success, and when the response had none |
| `.code` | `int` | The HTTP status of the last response (`200`, `404`, `422`, ...). `0` before the first response, while a call runs, and after a network error. A callback that returns a value counts as `200` |

A call that is replaced by a newer one, or stopped because its island left the page, changes none of them. On the
server (the first render) they are `null`, `"idle"`, `null`, `false`, `0`, `null` and `0`.

```java
LynCall uploader = call("/api/upload", mapOf("method", "POST", "lazy", true));

// Trigger from an input onChange handler:
onChange={e -> {
    Object f = e.target.files[0];
    if (truthy(f)) { uploader.run(f); }
}}
```

You can also pass a Java lambda callback to `call(() -> fetchReport(id))` to track loading/error state for arbitrary server RPC workflows. `.data` is what the lambda returns (`call(() -> fetchReport(id))` returns `fetchReport`'s value; a block body returns with `return`). When the server function fails, `.code` is its HTTP status and `.errorData` its data (a `422` from `validate(...)`: `{"errors": {...}}`).

Per-field errors from an endpoint that calls `validate(...)` (see [Validation](endpoints.md#validation-validate)):

```java
LynCall signup = call("/api/signup", mapOf("method", "POST", "lazy", true));

<button onClick={() -> { signup.run(mapOf("email", email, "name", name)); }}>Sign up</button>
{signup.code == 422 ? (<p class="error">{str(get(get(signup.errorData, "errors"), "email"))}</p>) : null}
```

A failed call is also reported in the browser console and as a `lyn:error` event (`detail.where` is `"call()"`).

## Zero `async`/`await` Server Calls

Calling a public server function from an event handler, whether it is defined in the same file or in any other `.lynj` file of the project, compiles automatically to an `async` handler awaiting `__lyn.callServer(fn, args)`:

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

## Granular Permission Rendering (`permission="..."`, `@Permission`, `isAllowed`)

Guard JSX elements, child components, or whole `.lynj` components with **Permission Objects** managed by `dev.lyn.Permissions`. Unauthorized elements are omitted cleanly during both Java SSR and browser island reactivity, and the `permission` attribute is stripped so it never leaks into DOM HTML:

```java
// 1. Repeatable component-level @Permission annotation (with optional fallback component)
@Permission(
    value = "billing.view",
    label = "View Billing Dashboard",
    group = "Billing",
    fallback = "UpgradeNotice"
)
public LynNode BillingPanel(String plan) {
    return (<section><h3>Plan: {plan}</h3></section>);
}

// 2. JSX element tag, component tag, top body & inline JSX flow
public LynNode TaskCard(String id, String title, String plan) {
    boolean canEdit = isAllowed("tasks.edit|tasks.manage");

    return (
        <article class="card">
            <h3>{title}</h3>

            <div class="danger-zone" permission="tasks.delete">
                <button onClick={() -> { deleteTask(id); }}>Delete Task</button>
            </div>

            <BillingPanel permission="billing.view" plan={plan} />

            {canEdit ? (<button>Edit Task</button>) : null}
            {is_allowed("audit.view") ? (<a href="/audit">Audit Log</a>) : null}
        </article>
    );
}
```

- Both `isAllowed("key")` and `is_allowed("key")` work in top component bodies, inline JSX expressions, and Java server methods, supporting OR lists (`"tasks.edit|tasks.manage"`) and role wildcards (`"*"`, `"tasks.*"`, `"billing:*"`).
- Rendered pages inject `<meta name="lyn-permissions" content='[...]'>` (merged automatically on SPA navigation) so browser islands evaluate permissions reactively without extra round-trips.

See [Admin Console (/_lyn/admin) & Granular RBAC](admin.md) for Roles, User Groups, and the `/_lyn/admin#rbac` Access Control console.

## Values in `<script>` and `style`

HTML escaping doesn't make a value safe inside a script, so `<script>var n = {n};</script>` is a compile error. Put data in an attribute (`<div data-n={n}>`) and read it from the script, or use `<script html={...}>` for text you wrote yourself. A string literal (`<script>{"go(1)"}</script>`) is fine.

In `style={mapOf("color", color)}` each value stays in its own property: a `;`, `{` or `}` in it gets a backslash, on the server and in the browser, so `red; position: fixed` is an invalid color and not a second declaration. Don't put visitors' text inside a `<style>` element.

## Trusted HTML

`<div html={post}></div>` shows `post` as HTML without escaping it, so sanitize HTML from other people first. Islands inside it aren't started: the element gets a `data-pe-html` attribute, and the browser ignores Lyn's markers (`data-pe-*` attributes and `pe:` comments) in its content. To show a component, write it as a tag and not as HTML.

On the server, `{rawHtml(post)}` between tags does the same without an element of its own. There the markers are renamed (`data-x-pe-*`), unless the HTML comes from a rendered component inside the call, as in `rawHtml(node.html())`. HTML you put in a variable with `rawHtml(...)` first keeps its markers, so use one of the two forms above for HTML from other people.

## Attributes that are true or false

`aria-*`, `draggable`, `spellcheck` and `contenteditable` are written as `"true"` or `"false"`. `disabled`, `checked`, `hidden` and the like are there or not. Any other attribute is `"true"`, or left out when false.
