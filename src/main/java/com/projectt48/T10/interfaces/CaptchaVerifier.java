package com.projectt48.T10.interfaces;

import com.projectt48.T10.captcha.AltchaVerifier;
import com.projectt48.T10.captcha.DisabledCaptchaVerifier;
import com.projectt48.T10.captcha.TurnstileVerifier;
import com.projectt48.T10.enums.CaptchaProvider;
import com.projectt48.T10.records.AppConfig;

/**
 * Server-side verification of a solved CAPTCHA challenge, one implementation per
 * {@link CaptchaProvider}.
 */
public sealed interface CaptchaVerifier permits TurnstileVerifier, AltchaVerifier, DisabledCaptchaVerifier {

    /**
     * @param captchaToken the client-solved challenge token submitted with the form (widget-
     * specific format
     * @param clientIp caller-supplied, never inferred (see WebAuthnService/OidcService for the same
     * principle re: origin/rpId)
     * @return true if the challenge was genuinely solved for this site (and, if applicable, not
     * already consumed / not expired)
     */
    boolean verify(String captchaToken, String clientIp);

    /** Resolves the verifier for this realm's configured provider (see AppConfig#withCaptcha). */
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
