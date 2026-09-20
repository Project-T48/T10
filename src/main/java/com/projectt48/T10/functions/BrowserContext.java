package com.projectt48.T10.functions;

import java.util.Locale;

/**
 * What the browser declared when a request was filed, in one short readable line — "Firefox ·
 * Windows · fr-FR".
 * <p>
 * Read from the headers the request already carries: no address is looked at, nothing is resolved
 * anywhere, nothing is stored beyond this line. It exists for one purpose: letting the owner of an
 * address recognise their own registration, or fail to.
 * <p>
 * <b>No words in it, in any language.</b> Names and a separator, nothing to translate: the line is
 * written into the database once, at the registration, and read later by somebody whose language
 * nobody knew then — possibly not the language of whoever filed it. A sentence here would be
 * stored in one language for good, which is exactly what the bundles exist to avoid.
 * <p>
 * <b>An indication, never a proof.</b> Every field here is declared by the machine that filed the
 * request and can be set to anything. Nothing in T10 decides anything on it — it is shown to a
 * person, who decides.
 */
public final class BrowserContext {

    /** Longer than any honest line, and the column's size (see the migration). */
    private static final int MAX_LENGTH = 255;

    /** Between the parts, and the only thing between them — see the class javadoc. */
    private static final String SEPARATOR = " · ";

    private BrowserContext() {
        // utility class, no instances
    }

    /**
     * The line for the HTTP request being served, or {@code null} outside one (a registration made
     * by code, a test) — a request filed without a browser has no browser to describe.
     */
    public static String current() {
        return describe(RequestOrigin.currentHeader("User-Agent"), RequestOrigin.currentHeader("Accept-Language"));
    }

    /** Builds the line from the two headers — visible for the tests. */
    static String describe(String userAgent, String acceptLanguage) {
        String browser = browserOf(userAgent);
        String system = systemOf(userAgent);
        String language = firstLanguage(acceptLanguage);

        StringBuilder line = new StringBuilder();
        if (browser != null) {
            line.append(browser);
        }
        if (system != null) {
            line.append(line.isEmpty() ? "" : SEPARATOR).append(system);
        }
        if (language != null) {
            line.append(line.isEmpty() ? "" : SEPARATOR).append(language);
        }
        if (line.isEmpty()) {
            return null;
        }
        return line.length() > MAX_LENGTH ? line.substring(0, MAX_LENGTH) : line.toString();
    }

    /**
     * The browser family, and only the family. The full User-Agent is a fingerprint and reads as
     * noise; what helps somebody recognise their own machine is "Firefox", not the build number.
     * <p>
     * Order matters: every browser's User-Agent claims to be several others (Edge says Chrome, which
     * says Safari), so the most specific name is looked for first.
     */
    private static String browserOf(String userAgent) {
        if (userAgent == null || userAgent.isBlank()) {
            return null;
        }
        String value = userAgent.toLowerCase(Locale.ROOT);
        if (value.contains("edg/") || value.contains("edga/") || value.contains("edgios/")) return "Edge";
        if (value.contains("opr/") || value.contains("opera")) return "Opera";
        if (value.contains("firefox/") || value.contains("fxios/")) return "Firefox";
        if (value.contains("chrome/") || value.contains("crios/")) return "Chrome";
        if (value.contains("safari/")) return "Safari";
        return null;
    }

    private static String systemOf(String userAgent) {
        if (userAgent == null || userAgent.isBlank()) {
            return null;
        }
        String value = userAgent.toLowerCase(Locale.ROOT);
        // Android before Linux: an Android User-Agent says "Linux" too, and "Android" is the useful
        // half of it.
        if (value.contains("android")) return "Android";
        if (value.contains("iphone") || value.contains("ipad") || value.contains("ipod")) return "iOS";
        if (value.contains("windows")) return "Windows";
        if (value.contains("mac os") || value.contains("macintosh")) return "macOS";
        if (value.contains("linux") || value.contains("x11")) return "Linux";
        return null;
    }

    /**
     * The first language of Accept-Language, without its quality factor — "fr-FR,fr;q=0.9,en;q=0.8"
     * gives "fr-FR". Anything that does not look like a language tag is dropped rather than shown:
     * the header is declared by the client, so it is whatever the client wants.
     */
    private static String firstLanguage(String acceptLanguage) {
        if (acceptLanguage == null || acceptLanguage.isBlank()) {
            return null;
        }
        String first = acceptLanguage.split(",")[0].split(";")[0].trim();
        if (first.isEmpty() || first.length() > 35 || !first.matches("[A-Za-z]{1,8}(-[A-Za-z0-9]{1,8})*")) {
            return null;
        }
        return first;
    }
}
