package com.projectt48.T10.captcha;

import com.projectt48.T10.context.AppContext;
import com.projectt48.T10.enums.CaptchaProvider;
import com.projectt48.T10.functions.RandomText;
import com.projectt48.T10.records.AppConfig;
import com.projectt48.T10.records.CaptchaConfig;
import com.projectt48.T10.testing.AppContextTestBase;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Tag;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * The admin-editable captcha configuration, stored per realm with its secret key encrypted at rest,
 * and the resolution chain that decides which realm's captcha a given view is gated by.
 */
@Tag("captcha")
class CaptchaConfigServiceTest extends AppContextTestBase {

    @AfterEach
    void clearOverrides() {
        // The config is per realm, not per test
        AppContext.get().resetCaptchaConfig(HOST_REALM);
        AppContext.get().resetCaptchaConfig(TECHNICAL_REALM);
    }

    @Test
    @DisplayName("A saved configuration is read back, secret included")
    void configurationRoundTrips() {
        AppContext.get().setCaptchaConfig(HOST_REALM, CaptchaProvider.TURNSTILE, "site-key", "secret-key");

        CaptchaConfig stored = AppContext.get().getCaptchaConfigOverride(HOST_REALM)
                .orElseThrow(() -> new AssertionError("The configuration must be read back"));

        assertEquals(CaptchaProvider.TURNSTILE, stored.provider());
        assertEquals("site-key", stored.siteKey());
        // Encrypted at rest via GlobalEncryptCipher, so a correct round-trip also proves the
        // decryption path works for this table.
        assertEquals("secret-key", stored.secretKey());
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
        AppContext.get().setCaptchaConfig(HOST_REALM, CaptchaProvider.ALTCHA, "site-2", RandomText.password(HOST_REALM, 40));

        CaptchaConfig stored = AppContext.get().getCaptchaConfigOverride(HOST_REALM).orElseThrow();
        assertEquals(CaptchaProvider.ALTCHA, stored.provider());
        assertEquals("site-2", stored.siteKey());
        assertEquals(1, AppContext.get().getCaptchaConfigOverride(HOST_REALM).stream().count(),
                "Only one configuration must remain for this realm");
    }

    @Test
    @DisplayName("Removing an override restores the unconfigured state")
    void removingRestoresDefault() {
        AppContext.get().setCaptchaConfig(HOST_REALM, CaptchaProvider.ALTCHA, "site", RandomText.password(HOST_REALM, 40));
        AppContext.get().resetCaptchaConfig(HOST_REALM);

        assertTrue(AppContext.get().getCaptchaConfigOverride(HOST_REALM).isEmpty());
    }

    @Test
    @DisplayName("The admin override wins over the host's static configuration")
    void overrideBeatsStaticConfig() {
        AppConfig staticConfig = AppContext.get().getConfig(HOST_REALM)
                .withCaptcha(CaptchaProvider.TURNSTILE, "site-statique", "secret-statique");

        String adminKey = RandomText.password(HOST_REALM, 40);
        AppContext.get().setCaptchaConfig(HOST_REALM, CaptchaProvider.ALTCHA, "site-admin", adminKey);

        AppConfig effective = AppContext.get().resolveCaptchaConfig(staticConfig, false);

        assertEquals(CaptchaProvider.ALTCHA, effective.getCaptchaProvider(),
                "The admin edit must take precedence over the host's static value");
        assertEquals(adminKey, effective.getCaptchaSecretKey(),
                "The effective secret must be the admin's — this is the bug that broke Altcha "
                        + "silently after an edit");
    }

    @Test
    @DisplayName("A view bound to one realm never borrows another realm's captcha")
    void singleRealmViewNeverBorrows() {
        AppContext.get().setCaptchaConfig(TECHNICAL_REALM, CaptchaProvider.TURNSTILE, "site", "secret");

        AppConfig effective = AppContext.get().resolveCaptchaConfig(
                AppContext.get().getConfig(HOST_REALM), false);

        assertEquals(CaptchaProvider.NONE, effective.getCaptchaProvider(),
                "allRealm=false: no fallback on another realm's configuration");
    }

    @Test
    @DisplayName("A cross-realm view falls back to another realm's captcha")
    void allRealmViewFallsBack() {
        // Admin screens span every realm, so they have no captcha config of their own
        AppContext.get().setCaptchaConfig(TECHNICAL_REALM, CaptchaProvider.TURNSTILE, "site-emprunte", "secret-emprunte");

        AppConfig effective = AppContext.get().resolveCaptchaConfig(
                AppContext.get().getConfig(HOST_REALM), true);

        assertEquals(CaptchaProvider.TURNSTILE, effective.getCaptchaProvider(),
                "allRealm=true must borrow an existing configuration");
        assertEquals("secret-emprunte", effective.getCaptchaSecretKey());
    }

    @Test
    @DisplayName("A cross-realm view stays ungated when no realm configured a captcha")
    void allRealmViewStaysUngatedWhenNothingConfigured() {
        AppConfig effective = AppContext.get().resolveCaptchaConfig(
                AppContext.get().getConfig(HOST_REALM), true);

        assertEquals(CaptchaProvider.NONE, effective.getCaptchaProvider(),
                "Without any configuration, the fallback must not invent anything");
    }
}
