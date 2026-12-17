# Hardening round 2 (H-36 to H-53)

Date: 2026-12-17 · Branch: `hardening-round-2` (from `main` at `a6e0c69`) · Follows [`hardening-baseline.md`](hardening-baseline.md).

Every finding was reproduced against the code before this branch, then fixed. Tests are in `src/test/java/dev/lyn/HardeningRound2Test.java` (group "Hardening round 2"); the "Test" column names the case. Each case fails on the old code, except where the table says otherwise. Four more cases record what was already sound: `underscoreHeadersAreOtherHeaders` (`X_Forwarded_For` doesn't stand in for `X-Forwarded-For`), `consoleAppliesFunctionGuards` (the Admin Console applies a function's own guards and `setAuthChecker`), `startupLoginIsNotEveryones` (a `login()` at startup doesn't sign visitors in) and `dataIsNeverMarkupOrAnOperator` (posted JSON can't forge trusted HTML, and a value in `where(column, value)` is never an operator). Run the class with `--all` to see every failing case, not only the first.

**Suite:** `bin/test`, 33 groups, 1,929 assertions, passing on JDK 17 and JDK 27 (main sources compiled with `--release 8`). Before: 32 groups, 1,325 assertions.

## Findings

| Item | Finding | Fix | Test |
|---|---|---|---|
| H-13 Layout guards | `@Auth` on a layout was ignored without a word, so the pages inside it were public. So was `@Auth` on a component used as a tag. | The layouts around a page are checked like the page itself; a guarded component is left out for others. | `layoutAndChildGuards` |
| H-13 Guards that never ran | `@Admin(ability = ...)` held only in the console, while the function's `@Route` and RPC were public. Guards on `not_found.lynj` were ignored. With two overloads of the same length, the guard of one and the body of the other could be combined. When two layouts had the same name, only one was used, with or without the guard. | The ability holds everywhere, `not_found` is checked. Guards that can't run are compile errors (private functions, `@RateLimit` inside a page, `@Admin` on a component, same names with different guards). | `guardsRunOnEveryTarget` (every guard on 13 kinds of target), `guardsThatCannotRun` |
| H-13 Guard arguments | Arguments the compiler couldn't read were skipped or misread: `@Auth("admin")` followed by `@Auth` asked for any signed-in user, `@Admin(abilty = "x")` had no ability, and a constant was taken for its own name. | Compile errors. | `guardArgumentsAreRead` |
| H-45 Grants | `Permissions.grant` held for the whole process: granted to one visitor in middleware, it granted everyone. | It holds for the request, or outside one for the thread. | `grantsEndWithTheRequest` |
| H-13 Loose guards | `@Auth("admin");` or a guard above a field was dropped, and the function below it was public. `@RateLimit(1, 60)` and `@RateLimit(limit = 1)` meant 60 calls a minute. | Compile errors. Misspelled annotations already were. | `guardsThatWouldBeIgnored` |
| H-53 Sign-in leak | `LynAuth.login(user)` in a request stayed on the pooled thread. The next visitor served by it was signed in as that user. | `LynApp.handle` restores the thread's login, page and z-index state after every request (`LynAuth.beginRequest`). | `loginEndsWithTheRequest` |
| H-45 Who gets in | With a users table and no ability configured, any account's password opened the Admin Console. | The account needs an admin role, `admin.access` or `*` (`AdminPanel.isConsoleAccount`). | `adminConsoleNeedsAnAdminAccount` |
| H-45 RBAC | Anyone in the console could rewrite their own role to `*`. | Access Control needs an administrator or `admin.rbac`, and the latter can't grant, change or delete more than they hold. | `adminRbacEscalation` |
| H-45 Sign-in limit | Signing in to one's own account reset the address's limit (48 guesses a minute instead of 10). There was no limit per account. | The address limit isn't reset. 20 failures per 15 minutes per account, except from addresses it has signed in from. | `adminLoginLimits` |
| H-45 Dev sign-in | The development quick sign-in worked through a tunnel or proxy, and for a page that had rebound its name to 127.0.0.1. | Needs a local `Host` and no proxy headers. | `adminDevPickerIsLocalOnly` |
| H-53 Admin sessions | They outlived a changed password, role or deleted account by up to 8 hours. | Checked against the account on each request. | `adminSessionsFollowTheAccount` |
| H-53 Sign out everywhere | There was no way to end all of a user's sessions ("Left open" in round 1). | `LynAuth.revokeUserTokens`, `LynAuth.CacheRevocationStore`. | `signOutEverywhere` (new API, can't run on old code) |
| H-45 Permission cache | The cache ignored permissions given on the user itself, and changes made by another node. | Those are part of the key; with a database, entries last 5 seconds; at most 10,000. | `permissionCacheSeesChanges` |
| H-45 Access inspector | It returned every column of the user row (API tokens, TOTP secrets). | Only id, name, email, username, role and permissions. | `inspectorHidesSecretColumns` |
| H-47 Limits per process | Rate limits, admin sign-in limits and used service signatures were per process even with a shared cache, so a signed call could be replayed to another node. | They are kept in `LynCache` too when its store is shared. | `limitsHoldAcrossProcesses` |
| H-47 Rate-limit keys | Positional and named arguments had separate buckets (twice the limit). Each IPv6 address had its own. | One bucket per function and address or /64. | `rateLimitKeys` |
| H-47 Transactions | All threads share the JDBC connection. A write by another request joined an open transaction and was lost if it rolled back. | Other threads wait for the transaction (30 s at most). | `otherThreadsStayOutOfATransaction` (fake JDBC driver) |
| H-47 Queue | Two workers on one directory ran every job twice. An `Error` in a handler killed the worker. Finished jobs stayed in memory for good. | Jobs are taken under a directory lock; errors fail the job; 1,000 finished jobs are kept in memory. | `queueJobsRunOnce` |
| H-47 Counters | `FileStore.increment` lost counts (3 of 200 kept with four writers). | Directory lock. | `fileCounterAcrossProcesses` |
| H-36 Numbers | A 900,000-digit number, or `1e64000000`, for an `int` parameter cost 9 to 18 s of CPU. | Over 1,000 characters or an exponent beyond ±1,000: 400 (`ServerRegistry.boundedDecimal`). | `hugeNumbersAreRefusedCheaply` |
| H-36 Validation | `validate(... "email")` and `numeric` were quadratic: 80 KB took 5.9 s. | Linear checks; emails over 254 characters are invalid. | `validationIsLinear` |
| H-36 Form fields | 200,000 fields became 200,000 map entries. | 400 over 10,000 fields. | `formFieldLimitAndBadEscapes` |
| H-36 Multipart | A long boundary made parsing quadratic: 8 MB with a 100 KB boundary took over 3 s. | 400 over 70 characters, the limit in RFC 2046. | `longMultipartBoundary` |
| H-36 Asset cache | Every made-up `/_lyn/*.js` name left a cache entry for good. | Only assets that exist are cached. | `unknownAssetNamesAreNotCached` |
| H-36 Outbound answers | Answers from services and S3 were read without a limit ("Left open" in round 1). A Redis reply could announce 2 GB and cause an `OutOfMemoryError`. | 10 MB for service calls, 256 MB otherwise; caps on Redis sizes, lines and depth. | `outboundResponsesAreBounded`, `redisRepliesAreBounded` |
| H-37 Slow clients | 48 stalled uploads blocked the built-in server for everyone. | 200 threads, and a limit on response time as well as request time. | `slowClientsDoNotBlockTheServer` |
| H-37 Framing | `Content-Length: +5` was accepted, and the rest of the body was read as a second request. | 400 and the connection is closed. | `requestFraming` |
| H-38 Servlet headers | Only the first line of a repeated header was read. A visitor's own `X-Forwarded-For` line could win over the proxy's. | All lines are joined. | `servletJoinsRepeatedHeaders` |
| H-38 Paths | `/admin/` was the page `/admin`, and `//private/a.txt` the file `/private/a.txt`, but a middleware comparing `req.path` saw other paths and let them through. | `req.path` has no slash at the end; static paths with `//` are 404. | `pathsThatLookAlike` |
| H-38 Mail | `other@y, Me <me@x>` passed as one recipient. SMTP sent only to the second, but a custom driver that passes the field to a mail API could reach both. | A comma or semicolon in a display name must be inside quotes. | `oneMailRecipient` |
| H-39 Caching | Pages of signed-in visitors and RPC answers had no `Cache-Control`. | `private, no-cache` for pages that depend on the visitor, `no-store` for RPC. A header the app sets wins. | `personalResponsesAreNotShared` |
| H-40 Logs | Request data in exceptions could start a forged `[lyn]` line or send terminal escape sequences. | `LogText` escapes control characters and marks continuation lines. | `logsCannotBeForged` |
| H-40 Job errors | In production the exception text of a failed job went to browsers with its progress. | A general text; `failedJobs()` keeps the original. | `jobErrorsStayOnTheServer` |
| H-48 Style values | A value in `style={mapOf(...)}` could add declarations (`red; position: fixed`), on the server and in the browser. | `;`, `{` and `}` in a value are escaped, with the same output on both sides (`cssEscape` in `LynBase` and `runtime/lyn.js`, the latter from Lyn PHP). | `styleValuesStayInTheirProperty`, `attributesAreTheSameInTheBrowser` |
| H-48 Navigation | SPA navigation swapped in a download (`Content-Disposition: attachment`) or a sandboxed response, such as an uploaded HTML file, and ran its scripts. Scripts that the new page's own CSP nonces would block ran with this page's nonce. | Both responses are left to the browser. With nonces in the new page's policy, only its scripts with one run. A `lyn-slot` in `html={...}` content is ignored. | `navigationSwapsInOnlyPages` |
| H-48 Island markers in HTML | `data-pe-e`, `data-pe-id` and `pe:` comments in `html={...}` or `{rawHtml(...)}` content were taken for the island's own: a click there ran its handlers (a "Delete" button's, say), and other islands could be started. Sanitizers keep `data-*` attributes. | `html={...}` elements get `data-pe-html`, from the server and the browser, and markers inside are ignored. In `{rawHtml(...)}` between tags they are renamed. | `htmlContentHasNoMarkers`, `rawHtmlHasNoMarkers`, `htmlFromTheBrowserIsMarked` |
| H-48 Row handlers | `data-pe-re` in `html={...}` content could run the handlers of the row around it. Lyn Java's compiler doesn't generate such rows today; code that calls `__pe.l` does. | The runtime starts at the element that holds the content. | `htmlContentCannotReachRowHandlers` |
| H-48 Form controls | A form in `html={...}` content with a control named `getAttribute`, `closest` or `parentElement` stopped every island after it; one named `parentNode` could hang a row's click handler. | The runtime uses the browser's own functions for these. | `formsDoNotStopIslands`, `htmlContentCannotReachRowHandlers` |
| H-48 z-index store | An element with `id="__lynZ"` took the place of the z-index store, so layers didn't stack. | Only a plain object is trusted (`runtime/java.js`). | `clobberedZIndexStore` |
| H-48 Script text | `<script>var n = {n};</script>` compiled, with HTML escaping only: text from a visitor could run as code. | Compile error that says what to do instead. | `dataNeverBecomesScriptText` |
| H-44 CSV | Admin Console exports contained live formulas. | `csvCell()` adds a leading `'`. | `csvExportIsNeutralised` |
| H-50 Temp files | The start-up sweep deleted other users' `lynj-build-*` directories where it could. | Only directories owned by the current user. | `sweepLeavesOthersDirectories` (new API, can't run on old code) |
| H-52 Packaging | A `.env` in `src/main/resources` ended up in the jar. Actions were pinned to tags, and checkout kept its token. | Hidden and backup files are excluded; actions are pinned to commits; `persist-credentials: false`. | checked with `mvn package` |
| Not security | `lynj new` in a directory with an app replaced its `lyn.json`, layout and index. | Existing files are kept. | `newAppKeepsExistingFiles` |

