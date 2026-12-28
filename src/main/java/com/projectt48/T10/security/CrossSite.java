package com.projectt48.T10.security;

import jakarta.servlet.http.HttpServletRequest;

import java.net.URI;
import java.util.Locale;
import java.util.Set;

/**
 * Whether a request was made by a page of another site: a form there, or a script, that the visitor's
 * browser sends with the session it holds here. The browser says so itself (Sec-Fetch-Site); an older one
 * only gives the page's origin.
 */
final class CrossSite {

    private static final Set<String> READINGS = Set.of("GET", "HEAD", "OPTIONS", "TRACE");

    private CrossSite() {
        // utility class
    }

    /**
     * Only for what a browser sends by itself — its session: a request that carries an Authorization was
     * written by somebody who holds what is in it. Neither header: not a browser, and no visitor to abuse.
     */
    static boolean isSuspect(HttpServletRequest request) {
        if (READINGS.contains(request.getMethod()) || request.getHeader("Authorization") != null) {
            return false;
        }
        String site = request.getHeader("Sec-Fetch-Site");
        if (site != null) {
            return site.equalsIgnoreCase("cross-site");
        }
        String origin = request.getHeader("Origin");
        if (origin == null) {
            return false;
        }
        String from = host(origin);
        return !from.equals(host("http://" + request.getHeader("X-Forwarded-Host")))
                && !from.equals(host("http://" + request.getHeader("Host")));
    }

    /** The host alone: behind a proxy, the scheme and the port are not the visitor's. */
    private static String host(String url) {
        try {
            String host = URI.create(url.trim()).getHost();
            return host == null ? "" : host.toLowerCase(Locale.ROOT);
        } catch (IllegalArgumentException unreadable) {
            return "";
        }
    }
}
