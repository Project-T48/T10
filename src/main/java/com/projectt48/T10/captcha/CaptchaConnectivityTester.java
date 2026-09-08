package com.projectt48.T10.captcha;

import com.google.gson.Gson;
import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;

import java.io.IOException;
import java.net.URI;
import java.net.URLEncoder;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.time.Duration;

/**
 * Verifies a Turnstile secretKey is actually recognized by Cloudflare BEFORE an admin saves it
 * (see CaptchaConfig's form) — until this existed, nothing checked that a captchaSecretKey
 * saved via the admin panel was functional; a typo or a key copy-pasted from the wrong Cloudflare
 * site would silently make every login/registration on that realm fail its captcha check, with
 * no early warning.
 * <p>
 * Can't fully validate end-to-end without a real solved widget token (that requires a browser),
 * but Cloudflare's siteverify endpoint distinguishes "the secret itself is wrong"
 * (error-codes: invalid-input-secret/missing-input-secret) from "the response token is wrong"
 * (missing-input-response/invalid-input-response) — sending a deliberately bogus but NON-EMPTY
 * response lets this class ask Cloudflare "is this secret key valid for some site?" without
 * needing a real solve. An EMPTY response doesn't work for this: Cloudflare reports
 * missing-input-response first and never even evaluates the secret (confirmed against the real
 * API). It does NOT confirm the secretKey/siteKey PAIR match the same Cloudflare site — only a
 * real widget solve (browser) can do that.
 * <p>
 * Altcha has no equivalent gap: T10 itself issues and verifies its challenges (see
 * AltchaVerifier), there's no external service whose config could silently be wrong.
 */
public final class CaptchaConnectivityTester {

    private static final String SITEVERIFY_URL = "https://challenges.cloudflare.com/turnstile/v0/siteverify";
    private static final int TIMEOUT_SECONDS = 10;

    private static final HttpClient HTTP_CLIENT = HttpClient.newBuilder()
            .connectTimeout(Duration.ofSeconds(TIMEOUT_SECONDS))
            .build();
    private static final Gson GSON = new Gson();

    private CaptchaConnectivityTester() {
        // utility class
    }

    public record Result(boolean success, String message) {
    }

    /**
     * Never throws — network/parsing failures are reported in the returned Result instead.
     */
    public static Result testTurnstile(String secretKey) {
        if (secretKey == null || secretKey.isBlank()) {
            return new Result(false, "Secret key is required.");
        }

        // Deliberately bogus but NON-EMPTY response: an empty one makes Cloudflare report
        // missing-input-response and skip evaluating the secret entirely (see class javadoc) —
        // any non-empty placeholder is enough to make it actually check the secret key.
        String form = "secret=" + urlEncode(secretKey) + "&response=" + urlEncode("t10-connectivity-check");
        HttpRequest request = HttpRequest.newBuilder()
                .uri(URI.create(SITEVERIFY_URL))
                .timeout(Duration.ofSeconds(TIMEOUT_SECONDS))
                .header("Content-Type", "application/x-www-form-urlencoded")
                .header("Accept", "application/json")
                .POST(HttpRequest.BodyPublishers.ofString(form, StandardCharsets.UTF_8))
                .build();

        try {
            HttpResponse<String> response = HTTP_CLIENT.send(request, HttpResponse.BodyHandlers.ofString());
            // Cloudflare returns a structured error-codes body on both 200 (success:false) and
            // 400 (e.g. a rejected secret) — parse regardless of status code rather than only
            // trusting 200, or a bad-secret case would be misreported as a generic HTTP error.
            JsonObject json = GSON.fromJson(response.body(), JsonObject.class);
            if (json == null) {
                return new Result(false, "Unreadable response from Cloudflare (HTTP " + response.statusCode() + ").");
            }

            JsonArray errorCodes = json.has("error-codes") ? json.getAsJsonArray("error-codes") : new JsonArray();
            for (JsonElement code : errorCodes) {
                String errorCode = code.getAsString();
                if ("invalid-input-secret".equals(errorCode) || "missing-input-secret".equals(errorCode)) {
                    return new Result(false, "Cloudflare rejected this secret key (" + errorCode + ") — check it was copied from the right Turnstile site.");
                }
            }

            // Any other error (missing-input-response, invalid-input-response, ...) is expected
            // — we never sent a real token — and means the secret key itself was accepted.
            return new Result(true, "Cloudflare recognizes this secret key.");

        } catch (IOException e) {
            return new Result(false, "Connection to Cloudflare failed: " + e.getMessage());
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            return new Result(false, "Verification interrupted.");
        } catch (RuntimeException e) {
            return new Result(false, "Unreadable response from Cloudflare: " + e.getMessage());
        }
    }

    private static String urlEncode(String value) {
        return URLEncoder.encode(value, StandardCharsets.UTF_8);
    }
}
