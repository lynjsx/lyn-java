# Common Snippets

Copy-pasteable `.lynj` and Java patterns compatible with **Java 8 through the latest JDK**.

## 1. Interactive Counter + Derived Value

```java
public LynNode Counter() {
    int count = state(0);
    int doubled = count * 2;
    Page.title("Count: " + count);

    return (
        <div class="counter">
            <p>{count} &times; 2 = <strong>{doubled}</strong></p>
            <button onClick={() -> { count = count + 1; }}>+1</button>
            <button onClick={() -> { count = 0; }}>Reset</button>
        </div>
    );
}
```

## 2. Validated Form + Auto-Awaited Server RPC

```java
public Map<String, Object> saveNote(String title, String body) {
    validate(
        mapOf("title", title, "body", body),
        stringMap("title", "required|min:3|max:120", "body", "required|min:5")
    );
    Long id = LynDb.table("notes").insert(mapOf("title", trim(title), "body", body));
    liveNotify("notes", mapOf("id", id));
    return mapOf("ok", true, "id", id);
}

public LynNode NoteForm() {
    String title = state("");
    String body = state("");
    String err = state("");
    String saved = state("");

    return (
        <form onSubmit={e -> {
            e.preventDefault();
            err = "";
            try {
                Object res = saveNote(title, body);
                saved = "Saved note #" + get(res, "id");
                title = "";
                body = "";
            } catch (Exception ex) {
                err = ex.getMessage();
            }
        }}>
            <input value={title} onInput={e -> { title = e.target.value; }} placeholder="Title" />
            <textarea value={body} onInput={e -> { body = e.target.value; }}></textarea>
            {truthy(err) ? <p class="err">{err}</p> : null}
            {truthy(saved) ? <p class="ok">{saved}</p> : null}
            <button type="submit">Save</button>
        </form>
    );
}
```

## 3. Shallow URL Filter with History Sync

```java
public LynNode FilterBar() {
    String filter = state("all");
    return (
        <div class="filters">
            {map(listOf("all", "open", "closed"), f -> (
                <button
                    class={eq(filter, f) ? "active" : ""}
                    onClick={() -> {
                        filter = f;
                        navigate(eq(f, "all") ? "/issues" : "/issues?status=" + f, mapOf("shallow", true));
                    }}
                >{upper(f)}</button>
            ))}
        </div>
    );
}
```

## 4. File Upload with Live 0–100% Progress (`call()`)

```java
public LynNode AvatarUpload() {
    LynCall up = call("/api/upload", mapOf("method", "POST", "lazy", true));

    return (
        <div>
            <input type="file" onChange={e -> {
                Object file = e.target.files[0];
                if (truthy(file)) { up.run(file); }
            }} />
            {up.loading ? <p>Uploading... {up.progress}%</p> : null}
            {truthy(up.data) ? <p>Uploaded {get(up.data, "filename")}</p> : null}
            {truthy(up.error) ? <p class="err">{up.error}</p> : null}
        </div>
    );
}
```

## 5. HTML5 Drag-and-Drop Board (Zero JS)

```java
public LynNode MiniBoard() {
    List<Map<String, Object>> cards = live("cards", listCards());
    String dragId = state("");
    String overCol = state("");

    return (
        <div class="board">
            {map(listOf("todo", "done"), col -> (
                <div
                    class={eq(overCol, col) ? "col over" : "col"}
                    onDragOver={e -> { e.preventDefault(); overCol = col; }}
                    onDrop={e -> {
                        e.preventDefault();
                        String id = dragId;
                        dragId = "";
                        overCol = "";
                        if (truthy(id)) {
                            moveCard(id, col);
                            cards = listCards();
                        }
                    }}
                >
                    {map(filter(cards, c -> eq(get(c, "col"), col)), c -> (
                        <div draggable="true" onDragStart={() -> { dragId = str(get(c, "id")); }}>
                            {get(c, "title")}
                        </div>
                    ))}
                </div>
            ))}
        </div>
    );
}
```

## 6. Live Background Job Progress Bar

```java
public Map<String, Object> startExport() {
    String jobId = dispatchJob("export_csv", mapOf("format", "csv"));
    return mapOf("jobId", jobId);
}

public Map<String, Object> pollExport(String id) {
    return jobProgress(id);
}

public LynNode ExportWidget(String jobId) {
    Map<String, Object> job = live("job:" + jobId, pollExport(jobId));
    return (
        <div>
            <p>{get(job, "status")} &mdash; {get(job, "percent")}% ({get(job, "message")})</p>
        </div>
    );
}
```
