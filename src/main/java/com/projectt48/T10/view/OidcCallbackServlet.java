package com.projectt48.T10.view;

import com.projectt48.T10.api.Oidc;
import com.projectt48.T10.api.Realms;
import com.projectt48.T10.interfaces.AccountRealm;
import com.projectt48.T10.interfaces.AuthResult;
import com.projectt48.T10.security.TargetUrlCache;
import com.projectt48.logFacility.LogAPI;
import jakarta.servlet.annotation.WebServlet;
import jakarta.servlet.http.HttpServlet;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import jakarta.servlet.http.HttpSession;

import java.io.IOException;

import static com.projectt48.T10.enums.RouteAccess.PUBLIC;

/**
 * Where an OIDC provider sends the browser back:
 * {@code /oidc-callback?realmId=…&providerId=…&code=…&state=…} (the redirect_uri WidgetOidc builds,
 * see Oidc#buildOidcAuthorizationUrl).
 */
@WebServlet("/oidc-callback")
@AccountRealm(access = PUBLIC)
public class OidcCallbackServlet extends HttpServlet {

    /** The message for a known realm whose OIDC return failed — deliberately undetailed. */
    private static final String LOGIN_ERROR = "T10SnackbarAccountLoginError";

    /** The message for an arrival whose account waits for its registration to be validated. */
    private static final String AWAITING_VALIDATION = "T10LoginAwaitingValidation";

    /** The message when the return does not even name its realm. */
    private static final String CANCELLED = "T10OidcCallbackCancelled";

    /** The account is blocked — said only once the provider has vouched for who arrives. */
    private static final String BLOCKED = "T10SnackbarAccountBlocked";

    /** The realm does not take logins now, through a provider or otherwise. */
    private static final String LOGIN_DISABLED = "T10OidcLoginDisabled";

    /** The address has an account here that this identity never opened: linked from Mon compte. */
    private static final String LINK_REQUIRED = "T10OidcLinkRequired";

    /** Where a probe's return lands: the admin panel, which reads what it found and shows it. */
    private static final String PROBE_RETURN = "adminCenter";

    /** Where a linking's return lands: Mon compte, which says how it ended. */
    private static final String LINK_RETURN = "resumeAccount";

    @Override
    protected void doGet(HttpServletRequest req, HttpServletResponse resp) throws IOException {
        String realmId = parameter(req, "realmId");
        String providerId = parameter(req, "providerId");
        String code = parameter(req, "code");
        String state = parameter(req, "state");

        if (parameter(req, "error") != null || realmId == null || providerId == null || code == null || state == null) {
            fail(req, resp, realmId != null ? LOGIN_ERROR : CANCELLED);
            return;
        }

        // The attempt's state was stored in the session opened when the visitor left for the
        // provider: without that session there is nothing to check the returned state against.
        HttpSession session = req.getSession(false);
        if (session == null) {
            fail(req, resp, LOGIN_ERROR);
            return;
        }

        // A probe runs the same exchange and stops before the sign-in: its return goes back to the
        // screen that launched it, with what the provider actually sent (see Oidc#handleOidcProbe).
        if (Oidc.isProbe(realmId, providerId, session)) {
            Oidc.handleOidcProbe(realmId, providerId, code, state, session);
            Realms.setRequestedRealm(realmId, session);
            redirect(req, resp, PROBE_RETURN);
            return;
        }

        // A linking, asked from Mon compte: signs nobody in, links the identity to the account
        // that asked (see Oidc#handleOidcLink).
        if (Oidc.isLinking(realmId, providerId, session)) {
            Oidc.handleOidcLink(realmId, providerId, code, state, session);
            Realms.setRequestedRealm(realmId, session);
            redirect(req, resp, LINK_RETURN);
            return;
        }

        AuthResult result;
        try {
            result = Oidc.handleOidcCallback(realmId, providerId, code, state, session);
        } catch (RuntimeException e) {
            // A realm or provider in the address that does not exist here: refused like any other
            // failed return, without saying which part was wrong.
            LogAPI.warn("OidcCallbackServlet", "[T10] OIDC return refused for " + realmId + "/" + providerId
                    + ": " + e.getMessage());
            result = null;
        }

        if (result instanceof AuthResult.Success) {
            redirect(req, resp, Realms.consumeReturnLocation(realmId, session));
        } else if (result instanceof AuthResult.AwaitingOtp) {
            // The account has a second factor, and the provider is no substitute for it: the login
            // page picks the session up where it stands and shows the code step (see LoginView).
            Realms.setRequestedRealm(realmId, session);
            redirect(req, resp, "login");
        } else if (result instanceof AuthResult.AwaitingValidation) {
            // A registration was filed on the provider's address and waits, as any other would.
            Realms.setRequestedRealm(realmId, session);
            fail(req, resp, AWAITING_VALIDATION);
        } else if (result instanceof AuthResult.Blocked) {
            Realms.setRequestedRealm(realmId, session);
            fail(req, resp, BLOCKED);
        } else if (result instanceof AuthResult.LoginDisabled) {
            fail(req, resp, LOGIN_DISABLED);
        } else if (result instanceof AuthResult.LinkRequired) {
            Realms.setRequestedRealm(realmId, session);
            fail(req, resp, LINK_REQUIRED);
        } else {
            fail(req, resp, LOGIN_ERROR);
        }
    }

    /** Back to the login page, carrying the message it should show. */
    private static void fail(HttpServletRequest req, HttpServletResponse resp, String messageKey) throws IOException {
        TargetUrlCache.markOidcCallbackFailure(req.getSession(true), messageKey);
        redirect(req, resp, "login");
    }

    /** Not through encodeRedirectURL. */
    private static void redirect(HttpServletRequest req, HttpServletResponse resp, String location) throws IOException {
        resp.sendRedirect(applicationPath(req.getContextPath(), location));
    }

    /** The address of {@code location} inside this application — never elsewhere. */
    static String applicationPath(String contextPath, String location) {
        String path = (location != null) ? location : "";
        if (path.startsWith("/") || path.startsWith("\\")) {
            path = "";
        }
        return (contextPath != null ? contextPath : "") + "/" + path;
    }

    private static String parameter(HttpServletRequest req, String name) {
        String value = req.getParameter(name);
        return (value == null || value.isBlank()) ? null : value;
    }
}
