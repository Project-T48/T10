package com.projectt48.T10.interfaces;

import com.projectt48.T10.captcha.AltchaVerifier;
import com.projectt48.T10.captcha.DisabledCaptchaVerifier;
import com.projectt48.T10.captcha.TurnstileVerifier;
import com.projectt48.T10.enums.CaptchaProvider;
import com.projectt48.T10.records.AppConfig;

/**
 * Server-side verification of a solved CAPTCHA challenge, one implementation per
 * {@link CaptchaProvider}. Implementations are full top-level classes (not nested records like
 * {@link AuthResult}'s variants) because they carry real state/logic (HTTP client, HMAC
 * verification), matching WebAuthnService/OidcService rather than a plain data variant.
 */
public sealed interface CaptchaVerifier permits TurnstileVerifier, AltchaVerifier, DisabledCaptchaVerifier {

    /**
     * @param captchaToken the client-solved challenge token submitted with the form (widget-
     *                      specific format — opaque to the caller, meaningful only to the
     *                      matching provider's verifier)
     * @param clientIp      caller-supplied, never inferred (see WebAuthnService/OidcService for
     *                      the same principle re: origin/rpId) — passed through to the
     *                      provider's verification call where supported (Turnstile); ignored by
     *                      providers whose protocol doesn't use it (Altcha)
     * @return true if the challenge was genuinely solved for this site (and, if applicable, not
     *         already consumed / not expired); false otherwise — never throws for a merely
     *         invalid/expired/replayed token, only for a hard misconfiguration (see individual
     *         implementations)
     */
    boolean verify(String captchaToken, String clientIp);

    /**
     * Resolves the verifier for this realm's configured provider (see AppConfig#withCaptcha).
     * NONE (the default — no captchaProvider configured) resolves to DisabledCaptchaVerifier,
     * which always returns true: a realm that never opted into a captcha must never start
     * rejecting submissions because this method was called.
     */
    static CaptchaVerifier forConfig(AppConfig config) {
        if (config == null) {
            return new DisabledCaptchaVerifier();
        }
        CaptchaProvider provider = config.getCaptchaProvider();
        if (provider == null) {
            return new DisabledCaptchaVerifier();
        }
        return switch (provider) {
            case TURNSTILE -> new TurnstileVerifier(config.getCaptchaSecretKey());
            case ALTCHA -> new AltchaVerifier(config.getCaptchaSecretKey());
            case NONE -> new DisabledCaptchaVerifier();
        };
    }
}