## Upgrade notes

**Admin Console**

1. Administrators sign in once more: old admin cookies lack the account check and are refused.
2. Accounts without an admin role are refused unless they hold `admin.access` or `*`, or pass the ability you configured. Accounts with no role column or field at all still get in.
3. The Access Control tab needs an administrator or the new `admin.rbac` permission.
4. After 20 failed sign-ins in 15 minutes an account answers 429, except from addresses it has signed in from.
5. The development quick sign-in no longer works through a tunnel or proxy.
6. The access inspector and `Permissions.inspectUser` return only id, name, email, username, role and permissions of the user.

**Requests and responses**

7. Pages that depend on the visitor are sent with `Cache-Control: private, no-cache`, RPC answers with `no-store`. Set the header yourself to change that.
8. `LynAuth.login(user)` ends with the request. Use a session cookie to keep someone signed in.
9. Rate limits count positional and named RPC arguments together, and an IPv6 /64 as one client.
10. These are refused with 400: forms with over 10,000 fields, multipart boundaries over 70 characters, and numbers of over 1,000 characters or with an exponent beyond ±1,000. Emails over 254 characters don't validate.
11. `DevServer` uses up to 200 threads (`-Dlyn.http.threads`) and ends a response that takes over 600 s (`-Dsun.net.httpserver.maxRspTime`). Ambiguous `Content-Length` and `Transfer-Encoding` headers get 400.
12. `Permissions.grant` holds for the current request, or outside one for the current thread. A grant made at startup no longer reaches visitors: use `Permissions.resolveUsing`.
13. `req.path` no longer ends with a slash: `/admin/` arrives as `/admin`. Static files aren't served for paths with `//`.

