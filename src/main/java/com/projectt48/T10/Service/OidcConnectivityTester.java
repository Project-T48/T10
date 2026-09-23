package com.projectt48.T10.Service;

import com.google.gson.Gson;
import com.google.gson.JsonObject;
import com.projectt48.T10.records.OidcProviderConfig;

import java.io.IOException;
import java.net.URI;
import java.net.URLEncoder;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.time.Duration;

/**
 * Verifies an OIDC provider's clientId/clientSecret are actually recognized by the provider BEFORE
 * an admin saves them (see OidcConnector's form) — discovery alone (already run as part of
 * "Connect", see OidcService#discoverProvider) only validates the issuer URL and endpoints; it says
 * nothing about whether the client credentials are correct.
 */
public final class OidcConnectivityTester {

    private static final int TIMEOUT_SECONDS = 10;
    private static final HttpClient HTTP_CLIENT = HttpClient.newBuilder()
            .connectTimeout(Duration.ofSeconds(TIMEOUT_SECONDS))
            .build();
    private static final Gson GSON = new Gson();

    private OidcConnectivityTester() {
        // utility class
    }

    public record Result(boolean success, String message) {
    }

    /**
     * @param config an already-discovered config (see OidcService#discoverProvider)
     */
    public static Result testClientCredentials(OidcProviderConfig config) {
        if (config.clientId() == null || config.clientId().isBlank()) {
            return new Result(false, "Client ID is required.");
        }

        String form = "grant_type=authorization_code"
                + "&code=" + urlEncode("t10-connectivity-check")
                + "&redirect_uri=" + urlEncode("https://t10-connectivity-check.invalid/oidc-callback")
                + "&client_id=" + urlEncode(config.clientId())
                + "&client_secret=" + urlEncode(config.clientSecret() != null ? config.clientSecret() : "");

        HttpRequest request = HttpRequest.newBuilder()
                .uri(URI.create(config.tokenEndpoint()))
                .timeout(Duration.ofSeconds(TIMEOUT_SECONDS))
                .header("Content-Type", "application/x-www-form-urlencoded")
                .header("Accept", "application/json")
                .POST(HttpRequest.BodyPublishers.ofString(form, StandardCharsets.UTF_8))
                .build();

        try {
            HttpResponse<String> response = HTTP_CLIENT.send(request, HttpResponse.BodyHandlers.ofString());
            JsonObject json = GSON.fromJson(response.body(), JsonObject.class);
            String error = (json != null && json.has("error")) ? json.get("error").getAsString() : null;

            if ("invalid_client".equals(error)) {
                return new Result(false, "Provider rejected these credentials (invalid_client) — check the client ID and secret were copied correctly.");
            }
            if (error == null && response.statusCode() / 100 == 2) {
                // A real authorization_code grant would never succeed with a made-up code
                return new Result(true, "Provider responded without rejecting the client credentials.");
            }
            // Any other error (invalid_grant, unauthorized_client, unsupported_grant_type...)
            return new Result(true, "Provider recognizes this client ID and secret.");

        } catch (IOException e) {
            return new Result(false, "Connection to the token endpoint failed: " + e.getMessage());
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            return new Result(false, "Verification interrupted.");
        } catch (RuntimeException e) {
            return new Result(false, "Unreadable response from the provider: " + e.getMessage());
        }
    }

    private static String urlEncode(String value) {
        return URLEncoder.encode(value, StandardCharsets.UTF_8);
    }
}
