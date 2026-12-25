# Pre-built UI Components

lyn-java ships four ready-made components, the same ones Lyn for PHP has. Add one to your project with a single command, give it your data, and you have a working screen.

| Component | What you get | Use it for |
|---|---|---|
| **DataTable** | A table with live search, sortable columns, row checkboxes and paging | Lists of up to a few thousand records: products, users, orders |
| **VirtualList** | A scrolling list that stays fast with 10,000+ rows | Logs, events, long histories |
| **Pagination** | A row of page links (Prev, 1, 2, 3, Next) | Splitting a big database query into pages on the server |
| **CrudPanel** | A table with **+ New**, **Edit** and **Delete** and a form | Admin screens and prototypes; copy it to save changes to a database |

Everything on this page was run in a fresh `lynj new` project, so you can copy any snippet as it is.

- [Words used on this page](#words-used-on-this-page)
- [Quick start: your first table in five minutes](#quick-start-your-first-table-in-five-minutes)
- [The basics: props, rows and columns](#the-basics-props-rows-and-columns)
- [Where your rows come from](#where-your-rows-come-from)
- [DataTable](#datatable)
- [VirtualList](#virtuallist)
- [Pagination](#pagination)
- [CrudPanel](#crudpanel)
- [Saving CrudPanel changes to a database](#saving-crudpanel-changes-to-a-database)
- [Making a component your own](#making-a-component-your-own)
- [Testing pages that use components](#testing-pages-that-use-components)
- [Common mistakes and how to fix them](#common-mistakes-and-how-to-fix-them)
- [Sharing your own components](#sharing-your-own-components)

## Words used on this page

| Word | Meaning |
|---|---|
| **Component** | A method whose name starts with a capital letter and returns `LynNode`, such as `DataTable(...)`. You use it like an HTML tag: `<DataTable ... />`. |
| **Page** | A component in `ui/pages/`. The file name is the address: `ui/pages/catalog.lynj` is shown at `/catalog`, and `index.lynj` at `/`. |
| **Prop** | A value you pass to a component, like an HTML attribute: `title="Team"` or `perPage={10}`. |
| **State** | A variable created with `state(...)`. When a button changes it, the page updates by itself. The components use state for the search text, the current page, and so on. |
| **Server function** | A `public` method whose name starts with a lowercase letter, such as `saveContact(...)`. The browser can call it, and it runs on the server. |
| **`Map` / `List`** | Java's dictionary and list. A row is a `Map` (`"name"` → `"Ada"`); a table is a `List` of rows. `mapOf(...)` and `listOf(...)` create them. |

## Quick start: your first table in five minutes

**1. Create a project and go into its folder.**

```bash
lynj new my-app
cd my-app
```

**2. Add the DataTable component.**

```bash
lynj ui:add DataTable
```

This copies the component's source code into your project:

```text
my-app/
├── lyn.json
├── public/style.css
└── ui/
    ├── components/
    │   └── DataTable.lynj      <- new: the component, now part of your code
    └── pages/
        ├── index.lynj          <- the home page, at /
        └── layout.lynj
```

Run `lynj ui:list` to see every component you can add, or `lynj ui:add --all` to add all four.

**3. Use it on a page.** Replace the contents of `ui/pages/index.lynj` with:

```java
public LynNode Home() {
    // Each column needs a "key" (which field of the row to show) and a "label" (the header text)
    List<Map<String, Object>> columns = listOf(
        mapOf("key", "id", "label", "ID"),
        mapOf("key", "name", "label", "Name"),
        mapOf("key", "city", "label", "City"));

    // Each row is a Map. The keys match the column keys above; "id" identifies the row
    List<Map<String, Object>> people = listOf(
        mapOf("id", 1, "name", "Ada Lovelace", "city", "London"),
        mapOf("id", 2, "name", "Grace Hopper", "city", "New York"),
        mapOf("id", 3, "name", "Alan Turing", "city", "Manchester"));

    return (
        <main style="max-width:900px;margin:40px auto;font-family:system-ui,sans-serif">
            <h1>People</h1>
            <DataTable rows={people} columns={columns} perPage={10} title="Team" />
        </main>
    );
}
```

**4. Start the server and open the page.**

```bash
lynj serve .
```

Open <http://localhost:8080>. Type in the search box, click a column header to sort, tick a checkbox. All of that works without any code from you.

> **Tip:** Run `lynj check .` at any time. It compiles every `.lynj` file and reports mistakes with file and line numbers, without starting the server: Java errors, a component you use but have not added, and Java that cannot run in the browser.

## The basics: props, rows and columns

### Text props and Java props

A prop in quotes is plain text. A prop in curly braces is a Java expression: a number, a variable, or a method call.

```java
<DataTable title="Team" perPage={10} rows={people} columns={columns} />
//         ^ text       ^ a number   ^ variables
```

Use braces for anything that is not text: `perPage={10}`, `rows={people}`, `rows={ProductStore.all()}`.

### Columns: which fields to show

`columns` is a list of maps. Each map needs:

- `"key"`: the name of the field in each row (it must match exactly; `"Name"` and `"name"` are different keys)
- `"label"`: the text shown in the column header

The order of the list is the order of the columns on screen. A field that is in the rows but not in `columns` is simply not shown.

CrudPanel also reads `"required": true` on a column (see [CrudPanel](#crudpanel)).

### Rows: the records

`rows` is a list of maps, one map per record. **Give every row an `"id"`** that no other row has. The components use it to keep track of rows while you sort and filter, to remember which checkboxes are ticked, and to know which record you are editing. Database tables usually have an `id` column already, and the rows `LynDb` returns include it.

```java
mapOf("id", 1, "name", "Ada Lovelace", "city", "London")
//    ^ unique  ^ shown in the "name" column
```

## Where your rows come from

The components only care that `rows` is a `List<Map<String, Object>>`. Here are the usual ways to build one, from simplest to most realistic.

### 1. Written in the page

Good for learning, demos, and short fixed lists. The [quick start](#quick-start-your-first-table-in-five-minutes) does this.

### 2. From a private helper method on the page

When building the rows takes several lines, move them into a method. **Make the method `private`.**

```java
// private: a helper for this page only. A public lowercase method would be a server function
// that anyone can call from the internet.
private List<Map<String, Object>> inCategory(String category) {
    return filter(ProductStore.all(), p -> eq(get(p, "category"), category));
}

public LynNode DashboardPage() {
    List<Map<String, Object>> columns = listOf(
        mapOf("key", "name", "label", "Product"),
        mapOf("key", "price", "label", "Price"));

    return (
        <div style="display:grid;grid-template-columns:1fr 1fr;gap:24px">
            <DataTable title="Kitchen" rows={inCategory("Kitchen")} columns={columns} perPage={5} />
            <DataTable title="Audio" rows={inCategory("Audio")} columns={columns} perPage={5} />
        </div>
    );
}
```

> **Why `private`?** In a `.lynj` file, a `public` method whose name starts with a lowercase letter is a **server function**: once a button calls it, anyone on the internet can call it with a POST request. `private` (or `protected`) methods are just ordinary Java helpers that browser code can never call. Make a method public only when the browser really needs to call it, and then check its input (see [Saving CrudPanel changes](#saving-crudpanel-changes-to-a-database)).

### 3. From a database, through a class in `app/`

For real data, keep the database code in a plain Java class in your project's `app/` folder. Put it in the package `dev.lyn.compiled`: then every `.lynj` file can use the class without an `import`.

```text
my-app/
├── app/
│   └── ProductStore.java       <- plain Java, compiled with your pages
└── ui/pages/
    └── catalog.lynj
```

```java
package dev.lyn.compiled; // classes in app/ use this package so every .lynj file can use them without an import

import dev.lyn.db.LynDb;
import dev.lyn.util.Java8;

import java.util.*;

/** Products kept in a SQLite file (lyn.json's "database": database/app.sqlite, created on first use). */
public final class ProductStore {
    static {
        Map<String, String> migrations = new LinkedHashMap<>();
        migrations.put("001_create_products",
            "CREATE TABLE products (id INTEGER PRIMARY KEY AUTOINCREMENT, name TEXT NOT NULL, "
            + "category TEXT NOT NULL, price REAL NOT NULL, in_stock INTEGER NOT NULL DEFAULT 1)");
        new LynDb.Migrator().run(migrations);
        if (LynDb.table("products").count() == 0) seed();
    }

    private ProductStore() {}

    /** Every product, cheapest first. */
    public static List<Map<String, Object>> all() {
        return LynDb.table("products").orderBy("price", "ASC").get();
    }

    /** One page of products whose name contains search (all of them when search is empty). */
    public static List<Map<String, Object>> page(String search, int page, int perPage) {
        return LynDb.table("products")
            .where("name", "LIKE", "%" + search + "%")
            .orderBy("name", "ASC")
            .limit(perPage)
            .offset((page - 1) * perPage)
            .get();
    }

    /** How many products match search. */
    public static int count(String search) {
        return LynDb.table("products").where("name", "LIKE", "%" + search + "%").count();
    }

    private static void seed() {
        String[] names = { "Espresso Machine", "Pour Over Kettle", "Desk Lamp", "Standing Desk", "Office Chair",
            "Noise-Cancelling Headphones", "Bookshelf Speakers", "Mechanical Keyboard", "Webcam", "Monitor Arm" };
        String[] categories = { "Kitchen", "Kitchen", "Office", "Office", "Office", "Audio", "Audio", "Office", "Office", "Office" };
        double[] prices = { 499, 79, 45, 620, 310, 329, 189, 129, 89, 99 };
        for (int round = 0; round < 6; round++) {
            for (int i = 0; i < names.length; i++) {
                LynDb.table("products").insert(Java8.mapOf(
                    "name", names[i] + (round == 0 ? "" : " Mk " + (round + 1)),
                    "category", categories[i],
                    "price", prices[i] + round * 10,
                    "in_stock", (i + round) % 4 == 0 ? 0 : 1));
            }
        }
    }
}
```

The `static { ... }` block runs once, the first time a page uses `ProductStore`: it opens the project's database, creates the table if it does not exist yet (`Migrator` remembers which migrations already ran), and adds sample rows to an empty table. See [Database](database.md) for everything `LynDb` can do, including PostgreSQL and MySQL.

The page then turns the database rows into what the table should display:

```java
public LynNode CatalogPage() {
    List<Map<String, Object>> columns = listOf(
        mapOf("key", "name", "label", "Product"),
        mapOf("key", "category", "label", "Category"),
        mapOf("key", "price", "label", "Price (USD)"),
        mapOf("key", "stock", "label", "In stock"));

    // Turn database values into display text before handing them to the table
    List<Map<String, Object>> rows = map(ProductStore.all(), p -> withKey(
        withKey(p, "price", String.format(Locale.ROOT, "%.2f", num(get(p, "price")))),
        "stock", eq(get(p, "in_stock"), 1) ? "Yes" : "No"));

    return (<DataTable rows={rows} columns={columns} perPage={15} title="Catalog" searchPlaceholder="Search products..." />);
}
```

`withKey(row, "price", ...)` returns a copy of the row with one field changed, so the original database row is left alone. Formatting the price as `"189.00"` (rather than `"$189.00"`) keeps it a number to the table, so it still sorts by value: put the currency in the column label instead.

## DataTable

DataTable shows your rows with:

- a **search box** that keeps the rows where any column contains the text (upper or lower case does not matter)
- **sortable headers**: click once for ascending (▲), again for descending (▼). Numbers, including numbers stored as text like `"189.00"`, sort by value; everything else alphabetically. The first column is sorted at first.
- a **checkbox** on every row and a "*N* selected" badge
- a **rows-per-page** menu (10, 15, 25, 50) and **Prev / Next** buttons

All of this happens in the browser on the rows you passed, so it is instant, and every row is sent with the page. That is fine for a few thousand rows. For more, use [Pagination](#pagination) or [VirtualList](#virtuallist).

| Prop | Type | Default | What it does |
|---|---|---|---|
| `rows` | `List<Map<String, Object>>` | required | The records, each with an `"id"` |
| `columns` | `List<Map<String, Object>>` | required | `{key, label}` per column, in display order |
| `perPage` | `int` | `15` | Rows per page at first (the reader can change it) |
| `title` | `String` | `""` | Heading shown above the table |
| `searchPlaceholder` | `String` | `"Search..."` | Grey hint text in the empty search box |

**Use cases**

- **A simple list**: the [quick start](#quick-start-your-first-table-in-five-minutes).
- **Database rows with formatted values**: the [catalog page](#3-from-a-database-through-a-class-in-app).
- **Several tables on one page**: each `<DataTable>` keeps its own search, sort and page, so you can put as many as you like on a page (see the [dashboard page](#2-from-a-private-helper-method-on-the-page)).
- **Doing something with the ticked rows**: see [Adding a button for the selected rows](#adding-a-button-for-the-selected-rows).
- **Colored or custom cells**: see [Changing how a cell looks](#changing-how-a-cell-looks).

## VirtualList

VirtualList shows a long list in a box that scrolls. However many rows you pass, only the ones you can see (plus a few above and below, the "overscan") exist in the page at once, so scrolling through 10,000 rows stays smooth. A filter box searches every column, and clicking a row highlights it.

```java
// Stand-in for a real log source (a log file, LynDb.table("events").limit(10000).get(), ...)
private List<Map<String, Object>> recentEvents() {
    List<String> levels = listOf("INFO", "INFO", "INFO", "WARN", "ERROR");
    return map(range(1, 10000), i -> mapOf(
        "id", i,
        "time", String.format("12:%02d:%02d", (i / 60) % 60, i % 60),
        "level", levels.get(i % levels.size()),
        "message", "Request " + i + " handled"));
}

public LynNode LogsPage() {
    List<Map<String, Object>> columns = listOf(
        mapOf("key", "time", "label", "Time"),
        mapOf("key", "level", "label", "Level"),
        mapOf("key", "message", "label", "Message"));

    return (<VirtualList rows={recentEvents()} columns={columns} rowHeight={32} height={500} searchPlaceholder="Filter log lines..." />);
}
```

`range(1, 10000)` gives the numbers 1 to 10,000, and `map` turns each one into a row. In a real app, the rows would come from a log file or a database query.

| Prop | Type | Default | What it does |
|---|---|---|---|
| `rows` | `List<Map<String, Object>>` | required | The records, each with an `"id"` |
| `columns` | `List<Map<String, Object>>` | required | `{key, label}` per column |
| `rowHeight` | `int` | `40` | Height of every row, in pixels |
| `height` | `int` | `460` | Height of the scrolling box, in pixels |
| `overscan` | `int` | `6` | Extra rows kept ready above and below the visible ones |
| `searchPlaceholder` | `String` | `"Filter rows..."` | Grey hint text in the filter box |

How many rows are in the page at a time? `height / rowHeight` rounded up, plus one for a row cut off at the bottom, plus `overscan` rows on each side. In the example above, 500 / 32 rounds up to 16, plus 1, plus 6 below (there is nothing above at the very top), which makes 23: the summary reads "Window 1–23 of 10000". Scroll down and it becomes 6 + 17 + 6 = 29 rows, however long the list is.

**DataTable, VirtualList or Pagination?**

- Up to a few thousand rows, and people want to sort and page: **DataTable**.
- Thousands of rows that people scroll through and filter, like a log: **VirtualList**. All rows still travel with the page: 10,000 short rows add a few hundred KB.
- Far more rows than that, or rows that are slow to load: query one page at a time on the server and show **Pagination** links.

## Pagination

Pagination draws page links: "Showing 11–20 of 60", **Prev**, the first and last pages, two pages on each side of the current one (with "…" in between), and **Next**. It is plain links rendered on the server, so it adds no JavaScript to the page. You do the paging yourself in the query; Pagination only draws the links.

| Prop | Type | Default | What it does |
|---|---|---|---|
| `page` | `int` | required | The current page, starting at 1 |
| `lastPage` | `int` | required | How many pages there are (at least 1) |
| `total` | `int` | required | How many records there are in all |
| `perPage` | `int` | `20` | Records per page (used for "Showing 11–20") |
| `baseUrl` | `String` | `"?page="` | Each link is `baseUrl` followed by the page number |

**A search page with server-side paging**, using the `ProductStore` from [above](#3-from-a-database-through-a-class-in-app):

```java
// Makes text safe inside a URL: "desk & lamp" becomes "desk+%26+lamp"
private String urlEncode(String text) {
    try {
        return java.net.URLEncoder.encode(text, "UTF-8");
    } catch (java.io.UnsupportedEncodingException e) {
        throw new IllegalStateException(e); // never happens: every JVM supports UTF-8
    }
}

public LynNode ProductsPage() {
    int perPage = 10;
    String q = trim(Page.query("q"));                        // "" when the URL has no ?q=
    int total = ProductStore.count(q);
    int lastPage = Math.max(1, ceilDiv(total, perPage));
    int page = Math.max(1, Math.min(lastPage, toInt(Page.query("page"))));
    List<Map<String, Object>> products = ProductStore.page(q, page, perPage);

    // Keep the search in every page link: /products?q=desk&page=2
    String baseUrl = "/products?q=" + urlEncode(q) + "&page=";

    return (
        <main style="max-width:700px;margin:40px auto;font-family:system-ui,sans-serif">
            <form method="get" action="/products" style="display:flex;gap:8px">
                <input type="search" name="q" value={q} placeholder="Search products" />
                <button type="submit">Search</button>
            </form>
            <ul>
                {map(products, p -> <li key={get(p, "id")}>{get(p, "name")} ({get(p, "category")})</li>)}
            </ul>
            <Pagination page={page} lastPage={lastPage} total={total} perPage={perPage} baseUrl={baseUrl} />
        </main>
    );
}
```

Step by step:

1. `Page.query("q")` reads `?q=desk` from the address. It returns `null` when the address has no `q`, and `trim(null)` gives `""`, which matches every product.
2. `ceilDiv(total, perPage)` divides and rounds up: 12 results at 10 per page is 2 pages. `Math.max(1, ...)` makes it at least 1 page, even with no results.
3. `toInt(Page.query("page"))` turns `"2"` into `2` (and a missing or invalid value into `0`). `Math.min(lastPage, ...)` and `Math.max(1, ...)` keep the number between 1 and the last page, so `/products?page=99` shows the last page instead of an empty one.
4. `ProductStore.page(q, page, perPage)` fetches only the 10 rows needed, with `LIMIT` and `OFFSET`.
5. `baseUrl` keeps the search in every link, so page 2 of a search for "desk" is `/products?q=desk&page=2`. `urlEncode` makes the search text safe in a URL ("desk & lamp" becomes `desk+%26+lamp`).

The search form uses `method="get"`, so submitting it simply loads `/products?q=...`, and the server renders the new results.

## CrudPanel

CrudPanel is a complete little admin screen: a table with search and paging, a **+ New** button, and **Edit** and **Delete** on every row. Clicking **+ New** or **Edit** opens a form with one field per column.

```java
public LynNode TeamPage() {
    List<Map<String, Object>> columns = listOf(
        mapOf("key", "name", "label", "Name", "required", true),   // Save is refused while Name is blank
        mapOf("key", "role", "label", "Role", "required", true),
        mapOf("key", "email", "label", "Email"));                   // optional

    List<Map<String, Object>> team = listOf(
        mapOf("id", 1, "name", "Elena Santos", "role", "Chair", "email", "elena@example.com"),
        mapOf("id", 2, "name", "Marco Reyes", "role", "Loan Officer", "email", ""));

    return (<CrudPanel title="Team Members" columns={columns} initialRows={team} perPage={5} />);
}
```

| Prop | Type | Default | What it does |
|---|---|---|---|
| `title` | `String` | required | Heading of the panel |
| `columns` | `List<Map<String, Object>>` | required | `{key, label, required}` per column: `"required": true` means Save is refused while that field is empty |
| `initialRows` | `List<Map<String, Object>>` | empty list | The starting records, each with a numeric `"id"` |
| `perPage` | `int` | `10` | Records per page |

A new record gets the next free id (one more than the highest).

> **Important:** CrudPanel keeps changes **in the browser only**. Reload the page and the records you added are gone. That is useful for prototypes and demos. To keep the changes, copy the component and make it call the server, as the next section shows.

## Saving CrudPanel changes to a database

This walkthrough turns CrudPanel into a **ContactsPanel** that saves contacts in SQLite. There are three parts: a class that talks to the database, a copy of CrudPanel whose buttons call the server, and a page.

**Part 1: the database class**, `app/ContactStore.java`:

```java
package dev.lyn.compiled;

import dev.lyn.db.LynDb;
import dev.lyn.util.Java8;

import java.util.*;

/** Contacts saved in SQLite, for the CrudPanel that saves its changes. */
public final class ContactStore {
    static {
        Map<String, String> migrations = new LinkedHashMap<>();
        migrations.put("002_create_contacts",
            "CREATE TABLE contacts (id INTEGER PRIMARY KEY AUTOINCREMENT, name TEXT NOT NULL, email TEXT NOT NULL DEFAULT '')");
        new LynDb.Migrator().run(migrations);
    }

    private ContactStore() {}

    public static List<Map<String, Object>> all() {
        return LynDb.table("contacts").orderBy("id", "ASC").get();
    }

    /** Inserts the contact, or updates it when it has an id. Returns it as stored. */
    public static Map<String, Object> save(Map<String, Object> contact) {
        Map<String, Object> fields = Java8.mapOf("name", contact.get("name"), "email", contact.get("email"));
        Object id = contact.get("id");
        if (id == null || Double.parseDouble(String.valueOf(id)) <= 0) { // new records arrive with id 0
            id = LynDb.table("contacts").insert(fields);
        } else {
            LynDb.table("contacts").where("id", id).update(fields);
        }
        return LynDb.table("contacts").where("id", id).first();
    }

    public static void delete(Object id) {
        LynDb.table("contacts").where("id", id).delete();
    }
}
```

**Part 2: copy CrudPanel and rename it.** Copy `ui/components/CrudPanel.lynj` to `ui/components/ContactsPanel.lynj`, and in the copy rename the method `CrudPanel(` to `ContactsPanel(`. Component names are global in a project, so the copy needs a new name.

At the top of the copy, add two server functions. The browser calls them when someone clicks Save or Delete:

```java
// Server functions: the Save and Delete buttons below call these. They run on the server, so they
// can use the database, and they must check their input: anyone can call a public server function.
public Map<String, Object> saveContact(Map<String, Object> contact) {
    // Invalid input stops here: the browser's catch block gets a message like "email must be a valid email"
    validate(contact, stringMap("name", "required|max:80", "email", "email"));
    return ContactStore.save(contact);
}

public Map<String, Object> deleteContact(Object id) {
    ContactStore.delete(id);
    return mapOf("deleted", id);
}
```

Then change the **Save** button's `onClick` to call `saveContact`. The first lines, the check for required fields, stay as they were:

```java
onClick={() -> {
    var missing = find(columns, c -> truthy(get(c, "required")) && eq(trim(get(draft, get(c, "key"))), ""));
    if (missing != null) {
        error = get(missing, "label") + " is required.";
        return;
    }
    try {
        // saveContact runs on the server; the browser waits for its answer
        var saved = saveContact(withKey(draft, "id", editingId));
        if (editingId > 0) {
            rows = map(rows, r -> eq(get(r, "id"), editingId) ? saved : r);
        } else {
            rows = concat(rows, saved);
        }
        showForm = false;
        error = "";
    } catch (Exception err) {
        error = err.getMessage(); // e.g. the validation message from the server
    }
}}
```

And make **Delete** call `deleteContact` before it removes the row from the table:

```java
onClick={() -> {
    deleteContact(get(row, "id"));
    rows = filter(rows, r -> ne(get(r, "id"), get(row, "id")));
}}
```

How this works:

- `saveContact(...)` inside `onClick` runs **on the server**. The browser sends the arguments, waits for the answer, and continues with the result. There is no `await`, no `fetch` and no URL to write.
- New records are sent with id `0` (nothing is being edited), so `ContactStore.save` inserts them. Edited records keep their id and are updated.
- `saved` is the record as the database stored it, including the id the database gave it, so the table shows the real id.
- If the server function throws, the `catch` block runs in the browser, and `err.getMessage()` is the server's message. When `validate(...)` rejects the input, the message is the first problem, such as "email must be a valid email" (with "(and 1 more error)" when there are more), and `fieldErrors(err)` gives every field's problem: see [Showing each field's problem](#showing-each-fields-problem).

**Part 3: the page**, `ui/pages/contacts.lynj`:

```java
public LynNode ContactsPage() {
    List<Map<String, Object>> columns = listOf(
        mapOf("key", "name", "label", "Name", "required", true),
        mapOf("key", "email", "label", "Email"));

    return (<ContactsPanel title="Contacts" columns={columns} initialRows={ContactStore.all()} />);
}
```

Open `/contacts`, add a contact, and reload the page: it is still there. Try saving an email like `not-an-email`: the form shows "email must be a valid email", and nothing is saved.

> **Security: server functions are public.** Anyone can call `saveContact` and `deleteContact` directly, without your page. That is why `saveContact` checks its input with `validate(...)` even though the form already checks required fields: checks in the browser can be skipped. For a screen only some users should use, add `@Auth` (any signed-in user) or `@Auth("admin")` (only admins) on the line above each server function. See [Auth & Middleware](auth-and-middleware.md).

### Showing each field's problem

When `validate(...)` in a server function rejects the input, `err.getMessage()` is the first problem ("name is required (and 1 more error)"), and `fieldErrors(err)` is a map with one message per field. In your copy, keep it in state and show it next to each field:

```java
Map<String, Object> problems = state(new HashMap<String, Object>());
```

```java
} catch (Exception err) {
    error = err.getMessage();
    problems = fieldErrors(err);
}
```

```java
<p id="email-problem">{str(get(problems, "email"))}</p>
```

## Making a component your own

`lynj ui:add` copies the source code into `ui/components/`, so the component **is your code**. Open the `.lynj` file and change anything: the colors (they are plain `style="..."` attributes), the texts, the markup, the behavior.

- Edit `ui/components/DataTable.lynj` directly to change every DataTable in your app.
- Or copy the file under a new name (for example `OrdersTable.lynj`, renaming the method inside to `OrdersTable`) to change one screen only.

### Changing how a cell looks

Each DataTable cell is drawn by this line:

```java
<td key={get(col, "key")} style="padding:10px 14px">{str(get(row, get(col, "key")))}</td>
```

An `OrdersTable` copy shows the `status` column as a green or red badge:

```java
<td key={get(col, "key")} style="padding:10px 14px">
    {eq(get(col, "key"), "status")
        ? <span style={"padding:2px 8px;border-radius:999px;font-size:12px;background:" + (eq(get(row, "status"), "paid") ? "#d1fae5" : "#fee2e2")}>{str(get(row, "status"))}</span>
        : str(get(row, get(col, "key")))}
</td>
```

```java
public LynNode OrdersPage() {
    List<Map<String, Object>> columns = listOf(
        mapOf("key", "id", "label", "Order"),
        mapOf("key", "customer", "label", "Customer"),
        mapOf("key", "status", "label", "Status"));

    List<Map<String, Object>> orders = listOf(
        mapOf("id", 1001, "customer", "Ada", "status", "paid"),
        mapOf("id", 1002, "customer", "Grace", "status", "overdue"),
        mapOf("id", 1003, "customer", "Alan", "status", "paid"));

    return (<OrdersTable rows={orders} columns={columns} title="Orders" />);
}
```

The badges keep their colors when you sort or search, because this cell code runs both on the server (first view) and in the browser (every update).

### Adding a button for the selected rows

DataTable remembers the ticked rows' ids in its `selected` state. A `SubscribersTable` copy adds an **Email selected** button that sends them to the server. At the top of the file:

```java
// Server function: receives the ids of the checked rows. Anyone can call it, so a real app would
// add @Auth and check every id before acting on it.
public Map<String, Object> emailSubscribers(List<Object> ids) {
    // e.g. Mailer or dispatchJob("send-newsletter", ...) for each id
    return mapOf("queued", ids.size());
}
```

Next to the other `state(...)` lines, a variable for the result message:

```java
String notice = state("");
```

And after the "*N* selected" badge:

```java
{selectedCount > 0
    ? <button onClick={() -> {
          var result = emailSubscribers(selected);
          notice = "Queued " + get(result, "queued") + " emails";
          selected = listOf();
      }}>Email selected</button>
    : null}
{truthy(notice) ? <span>{notice}</span> : null}
```

`selected = listOf();` empties the selection after sending (`new ArrayList<>()` works too).

### Getting the original back

`lynj ui:add DataTable` refuses to overwrite a file you already have. `lynj ui:add DataTable --force` replaces it with the built-in version, **throwing away your changes**. Commit your work first, and use `git diff` afterwards to bring your changes back. Copies under other names, like `OrdersTable.lynj`, are never touched.

## Testing pages that use components

`LynAppTester` runs your app in memory, with no server or browser, so you can check pages and server functions in a fraction of a second. Put a test like this in `tests/ShopPagesTest.java`:

```java
import dev.lyn.testing.LynAppTester;
import dev.lyn.util.Java8;
import java.nio.file.Paths;

/** Run from the project folder; it uses (and adds a contact to) the project's database. */
public class ShopPagesTest {
    public static void main(String[] args) {
        LynAppTester app = LynAppTester.fromDir(Paths.get("."));

        // The catalog renders on the server, prices formatted
        app.get("/catalog").assertOk().assertSee("Price (USD)").assertSee("189.00");

        // Page 2 of a search keeps the search in its links (& is written &amp; in HTML)
        app.get("/products?q=desk&page=2")
           .assertOk()
           .assertSee("Standing Desk Mk 6")
           .assertSee("/products?q=desk&amp;page=1");

        // The server function refuses bad input with a readable message...
        app.rpc("saveContact", Java8.mapOf("name", "Ada", "email", "not-an-email"))
           .assertStatus(422)
           .assertJsonPath("error", "email must be a valid email");

        // ...and saves good input
        app.rpc("saveContact", Java8.mapOf("name", "Ada", "email", "ada@example.com"))
           .assertOk()
           .assertJsonPath("result.name", "Ada");

        System.out.println("All checks passed");
    }
}
```

Compile and run it from the project folder, with the lyn-java jar on the classpath:

```bash
javac -cp lyn-java-0.9.1.jar -d build/test tests/ShopPagesTest.java
java -cp lyn-java-0.9.1.jar:build/test ShopPagesTest      # on Windows use ; instead of :
```

JUnit works the same way: call the same methods inside a `@Test` method. More in [Studio, LSP & Testing](studio-lsp-testing.md#testing-with-lynapptester).

## Common mistakes and how to fix them

**`lynj check` (or the server) says `Unknown component <DataTable>: no .lynj file in this project defines it`.**
The component is not in your project yet. For the built-in ones the message tells you the command: `lynj ui:add DataTable`. For your own components, check the spelling: names are case-sensitive, and when you write `<Datatable>` but have `DataTable`, the message asks "Did you mean <DataTable>?".

**A column is empty.**
The column's `"key"` does not match the field name in the rows. Keys are case-sensitive: `mapOf("key", "Name", ...)` shows nothing when rows have `"name"`. Look at the row maps (or the database column names) and copy the name exactly.

**Numbers show as `499.0`.**
Database `REAL` columns and Java `double` values print with `.0`. Format them before passing the rows: `withKey(row, "price", String.format(Locale.ROOT, "%.2f", num(get(row, "price"))))`, as the [catalog page](#3-from-a-database-through-a-class-in-app) does. `Locale.ROOT` makes sure the decimal separator is always a dot.

**A column sorts in the wrong order (`$100` before `$20`).**
Values with a currency sign or other text are not numbers, so they sort alphabetically. Keep the value a plain number (`"100.00"`) and put the unit in the label (`"Price (USD)"`).

**Checkboxes, editing or deleting affect the wrong row.**
Two rows have the same `"id"`, or the rows have no `"id"` at all. Give every row a unique id.

**Records added in CrudPanel disappear on reload.**
That is expected: CrudPanel keeps changes in the browser. Follow [Saving CrudPanel changes to a database](#saving-crudpanel-changes-to-a-database).

**You want each field's problem, not just the first.**
`fieldErrors(err)` gives one message per field: see [Showing each field's problem](#showing-each-fields-problem).

**`lynj check` says `` `new BigDecimal(...)` cannot run in the browser``.**
Code inside `onClick={() -> { ... }}` is turned into JavaScript, and only part of Java can be. `new ArrayList<>()`, `new HashMap<>()`, `new HashSet<>()` (and their copies, like `new ArrayList<>(rows)`) and `throw new IllegalStateException("...")` work; other classes do not. Use the helpers listed in [Browser Stdlib](browser-stdlib.md), or do the work in a server function and call it from the handler.

**"Cannot run program sqlite3".**
lyn.json's `"database"` and `LynDb.connect("file.sqlite")` use the `sqlite3` program. macOS has it already; on Debian or Ubuntu run `sudo apt install sqlite3`; on Windows download the command-line tools from sqlite.org and put them on your `PATH`.

**There are two database files, or the data seems to vanish.**
A path in lyn.json's `"database"` starts at the project folder. One in `LynDb.connect("shop.sqlite")` starts at the folder you ran `lynj serve` from, which may be another. Use lyn.json's `"database"`, or an absolute path.

**`/products?page=99` shows an empty page.**
Clamp the page number between 1 and `lastPage` before you query, as step 3 of the [Pagination example](#pagination) does.

**The page with VirtualList is slow to load.**
All rows travel with the page. Send fewer columns, send only what people need (for example the last 10,000 log lines), or switch to server-side [Pagination](#pagination).

## Sharing your own components

Package any `.lynj` component as a `.lyn-ui.json` bundle, and install bundles others share:

```bash
lynj ui:export ui/components/OrdersTable.lynj --version=1.0.0 --author="Ada" --tags=orders,table
# -> dist/ui/OrdersTable.lyn-ui.json

lynj ui:install path/to/OrdersTable.lyn-ui.json      # -> ui/components/OrdersTable.lynj
```

A bundle (schema `lyn-ui/v1`, `"language": "lynj"`) holds the component's source and some metadata. Export and install both check that the source compiles and defines a component. Whatever adds a file to your project (`ui:add`, `ui:install`, `ui:crud` and Studio's UI & Generator tab) also checks that the project still builds with it, and otherwise writes nothing and says why: a component that needs another one you don't have, or that has the name of one you do, would take every page down. Bundles from Lyn for PHP hold PHP source and are refused. **Read a bundle's `source` before installing it**: it becomes code that runs in your app, with the same access as your own code.

### Components from GitHub

More ready-made components, each with a demo, docs and FAQ, are in [lynjsx/java-components](https://github.com/lynjsx/java-components). Lyn Studio's **UI & Generator** tab lists them with a preview of the source and installs one with a click. From the command line, name the repository and the file:

```bash
lynj ui:add lynjsx/java-components:components/Data/DataTable/component/DataTable.lynj     # also --branch=name, --force
```

It installs the file of one exact commit and writes the commit and the file's SHA-256 to `lyn-ui.lock.json`: commit that file with your code.

## Generating a CRUD page

`lynj make:crud` (and Studio's **CRUD Generator**) writes a page that lists, searches, adds, edits and deletes the rows of a table:

```bash
lynj make:crud Book --fields=title:string,price:float,in_stock:bool   # ui/pages/books.lynj at /books
lynj make:crud Book --virtual    # one scrolling list of up to 500 rows instead of pages
lynj make:crud Book --public     # for everybody, not only for people who are signed in
```

- **The table is there already:** without `--fields` the form gets an input per column. Columns that hold secrets by their names (`password_hash`, `api_key`, `remember_token`, `salt` ...) or decide who may do what (`role`, `is_admin`, `permissions` ...) are left out: a comment in the page names them, and says which ones a new row needs. The page's functions ask the database only for the columns the page shows. To show such a column all the same, name the columns with `--fields`. The table needs a number column called `id`.
- **It isn't:** a migration for it is written too, to `database/migrations/` (lyn.json's `migrations`). Read it, then run `lynj migrate`; until then `/books` shows an error, because there is no table to read. In Studio, run it under **Database**.

Numbers that a browser would round (whole ones past 9007199254740991, for example) are texts in the page: an id like that is still the row's own, and a form saves them as they were. When the database keeps a row or leaves one out, or the row is gone, the page says so.

The page and its functions need a signed-in user (`@Auth`), and a page over the table of the accounts (`users`) needs the ability `admin`. The command prints who may open the page and how to become one of them. With `--public` anyone who can open the app can change the rows. In Studio, the box **Protect with @Auth** decides; the accounts are for admins there in any case.

A field is `name:type`, with `:nullable` behind it when it may be empty. The types are `string`, `text`, `int`, `float`, `bool` and `email` (`integer`, `number` and `boolean` mean the same).

From Java, the same operations are `dev.lyn.ui.UiKit.add(...)`, `export(...)` and `install(...)`.
