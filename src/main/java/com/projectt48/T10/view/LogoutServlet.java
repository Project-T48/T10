package com.projectt48.T10.view;

import com.projectt48.T10.api.Auth;
import com.projectt48.T10.api.Oidc;
import com.projectt48.T10.interfaces.AccountRealm;
import com.projectt48.T10.records.OidcSignIn;
import com.projectt48.logFacility.LogAPI;
import jakarta.servlet.annotation.WebServlet;
import jakarta.servlet.http.HttpServlet;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import jakarta.servlet.http.HttpSession;

import java.io.IOException;
import java.net.URI;
import java.util.List;
import java.util.Optional;

import static com.projectt48.T10.enums.RouteAccess.PUBLIC;

@WebServlet("/logout")
@AccountRealm(access = PUBLIC)
public class LogoutServlet extends HttpServlet {

    @Override
    protected void doGet(HttpServletRequest req, HttpServletResponse resp) throws IOException {
        HttpSession session = req.getSession(false);
        String targetUrl = req.getContextPath() + "/login";

        // CSRF mitigation: a GET request is trivially triggerable from a third-party site (e.g.
        // <img src="/logout">).
        if (session != null && isSameOriginRequest(req)) {
            // Read before the session goes: which providers signed this browser in.
            List<OidcSignIn> signIns = Oidc.signInsOf(session);
            Optional<Oidc.EndSession> endSession = Optional.empty();
            try {
                endSession = Oidc.endSessions(signIns, absoluteUrl(req, "/login"));
            } catch (RuntimeException unavailable) {
                // T10's own sign-out never depends on the provider's.
                LogAPI.warn("LogoutServlet", "[T10] Sign-out at the provider skipped: " + unavailable.getMessage());
            }

            // Every authenticated realm, not one hardcoded name.
            Auth.logoutAll(session);
            session.invalidate();

            // A provider still holding its own session would sign the same person in again without
            // a word: the login page asks first (« Continuer en tant que … »).
            if (!signIns.isEmpty()) {
                Oidc.rememberAfterSignOut(req.getSession(true), signIns, endSession);
            }
            if (endSession.isPresent()) {
                targetUrl = endSession.get().url();
            }
        }

        // Not through encodeRedirectURL: a session id put in the path (/login;jsessionid=…) is read
        // by Vaadin's router as part of the route's name, which then does not exist (see
        // OidcCallbackServlet#redirect).
        resp.sendRedirect(targetUrl);
    }

    @Override
    protected void doPost(HttpServletRequest req, HttpServletResponse resp) throws IOException {
        doGet(req, resp);
    }

    /** This application's address for {@code path}, as the provider must send the browser back to it. */
    static String absoluteUrl(HttpServletRequest req, String path) {
        String scheme = req.getScheme();
        int port = req.getServerPort();
        boolean defaultPort = ("http".equals(scheme) && port == 80) || ("https".equals(scheme) && port == 443);
        return scheme + "://" + req.getServerName() + (defaultPort ? "" : ":" + port)
                + (req.getContextPath() != null ? req.getContextPath() : "") + path;
    }

    private boolean isSameOriginRequest(HttpServletRequest req) {
        String referer = req.getHeader("Referer");
        if (referer == null || referer.isBlank()) {
            return true;
        }
        try {
            String refererHost = URI.create(referer).getHost();
            return refererHost == null || refererHost.equalsIgnoreCase(req.getServerName());
        } catch (Exception e) {
            return true;
        }
    }
}
