# Auth, Sessions, CSRF, OAuth 2.0 PKCE & Middleware

`LynAuth` uses the built-in Java Cryptography Architecture (JCA) available in every JDK from Java 8 through the latest release — **zero Spring Security or JWT libraries required**.

## Password Hashing (`PBKDF2WithHmacSHA256`)

```java
import dev.lyn.auth.LynAuth;

String hash = LynAuth.hashPassword("s3cr3t-passphrase");
boolean ok = LynAuth.verifyPassword("s3cr3t-passphrase", hash); // true (constant-time)
```

## HMAC-SHA256 Signed Stateless Sessions

```java
LynAuth.setSecret(LynEnv.require("LYN_APP_SECRET"));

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

## CSRF Protection

```java
String token = LynAuth.generateCsrfToken();
boolean valid = LynAuth.verifyCsrf(sessionCsrf, req.header("x-csrf-token"));
```

## OAuth 2.0 PKCE (`S256`)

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

## Protecting RPCs & Endpoints with `@Auth`

```java
@Auth("admin")
public Map<String, Object> deleteWorkspace(String id) {
    return mapOf("deleted", id);
}
```

Register a custom ability/role checker on `ServerRegistry`:

```java
app.project().serverRegistry().setAuthChecker((user, ability) -> {
    if (user == null) return false;
    if (ability == null) return true;
    return ability.equals(((Map<?, ?>) user).get("role"));
});
```
