package com.projectt48.T10.api;

import com.projectt48.T10.context.AppContext;
import com.projectt48.T10.exceptions.TooManyAttemptsException;
import com.projectt48.T10.functions.ConfigChanges;
import com.projectt48.T10.functions.ConfigHistory;
import com.projectt48.T10.enums.CaptchaProvider;
import com.projectt48.T10.records.AppConfig;
import com.projectt48.T10.records.CaptchaConfig;
import com.projectt48.T10.security.IpRateLimiter;
import com.projectt48.T10.security.TargetUrlCache;
import jakarta.annotation.Nullable;
import jakarta.servlet.http.HttpSession;

import java.util.Optional;

// =====================================================================

/** The CAPTCHA gate on a realm's anonymous-facing forms. */
public final class Captcha {
    private Captcha() {
    }

    /** The captcha that applies to this realm: its provider and its site key — never its secret. */
    public static Optional<AppConfig> resolveConfig(String realmId) {
        return effective(realmId).map(AppConfig::withoutSecrets);
    }

    private static Optional<AppConfig> effective(String realmId) {
        return realmId == null || realmId.isBlank() ? Optional.empty() : AppContext.get().effectiveCaptcha(realmId);
    }

    /** Whether a captcha actually stands in front of this realm — provider set and not NONE. */
    public static boolean isEnabled(String realmId) {
        return resolveConfig(realmId)
                .map(AppConfig::hasCaptcha)
                .orElse(false);
    }

    /**
     * What the administration screen recorded for this realm, empty when nothing was — its
     * {@link CaptchaConfig#secretLost()} says the vault lost the key, ALTCHA standing in meanwhile.
     * Without its secret ({@link #hasSecret}).
     */
    public static Optional<CaptchaConfig> storedConfig(String realmId) {
        return AppContext.get().getCaptchaConfigOverride(realmId).map(CaptchaConfig::withoutSecret);
    }

    /**
     * Records this realm's captcha. An ALTCHA key is held to the realm's password rule. A secret left
     * empty is the one kept for this provider (see {@link #hasSecret}).
     *
     * @throws IllegalArgumentException if an ALTCHA key falls short of that rule
     */
    public static void setConfig(String realmId, CaptchaProvider provider, String siteKey, String secretKey) {
        String secret = secretKey == null || secretKey.isBlank() ? AppContext.get().keptCaptchaSecret(realmId, provider).orElse(null) : secretKey;
        changeConfig(realmId, () -> AppContext.get().setCaptchaConfig(realmId, provider, siteKey, secret));
    }

    /** Whether this realm has a secret for this provider, recorded or declared by its class — false when lost. */
    public static boolean hasSecret(String realmId, CaptchaProvider provider) {
        return AppContext.get().keptCaptchaSecret(realmId, provider).isPresent();
    }

    /**
     * To call before an answer is checked, and before a challenge is made: neither is free, one asking
     * Cloudflare and the other computing.
     *
     * @throws TooManyAttemptsException this address asked too much in a minute
     */
    public static void requireNotFlooding(String realmId, @Nullable String clientIp) {
        IpRateLimiter.assertNotRateLimited("captcha:" + realmId, clientIp, true);
    }

    public static void resetConfig(String realmId) {
        changeConfig(realmId, () -> AppContext.get().resetCaptchaConfig(realmId));
    }

    /** The captcha in front of this realm, changed — in its configuration history, the key without its value. */
    private static void changeConfig(String realmId, Runnable change) {
        Optional<AppConfig> before = effective(realmId);
        change.run();
        Optional<AppConfig> after = effective(realmId);
        ConfigHistory.record(realmId, ConfigChanges.of()
                .field("captcha.provider", before.map(AppConfig::getCaptchaProvider).orElse(null),
                        after.map(AppConfig::getCaptchaProvider).orElse(null))
                .field("captcha.siteKey", before.map(AppConfig::getCaptchaSiteKey).orElse(null),
                        after.map(AppConfig::getCaptchaSiteKey).orElse(null))
                .secret("captcha.secretKey", before.map(AppConfig::getCaptchaSecretKey).orElse(null),
                        after.map(AppConfig::getCaptchaSecretKey).orElse(null)));
    }

    public static void markPassed(String realmId, HttpSession session) {
        TargetUrlCache.markCaptchaPassed(session, realmId);
    }

    public static boolean isPassed(String realmId, HttpSession session) {
        return TargetUrlCache.isCaptchaPassed(session, realmId);
    }

    public static String peekChallengeTargetRealm(HttpSession session) {
        return TargetUrlCache.peekCaptchaChallengeTargetRealm(session);
    }

    public static String peekChallengeConfigRealm(HttpSession session) {
        return TargetUrlCache.peekCaptchaChallengeConfigRealm(session);
    }

    public static void clearChallenge(HttpSession session) {
        TargetUrlCache.clearCaptchaChallenge(session);
    }
}
