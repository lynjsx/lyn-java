# Pre-built UI Components

lyn-java ships four ready-made components, the same ones Lyn for PHP has: **DataTable**, **VirtualList**, **CrudPanel** and **Pagination**. Copy one into your project and use it from any page:

```bash
lynj ui:list                 # what's available
lynj ui:add DataTable        # writes ui/components/DataTable.lynj
lynj ui:add --all            # all four
```

```java
// ui/pages/people.lynj
public LynNode People() {
    List<Map<String, Object>> cols = listOf(
        mapOf("key", "id", "label", "ID"),
        mapOf("key", "name", "label", "Name"),
        mapOf("key", "city", "label", "City"));
    return (<DataTable rows={PeopleStore.all()} columns={cols} perPage={15} title="People" />);
}
```

`ui:add` copies the source into your project, so the component becomes your code: change its markup, styles or behavior freely. It refuses to overwrite a file you already have; pass `--force` to replace it with the built-in version. Component names are global in a project, so the copy works from every page whatever folder it is in.

Rows are `Map`s. Give each one an `"id"`: it keeps row identity stable while sorting and filtering, and DataTable selection, VirtualList picking and CrudPanel editing use it.

## DataTable

Live search across every column, click-to-sort headers (numbers sort as numbers, text case-insensitively), row checkboxes with a selected counter, a per-page selector (10, 15, 25, 50) and Prev/Next paging. All of it runs in the browser on the rows you pass.

| Prop | Type | Default | |
|---|---|---|---|
| `rows` | `List<Map<String, Object>>` | | the records |
| `columns` | `List<Map<String, Object>>` | | `{key, label}` per column, in display order |
| `perPage` | `int` | `15` | rows per page at first |
| `title` | `String` | `""` | heading shown above the table |
| `searchPlaceholder` | `String` | `"Search..."` | |

## VirtualList

For long lists (10,000+ rows): only the rows in the scroll viewport, plus `overscan` rows above and below, are in the DOM. A filter box searches every column; clicking a row highlights it.

| Prop | Type | Default | |
|---|---|---|---|
| `rows` | `List<Map<String, Object>>` | | the records |
| `columns` | `List<Map<String, Object>>` | | `{key, label}` per column |
| `rowHeight` | `int` | `40` | px; every row has this height |
| `height` | `int` | `460` | px height of the scroll viewport |
| `overscan` | `int` | `6` | extra rows rendered on each side |
| `searchPlaceholder` | `String` | `"Filter rows..."` | |

The rows travel to the browser with the page (as with every interactive component's props), so 10,000 rows of a few short fields add a few hundred KB to the HTML. For far larger data sets, page on the server with **Pagination** instead.

## CrudPanel

A table with search, paging, **+ New**, **Edit** and **Delete**, and an inline form that checks required fields. Changes live in the browser: use it for prototypes and admin screens, or copy it and call your own server functions from the Save and Delete handlers to persist them (see [Components & State](components.md#zero-asyncawait-server-calls)).

| Prop | Type | Default | |
|---|---|---|---|
| `title` | `String` | | heading of the panel |
| `columns` | `List<Map<String, Object>>` | | `{key, label, required}`; `"required": true` makes a field mandatory |
| `initialRows` | `List<Map<String, Object>>` | empty | starting records, each with a numeric `"id"` |
| `perPage` | `int` | `10` | |

New records get the next free id (one more than the highest).

## Pagination

A server-rendered page bar: the range summary ("Showing 81–100 of 200"), Prev/Next, the first and last page, and two pages either side of the current one with ellipses between. It is plain links, so it ships no JavaScript and works with MPA and SPA navigation alike.

| Prop | Type | Default | |
|---|---|---|---|
| `page` | `int` | | current page, 1-based (clamped to `1..lastPage`) |
| `lastPage` | `int` | | number of pages |
| `total` | `int` | | number of records |
| `perPage` | `int` | `20` | |
| `baseUrl` | `String` | `"?page="` | the page number is appended to it |

```java
public LynNode Posts() {
    int page = Math.max(1, toInt(Page.query("page")));
    int total = PostStore.count();
    return (
        <section>
            {map(PostStore.page(page, 20), p -> <article>{get(p, "title")}</article>)}
            <Pagination page={page} lastPage={ceilDiv(total, 20)} total={total} perPage={20} baseUrl="/posts?page=" />
        </section>
    );
}
```

## Sharing Your Own Components

Package any `.lynj` component as a `.lyn-ui.json` bundle, and install bundles others share:

```bash
lynj ui:export ui/components/PriceTag.lynj --version=1.2.0 --author="Ada" --tags=commerce,badge
# -> dist/ui/PriceTag.lyn-ui.json

lynj ui:install path/to/PriceTag.lyn-ui.json      # -> ui/components/PriceTag.lynj
```

A bundle (schema `lyn-ui/v1`, `"language": "lynj"`) holds the component's source and metadata. Export and install both check that the source compiles and defines a component. Bundles from Lyn for PHP hold PHP source and are refused. Read a bundle's `source` before installing it: it becomes code that runs in your app.

From Java, the same operations are `dev.lyn.ui.UiKit.add(...)`, `export(...)` and `install(...)`.
