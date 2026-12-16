# Mail (`LynMail`)

`LynMail` delivers HTML and plain-text transactional emails using zero external libraries, with three built-in drivers: **`ArrayDriver`** (for tests), **`LogDriver`** (for local dev), and **`SmtpDriver`** (pure-Java TCP SMTP).

## Sending Emails

```java
import dev.lyn.mail.LynMail;

LynMail.defaultFrom("notifications@example.com");

LynMail.deliver(
    "ada@example.com",
    "Welcome to Lyn Java",
    "<h1>Hello Ada!</h1><p>Your workspace is ready.</p>",
    "Hello Ada! Your workspace is ready."
);
```

## Rendering `.lynj` Components as HTML Emails

Render any static `.lynj` component to an HTML string using `project.renderFragment(...)` and pass it straight to `LynMail.deliver(...)`:

```java
String html = project.renderFragment("WelcomeEmail", mapOf("name", "Ada"), null).html();
LynMail.deliver("ada@example.com", "Welcome aboard!", html, "Welcome aboard, Ada!");
```

## Drivers

### 1. Test / In-Memory (`ArrayDriver` — default)

```java
LynMail.ArrayDriver array = new LynMail.ArrayDriver();
LynMail.use(array);

LynMail.deliver("dev@example.com", "Reset Password", "<p>Link</p>", "Link");
int count = array.sent().size(); // 1
String subj = array.sent().get(0).subject();
```

### 2. Development Console (`LogDriver`)

```java
LynMail.use(new LynMail.LogDriver());
```

### 3. Production SMTP (`SmtpDriver`)

```java
LynMail.use(new LynMail.SmtpDriver(
    LynEnv.get("SMTP_HOST", "smtp.example.com"),
    LynEnv.getInt("SMTP_PORT", 587),
    LynEnv.get("SMTP_DOMAIN", "example.com")
).startTls().auth(LynEnv.require("SMTP_USER"), LynEnv.require("SMTP_PASSWORD")));
```

- `startTls()` (port 587) upgrades the connection. A server that doesn't offer STARTTLS is an error, never a silent plaintext fallback. `implicitTls()` (port 465) uses TLS from the first byte.
- Certificates are checked against the JDK trust store, including the host name. For a private CA, pass `sslSocketFactory(...)`.
- `auth(user, password)` sends `AUTH PLAIN` only over TLS, or to a loopback relay (`127.0.0.1`, `localhost`) such as a local Postfix or Mailpit.

Combine with `LynQueue` to send emails asynchronously without blocking HTTP responses.

## Header Safety

`to`, `from` and `subject` must not contain line breaks, and addresses must be a single `user@host` or `Name <user@host>`. Anything else throws `IllegalArgumentException` before a connection is made, which blocks header and SMTP command injection. `SmtpDriver` normalizes body line endings, dot-stuffs lines that start with `.` (so a body can't end the message early), RFC 2047-encodes non-ASCII subjects, and uses 10 s connect / 30 s read timeouts.
