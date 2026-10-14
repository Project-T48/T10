package com.projectt48.T10.testing;

import jakarta.servlet.ReadListener;
import jakarta.servlet.ServletContext;
import jakarta.servlet.ServletInputStream;
import jakarta.servlet.ServletOutputStream;
import jakarta.servlet.ServletRegistration;
import jakarta.servlet.WriteListener;
import jakarta.servlet.http.HttpServletMapping;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import jakarta.servlet.http.HttpSession;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.OutputStreamWriter;
import java.io.PrintWriter;
import java.lang.reflect.InvocationHandler;
import java.lang.reflect.Method;
import java.lang.reflect.Proxy;
import java.net.URLDecoder;
import java.nio.charset.StandardCharsets;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.TreeMap;

/** Servlet request and response for filter tests, built on dynamic proxies. */
public final class FakeHttp {

    private static final Object NOT_HANDLED = new Object();

    private FakeHttp() {
        // utility class
    }

    /** Builds a request. */
    public static final class Request {

        private String httpMethod = "GET";
        private String requestUri = "/";
        private String pathInfo;
        private String queryString;
        private HttpSession session;
        private String servletName;
        private String servletClassName;
        private final Map<String, String> headers = new TreeMap<>(String.CASE_INSENSITIVE_ORDER);
        private final Map<String, Object> attributes = new HashMap<>();
        private int sessionIdChanges;
        private byte[] body = new byte[0];

        public Request method(String method) {
            this.httpMethod = method;
            return this;
        }

        public Request uri(String uri) {
            this.requestUri = uri;
            return this;
        }

        /** The path after the servlet's mapping, as the container reports it. */
        public Request pathInfo(String path) {
            this.pathInfo = path;
            return this;
        }

        public Request query(String query) {
            this.queryString = query;
            return this;
        }

        public Request session(HttpSession httpSession) {
            this.session = httpSession;
            return this;
        }

        /** The servlet the container dispatches this request to — what ServletTarget resolves. */
        public Request servlet(String name, Class<?> servletClass) {
            this.servletName = name;
            this.servletClassName = servletClass.getName();
            return this;
        }

        public Request header(String name, String value) {
            headers.put(name, value);
            return this;
        }

        /** The body the request carries, as UTF-8. */
        public Request body(String text) {
            this.body = text.getBytes(StandardCharsets.UTF_8);
            return this;
        }

        /** How many times changeSessionId() was called on the built request. */
        public int sessionIdChanges() {
            return sessionIdChanges;
        }

        /** The session this request holds now — the one it came with, or one created since; null if none. */
        public HttpSession currentSession() {
            return session;
        }

        public HttpServletRequest build() {
            return proxy(HttpServletRequest.class, (method, args) -> switch (method.getName()) {
                case "getMethod" -> httpMethod;
                case "getRequestURI" -> requestUri;
                case "getPathInfo" -> pathInfo;
                case "getQueryString" -> queryString;
                case "getParameter" -> parameter(queryString, (String) args[0]);
                case "getHeader" -> headers.get((String) args[0]);
                case "getRemoteAddr" -> "127.0.0.1";
                case "getScheme" -> "http";
                case "getServerName" -> "localhost";
                case "getServerPort" -> 8080;
                case "getContentLengthLong" -> (long) body.length;
                case "getContentLength" -> body.length;
                case "getInputStream" -> inputStream();
                case "getContextPath", "getServletPath" -> "";
                case "getSession" -> session(args);
                case "changeSessionId" -> {
                    sessionIdChanges++;
                    yield "changed-" + sessionIdChanges;
                }
                case "getAttribute" -> attributes.get((String) args[0]);
                case "setAttribute" -> {
                    attributes.put((String) args[0], args[1]);
                    yield null;
                }
                case "removeAttribute" -> {
                    attributes.remove((String) args[0]);
                    yield null;
                }
                case "getHttpServletMapping" -> servletName == null ? null : mapping();
                case "getServletContext" -> context();
                default -> NOT_HANDLED;
            });
        }

        private ServletInputStream inputStream() {
            ByteArrayInputStream in = new ByteArrayInputStream(body);
            return new ServletInputStream() {
                @Override
                public boolean isFinished() {
                    return in.available() == 0;
                }

                @Override
                public boolean isReady() {
                    return true;
                }

                @Override
                public void setReadListener(ReadListener listener) {
                    // synchronous fake
                }

                @Override
                public int read() {
                    return in.read();
                }
            };
        }

        private HttpSession session(Object[] args) {
            boolean create = args == null || args.length == 0 || Boolean.TRUE.equals(args[0]);
            if (session == null && create) {
                session = new FakeHttpSession();
            }
            return session;
        }

        private HttpServletMapping mapping() {
            return proxy(HttpServletMapping.class, (method, args) -> switch (method.getName()) {
                case "getServletName" -> servletName;
                case "getPattern" -> "/*";
                case "getMatchValue" -> "";
                default -> NOT_HANDLED;
            });
        }

        private ServletContext context() {
            return proxy(ServletContext.class, (method, args) -> switch (method.getName()) {
                case "getServletRegistration" ->
                        servletName != null && servletName.equals(args[0]) ? registration() : null;
                default -> NOT_HANDLED;
            });
        }

        private ServletRegistration registration() {
            return proxy(ServletRegistration.class, (method, args) -> switch (method.getName()) {
                case "getName" -> servletName;
                case "getClassName" -> servletClassName;
                default -> NOT_HANDLED;
            });
        }
    }

    /** Builds a servlet context: its context parameters and its registered servlets. */
    public static final class Context {

