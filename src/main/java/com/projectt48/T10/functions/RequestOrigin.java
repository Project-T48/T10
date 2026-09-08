package com.projectt48.T10.functions;

import com.vaadin.flow.server.VaadinRequest;
import com.vaadin.flow.server.VaadinResponse;
import com.vaadin.flow.server.VaadinService;
import com.vaadin.flow.server.VaadinServletRequest;
import com.vaadin.flow.server.VaadinServletResponse;

/**
 * Derives the HTTP origin actually seen by the browser for the current request — needed for
 * WebAuthn (origin/rpId) and OIDC (redirect_uri), which both require an EXACT match to what the
 * browser sees (scheme, host, port), never guessed or hardcoded on the T10 side (reverse proxy,
 * per-host custom domain...). Usable only within an HTTP request context (Vaadin processing
 * thread) — returns null outside that context rather than throwing, leaving the fallback
 * decision to the caller.
 */
public final class RequestOrigin {

    private RequestOrigin() {
        // utility class
    }

    /**
     * scheme://host[:port] of the current request (no path) — for WebAuthn "origin".
     */
    public static String currentOrigin() {
        VaadinServletRequest req = currentServletRequest();
        if (req == null) {
            return null;
        }
        String scheme = req.getScheme();
        int port = req.getServerPort();
        boolean defaultPort = ("https".equals(scheme) && port == 443) || ("http".equals(scheme) && port == 80);
        return scheme + "://" + req.getServerName() + (defaultPort ? "" : ":" + port);
    }

    /**
     * Host name only (no scheme/port) — for WebAuthn "rpId" (must be the exact domain or a
     * parent domain of what the browser sees, never a full URL).
     */
    public static String currentHost() {
        VaadinServletRequest req = currentServletRequest();
        return req != null ? req.getServerName() : null;
    }

    /**
     * Visitor's IP as seen by the servlet container (no X-Forwarded-For handling — behind a
     * reverse proxy this is the proxy's address unless the container itself is configured to
     * trust and rewrite it) — for CaptchaVerifier#verify's clientIp. Null outside a request
     * context, same as the rest of this class.
     */
    public static String currentClientIp() {
        VaadinServletRequest req = currentServletRequest();
        return req != null ? req.getRemoteAddr() : null;
    }

    /**
     * Value of the named HTTP request header for the current request, or null outside a request
     * context or if absent. Used for the device-recognition token (see DeviceTokenService), but
     * usable for any header.
     */
    public static String currentHeader(String name) {
        VaadinServletRequest req = currentServletRequest();
        return req != null ? req.getHeader(name) : null;
    }

    /**
     * Sets a response header on the current request's HTTP response (e.g. handing a freshly
     * rotated device token back to the caller). No-op outside a request context.
     */
    public static void setResponseHeader(String name, String value) {
        VaadinResponse res = VaadinService.getCurrentResponse();
        if (res instanceof VaadinServletResponse servletResponse) {
            servletResponse.setHeader(name, value);
        }
    }

    /**
     * Absolute URL to this path on the current host (e.g. for an OIDC redirect_uri). path must
     * start with "/".
     */
    public static String absoluteUrl(String path) {
        VaadinServletRequest req = currentServletRequest();
        String origin = currentOrigin();
        if (origin == null || req == null) {
            return path;
        }
        String contextPath = req.getContextPath() != null ? req.getContextPath() : "";
        return origin + contextPath + (path.startsWith("/") ? path : "/" + path);
    }

    private static VaadinServletRequest currentServletRequest() {
        VaadinRequest req = VaadinService.getCurrentRequest();
        return (req instanceof VaadinServletRequest servletRequest) ? servletRequest : null;
    }
}
