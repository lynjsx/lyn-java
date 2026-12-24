# Realtime Live Hub (`live()` & `LiveHub`)

Keep every connected browser automatically synchronized with server state changes using `live()`. The browser polls
`/_lyn/live` with `fetch`: one request per page for all its channels (`?channels=...&since=<cursor>`), answered with
`304 Not Modified` (ETag) when nothing changed. It polls every 1.5 s while events arrive and backs off to 3, 5 and then
10 s when idle (with some jitter), so an update reaches an idle tab within about 10 s and an active one within 1.5 s.
Tabs of the same page share one poll. The same endpoint also streams Server-Sent Events (`stream=1`, below) for other
clients; the browser runtime switches to an event stream only when an external push hub is configured.

## Subscribing in a `.lynj` Component

```java
public List<Map<String, Object>> listTasks() {
    return TaskBoardStore.list();
}

public Map<String, Object> createTask(String title) {
    Map<String, Object> task = TaskBoardStore.create(title, "medium");
    liveNotify("tasks", mapOf("action", "create", "id", get(task, "id")));
    return task;
}

public LynNode TaskBoard() {
    // Subscribes to "tasks" channel; re-runs listTasks() on every broadcast!
    List<Map<String, Object>> tasks = live("tasks", listTasks());

    return (
        <ul>
            {map(tasks, t -> (<li>{get(t, "title")}</li>))}
        </ul>
    );
}
```

### Channel Auto-Inference & Parameterized Subscriptions

- Omit the channel name to infer it from the server function name: `List<Map<String, Object>> orders = live(listOrders());`
- Subscribe to a scoped channel using a parameter: `Map<String, Object> job = live("job:" + jobId, jobProgress(jobId));`

## Broadcasting from Anywhere on the JVM

```java
// Inside .lynj server methods:
liveNotify("tasks", mapOf("action", "move", "id", "t4", "col", "done"));

// From background jobs, services, or controllers:
LiveHub.global().notify("orders:42", mapOf("status", "shipped"));
```

`LynDb.Model` instances configured with a `liveChannel` automatically call `LiveHub.global().notify(...)` on `create`, `updateById`, and `destroy`.

## Channel Security Allowlists

Restrict which channels browsers may subscribe to (supports exact match and `prefix:*` wildcards; rejected channels receive HTTP `403`):

```java
app.project().liveHub().allow("tasks", "uploads", "job:*");
```

For channels that belong to a user, add a per-user check (receives the channel and `req.user`; returning `false` gives `403`):

```java
app.project().liveHub().authorize((channel, user) ->
    !channel.startsWith("user:") || channel.equals("user:" + ((Map<?, ?>) user).get("id")));
```

The framework's `"jobs"` channel (every queued job, see [Queue](queue-and-schedule.md)) is reserved: it is refused over `/_lyn/live` even when all other channels are open, until you name it in `allow("jobs")`.

A request must name its channels: `GET /_lyn/live` without `channels` returns no events, never all channels. A request may name at most 50 channels, and a malformed `cursor` gives `400`.

## Protocol Details (`/_lyn/live`)

- **Numbers**: `cursor` is the number of the newest event, which the next request sends as `since`. It is the time in milliseconds, or one more than the last number, so it only grows, also when the server restarts or a shared store is emptied. A page that asks with a number from before the restart is told once that its channels changed (an event with `"payload": null`), and reads its values again. A page takes its number before its first value is read: a change in between reaches it.
- **SSE** (for your own clients; the browser runtime polls): `GET /_lyn/live?channels=tasks&cursor=0&stream=1` (or `Accept: text/event-stream`) returns `event: batch` frames.
- **ETag Polling** (what the browser does): `GET /_lyn/live?channels=tasks&since=5` (`cursor=` works too) returns an `ETag` header; repeat requests sending `If-None-Match` receive `304 Not Modified` with zero body bytes when no new events occurred.
- **Look inside**: in development, Lyn Studio (`/_lyn/studio` → **Activity** → **Live Hub**) shows the channels and the latest events, and sends one.
