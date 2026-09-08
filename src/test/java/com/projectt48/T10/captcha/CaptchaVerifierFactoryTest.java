package com.projectt48.T10.captcha;

import com.projectt48.T10.enums.CaptchaProvider;
import com.projectt48.T10.realm.T11;
import com.projectt48.T10.interfaces.CaptchaVerifier;
import com.projectt48.T10.records.AppConfig;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * The captcha gate's fail-open/fail-closed boundary. Getting this backwards in either direction is
 * costly: a realm that never configured a captcha must never start rejecting submissions, while a
 * realm that did configure one must never silently stop enforcing it.
 */
class CaptchaVerifierFactoryTest {

    private static AppConfig realm() {
        return new AppConfig(T11.class).withAppName("App");
    }

    @Test
    @DisplayName("A realm without captcha gets the pass-through verifier")
    void unconfiguredRealmPassesEverything() {
        CaptchaVerifier verifier = CaptchaVerifier.forConfig(realm());

        assertInstanceOf(DisabledCaptchaVerifier.class, verifier);
        // Anything at all must pass, including nothing at all: forms on a captcha-free realm
        // submit no token whatsoever.
        assertTrue(verifier.verify(null, null));
        assertTrue(verifier.verify("", null));
        assertTrue(verifier.verify("n-importe-quoi", "203.0.113.1"));
    }

    @Test
    @DisplayName("An explicit NONE provider is treated as no captcha")
    void explicitNoneIsDisabled() {
        AppConfig config = realm().withCaptcha(CaptchaProvider.NONE, "site", "secret");

        assertInstanceOf(DisabledCaptchaVerifier.class, CaptchaVerifier.forConfig(config));
    }

    @Test
    @DisplayName("A null config yields the pass-through verifier rather than an exception")
    void nullConfigIsDisabled() {
        assertInstanceOf(DisabledCaptchaVerifier.class, CaptchaVerifier.forConfig(null));
    }

    @Test
    @DisplayName("Each configured provider maps to its own verifier")
    void providersMapToTheirVerifier() {
        assertInstanceOf(TurnstileVerifier.class,
                CaptchaVerifier.forConfig(realm().withCaptcha(CaptchaProvider.TURNSTILE, "site", "secret")));
        assertInstanceOf(AltchaVerifier.class,
                CaptchaVerifier.forConfig(realm().withCaptcha(CaptchaProvider.ALTCHA, "site", "secret")));
    }

    @Test
    @DisplayName("A configured provider missing its secret rejects instead of passing")
    void configuredProviderWithoutSecretRejects() {
        // The dangerous middle state: the realm declares a captcha, so submissions are gated, but
        // the secret never made it into the config. Failing closed is the only safe reading —
        // treating it as "no captcha" would silently drop the protection the realm asked for.
        CaptchaVerifier turnstile = CaptchaVerifier.forConfig(
                realm().withCaptcha(CaptchaProvider.TURNSTILE, "site", null));
        CaptchaVerifier altcha = CaptchaVerifier.forConfig(
                realm().withCaptcha(CaptchaProvider.ALTCHA, "site", "  "));

        assertFalse(turnstile.verify("un-token", null), "Turnstile sans secret doit refuser");
        assertFalse(altcha.verify("un-token", null), "Altcha sans secret doit refuser");
    }

    @Test
    @DisplayName("A configured provider rejects an empty token without calling anything")
    void configuredProviderRejectsEmptyToken() {
        CaptchaVerifier turnstile = CaptchaVerifier.forConfig(
                realm().withCaptcha(CaptchaProvider.TURNSTILE, "site", "secret"));

        // No network round-trip should be attempted for an obviously absent token — these return
        // on the guard clause, which is also why this test needs no connectivity.
        assertFalse(turnstile.verify(null, null));
        assertFalse(turnstile.verify("", null));
        assertFalse(turnstile.verify("   ", null));
    }
}
