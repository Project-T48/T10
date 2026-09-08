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
 * Verifies an OIDC provider's clientId/clientSecret are actually recognized by the provider
 * BEFORE an admin saves them (see OidcConnector's form) — discovery alone (already run as part
 * of "Connect", see OidcService#discoverProvider) only validates the issuer URL and endpoints;
 * it says nothing about whether the client credentials are correct. A typo'd clientSecret would
 * previously only surface the first time a real user tried to log in.
 * <p>
 * Can't do a full end-to-end check without a real solved authorization (that requires a browser
 * redirect round-trip), but RFC 6749 §5.2 gives token endpoints a specific error for bad client
 * authentication: POSTing a deliberately bogus authorization code with the real client_id/
 * client_secret lets the provider's own client-auth check run BEFORE it even looks at the code.
 * "invalid_client" means the credentials themselves are wrong; any other error (invalid_grant,
 * expected here since the code is fake) means the provider recognized the client. Verified
 * against a real IdP (demo.duendesoftware.com) before relying on this distinction.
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
     * @param config an already-discovered config (see OidcService#discoverProvider) — this only
     *               probes the client credentials against its tokenEndpoint, discovery itself
     *               already validated the issuer.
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
                // A real authorization_code grant would never succeed with a made-up code —
                // an unexpected 2xx here means something else is off (provider not enforcing
                // client auth as expected), but it's not evidence the credentials are WRONG.
                return new Result(true, "Provider responded without rejecting the client credentials.");
            }
            // Any other error (invalid_grant, unauthorized_client, unsupported_grant_type...) —
            // the client itself was recognized, only the fake code/grant was rejected, as expected.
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
