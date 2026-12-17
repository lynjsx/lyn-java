package dev.lyn.integration;

import dev.lyn.http.*;
import dev.lyn.util.Java8;

import java.io.*;
import java.lang.reflect.Method;
import java.util.*;

/**
 * Reflection-backed adapter compatible with BOTH `jakarta.servlet.http.*` (Spring Boot 3 / Tomcat 10+ / Jetty 12+)
 * and `javax.servlet.http.*` (Spring Boot 2 / Tomcat 8-9 / Jetty 9-11) on Java 8+ with zero Servlet API JAR dependency!
 */
public final class ServletAdapter {
    private ServletAdapter() {}

    public static boolean tryDispatch(LynApp app, Object servletReq, Object servletRes, Object user) throws Exception {
        String path = invokeString(servletReq, "getRequestURI");
        if (path == null || (!path.equals("/_lyn") && !path.startsWith("/_lyn/"))) {
            return false;
        }
        dispatch(app, servletReq, servletRes, user);
        return true;
    }

    public static void dispatch(LynApp app, Object servletReq, Object servletRes, Object user) throws Exception {
        String method = invokeString(servletReq, "getMethod");
        String path = invokeString(servletReq, "getRequestURI");
        String qs = invokeString(servletReq, "getQueryString");
        String remoteAddr = invokeString(servletReq, "getRemoteAddr");

        Map<String, String> headers = new LinkedHashMap<>();
        Object namesObj = invoke(servletReq, "getHeaderNames");
        if (namesObj instanceof Enumeration<?>) {
            Enumeration<?> en = (Enumeration<?>) namesObj;
            while (en.hasMoreElements()) {
                String name = String.valueOf(en.nextElement());
                String val = headerValue(servletReq, name);
                if (val != null) headers.put(name.toLowerCase(Locale.ROOT), val);
            }
        }

        byte[] body = new byte[0];
        long max = app.config().bodyLimitFor(path, headers.get("content-type"));
        try {
            String cl = headers.get("content-length");
            if (max > 0 && cl != null && Long.parseLong(cl.trim()) > max) throw new Java8.TooLargeException(max);
            Object inObj = invoke(servletReq, "getInputStream");
            if (inObj instanceof InputStream) body = Java8.readAllBytes((InputStream) inObj, max);
        } catch (Java8.TooLargeException | NumberFormatException tooLarge) {
            invoke(servletRes, "setStatus", new Class<?>[]{ int.class }, new Object[]{ tooLarge instanceof NumberFormatException ? 400 : 413 });
            invoke(servletRes, "setHeader", new Class<?>[]{ String.class, String.class }, new Object[]{ "Content-Type", "application/json; charset=utf-8" });
            Object outObj = invoke(servletRes, "getOutputStream");
            if (outObj instanceof OutputStream) {
                ((OutputStream) outObj).write("{\"ok\":false,\"error\":\"Request body too large\"}".getBytes(java.nio.charset.StandardCharsets.UTF_8));
                ((OutputStream) outObj).flush();
            }
            return;
        }

        LynRequest lreq = new LynRequest(method, path, qs, headers, body, remoteAddr, user);
        try {
            Object sec = invoke(servletReq, "isSecure");
            lreq.secure = Boolean.TRUE.equals(sec);
        } catch (Exception ignored) {
            // not a servlet request with isSecure(): leave it to a trusted proxy's X-Forwarded-Proto
        }
        LynResponse lres = app.handle(lreq);

        invoke(servletRes, "setStatus", new Class<?>[]{ int.class }, new Object[]{ lres.status });
        for (Map.Entry<String, String> e : lres.headers.entrySet()) {
            invoke(servletRes, "setHeader", new Class<?>[]{ String.class, String.class }, new Object[]{ e.getKey(), e.getValue() });
        }
        Object outObj = invoke(servletRes, "getOutputStream");
        if (outObj instanceof OutputStream && lres.bodyBytes.length > 0) {
            OutputStream os = (OutputStream) outObj;
            os.write(lres.bodyBytes);
            os.flush();
        }
    }

    /**
     * Every line of a header, joined with ", " as DevServer does. getHeader() returns only the first one, which is the
     * visitor's own when a proxy adds its X-Forwarded-For as a second line.
     */
    private static String headerValue(Object servletReq, String name) throws Exception {
        Object all = null;
        try {
            all = invoke(servletReq, "getHeaders", new Class<?>[]{ String.class }, new Object[]{ name });
        } catch (NoSuchMethodException notAServletRequest) {
            // a minimal stand-in without getHeaders()
        }
        if (!(all instanceof Enumeration<?>) || !((Enumeration<?>) all).hasMoreElements()) {
            return invokeString(servletReq, "getHeader", new Class<?>[]{ String.class }, new Object[]{ name });
        }
        // Cookie lines are joined the way the Cookie header separates cookies
        StringJoiner joined = new StringJoiner(name.equalsIgnoreCase("cookie") ? "; " : ", ");
        for (Enumeration<?> en = (Enumeration<?>) all; en.hasMoreElements(); ) joined.add(String.valueOf(en.nextElement()));
        return joined.toString();
    }

    private static Object invoke(Object target, String name) throws Exception {
        return invoke(target, name, new Class<?>[0], new Object[0]);
    }

    private static Object invoke(Object target, String name, Class<?>[] types, Object[] args) throws Exception {
        Method m = target.getClass().getMethod(name, types);
        return m.invoke(target, args);
    }

    private static String invokeString(Object target, String name) throws Exception {
        Object v = invoke(target, name);
        return v == null ? null : String.valueOf(v);
    }

    private static String invokeString(Object target, String name, Class<?>[] types, Object[] args) throws Exception {
        Object v = invoke(target, name, types, args);
        return v == null ? null : String.valueOf(v);
    }
}