**Components**

14. `<script>{expr}</script>` is a compile error unless the expression is a string literal or `rawHtml(...)`. Use `html={...}` or a `data-` attribute.
15. `@Auth`, `@Permission` and `@RateLimit` on a layout now apply to all pages inside it, and `@Auth` on a component used as a tag hides it from others. Check that your login page isn't inside a guarded layout.
16. A guard that isn't directly above a method is a compile error, as are arguments that can't be read: constants and expressions, unknown option names (`@Admin` included), extra arguments, a second `@Auth` or `@RateLimit`, and `@RateLimit` with anything but `max` and `per`. The same goes for guards that can't run: on private functions, `@RateLimit` on a component inside a page, `@Admin` on a component, and two components or same-length overloads of one name with different guards. Look at each one this reports: until now it wasn't protected.
17. `@Admin(ability = ...)` is now required at the function's `@Route` and over RPC as well, and guards on `not_found.lynj` run.
18. A `;`, `{` or `}` in a value of a style map gets a backslash, so a value with several declarations (`mapOf("color", "red; top: 0")`) is now invalid: give each property its own entry. The browser writes style maps as the server does: `backgroundImage` becomes `background-image`, `false` leaves a property out.
19. Islands inside `html={...}` content aren't started, and neither are those in HTML built as a string and shown with `{rawHtml(...)}`, unless the call itself contains `.html()`. Write components as tags. `html={...}` elements have a new `data-pe-html` attribute.
20. `aria-*`, `draggable`, `spellcheck` and `contenteditable` are written as `"false"` when false (they were left out). In the browser, `attr={true}` is now `attr="true"` as on the server, not `attr=""`.
21. SPA navigation leaves downloads and sandboxed pages to the browser. If your pages send a CSP with nonces, the fetched page's component script needs that page's nonce, or it doesn't run.

