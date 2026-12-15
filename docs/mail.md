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
    LynEnv.get("SMTP_HOST", "127.0.0.1"),
    LynEnv.getInt("SMTP_PORT", 1025),
    LynEnv.get("SMTP_DOMAIN", "example.com")
));
```

Combine with `LynQueue` to send emails asynchronously without blocking HTTP responses.
