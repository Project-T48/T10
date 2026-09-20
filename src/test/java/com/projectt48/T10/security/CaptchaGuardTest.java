package com.projectt48.T10.security;

import com.projectt48.T10.api.Accounts;
import com.projectt48.T10.api.Auth;
import com.projectt48.T10.api.Captcha;
import com.projectt48.T10.api.RescueKeys;
import com.projectt48.T10.context.AppContext;
import com.projectt48.T10.enums.CaptchaProvider;
import com.projectt48.T10.enums.RouteAccess;
import com.projectt48.T10.interfaces.AccountRealm;
import com.projectt48.T10.interfaces.AuthResult;
import com.projectt48.T10.interfaces.CaptchaRequiredException;
import com.projectt48.T10.testing.AppContextTestBase;
import com.projectt48.T10.testing.FakeHttp;
import com.projectt48.T10.testing.FakeHttpSession;
import jakarta.servlet.http.HttpServlet;
import jakarta.servlet.http.HttpSession;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.nio.charset.StandardCharsets;
import java.util.Base64;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * The realm's captcha, required where the account operations happen rather than only in front of
 * T10's own forms: a login, an account creation, a rescue-key check — for any HTTP request, unless
 * it solved the captcha or the servlet it reached declared {@code captchaExempt}.
 * <p>
 * The navigation guard's side — which realm's captcha the login page shows — needs a running
 * Vaadin service and is left to runtime checks.
 */
class CaptchaGuardTest extends AppContextTestBase {

    private static final String PASSWORD = "MotDePasse2024!";

    @AccountRealm(access = RouteAccess.PRIVATE)
    static class GuardedServlet extends HttpServlet {
    }

    @AccountRealm(access = RouteAccess.PRIVATE, captchaExempt = true)
    static class ExemptServlet extends HttpServlet {
    }

    private HttpSession session;

    @BeforeEach
    void captchaOnTheHostRealm() {
        AppContext.get().setCaptchaConfig(HOST_REALM, CaptchaProvider.ALTCHA, "site", "secret");
        session = new FakeHttpSession();
    }

    @AfterEach
    void restore() {
        // Persisted (confCaptchaConfig): left on, every later login in the test run would need a captcha.
        AppContext.get().resetCaptchaConfig(HOST_REALM);
        CurrentHttpRequest.set(null);
    }

    /** Outside any request: the application's own code, which the captcha does not concern. */
    private static String registerOnHost() {
        String email = "captcha-" + UUID.randomUUID() + "@example.com";
        Accounts.registerAccount(HOST_REALM, email, "u-" + UUID.randomUUID(), PASSWORD)
                .orElseThrow(() -> new AssertionError("La création du compte de test a échoué")).idUser();
        return email;
    }

    private void insideARequest() {
        CurrentHttpRequest.set(new FakeHttp.Request().session(session).build());
    }

    @Test
    @DisplayName("A login from a request that has not solved the captcha is refused, before the credentials")
    void loginNeedsTheCaptcha() {
        String email = registerOnHost();
        insideARequest();

        assertInstanceOf(AuthResult.CaptchaRequired.class,
                Auth.login(HOST_REALM, email, "not-the-password", null, null, session));
        assertInstanceOf(AuthResult.CaptchaRequired.class,
                Auth.login(HOST_REALM, email, PASSWORD, null, null, session));
        assertFalse(Auth.isAuthenticated(HOST_REALM, session));
    }

    @Test
    @DisplayName("Once the session solved it, the login goes through")
    void solvedCaptchaLetsTheLoginThrough() {
        String email = registerOnHost();
        insideARequest();
        Captcha.markPassed(HOST_REALM, session);

        assertInstanceOf(AuthResult.Success.class, Auth.login(HOST_REALM, email, PASSWORD, null, null, session));
    }

    @Test
    @DisplayName("Code running outside any request is not asked for a captcha")
    void outsideARequestNoCaptcha() {
        String email = registerOnHost();

        assertInstanceOf(AuthResult.Success.class, Auth.login(HOST_REALM, email, PASSWORD, null, null, session));
    }

    @Test
    @DisplayName("A realm without a captcha asks for nothing")
    void realmWithoutCaptcha() {
        insideARequest();

        assertFalse(CaptchaGuard.isRequired(TECHNICAL_REALM, session));
        assertTrue(CaptchaGuard.isRequired(HOST_REALM, session));
    }

    @Test
    @DisplayName("Creating an account from a request that has not solved the captcha throws")
    void registrationNeedsTheCaptcha() {
        insideARequest();

        assertThrows(CaptchaRequiredException.class, () -> Accounts.registerAccount(HOST_REALM,
                "captcha-" + UUID.randomUUID() + "@example.com", "u-" + UUID.randomUUID(), PASSWORD));
    }

    @Test
    @DisplayName("A rescue-key check needs the captcha from an anonymous request, not from a logged-in session")
    void recoveryNeedsTheCaptchaWhenAnonymous() {
        String email = registerOnHost();
        String idUser = Accounts.idUserForRescue(HOST_REALM, email).orElseThrow().idUser();

        CurrentHttpRequest.set(new FakeHttp.Request().session(new FakeHttpSession()).build());
        assertThrows(CaptchaRequiredException.class,
                () -> RescueKeys.verifyRescueKey(HOST_REALM, idUser, "not-a-key", false));

        CurrentHttpRequest.set(null);
        assertInstanceOf(AuthResult.Success.class, Auth.login(HOST_REALM, email, PASSWORD, null, null, session));
        insideARequest();
        // Logged in: confirming an operation, not recovering an account — the key is just wrong.
        assertFalse(RescueKeys.verifyRescueKey(HOST_REALM, idUser, "not-a-key", false));
    }

    @Test
    @DisplayName("HTTP Basic on a servlet that did not opt out is refused while the captcha is on")
    void basicLoginOnAGuardedServletIsRefused() throws Exception {
        FakeHttp.Response response = new FakeHttp.Response();
        boolean[] reached = {false};

        new ServletSecurityFilter().doFilter(basic(registerOnHost()).servlet("guarded", GuardedServlet.class).build(),
                response.build(), (rq, rs) -> reached[0] = true);

        assertFalse(reached[0]);
        // 403, not 401: a 401 tells the client to send its credentials again, which cannot help — and
        // saying why leaks nothing, the captcha being checked before the password.
        assertEquals(403, response.status());
        assertTrue(response.body().contains("\"captcha_required\""), response.body());
    }

    @Test
    @DisplayName("HTTP Basic on a servlet declaring captchaExempt goes through")
    void basicLoginOnAnExemptServletGoesThrough() throws Exception {
        boolean[] reached = {false};

        new ServletSecurityFilter().doFilter(basic(registerOnHost()).servlet("exempt", ExemptServlet.class).build(),
                new FakeHttp.Response().build(), (rq, rs) -> reached[0] = true);

        assertTrue(reached[0]);
    }

    private static FakeHttp.Request basic(String email) {
        String credentials = Base64.getEncoder()
                .encodeToString((email + ":" + PASSWORD).getBytes(StandardCharsets.UTF_8));
        return new FakeHttp.Request().header("Authorization", "Basic " + credentials);
    }
}
