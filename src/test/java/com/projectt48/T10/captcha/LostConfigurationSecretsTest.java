package com.projectt48.T10.captcha;

import com.projectt48.T10.api.Oidc;
import com.projectt48.T10.context.AppContext;
import com.projectt48.T10.enums.CaptchaProvider;
import com.projectt48.T10.functions.GlobalEncryptCipher;
import com.projectt48.T10.functions.RandomText;
import com.projectt48.T10.policy.Password;
import com.projectt48.T10.records.AppConfig;
import com.projectt48.T10.records.OidcProviderConfig;
import com.projectt48.T10.testing.AppContextTestBase;
import com.projectt48.T10.testing.FakeHttpSession;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.UUID;

import static com.projectt48.T10.db.JdbcSupport.querySingle;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * The configuration's secrets lost from the vault: a captcha that falls back to ALTCHA rather than
 * lock out the screen it is repaired from, a provider cut until its secret is entered again — and an
 * ALTCHA key held to the realm's password rule.
 */
@Tag("captcha")
class LostConfigurationSecretsTest extends AppContextTestBase {

    @AfterEach
    void clearOverride() {
        AppContext.get().resetCaptchaConfig(HOST_REALM);
    }

    private static String stored(String sql, Object... params) {
        return querySingle(AppContext.get().getDatabases().configuration(), sql, rs -> rs.getString(1), params)
                .orElseThrow();
    }

    private static void vaultForgets(String encrypted) {
        GlobalEncryptCipher.deleteVaultEntry(AppContext.get().getDatabases().vault(), encrypted);
    }

    @Test
    @DisplayName("A captcha whose key the vault lost falls back to ALTCHA, under the realm's rule")
    void lostCaptchaFallsBackToAltcha() throws Exception {
        AppContext.get().setCaptchaConfig(HOST_REALM, CaptchaProvider.TURNSTILE, "site", "secret-turnstile");
        vaultForgets(stored("SELECT captchaSecretKey FROM confCaptchaConfig WHERE realmId = ?", HOST_REALM));

        assertTrue(AppContext.get().getCaptchaConfigOverride(HOST_REALM).orElseThrow().secretLost());
        AppConfig realm = AppContext.get().getConfig(HOST_REALM);
        AppConfig effective = AppContext.get().resolveCaptchaConfig(realm, false);

        assertEquals(CaptchaProvider.ALTCHA, effective.getCaptchaProvider(), "Never a captcha nobody can pass");
        String key = effective.getCaptchaSecretKey();
        assertNotNull(key);
        assertTrue(Password.isValid(HOST_REALM, key), "T10's own key keeps the realm's rule");
        assertEquals(key, AppContext.get().resolveCaptchaConfig(realm, false).getCaptchaSecretKey(),
                "The same key for the life of the JVM: a challenge given is a challenge checked");
        assertNotNull(new AltchaVerifier(key).generateChallenge());

        // Entered again: the real captcha is back.
        AppContext.get().setCaptchaConfig(HOST_REALM, CaptchaProvider.TURNSTILE, "site", "secret-turnstile");
        assertEquals(CaptchaProvider.TURNSTILE, AppContext.get().resolveCaptchaConfig(realm, false).getCaptchaProvider());
    }

    @Test
    @DisplayName("An ALTCHA key short of the realm's password rule is refused; Turnstile's is Cloudflare's")
    void altchaKeyUnderTheRule() {
        IllegalArgumentException refused = assertThrows(IllegalArgumentException.class,
                () -> AppContext.get().setCaptchaConfig(HOST_REALM, CaptchaProvider.ALTCHA, "site", "court"));
        assertTrue(refused.getMessage().contains("password rule"), refused.getMessage());
        assertTrue(AppContext.get().getCaptchaConfigOverride(HOST_REALM).isEmpty(), "Nothing saved");

        AppContext.get().setCaptchaConfig(HOST_REALM, CaptchaProvider.ALTCHA, "site", RandomText.password(HOST_REALM, 40));
        AppContext.get().setCaptchaConfig(HOST_REALM, CaptchaProvider.TURNSTILE, "site", "court");
    }

    @Test
    @DisplayName("A provider whose secret the vault lost is listed, but signs nobody in until it is entered again")
    void lostProviderIsCut() {
        String providerId = "perdu-" + UUID.randomUUID().toString().substring(0, 8);
        OidcProviderConfig config = new OidcProviderConfig(providerId, "Perdu", "client-id", "secret-client",
                "https://idp.example.com/authorize", "https://idp.example.com/token",
                "https://idp.example.com/jwks", "https://idp.example.com",
                List.of("openid", "email"), "https://idp.example.com/userinfo", true);
        AppContext.get().registerOidcProvider(HOST_REALM, config);
        try {
            vaultForgets(stored("SELECT clientSecret FROM confOidcProvider WHERE realmId = ? AND providerId = ?",
                    HOST_REALM, providerId));

            assertTrue(Oidc.lostSecretProviders(HOST_REALM).contains(providerId));
            assertTrue(Oidc.listOidcProviders(HOST_REALM).stream().anyMatch(p -> p.providerId().equals(providerId)),
                    "Still listed, for the administrator");
            assertFalse(Oidc.listUsableOidcProviders(HOST_REALM).stream().anyMatch(p -> p.providerId().equals(providerId)),
                    "Not offered to sign in");
            IllegalStateException cut = assertThrows(IllegalStateException.class,
                    () -> Oidc.buildOidcAuthorizationUrl(HOST_REALM, providerId, "https://app.example.com/cb",
                            new FakeHttpSession()));
            assertTrue(cut.getMessage().contains("lost"), cut.getMessage());

            // Registered again — what the screen's form does: usable once more.
            AppContext.get().registerOidcProvider(HOST_REALM, config);
            assertFalse(Oidc.lostSecretProviders(HOST_REALM).contains(providerId));
        } finally {
            AppContext.get().unregisterOidcProvider(HOST_REALM, providerId);
        }
    }
}
