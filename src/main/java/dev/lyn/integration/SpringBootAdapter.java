package dev.lyn.integration;

import dev.lyn.http.*;
import dev.lyn.runtime.*;

import java.nio.file.Path;
import java.util.*;

/**
 * Zero-dependency Spring Boot & template view helper adapter (Java 8+ / Spring Boot 2 & 3).
 * Embed `.lynj` islands inside Thymeleaf (`th:utext="${lyn.render('TaskBoard')}"`), JSP, or Spring MVC controllers,
 * and dispatch `/_lyn/*` requests straight to `LynApp`.
 */
public final class SpringBootAdapter {
    private final LynApp app;

    public SpringBootAdapter(LynApp app) { this.app = app; }
    public static SpringBootAdapter fromDir(Path dir) { return new SpringBootAdapter(LynApp.fromDir(dir)); }

    public LynApp app() { return app; }

    public ViewHelper newViewHelper(Object currentUser) {
        return new ViewHelper(app, new ComponentContext(new ContextStore(), app.project().liveHub(), currentUser));
    }

    public ViewHelper newViewHelper() { return newViewHelper(null); }

    public boolean tryHandleServlet(Object servletReq, Object servletRes, Object currentUser) throws Exception {
        return ServletAdapter.tryDispatch(app, servletReq, servletRes, currentUser);
    }

    public static final class ViewHelper {
        private final LynApp app;
        private final ComponentContext ctx;

        ViewHelper(LynApp app, ComponentContext ctx) {
            this.app = app;
            this.ctx = ctx;
        }

        public String render(String componentName) { return render(componentName, Collections.<String, Object>emptyMap()); }

        public String render(String componentName, Map<String, Object> props) {
            if (app.config().dev) app.project().reloadIfChanged();
            try {
                return app.project().renderFragment(componentName, props, ctx).html();
            } catch (RuntimeException | Error e) {
                LynSourceMap.apply(e); // Spring's error page/logs then show .lynj file:line frames
                throw e;
            }
        }

        public String scripts() {
            return app.project().runtimeScriptsForCtx(ctx, false, null);
        }

        public String renderWithScripts(String componentName, Map<String, Object> props) {
            String html = render(componentName, props);
            String js = scripts();
            return js.isEmpty() ? html : (html + "\n" + js);
        }
    }
}
