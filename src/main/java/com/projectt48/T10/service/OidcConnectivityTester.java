package com.projectt48.T10.service;

import com.google.gson.Gson;
import com.google.gson.JsonObject;
import com.projectt48.T10.enums.CredentialCheck;
import com.projectt48.T10.records.OidcProviderConfig;

import com.projectt48.logFacility.LogAPI;
import java.io.IOException;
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

    /**
     * @param config an already-discovered config (see OidcService#discoverProvider)
     */
    public static CredentialCheck testClientCredentials(OidcProviderConfig config) {
        if (config.clientId() == null || config.clientId().isBlank()) {
            return CredentialCheck.MISSING;
        }

        String form = "grant_type=authorization_code"
                + "&code=" + urlEncode("t10-connectivity-check")
                + "&redirect_uri=" + urlEncode("https://t10-connectivity-check.invalid/oidc-callback");
        // The secret sent as the real exchange sends it: a provider taking it only in a header would
        // otherwise answer invalid_client, and the admin be told a right secret is wrong.
        HttpRequest request = OidcService.tokenRequest(config, form, Duration.ofSeconds(TIMEOUT_SECONDS));

        try {
            HttpResponse<String> response = HTTP_CLIENT.send(request, HttpResponse.BodyHandlers.ofString());
            JsonObject json = GSON.fromJson(response.body(), JsonObject.class);
            String error = (json != null && json.has("error")) ? json.get("error").getAsString() : null;

            if ("invalid_client".equals(error)) {
                return CredentialCheck.REFUSED;
            }
            if (error == null && response.statusCode() / 100 == 2) {
                // A real authorization_code grant would never succeed with a made-up code
                return CredentialCheck.ACCEPTED;
            }
            // Any other error (invalid_grant, unauthorized_client, unsupported_grant_type...)
            return CredentialCheck.ACCEPTED;

        } catch (IOException e) {
            LogAPI.warnFor("T10", "OidcConnectivityTester", "[T10] Token endpoint unreachable: " + e.getMessage());
            return CredentialCheck.UNREACHABLE;
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            return CredentialCheck.UNREACHABLE;
        } catch (RuntimeException e) {
            LogAPI.warnFor("T10", "OidcConnectivityTester", "[T10] Unreadable answer of the token endpoint: " + e.getMessage());
            return CredentialCheck.UNREADABLE;
        }
    }

    private static String urlEncode(String value) {
        return URLEncoder.encode(value, StandardCharsets.UTF_8);
    }
}
