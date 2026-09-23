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
public class LogoutServlet extends HttpServlet {

    @Override
    protected void doGet(HttpServletRequest req, HttpServletResponse resp) throws IOException {
        HttpSession session = req.getSession(false);

        // CSRF mitigation: a GET request is trivially triggerable from a third-party site (e.g.
        // <img src="/logout">).
        if (session != null && isSameOriginRequest(req)) {
            // Every authenticated realm, not one hardcoded name.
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