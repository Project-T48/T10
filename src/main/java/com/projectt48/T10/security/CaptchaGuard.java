package com.projectt48.T10.security;

import com.projectt48.T10.context.AppContext;
import com.projectt48.T10.context.SecurityContext;
import com.projectt48.T10.enums.CaptchaProvider;
import com.projectt48.T10.records.AppConfig;
import jakarta.annotation.Nullable;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpSession;

/**
 * Whether an account operation a realm's captcha stands in front of may run for the current HTTP
 * request: a login (Auth.login), an account creation (Accounts.registerAccount), a rescue-key check
 * (RescueKeys.verifyRescueKey).
 */
public final class CaptchaGuard {

    private CaptchaGuard() {
        // utility class
    }

    /**
     * Whether the current request must solve this realm's captcha before the operation runs.
     *
     * @param session the session the operation works on, or null to use the request's own
     */
    public static boolean isRequired(String realmId, @Nullable HttpSession session) {
        HttpServletRequest request = CurrentHttpRequest.get();
        if (request == null || CurrentHttpRequest.isCaptchaExempt() || !AppContext.isInitialized()) {
            return false;
        }
        AppConfig captcha = AppContext.get().resolveCaptchaConfig(AppContext.get().getConfig(realmId), false);
        if (captcha == null || captcha.getCaptchaProvider() == null
                || captcha.getCaptchaProvider() == CaptchaProvider.NONE) {
            return false;
        }
        HttpSession solvedIn = (session != null) ? session : request.getSession(false);
        try {
            return solvedIn == null || !TargetUrlCache.isCaptchaPassed(solvedIn, realmId);
        } catch (IllegalStateException invalidated) {
            return true;
        }
    }

    /** {@link #isRequired} for a rescue-key check. */
    public static boolean isRequiredForRecovery(String realmId) {
        if (!isRequired(realmId, null)) {
            return false;
        }
        HttpSession session = CurrentHttpRequest.get().getSession(false);
        try {
            return session == null || !SecurityContext.getHttp(session, AppContext.get().getConfig(realmId), realmId)
                    .isAuthenticated();
        } catch (IllegalStateException invalidated) {
            return true;
        }
    }
}