**Cache, queue, database, services**

22. With `FileStore` or `RedisStore`, rate limits, admin sign-in limits and used service signatures are kept there, so they hold across nodes. A signed service call is refused while that store can't be reached. A custom store takes part when `shared()` returns true.
23. `FileStore` sets the modification time of its files to their expiry, and deletes expired ones.
24. Workers sharing a queue directory run each job once and see new jobs without a restart. 1,000 finished jobs stay in memory.
25. In production, `progress()` and the `job:<id>` channel say "The job failed" instead of the exception text.
26. On JDBC, statements from other threads wait while a `transaction(...)` runs, and throw after 30 s. Code that waits inside a transaction for another thread's write on the same connection now fails.
27. Service answers over 10 MB fail, and other outbound answers over 256 MB (`-Dlyn.http.maxResponseBytes`).
28. `LynAuth.revokeUserTokens` needs `revokeUpTo` and `revokedUpTo` in a custom `RevocationStore`.
29. With a database, permission changes made by another node take effect within 5 seconds.
30. Control characters in log lines are escaped, and continuation lines are indented.

## Left open

- **Functions of one name in two files** still share one RPC name, and the last file wins, guards included. A page that calls its own guarded `save()` can reach another file's. The guarded body isn't exposed by this. Making it an error would stop apps that repeat small public helpers.
- **Reactive markup that calls a server function** (`<p>{price(n)}</p>` with `n` from `state`) compiles to `await` outside an `async` function, so the page's script doesn't load. Found while checking guards; not a security problem (the browser calls the guarded RPC, the body isn't sent), and not fixed here.
- **Case in file names.** On a file system that ignores case (macOS, Windows), `/PRIVATE/a.txt` still serves `public/private/a.txt`, whatever a middleware says about `/private/`.
- **`<style>{value}</style>`** still compiles. Don't put visitors' text there.
- **`rawHtml(...)` outside tags.** HTML put in a variable, returned by a function or passed as a prop with `rawHtml(...)` keeps its island markers, because rendered components have the same type. Use `html={...}` for HTML from other people.
- **Sessions from a custom `authenticate` callback** can't be re-checked and last 8 hours.
- **App sessions** don't end by themselves when a password changes: call `LynAuth.revokeUserTokens`.
- **The exemption for addresses an account has signed in from** is kept per process and lost on restart.
- **`DevServer` has no connection limit per address.** Put a reverse proxy in front of it in public.
- **Queue files** stay on disk with their payloads after a job finishes. A job whose worker is killed stays `running`.
- **The sqlite3 command** has no time limit of its own.
- **JDBC transactions you begin on the connection yourself** (`setAutoCommit(false)`) aren't protected from other threads' writes.
- **Not tested:** a real Redis server (a fake one for the caps; `SET NX EX` and the shared limits weren't run against Redis), a real JDBC driver for the transaction lock, and JDK 8 itself (only `--release 8`).