        private final Map<String, String> contextParams = new HashMap<>();
        private final Map<String, ServletRegistration> servlets = new LinkedHashMap<>();

        public Context contextParam(String name, String value) {
            contextParams.put(name, value);
            return this;
        }

        public Context servlet(String name, Class<?> servletClass, Map<String, String> initParams) {
            servlets.put(name, proxy(ServletRegistration.class, (method, args) -> switch (method.getName()) {
                case "getName" -> name;
                case "getClassName" -> servletClass.getName();
                case "getInitParameter" -> initParams.get((String) args[0]);
                case "getInitParameters" -> initParams;
                default -> NOT_HANDLED;
            }));
            return this;
        }

        public ServletContext build() {
            return proxy(ServletContext.class, (method, args) -> switch (method.getName()) {
                case "getInitParameter" -> contextParams.get((String) args[0]);
                case "getServletRegistrations" -> servlets;
                case "getServletRegistration" -> servlets.get((String) args[0]);
                default -> NOT_HANDLED;
            });
        }
    }

    /** Records what a filter writes. */
    public static final class Response {

        private int status = HttpServletResponse.SC_OK;
        private String contentType;
        private final Map<String, String> headers = new TreeMap<>(String.CASE_INSENSITIVE_ORDER);
        private final ByteArrayOutputStream body = new ByteArrayOutputStream();
        private PrintWriter writer;
        private boolean rewritesUrls;
        private boolean committed;

        /**
         * Rewrites URLs the way a container does for a browser that sent no session cookie: the
         * session id goes into the path.
         */
        public Response rewritesUrls() {
            rewritesUrls = true;
            return this;
        }

        public HttpServletResponse build() {
            return proxy(HttpServletResponse.class, (method, args) -> switch (method.getName()) {
                case "setStatus", "sendError" -> {
                    status = (Integer) args[0];
                    yield null;
                }
                case "sendRedirect" -> {
                    status = HttpServletResponse.SC_FOUND;
                    headers.put("Location", (String) args[0]);
                    yield null;
                }
                case "encodeRedirectURL", "encodeURL" -> rewritesUrls ? args[0] + ";jsessionid=fake" : args[0];
                case "getStatus" -> status;
                case "setContentType" -> {
                    contentType = (String) args[0];
                    yield null;
                }
                case "getContentType" -> contentType;
                case "setHeader", "addHeader" -> {
                    headers.put((String) args[0], (String) args[1]);
                    yield null;
                }
                case "getHeader" -> headers.get((String) args[0]);
                case "getOutputStream" -> outputStream();
                case "getWriter" -> writer();
                case "flushBuffer" -> {
                    committed = true;
                    yield null;
                }
                case "isCommitted" -> committed;
                default -> NOT_HANDLED;
            });
        }

        public int status() {
            return status;
        }

        /** Whether the response was flushed to the client. */
        public boolean committed() {
            return committed;
        }

        public String contentType() {
            return contentType;
        }

        public String header(String name) {
            return headers.get(name);
        }

        public String body() {
            if (writer != null) {
                writer.flush();
            }
            return body.toString(StandardCharsets.UTF_8);
        }

        private ServletOutputStream outputStream() {
            return new ServletOutputStream() {
                @Override
                public boolean isReady() {
                    return true;
                }

                @Override
                public void setWriteListener(WriteListener listener) {
                    // synchronous fake
                }

                @Override
                public void write(int b) {
                    body.write(b);
                }
            };
        }

        private PrintWriter writer() {
            if (writer == null) {
                writer = new PrintWriter(new OutputStreamWriter(body, StandardCharsets.UTF_8), true);
            }
            return writer;
        }
    }

    @FunctionalInterface
    private interface Answer {
        Object answer(Method method, Object[] args);
    }

    private static <T> T proxy(Class<T> type, Answer answer) {
        InvocationHandler handler = (proxy, method, args) -> {
            if (method.getParameterCount() == 0 && method.getName().equals("toString")) {
                return "Fake" + type.getSimpleName();
            }
            if (method.getParameterCount() == 0 && method.getName().equals("hashCode")) {
                return System.identityHashCode(proxy);
            }
            if (method.getParameterCount() == 1 && method.getName().equals("equals")) {
                return proxy == args[0];
            }
            Object result = answer.answer(method, args);
            return result == NOT_HANDLED ? neutral(method.getReturnType()) : result;
        };
        return type.cast(Proxy.newProxyInstance(FakeHttp.class.getClassLoader(), new Class<?>[]{type}, handler));
    }

    private static String parameter(String query, String name) {
        if (query == null) {
            return null;
        }
        for (String pair : query.split("&")) {
            int separator = pair.indexOf('=');
            String key = URLDecoder.decode(separator < 0 ? pair : pair.substring(0, separator), StandardCharsets.UTF_8);
            if (key.equals(name)) {
                return separator < 0 ? "" : URLDecoder.decode(pair.substring(separator + 1), StandardCharsets.UTF_8);
            }
        }
        return null;
    }

    private static Object neutral(Class<?> type) {
        if (!type.isPrimitive() || type == void.class) {
            return null;
        }
        if (type == boolean.class) {
            return false;
        }
        if (type == char.class) {
            return '\0';
        }
        if (type == byte.class) {
            return (byte) 0;
        }
        if (type == short.class) {
            return (short) 0;
        }
        if (type == int.class) {
            return 0;
        }
        if (type == long.class) {
            return 0L;
        }
        if (type == float.class) {
            return 0f;
        }
        return 0d;
    }
}
