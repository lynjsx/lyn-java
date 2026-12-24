# Auth, Sessions, CSRF, OAuth 2.0 PKCE & Middleware

`LynAuth` uses the built-in Java Cryptography Architecture (JCA) available in every JDK from Java 8 through the latest release — **zero Spring Security or JWT libraries required**.

## Password Hashing (`PBKDF2WithHmacSHA256`)

```java
import dev.lyn.auth.LynAuth;

String hash = LynAuth.hashPassword("s3cr3t-passphrase");
boolean ok = LynAuth.verifyPassword("s3cr3t-passphrase", hash); // true (constant-time)
```

`hashPassword` uses 600,000 iterations (OWASP 2023). Hashes made with fewer iterations still verify; call `LynAuth.needsRehash(stored)` after a successful login and store a fresh hash when it returns `true`.

## HMAC-SHA256 Signed Stateless Sessions

```java
// Signed with APP_KEY, which `lynj new` writes to .env
// Encode a session token valid for 7 days
String token = LynAuth.encodeSession(mapOf("id", 42, "email", "ada@example.com", "role", "admin"), 7 * 86400);

// Decode and verify signature + expiry (returns null if tampered or expired)
Map<String, Object> user = LynAuth.decodeSession(token);
```

Attach the built-in session middleware to `LynApp` so `req.user` and `ComponentContext.current().user()` are populated automatically from cookies:

```java
LynApp app = LynApp.fromDir(Paths.get("."));
app.use(LynApp.sessionMiddleware("lyn_session"));
```

