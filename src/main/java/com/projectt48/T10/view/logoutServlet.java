package com.projectt48.T10.view;

import com.projectt48.T10.api.Auth;
import com.projectt48.T10.interfaces.AccountRealm;
import jakarta.servlet.annotation.WebServlet;
import jakarta.servlet.http.HttpServlet;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import jakarta.servlet.http.HttpSession;

import java.io.IOException;
import java.net.URI;

import static com.projectt48.T10.enums.RouteAccess.PUBLIC;

@WebServlet("/logout")
@AccountRealm(access = PUBLIC)
public class logoutServlet extends HttpServlet {


    @Override
    protected void doGet(HttpServletRequest req, HttpServletResponse resp) throws IOException {
        HttpSession session = req.getSession(false);

        // CSRF mitigation: a GET request is trivially triggerable from a third-party site
        // (e.g. <img src="/logout">). Only invalidate if the Referer header matches this
        // app's origin. No Referer (direct nav, privacy-respecting client) is let through —
        // worst case is a forced logout, not a data leak.
        if (session != null && isSameOriginRequest(req)) {
            // Every authenticated realm, not one hardcoded name. The session is invalidated
            // immediately below either way, but logging out of a single realm called
            // "DEFAULT_REALM" left the per-realm bookkeeping of every other realm untouched — and
            // that name is a literal, not necessarily a realm this installation actually has.
            Auth.logoutAll(session);

            session.invalidate();
        }

        String targetUrl = req.getContextPath() + "/login";
        // Not through encodeRedirectURL: a session id put in the path (/login;jsessionid=…) is read
        // by Vaadin's router as part of the route's name, which then does not exist (see
        // OidcCallbackServlet#redirect).
        resp.sendRedirect(targetUrl);
    }

    @Override
    protected void doPost(HttpServletRequest req, HttpServletResponse resp) throws IOException {
        doGet(req, resp);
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