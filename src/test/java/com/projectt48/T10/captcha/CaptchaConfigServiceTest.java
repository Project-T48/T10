package com.projectt48.T10.captcha;

import com.projectt48.T10.context.AppContext;
import com.projectt48.T10.enums.CaptchaProvider;
import com.projectt48.T10.records.AppConfig;
import com.projectt48.T10.records.CaptchaConfig;
import com.projectt48.T10.testing.AppContextTestBase;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * The admin-editable captcha configuration, stored per realm with its secret key encrypted at
 * rest, and the resolution chain that decides which realm's captcha a given view is gated by.
 * <p>
 * The override taking priority over the host's static AppConfig#withCaptcha is what makes the
 * admin panel's captcha form actually take effect — and it is exactly what
 * AltchaChallengeServlet got wrong originally, signing challenges with the stale static secret
 * while verification used the overridden one.
 */
class CaptchaConfigServiceTest extends AppContextTestBase {

    @AfterEach
    void clearOverrides() {
        // The config is per realm, not per test — leaving one behind would gate every later test
        // (including other classes) behind a captcha.
        AppContext.get().resetCaptchaConfig(HOST_REALM);
        AppContext.get().resetCaptchaConfig(TECHNICAL_REALM);
    }

    @Test
    @DisplayName("A saved configuration is read back, secret included")
    void configurationRoundTrips() {
        AppContext.get().setCaptchaConfig(HOST_REALM, CaptchaProvider.TURNSTILE, "cle-site", "cle-secrete");

        CaptchaConfig stored = AppContext.get().getCaptchaConfigOverride(HOST_REALM)
                .orElseThrow(() -> new AssertionError("La configuration doit être relue"));

        assertEquals(CaptchaProvider.TURNSTILE, stored.provider());
        assertEquals("cle-site", stored.siteKey());
        // Encrypted at rest via GlobalEncryptCipher, so a correct round-trip also proves the
        // decryption path works for this table.
        assertEquals("cle-secrete", stored.secretKey());
    }

    @Test
    @DisplayName("A realm with no override reports none")
    void noOverrideByDefault() {
        assertTrue(AppContext.get().getCaptchaConfigOverride(HOST_REALM).isEmpty());
    }

    @Test
    @DisplayName("Saving twice updates rather than duplicating")
    void savingTwiceUpdates() {
        AppContext.get().setCaptchaConfig(HOST_REALM, CaptchaProvider.TURNSTILE, "site-1", "secret-1");
        AppContext.get().setCaptchaConfig(HOST_REALM, CaptchaProvider.ALTCHA, "site-2", "secret-2");

        CaptchaConfig stored = AppContext.get().getCaptchaConfigOverride(HOST_REALM).orElseThrow();
        assertEquals(CaptchaProvider.ALTCHA, stored.provider());
        assertEquals("site-2", stored.siteKey());
        assertEquals(1, AppContext.get().getCaptchaConfigOverride(HOST_REALM).stream().count(),
                "Une seule configuration doit subsister pour ce realm");
    }

    @Test
    @DisplayName("Removing an override restores the unconfigured state")
    void removingRestoresDefault() {
        AppContext.get().setCaptchaConfig(HOST_REALM, CaptchaProvider.ALTCHA, "site", "secret");
        AppContext.get().resetCaptchaConfig(HOST_REALM);

        assertTrue(AppContext.get().getCaptchaConfigOverride(HOST_REALM).isEmpty());
    }

    @Test
    @DisplayName("The admin override wins over the host's static configuration")
    void overrideBeatsStaticConfig() {
        AppConfig staticConfig = AppContext.get().getConfig(HOST_REALM)
                .withCaptcha(CaptchaProvider.TURNSTILE, "site-statique", "secret-statique");

        AppContext.get().setCaptchaConfig(HOST_REALM, CaptchaProvider.ALTCHA, "site-admin", "secret-admin");

        AppConfig effective = AppContext.get().resolveCaptchaConfig(staticConfig, false);

        assertEquals(CaptchaProvider.ALTCHA, effective.getCaptchaProvider(),
                "L'édition admin doit primer sur la valeur statique de l'hôte");
        assertEquals("secret-admin", effective.getCaptchaSecretKey(),
                "Le secret effectif doit être celui de l'admin — c'est le bug qui cassait Altcha "
                        + "silencieusement après une édition");
    }

    @Test
    @DisplayName("A view bound to one realm never borrows another realm's captcha")
    void singleRealmViewNeverBorrows() {
        AppContext.get().setCaptchaConfig(TECHNICAL_REALM, CaptchaProvider.TURNSTILE, "site", "secret");

        AppConfig effective = AppContext.get().resolveCaptchaConfig(
                AppContext.get().getConfig(HOST_REALM), false);

        assertEquals(CaptchaProvider.NONE, effective.getCaptchaProvider(),
                "allRealm=false : aucun repli sur la configuration d'un autre realm");
    }

    @Test
    @DisplayName("A cross-realm view falls back to another realm's captcha")
    void allRealmViewFallsBack() {
        // Admin screens span every realm, so they have no captcha config of their own — they
        // borrow one rather than ending up ungated.
        AppContext.get().setCaptchaConfig(TECHNICAL_REALM, CaptchaProvider.TURNSTILE, "site-emprunte", "secret-emprunte");

        AppConfig effective = AppContext.get().resolveCaptchaConfig(
                AppContext.get().getConfig(HOST_REALM), true);

        assertEquals(CaptchaProvider.TURNSTILE, effective.getCaptchaProvider(),
                "allRealm=true doit emprunter une configuration existante");
        assertEquals("secret-emprunte", effective.getCaptchaSecretKey());
    }

    @Test
    @DisplayName("A cross-realm view stays ungated when no realm configured a captcha")
    void allRealmViewStaysUngatedWhenNothingConfigured() {
        AppConfig effective = AppContext.get().resolveCaptchaConfig(
                AppContext.get().getConfig(HOST_REALM), true);

        assertEquals(CaptchaProvider.NONE, effective.getCaptchaProvider(),
                "Sans aucune configuration, le repli ne doit rien inventer");
    }
}
