package com.projectt48.T10.captcha;

import com.google.gson.Gson;
import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;

import java.io.IOException;
import java.net.http.HttpResponse;

/**
 * Verifies a Turnstile secretKey is actually recognized by Cloudflare BEFORE an admin saves it (see
 * CaptchaConfig's form) — until this existed, nothing checked that a captchaSecretKey saved via the
 * admin panel was functional; a typo or a key copy-pasted from the wrong Cloudflare site would
 * silently make every login/registration on that realm fail its captcha check, with no early
 * warning.
 */
public final class CaptchaConnectivityTester {

    private static final Gson GSON = new Gson();

    private CaptchaConnectivityTester() {
        // utility class
    }

    public record Result(boolean success, String message) {
    }

    /** Never throws — network/parsing failures are reported in the returned Result instead. */
    public static Result testTurnstile(String secretKey) {
        if (secretKey == null || secretKey.isBlank()) {
            return new Result(false, "Secret key is required.");
        }

        // Deliberately bogus but NON-EMPTY response: an empty one makes Cloudflare report
        // missing-input-response and skip evaluating the secret entirely (see class javadoc)
        try {
            HttpResponse<String> response = TurnstileVerifier.siteverify(secretKey, "t10-connectivity-check", null);
            // Cloudflare returns a structured error-codes body on both 200 (success:false) and 400
            // (e.g. a rejected secret)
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
}
