package com.projectt48.T10.Service;

import com.projectt48.T10.context.AppContext;
import com.projectt48.T10.enums.OidcPrompt;
import com.projectt48.T10.records.OidcProviderConfig;
import com.projectt48.T10.testing.AppContextTestBase;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * The persistent OIDC provider registry: one row per (realm, providerId), with the client secret
 * encrypted at rest. Registration has to be idempotent across restarts — the host re-registers its
 * providers on every boot, and a non-upserting implementation would either duplicate rows or throw
 * on the second start.
 */
class OidcProviderRegistryTest extends AppContextTestBase {

    private String providerId;

    @BeforeEach
    void setUp() {
        providerId = "prov-" + UUID.randomUUID().toString().substring(0, 8);
    }

    private OidcProviderConfig config(String displayName, String clientSecret, boolean requireEmailVerified) {
        return new OidcProviderConfig(providerId, displayName, "client-id", clientSecret,
                "https://idp.example.com/authorize", "https://idp.example.com/token",
                "https://idp.example.com/jwks", "https://idp.example.com",
                List.of("openid", "email"), "https://idp.example.com/userinfo", requireEmailVerified);
    }

    @Test
    @DisplayName("A registered provider is read back with its secret")
    void providerRoundTrips() {
        AppContext.get().registerOidcProvider(HOST_REALM, config("Mon IdP", "secret-client", true));

        OidcProviderConfig stored = AppContext.get().getOidcProvider(HOST_REALM, providerId)
                .orElseThrow(() -> new AssertionError("Le fournisseur doit être relu"));

        assertEquals("Mon IdP", stored.displayName());
        assertEquals("client-id", stored.clientId());
        // Encrypted at rest — a correct round-trip proves the decryption path for this table.
        assertEquals("secret-client", stored.clientSecret());
        assertEquals("https://idp.example.com/userinfo", stored.userinfoEndpoint());
        assertTrue(stored.requireEmailVerified());
    }

    @Test
    @DisplayName("Re-registering the same provider updates instead of duplicating")
    void reRegistrationUpserts() {
        AppContext.get().registerOidcProvider(HOST_REALM, config("Nom Initial", "secret-1", true));
        AppContext.get().registerOidcProvider(HOST_REALM, config("Nom Modifié", "secret-2", false));

        OidcProviderConfig stored = AppContext.get().getOidcProvider(HOST_REALM, providerId).orElseThrow();
        assertEquals("Nom Modifié", stored.displayName());
        assertEquals("secret-2", stored.clientSecret());
        assertFalse(stored.requireEmailVerified(), "Le réglage email vérifié doit suivre la mise à jour");

        assertEquals(1, AppContext.get().getOidcProviders(HOST_REALM).stream()
                        .filter(p -> p.providerId().equals(providerId)).count(),
                "Un réenregistrement ne doit pas créer de second fournisseur");
    }

    @Test
    @DisplayName("A provider's prompt is stored, and follows a re-registration")
    void promptRoundTrips() {
        OidcProviderConfig singleSignOn = config("IdP", "secret", true);
        assertEquals(OidcPrompt.DEFAULT, singleSignOn.prompt());
        OidcProviderConfig choosingAccount = new OidcProviderConfig(providerId, "IdP", "client-id", "secret",
                "https://idp.example.com/authorize", "https://idp.example.com/token",
                "https://idp.example.com/jwks", "https://idp.example.com",
                List.of("openid", "email"), "https://idp.example.com/userinfo", true, OidcPrompt.SELECT_ACCOUNT);

        AppContext.get().registerOidcProvider(HOST_REALM, choosingAccount);
        assertEquals(OidcPrompt.SELECT_ACCOUNT,
                AppContext.get().getOidcProvider(HOST_REALM, providerId).orElseThrow().prompt());

        AppContext.get().registerOidcProvider(HOST_REALM, singleSignOn);
        assertEquals(OidcPrompt.DEFAULT,
                AppContext.get().getOidcProvider(HOST_REALM, providerId).orElseThrow().prompt(),
                "Le réglage doit suivre la mise à jour, y compris le retour au défaut");
    }

    @Test
    @DisplayName("Providers are listed per realm")
    void providersAreListedPerRealm() {
        AppContext.get().registerOidcProvider(HOST_REALM, config("IdP Hôte", "secret", true));

        assertTrue(AppContext.get().getOidcProviders(HOST_REALM).stream()
                .anyMatch(p -> p.providerId().equals(providerId)));
        assertFalse(AppContext.get().getOidcProviders(TECHNICAL_REALM).stream()
                        .anyMatch(p -> p.providerId().equals(providerId)),
                "Un fournisseur ne doit pas apparaître sur un realm où il n'est pas enregistré");
    }

    @Test
    @DisplayName("Unregistering removes the provider")
    void unregisteringRemovesTheProvider() {
        AppContext.get().registerOidcProvider(HOST_REALM, config("À supprimer", "secret", true));
        AppContext.get().unregisterOidcProvider(HOST_REALM, providerId);

        assertTrue(AppContext.get().getOidcProvider(HOST_REALM, providerId).isEmpty());
    }

    @Test
    @DisplayName("Unregistering an unknown provider is harmless")
    void unregisteringUnknownProviderIsHarmless() {
        AppContext.get().unregisterOidcProvider(HOST_REALM, "jamais-enregistre-" + UUID.randomUUID());
    }

    @Test
    @DisplayName("An unknown provider resolves to empty")
    void unknownProviderResolvesToEmpty() {
        assertTrue(AppContext.get().getOidcProvider(HOST_REALM, "inconnu-" + UUID.randomUUID()).isEmpty());
    }

    @Test
    @DisplayName("A blank display name falls back to the provider id")
    void blankDisplayNameFallsBack() {
        // The display name is what the login button shows — an empty one would render a blank
        // button rather than an identifiable provider.
        AppContext.get().registerOidcProvider(HOST_REALM, config("  ", "secret", true));

        assertEquals(providerId, AppContext.get().getOidcProvider(HOST_REALM, providerId)
                .orElseThrow().displayName());
    }

    @Test
    @DisplayName("Scopes default to the OIDC essentials when none are given")
    void scopesDefaultWhenAbsent() {
        OidcProviderConfig withoutScopes = new OidcProviderConfig(providerId, "IdP", "client-id", "secret",
                "https://idp.example.com/authorize", "https://idp.example.com/token",
                "https://idp.example.com/jwks", "https://idp.example.com", null, null, true);

        AppContext.get().registerOidcProvider(HOST_REALM, withoutScopes);

        OidcProviderConfig stored = AppContext.get().getOidcProvider(HOST_REALM, providerId).orElseThrow();
        assertTrue(stored.scopes().contains("openid"));
        assertTrue(stored.scopes().contains("email"),
                "Sans le scope email, aucun compte ne pourrait être résolu au retour du fournisseur");
    }
}
