package com.projectt48.T10.captcha;

import com.projectt48.T10.api.Captcha;
import com.projectt48.T10.api.Realms;
import com.projectt48.T10.enums.CaptchaProvider;
import com.projectt48.T10.interfaces.AccountRealm;
import com.projectt48.T10.records.AppConfig;
import com.projectt48.logFacility.LogAPI;
import jakarta.servlet.annotation.WebServlet;
import jakarta.servlet.http.HttpServlet;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;

import java.io.IOException;
import java.security.GeneralSecurityException;

import static com.projectt48.T10.enums.RouteAccess.PUBLIC;

/**
 * Challenge-issuance endpoint for the Altcha widget (see CaptchaWidget/AltchaVerifier) —
 * Altcha, unlike Turnstile, has no external provider to fetch a challenge from; this server
 * generates and signs one per request. Public: called by anonymous visitors before they've
 * authenticated (that's the whole point of a pre-login captcha).
 */
@WebServlet("/altcha-challenge")
@AccountRealm(access = PUBLIC)
public class AltchaChallengeServlet extends HttpServlet {

    @Override
    protected void doGet(HttpServletRequest req, HttpServletResponse resp) throws IOException {
        String realmId = req.getParameter("realmId");
        if (realmId == null || realmId.isBlank() || !Realms.isRealmRegistered(realmId)) {
            resp.sendError(HttpServletResponse.SC_BAD_REQUEST, "Unknown or missing realmId");
            return;
        }

        AppConfig staticConfig = Realms.getRealmConfig(realmId).orElse(null);
        if (staticConfig == null) {
            resp.sendError(HttpServletResponse.SC_BAD_REQUEST, "Unknown or missing realmId");
            return;
        }
        // Must go through resolveCaptchaConfig, not the raw registered AppConfig — otherwise an
        // admin-set override (see CaptchaConfigService/setCaptchaConfig) is invisible here, and
        // this servlet keeps signing challenges with the host's original static secretKey while
        // AltchaVerifier (correctly wired to the override) verifies against the new one. The
        // HMAC signature check would then fail for every solve, silently breaking Altcha the
        // moment an admin edits it via the panel.
        AppConfig config = Captcha.resolveConfig(realmId).orElse(null);
        if (config.getCaptchaProvider() != CaptchaProvider.ALTCHA
                || config.getCaptchaSecretKey() == null || config.getCaptchaSecretKey().isBlank()) {
            resp.sendError(HttpServletResponse.SC_BAD_REQUEST, "Altcha not configured for this realm");
            return;
        }

        try {
            String challengeJson = new AltchaVerifier(config.getCaptchaSecretKey()).generateChallenge();
            // A challenge answers once: a cached copy handed to a second visitor could never be used.
            resp.setHeader("Cache-Control", "no-store");
            resp.setContentType("application/json");
            resp.setCharacterEncoding("UTF-8");
            resp.getWriter().write(challengeJson);
        } catch (GeneralSecurityException e) {
            LogAPI.error("AltchaChallengeServlet", "[T10] Échec de génération du challenge Altcha pour le realm " + realmId, e);
            resp.sendError(HttpServletResponse.SC_INTERNAL_SERVER_ERROR);
        }
    }
}
