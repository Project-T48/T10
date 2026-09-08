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


    /**
     * The captcha settings actually in force for this realm: the administrator's persisted
     * override if one exists, otherwise the host's static {@code AppConfig.withCaptcha()} value.
     * <p>
     * <b>Always read through this, never off the registered AppConfig.</b> The raw config still
     * holds whatever the host declared at startup, so a screen reading it directly keeps rendering
     * and verifying against the old keys the moment an administrator edits them — the signature
     * check then fails for every solve, silently breaking the gate with nothing in the logs.
     * <p>
     * Returns an AppConfig because the captcha fields travel with it; only the captcha-related
     * getters are meaningful on the result.
     *
     * @return empty if realmId is not registered
     */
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


    /**
     * Persists this realm's captcha settings, overriding whatever the host declared at startup.
     * Live on the next {@link #resolveConfig} call — no restart.
     * <p>
     * siteKey is handed to the browser; secretKey never leaves the server. Both are ignored for
     * {@link CaptchaProvider#NONE}, which is how a gate is switched off without clearing keys that
     * may be wanted again.
     */
    public static void setConfig(String realmId, CaptchaProvider provider, String siteKey, String secretKey) {
        AppContext.get().setCaptchaConfig(realmId, provider, siteKey, secretKey);
    }


    /**
     * Drops the persisted override: the realm reverts to the host's static
     * {@code AppConfig.withCaptcha()} value, whatever that is — including no captcha at all.
     */
    public static void resetConfig(String realmId) {
        AppContext.get().resetCaptchaConfig(realmId);
    }


    // ===== Challenge handshake =====
    // What a challenge page needs to talk to the gate that sent the visitor to it. Only useful
    // when replacing T10's own captcha view; a host that keeps it never touches these.

    /**
     * Marks this realm context solved for the rest of the session — the gate stops asking.
     * <p>
     * Never cleared except by session expiry: solving once is meant to hold for the session, not
     * for one page.
     */
    public static void markPassed(String realmId, HttpSession session) {
        TargetUrlCache.markCaptchaPassed(session, realmId);
    }


    /**
     * Whether this realm context has already been solved this session.
     */
    public static boolean isPassed(String realmId, HttpSession session) {
        return TargetUrlCache.isCaptchaPassed(session, realmId);
    }


    /**
     * The realm being gated — the one whose solved-flag {@link #markPassed} must set.
     * <p>
     * Distinct from {@link #peekChallengeConfigRealm}: a view declared {@code allRealm} may be
     * gated with another realm's captcha settings, so the realm to mark and the realm whose keys
     * render the widget are not always the same. Marking the wrong one leaves the visitor stuck
     * solving forever.
     */
    public static String peekChallengeTargetRealm(HttpSession session) {
        return TargetUrlCache.peekCaptchaChallengeTargetRealm(session);
    }


    /**
     * The realm whose captcha settings should render and verify the challenge — see
     * {@link #peekChallengeTargetRealm} for why this is a separate question.
     */
    public static String peekChallengeConfigRealm(HttpSession session) {
        return TargetUrlCache.peekCaptchaChallengeConfigRealm(session);
    }


    /**
     * Drops the staged challenge once it has been answered. Call after {@link #markPassed}, not
     * before: clearing first loses the realm the flag was supposed to be set on.
     */
    public static void clearChallenge(HttpSession session) {
        TargetUrlCache.clearCaptchaChallenge(session);
    }

    // ----- Surcharges VaadinSession -----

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
