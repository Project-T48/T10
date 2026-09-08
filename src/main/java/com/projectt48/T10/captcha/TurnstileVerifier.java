package com.projectt48.T10.captcha;

import com.google.gson.Gson;
import com.google.gson.JsonObject;
import com.projectt48.T10.interfaces.CaptchaVerifier;
import com.projectt48.logFacility.LogAPI;

import java.io.IOException;
import java.net.URI;
import java.net.URLEncoder;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.time.Duration;

/**
 * Cloudflare Turnstile server-side verification — POSTs the client-solved token to Cloudflare's
 * siteverify endpoint. See https://developers.cloudflare.com/turnstile/get-started/server-side-validation/
 */
public final class TurnstileVerifier implements CaptchaVerifier {

    private static final String SITEVERIFY_URL = "https://challenges.cloudflare.com/turnstile/v0/siteverify";

    private static final HttpClient HTTP_CLIENT = HttpClient.newBuilder()
            .connectTimeout(Duration.ofSeconds(10))
            .build();
    private static final Gson GSON = new Gson();

    private final String secretKey;

    public TurnstileVerifier(String secretKey) {
        this.secretKey = secretKey;
    }

    @Override
    public boolean verify(String captchaToken, String clientIp) {
        if (secretKey == null || secretKey.isBlank() || captchaToken == null || captchaToken.isBlank()) {
            return false;
        }

        StringBuilder form = new StringBuilder()
                .append("secret=").append(urlEncode(secretKey))
                .append("&response=").append(urlEncode(captchaToken));
        if (clientIp != null && !clientIp.isBlank()) {
            form.append("&remoteip=").append(urlEncode(clientIp));
        }

        HttpRequest request = HttpRequest.newBuilder()
                .uri(URI.create(SITEVERIFY_URL))
                .timeout(Duration.ofSeconds(10))
                .header("Content-Type", "application/x-www-form-urlencoded")
                .header("Accept", "application/json")
                .POST(HttpRequest.BodyPublishers.ofString(form.toString(), StandardCharsets.UTF_8))
                .build();

        try {
            HttpResponse<String> response = HTTP_CLIENT.send(request, HttpResponse.BodyHandlers.ofString());
            if (response.statusCode() != 200) {
                LogAPI.warn("TurnstileVerifier", "[T10] Turnstile siteverify a répondu HTTP " + response.statusCode());
                return false;
            }
            JsonObject json = GSON.fromJson(response.body(), JsonObject.class);
            return json != null && json.has("success") && json.get("success").getAsBoolean();
        } catch (IOException e) {
            LogAPI.warn("TurnstileVerifier", "[T10] Échec réseau lors de la vérification Turnstile : " + e);
            return false;
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            return false;
        } catch (RuntimeException e) {
            LogAPI.warn("TurnstileVerifier", "[T10] Réponse Turnstile illisible : " + e);
            return false;
        }
    }

    private static String urlEncode(String value) {
        return URLEncoder.encode(value, StandardCharsets.UTF_8);
    }
}
