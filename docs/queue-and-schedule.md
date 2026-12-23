# Durable Job Queue & Cron Scheduler (`LynQueue` & `LynSchedule`)

Run slow work (exports, emails, PDF generation, webhooks) off the request path with disk durability, exponential retries, dead-letter tracking, and real-time UI progress bars.

## Defining & Dispatching Jobs (`LynQueue`)

```java
import dev.lyn.queue.LynQueue;
import java.nio.file.Paths;

// Persist jobs on disk (survives JVM restarts)
LynQueue.useDirectory(Paths.get(".lyn-queue"));

// Define a job handler (default maxAttempts = 3, exponential backoff 2^attempt s)
LynQueue.define("generate_report", 3, (payload, job) -> {
    job.progress(15, "Querying records...");
    // ... do work ...
    job.progress(65, "Rendering CSV...");
    // ... write file ...
    job.progress(100, "Report ready!");
    return mapOf("url", "/downloads/report.csv");
});

// Dispatch immediately or with a delay (seconds)
String jobId = LynQueue.dispatch("generate_report", mapOf("orgId", 7));
String delayedId = LynQueue.dispatch("send_digest", mapOf("orgId", 7), 60);
```

`dispatch` throws when the job can't be written to the directory: an id always means that the job is safe.

## Live Progress in `.lynj` UI

Every `job.progress(percent, message)` call persists the snapshot and publishes a `LiveHub` notification on `"job:" + jobId` and `"jobs"`.

Job ids are 128-bit random values (`job_` + 32 hex characters), so the `job:<id>` channel can only be read by whoever was given the id: return it only to the user who dispatched the job. The `"jobs"` channel lists every job, so browsers can't subscribe to it unless you open it explicitly with `liveHub().allow("jobs")` (add `authorize(...)` to limit it to admins). For extra safety on shared ids, add an `authorize` check for `job:*` channels.

```java
public Map<String, Object> pollJob(String id) {
    return jobProgress(id);
}

public LynNode ReportProgress(String jobId) {
    Map<String, Object> st = live("job:" + jobId, pollJob(jobId));
    return (
        <div>
            <p>{get(st, "message")} ({get(st, "percent")}%)</p>
            <progress value={get(st, "percent")} max="100"></progress>
        </div>
    );
}
```

## Running Workers & Inspecting Failed Jobs

```java
// app/AppSetup.java: serve and queue:work both run it
public static void configure(LynApp app) {
    LynQueue.useDirectory(Paths.get(".lyn-queue"));
    LynQueue.define("generate_report", 3, (payload, job) -> { /* ... */ return null; });
}
```

```bash
./bin/lynj serve .                       # also works jobs in the background (--no-worker: leave them to workers)
./bin/lynj queue:work . --once           # load the app, run the due jobs, exit (CI/cron)
./bin/lynj queue:work .                  # keep polling; --dir overrides the app's directory
```

Several workers, and the web process, can share one directory: each job is taken by one worker. Set `"queue_worker": false` in `lyn.json` to keep `serve` from working jobs.

```java
String id = LynQueue.dispatchUnique("invoice:42", "send_invoice", mapOf("id", 42)); // same id while one is queued or running

LynQueue.leaseSeconds(120);                       // default 60
LynQueue.define("export", (payload, job) -> {
    for (Map<String, Object> chunk : chunks) {
        if (!job.extendLease()) return null;       // another worker took it over: stop
        write(chunk);                              // job.progress(...) renews the lease too
    }
    return null;
});
```

A worker holds a job for its lease. When a worker dies, another one runs the job again once the lease has run out (it counts as an attempt); a late result from the first worker is logged and dropped, and its `job.progress(...)` changes nothing.

`LynQueue.progress(id)` doesn't include the exception text of a failed job (it can name tables, hosts and paths, and progress goes to browsers), in development too: `error` is `"The job failed"`, also in `stats()` and on the `job:<id>` channel. The terminal, Lyn Studio and `LynQueue.failedJobs()` have the full text. For a message meant for the user, throw `new LynErrors.HttpError("The file has no rows", 422)` or a `ValidationError`, or report it as progress from the handler.

The last 1,000 finished jobs are kept in memory. With a directory, older ones stay on disk.

**Lyn Studio** shows the open and failed jobs (`/_lyn/studio` → **Database** → **Queue & Jobs**) and can work, retry and forget them. In code:

```java
LynQueue.stats();            // {queued, running, completed, failed}
LynQueue.failedJobs();
LynQueue.retry(id);          // a failed job runs again under the same id (null: no failed job has it); retryAll() for every one
LynQueue.forget(id);         // delete a failed job; flushFailed() for every one
```

## Cron Scheduler (`LynSchedule`)

Standard 5-field cron expressions (`minute hour day-of-month month day-of-week`):

```java
import dev.lyn.schedule.LynSchedule;

LynSchedule.everyMinute("heartbeat", () -> liveNotify("system", mapOf("ok", true)));
LynSchedule.everyFiveMinutes("sync_metrics", () -> LynQueue.dispatch("sync_metrics", mapOf()));
LynSchedule.hourly("prune_exports", 15, () -> Exports.deleteOlderThan(24));
LynSchedule.dailyAt("nightly_backup", "02:30", () -> LynQueue.dispatch("backup_db", mapOf()));
LynSchedule.weekly("monday_digest", 1, "09:00", () -> LynQueue.dispatch("weekly_digest", mapOf()));
```

Times are wall-clock times in the zone of the `ZonedDateTime` passed to `runDue` (the JVM's default zone for `lynj schedule:run`). Daylight-saving changes follow Vixie cron. A fixed-time task (minute and hour both set, such as `dailyAt("02:30")`) runs once on the day clocks go back, not again in the repeated hour, and when clocks go forward past its time (02:30 doesn't exist that night in New York) it runs at the first minute after the change (03:00). Tasks whose minute or hour is `*` follow the real clock: an hourly task runs in both copies of a repeated hour and not in a skipped one.

**A mistake in one task stops nothing else.** A time or an expression that can't be read (`"noon"`, `"25:00"`, `"* * *"`) is said on the terminal when the task is registered, and the app starts. The scheduler notes that task as failed, like one that throws or whose lock can't be asked for because the cache store is down, and runs the others. `task.problem()` has the reason; Studio shows it.

Trigger due jobs from system cron every minute:

```bash
* * * * * cd /path/to/app && /path/to/bin/lynj schedule:run .
```

`schedule:run` loads the app first, so the tasks `app/AppSetup` defines are the ones it runs. Or keep one process running them:

```bash
./bin/lynj schedule:work .              # runs due tasks at the start of every minute
```

```java
LynCache.use(new LynCache.RedisStore("redis.internal", 6379, null, "app:")); // shared by every server
LynSchedule.hourly("reindex", 0, () -> search.reindex()).withoutOverlapping();  // skipped while the last run goes on
LynSchedule.dailyAt("invoices", "06:00", () -> billing.run()).onOneServer();   // one server per day takes it
```

Both locks live in the `LynCache` store; with the default in-memory store they hold within one process only. `LynCache.flush()` doesn't free them. A run that takes longer than its lock (`withoutOverlapping(minutes)`) doesn't free the lock of the run after it.

**Lyn Studio** (`/_lyn/studio` → **Activity** → **Schedules**) lists the tasks with their next and last run, and **Run now** runs one in a process of its own. It takes the lock of `withoutOverlapping()` like the scheduler, and gives it back when the task's process crashes. `onOneServer()` isn't asked: you did. See [Activity](studio-lsp-testing.md#activity-live-events-scheduled-tasks-and-mail).
