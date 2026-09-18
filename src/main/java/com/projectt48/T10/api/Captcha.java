package com.projectt48.T10.api;

import com.projectt48.T10.context.AppContext;
import com.projectt48.T10.enums.CaptchaProvider;
import com.projectt48.T10.functions.VaadinSessionBridge;
import com.projectt48.T10.records.AppConfig;
import com.projectt48.T10.security.TargetUrlCache;
import com.vaadin.flow.server.VaadinSession;
import jakarta.servlet.http.HttpSession;

import java.util.Optional;

// =====================================================================

/**
 * The CAPTCHA gate on a realm's anonymous-facing forms.
 * <p>
 * Half of this group is not administration: {@link #resolveConfig} is what a page that renders or
 * verifies a challenge needs at request time, and T10's own captcha view and challenge servlet
 * call it on every anonymous visit.
 */
public final class Captcha {
    private Captcha() {
        // groupe statique, non instanciable
    }


    public static Optional<AppConfig> resolveConfig(String realmId) {
        return Realms.getRealmConfig(realmId)
                .map(config -> AppContext.get().resolveCaptchaConfig(config, false));
    }


    /**
     * Whether a captcha actually stands in front of this realm — provider set and not NONE.
     */
    public static boolean isEnabled(String realmId) {
        return resolveConfig(realmId)
                .map(config -> config.getCaptchaProvider() != null
                        && config.getCaptchaProvider() != CaptchaProvider.NONE)
                .orElse(false);
    }


    public static void setConfig(String realmId, CaptchaProvider provider, String siteKey, String secretKey) {
        AppContext.get().setCaptchaConfig(realmId, provider, siteKey, secretKey);
    }


    public static void resetConfig(String realmId) {
        AppContext.get().resetCaptchaConfig(realmId);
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


    public static void markPassed(String realmId, VaadinSession session) {
        markPassed(realmId, VaadinSessionBridge.toHttpSession(session));
    }

    public static boolean isPassed(String realmId, VaadinSession session) {
        return isPassed(realmId, VaadinSessionBridge.toHttpSession(session));
    }

    public static String peekChallengeTargetRealm(VaadinSession session) {
        return peekChallengeTargetRealm(VaadinSessionBridge.toHttpSession(session));
    }

    public static String peekChallengeConfigRealm(VaadinSession session) {
        return peekChallengeConfigRealm(VaadinSessionBridge.toHttpSession(session));
    }

    public static void clearChallenge(VaadinSession session) {
        clearChallenge(VaadinSessionBridge.toHttpSession(session));
    }
}
