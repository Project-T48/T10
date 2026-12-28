package com.projectt48.T10.records;

import com.projectt48.T10.enums.OidcPrompt;
import jakarta.annotation.Nullable;

import java.util.List;

/**
 * An OIDC provider as it is asked for (api.Oidc#registerOidcProvider): its address and what it gave
 * T10 — its discovery document says the rest. Starts from {@link #of}, the strictest, and says what
 * differs:
 *
 * <pre>{@code
 * Oidc.registerOidcProvider(realmId, OidcProviderRequest.of("google", "https://accounts.google.com", id, secret)
 *         .withDisplayName("Google"));
 * }</pre>
 *
 * @param providerId names it on this realm, and in its callback address
 * @param displayName its name on the sign-in button — providerId when none
 * @param issuerUrl its address, https but for localhost and a raw IP address
 * @param clientSecret left empty, the one kept for this provider at this address
 * @param scopes what is asked of it — openid, email and profile when none
 * @param requireEmailVerified whether it must say it verified the address
 * @param prompt what it does at each sign-in
 * @param logoutAtProvider whether signing out of T10 also ends its own session — only once T10's login
 * address is declared there as an address to come back to after sign-out
 */
public record OidcProviderRequest(String providerId, @Nullable String displayName, String issuerUrl,
                                  String clientId, @Nullable String clientSecret, @Nullable List<String> scopes,
                                  boolean requireEmailVerified, OidcPrompt prompt, boolean logoutAtProvider) {

    public OidcProviderRequest {
        scopes = scopes == null ? null : List.copyOf(scopes);
        prompt = prompt == null ? OidcPrompt.DEFAULT : prompt;
    }

    /** The strictest: a verified address required, the usual scopes, its own session deciding. */
    public static OidcProviderRequest of(String providerId, String issuerUrl, String clientId,
                                         @Nullable String clientSecret) {
        return new OidcProviderRequest(providerId, null, issuerUrl, clientId, clientSecret, null, true,
                OidcPrompt.DEFAULT, false);
    }

    public OidcProviderRequest withDisplayName(@Nullable String displayName) {
        return new OidcProviderRequest(providerId, displayName, issuerUrl, clientId, clientSecret, scopes,
                requireEmailVerified, prompt, logoutAtProvider);
    }

    public OidcProviderRequest withClientSecret(@Nullable String clientSecret) {
        return new OidcProviderRequest(providerId, displayName, issuerUrl, clientId, clientSecret, scopes,
                requireEmailVerified, prompt, logoutAtProvider);
    }

    public OidcProviderRequest withScopes(@Nullable List<String> scopes) {
        return new OidcProviderRequest(providerId, displayName, issuerUrl, clientId, clientSecret, scopes,
                requireEmailVerified, prompt, logoutAtProvider);
    }

    public OidcProviderRequest withRequireEmailVerified(boolean requireEmailVerified) {
        return new OidcProviderRequest(providerId, displayName, issuerUrl, clientId, clientSecret, scopes,
                requireEmailVerified, prompt, logoutAtProvider);
    }

    public OidcProviderRequest withPrompt(OidcPrompt prompt) {
        return new OidcProviderRequest(providerId, displayName, issuerUrl, clientId, clientSecret, scopes,
                requireEmailVerified, prompt, logoutAtProvider);
    }

    public OidcProviderRequest withLogoutAtProvider(boolean logoutAtProvider) {
        return new OidcProviderRequest(providerId, displayName, issuerUrl, clientId, clientSecret, scopes,
                requireEmailVerified, prompt, logoutAtProvider);
    }

    /** Without its secret: what is logged is read by others. */
    @Override
    public String toString() {
        return "OidcProviderRequest[providerId=" + providerId + ", displayName=" + displayName + ", issuerUrl="
                + issuerUrl + ", clientId=" + clientId + ", clientSecret=" + (clientSecret == null ? "null" : "******")
                + ", scopes=" + scopes + ", requireEmailVerified=" + requireEmailVerified + ", prompt=" + prompt
                + ", logoutAtProvider=" + logoutAtProvider + "]";
    }
}
