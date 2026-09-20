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
 * <p>
 * A servlet rather than a Vaadin view: what happens here — checking the state, exchanging the
 * code, opening the session, renewing its id — is security, and none of it needs a screen. The
 * browser gets a plain redirect: to where it was heading on success, to the login page otherwise,
 * where Oidc#consumeCallbackFailure puts the message on screen.
 * <p>
 * PUBLIC: the visitor is by definition not authenticated yet. The session id is renewed by the
 * login itself (SecurityContext, through the request ServletSecurityFilter holds).
 */
@WebServlet("/oidc-callback")
@AccountRealm(access = PUBLIC)
public class OidcCallbackServlet extends HttpServlet {

    /** The message for a known realm whose OIDC return failed — deliberately undetailed. */
    private static final String LOGIN_ERROR = "T10SnackbarAccountLoginError";

    /** The message when the return does not even name its realm. */
    private static final String CANCELLED = "T10OidcCallbackCancelled";

    /** Where a probe's return lands: the admin panel, which reads what it found and shows it. */
    private static final String PROBE_RETURN = "adminCenter";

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

        AuthResult result;
        try {
            result = Oidc.handleOidcCallback(realmId, providerId, code, state, session);
        } catch (RuntimeException e) {
            // A realm or provider in the address that does not exist here: refused like any other
            // failed return, without saying which part was wrong.
            LogAPI.warn("OidcCallbackServlet", "[T10] Retour OIDC refusé pour " + realmId + "/" + providerId
                    + " : " + e.getMessage());
            result = null;
        }

        if (result instanceof AuthResult.Success) {
            redirect(req, resp, Realms.consumeReturnLocation(realmId, session));
        } else if (result instanceof AuthResult.AwaitingOtp) {
            // The account has a second factor, and the provider is no substitute for it: the login
            // page picks the session up where it stands and shows the code step (see loginView).
            Realms.setRequestedRealm(realmId, session);
            redirect(req, resp, "login");
        } else {
            fail(req, resp, LOGIN_ERROR);
        }
    }

    /** Back to the login page, carrying the message it should show. */
    private static void fail(HttpServletRequest req, HttpServletResponse resp, String messageKey) throws IOException {
        TargetUrlCache.markOidcCallbackFailure(req.getSession(true), messageKey);
        redirect(req, resp, "login");
    }

    /**
     * Not through encodeRedirectURL. For a browser that has no session cookie yet — a fresh private
     * window — the container would put the session id in the path, {@code /login;jsessionid=…}, and
     * Vaadin's router read that whole segment as the route's name: "Couldn't find route" under
     * Quarkus. A Vaadin application needs cookies anyway, and an id in an address ends up in history
     * and logs.
     */
    private static void redirect(HttpServletRequest req, HttpServletResponse resp, String location) throws IOException {
        resp.sendRedirect(applicationPath(req.getContextPath(), location));
    }

    /**
     * The address of {@code location} inside this application — never elsewhere.
     * <p>
     * A return location is recorded by T10 from a route path, so it never starts with a slash. One
     * that does ({@code //other-site}, or a backslash browsers read the same way) would turn the
     * redirect into a jump to another site: it is replaced by the application's root.
     */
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
