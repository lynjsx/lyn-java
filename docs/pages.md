# Pages, Layouts, Routing & SPA Navigation

Lyn Java supports both **file-based routing** under `ui/pages/` and **explicit `@Route(...)` annotations**.

## File-Based Routes

| File Path | URL Pattern | Params Passed to Component |
|---|---|---|
| `ui/pages/index.lynj` | `/` | — |
| `ui/pages/about.lynj` | `/about` | — |
| `ui/pages/users/[id].lynj` | `/users/:id` | `String id` |
| `ui/pages/docs/[...slug].lynj` | `/docs/*slug` | `String slug` |
| `ui/pages/not_found.lynj` | Custom 404 fallback | `String path` |

Route priority is deterministic: static segments match before `:param` segments, which match before `*catchall` segments.

## Query String and Request

Component parameters come from the path only. Read the query string with `Page.query("name")` (the last value when a
key repeats; `null` when it's missing), or typed with a default through `queryInt`, `queryLong`, `queryDouble`, `queryBool` and the path with `Page.path()`. A parameter of type `LynRequest` gets the
request itself, for headers and cookies; `Page.request()` returns the same object from anywhere in the render:

```java
// ui/pages/products.lynj, served at /products?q=desk&page=2
public LynNode Products(LynRequest req) {
    String q = Page.query("q", "");                      // "desk" ("" when there is no ?q=)
    int page = Page.queryInt("page", 1);                 // 2 (a missing or bad value gives 1)
    boolean stock = Page.queryBool("stock", false);      // ?stock=1|true|yes|on
    double min = Page.queryDouble("min", 0);             // ?min=9.5
    String theme = str(req.header("cookie"));            // the Cookie header as sent
    return (<p>{q} page {page}</p>);
}
```

So a filter that a handler puts in the URL with `navigate("/?priority=high", mapOf("shallow", true))` comes back on
reload through `Page.query("priority")`. `Page.query` and `Page.request` run on the server; browser code has
`Page.path()` only, so keep what a handler needs from the query in state (`String priority = state(str(Page.query("priority")));`).

## Nested Layouts (`layout.lynj`)

Place a `layout.lynj` file in `ui/pages/` (or any subdirectory like `ui/pages/admin/layout.lynj`). Every page inside that directory tree is wrapped automatically via `{children}`:

```java
public LynNode Layout(Map<String, Object> props) {
    Object children = props.get("children");
    return (
        <html lang="en">
        <head>
            <meta charset="utf-8" />
            <link rel="stylesheet" href="/style.css" />
        </head>
        <body>
            <header><a href="/">Home</a> <a href="/about">About</a></header>
            <main>{children}</main>
        </body>
        </html>
    );
}
```

## Explicit `@Route` on Components

```java
@Route("/projects/:slug")
public LynNode ProjectPage(String slug) {
    Page.title("Project " + slug);
    return (<section><h1>{slug}</h1></section>);
}
```

## Reactive `Page.*` API

Control `<title>`, `<head>`, HTTP status, headers, and redirects from any component:

```java
Page.title("TaskBoard (" + size(tasks) + ")");     // Updates document.title reactively!
Page.meta("description", "Kanban built in Java");  // Emits <meta name="..." content="...">
Page.head("<link rel=\"icon\" href=\"/fav.svg\">");
Page.status(201);
Page.header("X-Frame-Options", "DENY");
```

Pages that depend on the visitor (a signed-in user, a `Cookie` or `Authorization` header, or a cookie being set) are sent with `Cache-Control: private, no-cache`, so a CDN or proxy can't give one person's page to another. RPC answers get `no-store`. To cache such a page on purpose, set the header yourself: `Page.header("Cache-Control", "public, max-age=60")`.

Server-side redirects:

```java
if (user == null) {
    Page.redirect("/login", 302);
    return rawHtml("");
}
```

`Page.redirect` stays on your site: a path, a relative URL, or an `http(s)` URL for the request's own host or a host listed in `redirect_hosts` (`lyn.json`). Anything else (another site, `//host`, `/\host`, `javascript:`) is replaced by `/` and logged, so redirecting to a user-supplied `next` can't send people to a phishing page. To leave the site on purpose, use `Page.redirectExternal("https://billing.example.com/...")`. In browser handlers the same rule applies: `Page.redirect` refuses another origin, `Page.redirectExternal` doesn't. An address may hold any character: it is sent percent-encoded (`/č` as `/%C4%8D`).

## SPA & Shallow URL Navigation (`navigate()`)

When `"navigation": "spa"` is configured in `lyn.json`, internal `<a href="...">` links swap page `<lyn-slot>` regions smoothly without a full browser reload and keep back/forward history in sync. The islands of the new page start from the state the server rendered for that page, and the runtime modules they need that the old page didn't load are loaded first. The layout's islands stay as they were.

For in-page URL state updates (such as filters or tabs) without re-fetching the page, pass `mapOf("shallow", true)`:

```java
onClick={() -> {
    filter = "high";
    navigate("/?priority=high", mapOf("shallow", true));
}}
```

Read the current URL path reactively with `Page.path()` in the markup. An `if` on it in the body follows it only in a
component with state; in one without, such as most layouts, the server decides it when the page loads.

A value that only some addresses show stays on the server: in `{Page.path().equals("/staff") ? phone : ""}` the server
decides, so the other pages don't have the number in their source, and that place doesn't change until a page is loaded.
What a condition on state shows is sent, where what the server knows of the condition allows it (see
[Branches for some visitors only](components.md#branches-for-some-visitors-only)).

`navigate()` and the reactive `Page.redirect(...)` in the browser only go to `http:`/`https:` URLs (relative paths included). A `javascript:`, `data:` or `vbscript:` URL is refused and reported in the console, so redirecting to a user-supplied `next` can't run script. For a user-supplied destination on the server, prefer `Page.redirectLocal(next)`, which also keeps it on your site.
