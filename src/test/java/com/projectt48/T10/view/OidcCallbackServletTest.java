package com.projectt48.T10.view;

import com.projectt48.T10.api.Auth;
import com.projectt48.T10.api.Oidc;
import com.projectt48.T10.testing.AppContextTestBase;
import com.projectt48.T10.testing.FakeHttp;
import com.projectt48.T10.testing.FakeHttpSession;
import jakarta.servlet.http.HttpSession;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.util.List;
import java.util.Optional;

import static org.junit.jupiter.api.Assertions.assertEquals;

/**
 * The OIDC return point as a plain servlet: every failure lands on the login page with a message
 * that says nothing about which check failed, and nothing leads outside the application.
 * <p>
 * A successful return needs a real provider (code exchange, signed ID token) and is left to runtime
 * checks.
 */
class OidcCallbackServletTest extends AppContextTestBase {

    private static FakeHttp.Response call(FakeHttp.Request request) throws IOException {
        FakeHttp.Response response = new FakeHttp.Response();
        new OidcCallbackServlet().doGet(request.build(), response.build());
        return response;
    }

    @Test
    @DisplayName("A provider error goes back to the login page with the undetailed login error")
    void providerErrorGoesToLogin() throws IOException {
        HttpSession session = new FakeHttpSession();

        FakeHttp.Response response = call(new FakeHttp.Request().session(session)
                .query("realmId=" + HOST_REALM + "&providerId=google&error=access_denied"));

        assertEquals(302, response.status());
        assertEquals("/login", response.header("Location"));
        assertEquals(Optional.of("T10SnackbarAccountLoginError"), Oidc.consumeCallbackFailure(session));
    }

    @Test
    @DisplayName("A return that does not name its realm says the login was cancelled")
    void missingRealmSaysCancelled() throws IOException {
        HttpSession session = new FakeHttpSession();

        FakeHttp.Response response = call(new FakeHttp.Request().session(session).query("code=c&state=s"));

        assertEquals("/login", response.header("Location"));
        assertEquals(Optional.of("T10OidcCallbackCancelled"), Oidc.consumeCallbackFailure(session));
    }

    @Test
    @DisplayName("A state that was never issued is refused, and nobody is logged in")
    void unknownStateIsRefused() throws IOException {
        HttpSession session = new FakeHttpSession();

        FakeHttp.Response response = call(new FakeHttp.Request().session(session)
                .query("realmId=" + HOST_REALM + "&providerId=google&code=c&state=forged"));

        assertEquals("/login", response.header("Location"));
        assertEquals(Optional.of("T10SnackbarAccountLoginError"), Oidc.consumeCallbackFailure(session));
        assertEquals(List.of(), Auth.getAuthenticatedRealms(session));
    }

    @Test
    @DisplayName("The failure message is shown once")
    void failureMessageIsOneShot() throws IOException {
        HttpSession session = new FakeHttpSession();
        call(new FakeHttp.Request().session(session).query("code=c&state=s"));

        Oidc.consumeCallbackFailure(session);

        assertEquals(Optional.empty(), Oidc.consumeCallbackFailure(session));
    }

    @Test
    @DisplayName("The redirect never carries the session id, even for a browser without a session cookie")
    void redirectCarriesNoSessionId() throws IOException {
        FakeHttp.Response response = new FakeHttp.Response().rewritesUrls();

        new OidcCallbackServlet().doGet(new FakeHttp.Request().session(new FakeHttpSession())
                .query("code=c&state=s").build(), response.build());

        // A container rewriting it would send login;jsessionid=…, a route Vaadin does not have.
        assertEquals("/login", response.header("Location"));
    }

    @Test
    @DisplayName("Redirects stay inside the application, whatever the return location holds")
    void redirectsStayInside() {
        assertEquals("/admin?tab=users", OidcCallbackServlet.applicationPath("", "admin?tab=users"));
        assertEquals("/app/", OidcCallbackServlet.applicationPath("/app", ""));
        // Shaped like another site: replaced by the application's root.
        assertEquals("/", OidcCallbackServlet.applicationPath("", "//other-site.example"));
        assertEquals("/", OidcCallbackServlet.applicationPath("", "\\\\other-site.example"));
    }
}
