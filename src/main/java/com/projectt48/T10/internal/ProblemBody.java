package com.projectt48.T10.internal;

import com.google.gson.Gson;
import com.google.gson.GsonBuilder;
import com.google.gson.JsonObject;
import com.projectt48.T10.enums.I18nName;
import com.projectt48.T10.functions.I18n;
import com.projectt48.T10.security.CurrentHttpRequest;
import com.projectt48.logFacility.LogAPI;
import jakarta.annotation.Nullable;
import jakarta.servlet.http.HttpServletResponse;

import java.io.IOException;
import java.util.List;
import java.util.Locale;

/**
 * How T10 refuses a call made by a program, whichever part of it answers — the guarded servlets of the
 * application or T10-rest: RFC 9457 (application/problem+json), a stable {@code type} and {@code code} for
 * the program, a {@code title} in the caller's language (Accept-Language) for the person.
 */
public final class ProblemBody {

    public static final String CONTENT_TYPE = "application/problem+json";

    /** Never read as HTML: apostrophes, "=" and "<" written as they are, not as escapes. */
    private static final Gson GSON = new GsonBuilder().disableHtmlEscaping().create();

    private ProblemBody() {
        // utility class
    }

    /** The stable identifier of a refusal: {@code urn:t10:problem:invalid-credentials}. */
    public static String type(String code) {
        return "urn:t10:problem:" + code.toLowerCase(Locale.ROOT).replace('_', '-');
    }

    /** The refusal, its title that of {@code titleKey} formatted with {@code args}. */
    public static JsonObject of(int status, String code, String titleKey, Object... args) {
        JsonObject body = new JsonObject();
        body.addProperty("type", type(code));
        body.addProperty("title", title(code, titleKey, args));
        body.addProperty("status", status);
        body.addProperty("code", code);
        return body;
    }

    /** Answers with this refusal, at the status it names. */
    public static void write(HttpServletResponse response, JsonObject body) throws IOException {
        response.setStatus(body.get("status").getAsInt());
        response.setContentType(CONTENT_TYPE);
        response.setCharacterEncoding("UTF-8");
        response.getWriter().write(GSON.toJson(body));
    }

    /** The title in the caller's language, T10's default language when it named none T10 has. */
    private static String title(String code, String titleKey, Object... args) {
        try {
            String text = I18n.getInstance().get(I18nName.account.getValue(), titleKey, callerLocale());
            // Replaced, not MessageFormat: the bundles write their apostrophes as they are.
            for (int i = 0; i < args.length; i++) {
                text = text.replace("{" + i + "}", String.valueOf(args[i]));
            }
            return text;
        } catch (RuntimeException failure) {
            // A refusal must not fail on its wording: T10 may not even be up (STARTING).
            LogAPI.warnFor("T10", "ProblemBody", "[T10] Title of refusal " + code + " unavailable: " + failure.getMessage());
            return code;
        }
    }

    /** The first language of the call's Accept-Language, or null for T10's default. */
    public static @Nullable Locale callerLocale() {
        String header = CurrentHttpRequest.header("Accept-Language");
        if (header == null || header.isBlank()) {
            return null;
        }
        try {
            List<Locale.LanguageRange> ranges = Locale.LanguageRange.parse(header);
            return ranges.isEmpty() ? null : Locale.forLanguageTag(ranges.getFirst().getRange());
        } catch (IllegalArgumentException malformed) {
            return null;
        }
    }
}
