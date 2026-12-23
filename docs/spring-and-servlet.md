# Spring Boot & Servlet Integration

Lyn Java integrates into **Spring Boot 2 (`javax.servlet` on Java 8+)**, **Spring Boot 3 (`jakarta.servlet` on Java 17–27+)**, **Tomcat**, **Jetty**, and **Undertow** with **zero compile-time Spring or Servlet API dependencies**.

`SpringBootAdapter` and `ServletAdapter` inspect Servlet request/response objects via standard reflection so the exact same `lyn-java-0.7.3.jar` runs on both `javax.servlet.http.*` and `jakarta.servlet.http.*`!

## 1. Spring Boot Configuration & Filter

```java
import dev.lyn.integration.SpringBootAdapter;
import jakarta.servlet.*; // Or javax.servlet.* on Java 8 / Spring Boot 2!
import org.springframework.context.annotation.*;
import org.springframework.web.bind.annotation.*;
import java.io.IOException;
import java.nio.file.Paths;

@Configuration
public class LynSpringConfig {
    @Bean
    public SpringBootAdapter lynAdapter() {
        return SpringBootAdapter.fromDir(Paths.get("."));
    }

    // Intercepts /_lyn/assets/*, /_lyn/rpc, /_lyn/live, /_lyn/studio, /_lyn/health
    @Bean
    public Filter lynFilter(SpringBootAdapter lyn) {
        return (req, res, chain) -> {
            try {
                if (lyn.tryHandleServlet(req, res, null)) {
                    return; // Handled by LynApp!
                }
            } catch (Exception e) {
                throw new ServletException(e);
            }
            chain.doFilter(req, res);
        };
    }
}
```

In development, leave `server.forward-headers-strategy` and Tomcat's `RemoteIpValve` off: Lyn Studio and the Admin Console [need the connection's own address](studio-lsp-testing.md#who-counts-as-this-computer).

## 2. Embedding `.lynj` Islands in Thymeleaf / JSP / FreeMarker

Expose a per-request `ViewHelper` to your templates:

```java
@ControllerAdvice
public class LynViewAdvice {
    private final SpringBootAdapter lyn;
    public LynViewAdvice(SpringBootAdapter lyn) { this.lyn = lyn; }

    @ModelAttribute("lyn")
    public SpringBootAdapter.ViewHelper lynHelper() {
        return lyn.newViewHelper();
    }
}
```

Render static (0 B JS) or interactive `.lynj` islands inside any Thymeleaf template:

```html
<!doctype html>
<html xmlns:th="http://www.thymeleaf.org">
<body>
    <h1>Spring Boot + Lyn Java</h1>

    <!-- Interactive Kanban island -->
    <div th:utext="${lyn.render('TaskBoard')}"></div>

    <!-- Emits tree-shaken runtime + component scripts once at bottom of body -->
    <th:block th:utext="${lyn.scripts()}"></th:block>
</body>
</html>
```

Or embed a single self-contained fragment (HTML + scripts):

```java
String fragment = lyn.newViewHelper().renderWithScripts("TaskBoard", Collections.emptyMap());
```

## 3. Raw Servlet (`javax.servlet` or `jakarta.servlet`)

Forward either `/_lyn/*` or **all** requests directly to `LynApp`:

```java
// Intercept only /_lyn/* (returns true if handled)
boolean handled = ServletAdapter.tryDispatch(app, httpServletRequest, httpServletResponse, currentUser);

// Or delegate every request to LynApp
ServletAdapter.dispatch(app, httpServletRequest, httpServletResponse, currentUser);
```