With `lynj serve`, which creates the `LynApp` itself, make these calls (and `app.use(...)` of your own middleware,
`setAuthChecker`, `liveHub().allow(...)`) in `app/AppSetup.java`'s `configure(LynApp app)`: see
[App Setup](getting-started.md#app-setup-appappsetupjava).

The signing key is `LynAuth.setSecret(...)`, else `LYN_APP_SECRET`, else `APP_KEY` (environment or the project's `.env`; `lynj new` writes a random `APP_KEY`). Use at least 32 random bytes. There is no built-in key:

- in production (`LYN_ENV`/`APP_ENV` = `production` or `prod`, or `lynj serve --prod`) a missing secret is an error when a session is signed or read;
- elsewhere Lyn uses a random key generated at start-up and warns once, so sessions end when the process restarts.

Tokens must carry the `_exp` that `encodeSession` adds; a token without one is refused. In production a secret shorter than 32 bytes is refused too.

Every token has a purpose. `encodeSession`/`decodeSession` use the purpose `session`; for anything else (password reset, email verification, invite links) use `LynAuth.signToken("password-reset", payload, ttl)` and `LynAuth.verifyToken("password-reset", token)`. A token is only accepted for the purpose it was made for, so a reset link can never sign anyone in. Tokens made before purposes existed are refused (users sign in again once).

Log out server-side with `LynAuth.revokeToken(token)`: the token stops verifying even if a copy of the cookie survives. Revoked ids live in memory until the token would have expired; with several app nodes, plug in a shared store: `LynAuth.useRevocationStore(new LynAuth.CacheRevocationStore(LynCache.store()))` keeps them in `LynCache` (Redis or a shared directory). Each sign-in gets a new token, so issue a fresh one on login and on any privilege change.

Set the cookie with `LynAuth.sessionCookie(...)`, which adds `Path=/`, `HttpOnly`, `SameSite=Lax`, `Max-Age` and (when asked) `Secure`:

```java
String token = LynAuth.encodeSession(mapOf("id", user.get("id")), 7 * 86400);
LynResponse res = LynResponse.redirect("/", 302);
res.headers.put("Set-Cookie", LynAuth.sessionCookie("lyn_session", token, 7 * 86400, true));
// log out:
res.headers.put("Set-Cookie", LynAuth.clearSessionCookie("lyn_session", true));
```

To end every session of a user (after a password change, say), call `LynAuth.revokeUserTokens(userId, longestTtlSeconds)`, with the longest lifetime you pass to `encodeSession`: every token made for that `id` so far (sessions, reset links, admin sign-ins) is refused. A `RevocationStore` of your own must implement `revokeUpTo` and `revokedUpTo` for this.

`LynAuth.login(user)` signs a user in for the current request only. Lyn clears it when the request ends, so the next visitor served by the same thread starts signed out. Set a session cookie to keep someone signed in.

## CSRF Protection

`/_lyn/rpc` is protected automatically: it requires the `X-Lyn-Rpc` header (a cross-site form can't send it), and Lyn refuses RPC and non-GET `@Route` requests that the browser marks `Sec-Fetch-Site: cross-site`. Browsers that don't send Fetch Metadata are judged by `Origin`: one that names another host than the request's `Host` (or `X-Forwarded-Host`), or the opaque `null`, is refused as well. Requests from sibling subdomains (`same-site`) are allowed. For classic HTML form posts, use a token as well:

```java
String token = LynAuth.generateCsrfToken();
boolean valid = LynAuth.verifyCsrf(sessionCsrf, req.header("x-csrf-token"));
```

## Sign-in (`LynAuth.attempt`)

An app made with `lynj new` (or `--saas`) has this already, with a sign-up: `app/Accounts.java`, `ui/api/account.lynj`, `ui/pages/login.lynj` and `ui/pages/register.lynj`. For an app without it:

```java
@Route(value = "/login", methods = {"POST"})
public LynResponse login(String email, String password, LynRequest req) {
    Map<String, Object> user = LynAuth.attempt(email, password);   // users.email / users.password, or registerUsers(...)
    if (user == null) return LynResponse.redirect("/login?failed=1", 303);
    return LynAuth.startSession(LynResponse.redirect("/", 303), user, req);  // lyn_session cookie, 7 days
}

@Route(value = "/logout", methods = {"POST"})
public LynResponse logout(LynRequest req) { return LynAuth.endSession(LynResponse.redirect("/", 303), req); }
```

`setTableConfig(table, idCol, pwCol)` and `setEmailColumn(col)` change where `attempt` looks. An unknown email takes as long as a wrong password, and an old hash is replaced on success.

```java
String apiToken = LynAuth.issueApiToken(user, 30 * 86400);          // for API clients
// curl -H "Authorization: Bearer $TOKEN" ...  -> sessionMiddleware signs the user in
String invite = LynAuth.signToken("invite", mapOf("org", 7), 3600, "billing");          // audience "billing"
Map<String, Object> claims = LynAuth.verifyToken("invite", invite, "billing", 30);     // 30 s leeway for clock skew
```

## OAuth 2.0 sign-in (`LynOAuth`)

```java
static final LynOAuth.Provider GITHUB = LynOAuth.github(LynEnv.require("GITHUB_ID"), LynEnv.require("GITHUB_SECRET"),
    "https://myapp.com/auth/github/callback");                  // also google(...), microsoft(...), custom(...)

@Route("/auth/github")
public LynResponse github(LynRequest req) { return GITHUB.redirect(req); }

@Route("/auth/github/callback")
public LynResponse githubBack(LynRequest req) {
    Map<String, Object> p = GITHUB.callback(req);               // provider, id, email, name, avatar, raw
    LynDb.table("users").upsert(mapOf("github_id", p.get("id"), "name", p.get("name")), "github_id");
    Map<String, Object> user = LynDb.table("users").where("github_id", p.get("id")).select("id", "name", "role").first();
    return LynAuth.startSession(LynResponse.redirect("/", 303), user, req);
}
```

Sign in your own user, as above, not the profile: its `id` is an account number at the provider.

`p.get("email")` is only an address that the provider confirmed. Any other is in `p.get("unverifiedEmail")`, always so for Microsoft: show it, but don't look up an account with it.

`redirect` keeps the state and PKCE verifier in a signed 10-minute cookie; `callback` refuses a mismatched or expired state (400) before exchanging the code, and a profile without an id (502): everybody with such a profile would share one account.

## OAuth 2.0 PKCE by hand (`S256`)

```java
LynAuth.PkcePair pkce = LynAuth.pkcePair();
String authUrl = LynAuth.oauthAuthorizeUrl(
    "https://accounts.google.com/o/oauth2/v2/auth",
    LynEnv.require("GOOGLE_CLIENT_ID"),
    "https://myapp.com/auth/callback",
    "openid email profile",
    csrfState,
    pkce.challenge()
);
```

## Custom HTTP Middleware (`app.use`)

Wrap every request with logging, CORS, security headers, or tenant resolution:

```java
app.use((req, next) -> {
    LynResponse res = next.apply(req);
    res.headers.put("X-Frame-Options", "DENY");
    res.headers.put("X-Content-Type-Options", "nosniff");
    return res;
});
```

## Signing in as another user (development)

Lyn Studio's **Auth & Middleware** tab can sign you in as another user of the `users` table or of `LynAuth.registerUsers(...)`. The app then sees that user on every request (`LynAuth.user()`, `req.user`, guards, permissions) until you stop. It works only where Studio does, needs the session middleware, and never touches your own session cookie.

```java
if (LynAuth.isImpersonating()) {            // hide "change password", mark audit entries, ...
    Object me = LynAuth.impersonatorId();   // who is really signed in (null for a guest)
}
```

## Per-route Middleware (`@Middleware`)

```java
// app/AppSetup.java
app.middleware("tenant", (req, next) -> req.header("x-tenant") == null
    ? LynResponse.json(mapOf("error", "tenant required"), 400)
    : next.apply(req));
```

```java
// ui/api/reports.lynj
@Route("/api/report")
@Middleware({"audit", "tenant"})          // runs in this order, after @Auth/@Permission
public String report() { return "report"; }

@Middleware(Timing.class)                 // app/Timing.java implements LynApp.Middleware
public String save(String v) { return "saved " + v; }
```

Put it on a page, a layout (it then wraps every page inside), an endpoint or a server function (RPC and mesh calls).
A name nobody registered fails closed with a 500, and `@Middleware` on a private function is a compile error.

## Protecting RPCs & Endpoints with `@Auth`

```java
@Auth("admin")
public Map<String, Object> deleteWorkspace(String id) {
    return mapOf("deleted", id);
}
```

`@Auth` works the same on RPCs, `@Route` endpoints and page components:

```java
@Auth("admin")
@Route("/admin")
public LynNode AdminPage() { return (<h1>Admin</h1>); }
```

On a `layout.lynj` component, `@Auth`, `@Permission` and `@RateLimit` cover every page inside that layout. They work on the `not_found.lynj` page too. A component with `@Auth` that another component uses as a tag is left out of the page for visitors who don't pass, like one with `@Permission`.

Put guards directly above the method. A guard that could never run is a compile error: one followed by a `;`, a field or a class, one on a `private` function, `@RateLimit` on a component that is neither a page nor a layout, `@Admin` on a component, two components of one name, or two public functions of one name when browser code calls it or one of them has a guard, `@Service` or `@Admin` (requests know a function by its name alone). So are arguments the compiler can't read: `@Auth` takes nothing or one text in quotes, `@Permission` one key plus its named options, and `@RateLimit` `max = N` and `per = SECONDS`. Constants and expressions aren't evaluated. Guards check calls from outside (a page request, an endpoint, an RPC, the Admin Console). A guarded function that your own server code calls, for example a page while it renders, still runs, so guard the page as well.

`Permissions.grant(...)` replaces the current user's permissions until the request ends. For rules that apply to everyone, use `Permissions.resolveUsing(...)` at startup.

Prefer guards to comparing `req.path` in middleware. If you do compare paths: `req.path` never ends with a slash (`/admin/` arrives as `/admin`), and Admin Console calls go to `/_lyn/admin/api/...`, not to the function's own address.

Guests of a page are sent to `/login` with `?next=` when the app has that page, or to `login_path` of `lyn.json`; without either they get `401`, as endpoints and server functions always answer. Signed-in users without the ability get `403`. When sending users back to `next`, use `Page.redirectLocal(next)` in a page and `LynResponse.redirectLocal(next, 303)` in an endpoint: both only follow same-site paths, so they can't be an open redirect. (`LynResponse.redirect` goes wherever it is told, another site included.) (`Page.redirect` itself also refuses other sites; see [Pages](pages.md).)

Register a custom ability/role checker on `ServerRegistry`:

```java
app.project().serverRegistry().setAuthChecker((user, ability) -> {
    if (user == null) return false;
    if (ability == null) return true;
    return ability.equals(((Map<?, ?>) user).get("role"));
});
```

## Granular RBAC: Permission Objects, Roles & User Groups

Beyond simple `@Auth("admin")` checks, Lyn Java ships `dev.lyn.Permission` and `dev.lyn.Permissions` for granular **Permission Objects**, **Roles**, and **User Groups**, managed visually in the **Access Control** tab at `/_lyn/admin#rbac` or programmatically in Java.

### Declaring & Checking Permissions in `.lynj`

Permission keys used anywhere in `.lynj` files are discovered automatically for the `/_lyn/admin#rbac/permissions` catalog and role matrix:

- **JSX tags**: `<div class="danger-zone" permission="tasks.delete">...</div>` and `<BillingPanel permission="billing.view" plan={plan} />`
- **Repeatable `@Permission` annotation** on components, pages, `@Route` endpoints, and RPCs (with optional `fallback` component name on components; returns `401`/`403` on endpoints & RPCs)
- **Programmatic helpers**: `isAllowed("key")` and `is_allowed("key")` in top component bodies, inline JSX expressions, and Java server methods

### `LynAuth.can(...)` & Gate Delegation

Register custom gates with `LynAuth.defineGate(ability, predicate)`. When `LynAuth.can(ability)` / `LynAuth.can(ability, targetUser)` or `LynAuth.authorize(ability)` runs:

1. An explicit gate registered via `LynAuth.defineGate(...)` is evaluated first.
2. When no explicit gate is registered for `ability`, `LynAuth.can(...)` falls back seamlessly to `Permissions.allowed(ability, targetUser)` — evaluating Roles, User Groups, wildcards (`"*"`, `"tasks.*"`, `"billing:*"`), and OR lists (`"tasks.edit|tasks.manage"`).

### Programmatic Roles & User Groups (`dev.lyn.Permissions`)

```java
import dev.lyn.Permissions;
import dev.lyn.auth.LynAuth;
import java.util.Arrays;
import java.util.Map;

// Optional explicit gate (checked before RBAC fallback)
LynAuth.defineGate("billing.refund", user -> "admin".equals(((Map<?, ?>) user).get("role")));

// Auto-creates 7 SQL tables when LynDb is connected (thread-safe in-memory fallback otherwise)
Permissions.ensureTables();
Permissions.define("reports.export", "Export Reports", "Reports", "Download CSV exports");

Map<String, Object> lead = Permissions.createRole(
    "Sprint Lead", "lead", "Manage sprint board",
    Arrays.asList("tasks.*", "audit.view", "reports.export")
);

int leadId = ((Number) lead.get("id")).intValue();
Permissions.createUserGroup(
    "Engineering", "engineering", "Product engineering team",
    Arrays.asList(leadId), Arrays.asList("2")
);

boolean canDelete = Permissions.allowed("tasks.delete", user);             // matches "tasks.*"
boolean canEdit   = Permissions.allowed("tasks.edit|tasks.manage", user);  // OR expression
boolean hasBoth   = Permissions.allowedAll(Arrays.asList("tasks.view", "audit.view"), user);
Map<String, Object> snapshot = Permissions.inspectUser(2);
```

See [Admin Console (/_lyn/admin) & Granular RBAC](admin.md) for the full RBAC reference, built-in login, and production `/_lyn/admin` security options.
