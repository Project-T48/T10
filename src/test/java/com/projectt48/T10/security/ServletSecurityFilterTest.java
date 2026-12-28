package com.projectt48.T10.security;

import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import com.projectt48.T10.api.Accounts;
import com.projectt48.T10.api.Admin;
import com.projectt48.T10.api.Arrival;
import com.projectt48.T10.api.Auth;
import com.projectt48.T10.api.Orders;
import com.projectt48.T10.api.Realms;
import com.projectt48.T10.api.Tokens;
import com.projectt48.T10.context.AppContext;
import com.projectt48.T10.context.SecurityContext;
import com.projectt48.T10.enums.PendingOrderType;
import com.projectt48.T10.enums.Role;
import com.projectt48.T10.enums.RouteAccess;
import com.projectt48.T10.enums.ServletDenial;
import com.projectt48.T10.enums.SessionTimeout;
import com.projectt48.T10.functions.I18n;
import com.projectt48.T10.interfaces.AccountRealm;
import com.projectt48.T10.interfaces.AuthResult;
import com.projectt48.T10.exceptions.DatabaseAccessException;
import com.projectt48.T10.internal.ProblemBody;
import com.projectt48.T10.service.UserService;
import com.projectt48.T10.testing.AppContextTestBase;
import com.projectt48.T10.testing.FakeHttp;
import com.projectt48.T10.testing.FakeHttpSession;
import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.ServletRequest;
import jakarta.servlet.ServletResponse;
import jakarta.servlet.http.HttpServlet;
import jakarta.servlet.http.HttpSession;
import java.time.Duration;
import java.util.Locale;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Tag;

import java.nio.charset.StandardCharsets;
import java.sql.SQLException;
import java.util.ArrayList;
import java.util.Base64;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import static org.junit.jupiter.api.Assertions.assertNotEquals;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * The HTTP boundary end to end, on fake requests: the session rules and the protected-servlet guard,
 * in the order the filter runs them (the Vaadin tab check: T10-vaadin's VaadinFrontEndFilterTest).
 */
@Tag("access")
@Tag("slow")
class ServletSecurityFilterTest extends AppContextTestBase {

    private static final String PASSWORD = "MotDePasse2024!";
    private static final long MINUTE = 60_000L;

    /** An application servlet reserved to visitors logged into the default realm. */
    @AccountRealm(access = RouteAccess.PRIVATE)
    static class PrivateServlet extends HttpServlet {
    }

    /**
     * An application servlet open to anyone: the filter lets it through, and what it throws comes
     * back up.
     */
    @AccountRealm(access = RouteAccess.PUBLIC)
    static class PublicServlet extends HttpServlet {
    }

    private static final class RecordingChain implements FilterChain {
        private boolean reached;

        @Override
        public void doFilter(ServletRequest request, ServletResponse response) {
            reached = true;
        }
    }

    private final ServletSecurityFilter filter = new ServletSecurityFilter();

    @AfterEach
    void restoreDefaults() {
        // Persisted per realm (the configuration database, whose test file outlives the JVM).
        Realms.setSessionTimeout(HOST_REALM, SessionTimeout.DEFAULT);
    }

    private static String registerOnHost() {
        String email = "filter-" + UUID.randomUUID() + "@example.com";
        Accounts.registerAccount(HOST_REALM, email, "u-" + UUID.randomUUID(), PASSWORD)
                .orElseThrow(() -> new AssertionError("Creating the test account failed")).idUser();
        return email;
    }

    /** An account owing nothing: what a single request (HTTP Basic) needs to go through. */
    private static String registerReadyOnHost() {
        String email = registerOnHost();
        firstKeysNoted(HOST_REALM, Accounts.idUserForRescue(HOST_REALM, email).orElseThrow().idUser());
        return email;
    }

    private static void loginOnHost(HttpSession session) {
        signedIn(Auth.login(HOST_REALM, registerOnHost(), PASSWORD, null, null, session), HOST_REALM, session);
    }

    private RecordingChain run(FakeHttp.Request request, FakeHttp.Response response) throws Exception {
        RecordingChain chain = new RecordingChain();
        filter.doFilter(request.build(), response.build(), chain);
        return chain;
    }

    @Test
    @DisplayName("Work queued for after the response runs as the filter lets go, the response sent")
    void queuedWorkRunsOnceTheResponseIsSent() throws Exception {
        FakeHttp.Response response = new FakeHttp.Response();
        List<Boolean> committedWhenRun = new ArrayList<>();
        // What LoginTabReloader does from inside a login: the tabs it reloads must not ask the
        // server again before the browser has the renewed session cookie.
        FilterChain chain = (request, resp) ->
                CurrentHttpRequest.afterResponse(() -> committedWhenRun.add(response.committed()));

        filter.doFilter(new FakeHttp.Request().servlet("public", PublicServlet.class).build(), response.build(), chain);

        assertEquals(List.of(true), committedWhenRun);
    }

    @Test
    @DisplayName("A protected servlet refuses an anonymous caller with 401")
    void protectedServletRefusesAnonymous() throws Exception {
        FakeHttp.Response response = new FakeHttp.Response();

        RecordingChain chain = run(new FakeHttp.Request().session(new FakeHttpSession())
                .servlet("private", PrivateServlet.class), response);

        assertFalse(chain.reached);
        assertEquals(401, response.status());
        assertTrue(response.body().contains("\"UNAUTHORIZED\""), response.body());
        assertFalse(response.header("WWW-Authenticate").contains("invalid_token"));
        // Found on the runtime walkthrough: announcing Basic made the browser open its own login
        // box, then replay what was typed there after a logout.
        assertFalse(response.header("WWW-Authenticate").contains("Basic"), response.header("WWW-Authenticate"));
    }

    /** Registered after the scan of the start, and declared by nobody. */
    static class UndeclaredServlet extends HttpServlet {
    }

    @AccountRealm(access = RouteAccess.PRIVATE, allowCrossSite = true)
    static class OpenToOtherSitesServlet extends HttpServlet {
    }

    @Test
    @DisplayName("A servlet nothing declares is refused to everybody, a request no servlet takes goes on")
    void undeclaredServletIsRefused() throws Exception {
        FakeHttp.Response response = new FakeHttp.Response();

        RecordingChain chain = run(new FakeHttp.Request().session(new FakeHttpSession())
                .servlet("undeclared", UndeclaredServlet.class), response);

        assertFalse(chain.reached);
        assertEquals(500, response.status());
        assertTrue(run(new FakeHttp.Request().session(new FakeHttpSession()), new FakeHttp.Response()).reached);
    }

    @Test
    @DisplayName("A page of another site does not write with its visitor's session, unless the servlet says so")
    void anotherSiteDoesNotWrite() throws Exception {
        HttpSession session = new FakeHttpSession();
        loginOnHost(session);
        FakeHttp.Response refused = new FakeHttp.Response();

        assertFalse(run(from(session, "Sec-Fetch-Site", "cross-site", PrivateServlet.class), refused).reached);
        assertEquals(403, refused.status());
        assertTrue(refused.body().contains("\"CROSS_SITE\""), refused.body());
        assertFalse(run(from(session, "Origin", "https://evil.example", PrivateServlet.class), new FakeHttp.Response()).reached);

        assertTrue(run(from(session, "Sec-Fetch-Site", "same-origin", PrivateServlet.class), new FakeHttp.Response()).reached);
        assertTrue(run(from(session, "Origin", "https://app.example:8443", PrivateServlet.class), new FakeHttp.Response()).reached);
        assertTrue(run(from(session, "Sec-Fetch-Site", "cross-site", PrivateServlet.class).method("GET"),
                new FakeHttp.Response()).reached, "A reading changes nothing");
        assertTrue(run(from(session, "Sec-Fetch-Site", "cross-site", OpenToOtherSitesServlet.class),
                new FakeHttp.Response()).reached);
    }

    private static FakeHttp.Request from(HttpSession session, String header, String value, Class<?> servlet) {
        return new FakeHttp.Request().session(session).servlet("s-" + servlet.getSimpleName(), servlet).method("POST")
                .header("Host", "app.example").header(header, value);
    }

    @Test
    @DisplayName("A token that is sent and refused is told so, not asked to authenticate")
    void refusedTokenIsInvalidCredentials() throws Exception {
        FakeHttp.Response response = new FakeHttp.Response();

        RecordingChain chain = run(new FakeHttp.Request().servlet("private", PrivateServlet.class)
                .header("Authorization", "Bearer t10_inconnu_" + UUID.randomUUID().toString().replace("-", "")), response);

        assertFalse(chain.reached);
        assertEquals(401, response.status());
        // Found on the runtime walkthrough: a revoked token was answered "Authentication required".
        assertTrue(response.body().contains("\"INVALID_TOKEN\""), response.body());
        assertTrue(response.header("WWW-Authenticate").contains("error=\"invalid_token\""));
    }

    @Test
    @DisplayName("A wrong Basic password and an unknown account get the same answer")
    void wrongBasicPasswordIsInvalidCredentials() throws Exception {
        FakeHttp.Response wrongPassword = new FakeHttp.Response();
        FakeHttp.Response unknownAccount = new FakeHttp.Response();

        run(basic(registerOnHost(), "not-the-right-password"), wrongPassword);
        run(basic("unknown-" + UUID.randomUUID() + "@example.com", PASSWORD), unknownAccount);

        assertEquals(401, wrongPassword.status());
        assertTrue(wrongPassword.body().contains("\"INVALID_CREDENTIALS\""), wrongPassword.body());
        assertEquals(wrongPassword.body(), unknownAccount.body(),
                "Nothing must distinguish an unknown account from a wrong password");
    }

    @Test
    @DisplayName("A blocked account's Basic call is told 403 ACCOUNT_BLOCKED with the right password, and nothing else")
    void blockedAccountBasicCallIsTold() throws Exception {
        String email = registerOnHost();
        String idUser = Accounts.idUserForRescue(HOST_REALM, email).orElseThrow().idUser();
        Admin.blockAccountWithoutProof(HOST_REALM, idUser, "filter-test", Duration.ofMinutes(1));
        try {
            FakeHttp.Response rightPassword = new FakeHttp.Response();
            RecordingChain chain = run(basic(email, PASSWORD), rightPassword);

            assertFalse(chain.reached);
            assertEquals(403, rightPassword.status());
            assertTrue(rightPassword.body().contains("\"ACCOUNT_BLOCKED\""), rightPassword.body());

            // After the right one, so the brute-force delay does not answer first.
            FakeHttp.Response wrongPassword = new FakeHttp.Response();
            RecordingChain refused = run(basic(email, "not-the-right-password"), wrongPassword);

            // Code review 0.0.155: a wrong password must not learn that the account exists and is
            // blocked.
            assertFalse(refused.reached);
            assertEquals(401, wrongPassword.status());
            assertTrue(wrongPassword.body().contains("\"INVALID_CREDENTIALS\""), wrongPassword.body());
        } finally {
            Admin.unblockAccountWithoutProof(HOST_REALM, idUser);
        }
    }

    @Test
    @DisplayName("A refused Basic call leaves no session behind")
    void refusedBasicCallCreatesNoSession() throws Exception {
        FakeHttp.Request request = basic(registerOnHost(), "not-the-right-password");

        run(request, new FakeHttp.Response());

        // Code review 0.0.155: the session was created before the password was looked at.
        assertNull(request.currentSession(), "A wrong password must not leave a session in the container");
    }

    @Test
    @DisplayName("A blocked account's token is told 403 only with its right secret")
    void blockedAccountTokenWithAWrongSecretIsInvalid() throws Exception {
        String idUser = Accounts.idUserForRescue(HOST_REALM, registerOnHost()).orElseThrow().idUser();
        String token = Tokens.issueWithoutProof(HOST_REALM, idUser, "ci", null, null).token();
        Admin.blockAccountWithoutProof(HOST_REALM, idUser, "filter-test", Duration.ofMinutes(1));
        try {
            String forged = token.substring(0, token.lastIndexOf('_') + 1) + "x".repeat(32);
            FakeHttp.Response response = new FakeHttp.Response();

            run(new FakeHttp.Request().servlet("private", PrivateServlet.class)
                    .header("Authorization", "Bearer " + forged), response);

            assertEquals(401, response.status());
            assertTrue(response.body().contains("\"INVALID_TOKEN\""), response.body());
        } finally {
            Admin.unblockAccountWithoutProof(HOST_REALM, idUser);
        }
    }

    @Test
    @DisplayName("A blocked account's token is told 403 ACCOUNT_BLOCKED")
    void blockedAccountTokenIsTold() throws Exception {
        String idUser = Accounts.idUserForRescue(HOST_REALM, registerOnHost()).orElseThrow().idUser();
        String token = Tokens.issueWithoutProof(HOST_REALM, idUser, "ci", null, null).token();
        Admin.blockAccountWithoutProof(HOST_REALM, idUser, "filter-test", Duration.ofMinutes(1));
        try {
            FakeHttp.Response response = new FakeHttp.Response();

            RecordingChain chain = run(new FakeHttp.Request().servlet("private", PrivateServlet.class)
                    .header("Authorization", "Bearer " + token), response);

            assertFalse(chain.reached);
            assertEquals(403, response.status());
            assertTrue(response.body().contains("\"ACCOUNT_BLOCKED\""), response.body());
        } finally {
            Admin.unblockAccountWithoutProof(HOST_REALM, idUser);
        }
    }

    private static FakeHttp.Request basic(String email, String password) {
        String credentials = Base64.getEncoder()
                .encodeToString((email + ":" + password).getBytes(StandardCharsets.UTF_8));
        return new FakeHttp.Request().servlet("private", PrivateServlet.class)
                .header("Authorization", "Basic " + credentials);
    }

    @Test
    @DisplayName("A logged-in session reaches a protected servlet, and the call counts as activity on its realm")
    void protectedServletLetsTheSessionThrough() throws Exception {
        HttpSession session = new FakeHttpSession();
        loginOnHost(session);
        long earlier = System.currentTimeMillis() - 2 * MINUTE;
        session.setAttribute(RealmIdleExpiry.activityAttribute(HOST_REALM), earlier);

        RecordingChain chain = run(new FakeHttp.Request().session(session).servlet("private", PrivateServlet.class),
                new FakeHttp.Response());

        assertTrue(chain.reached);
        assertTrue(RealmIdleExpiry.lastActivity(session, HOST_REALM) > earlier);
    }

    /** An account whose next login owes its arrival: an order placed, collected at that login. */
    private static String registerOwingAnOrder() {
        String email = registerOnHost();
        HttpSession first = new FakeHttpSession();
        signedIn(Auth.login(HOST_REALM, email, PASSWORD, null, null, first), HOST_REALM, first);
        Orders.ask(HOST_REALM, PendingOrderType.resetKey, first);
        Auth.logout(HOST_REALM, first);
        return email;
    }

    @Test
    @DisplayName("A session held at its arrival is refused 403 arrival_due, then let through once it is done")
    void heldSessionIsRefusedUntilTheArrivalIsDone() throws Exception {
        String email = registerOwingAnOrder();
        HttpSession session = new FakeHttpSession();
        assertInstanceOf(AuthResult.ArrivalRequired.class, Auth.login(HOST_REALM, email, PASSWORD, null, null, session));
        FakeHttp.Response held = new FakeHttp.Response();

        RecordingChain refused = run(new FakeHttp.Request().session(session).servlet("private", PrivateServlet.class), held);

        assertFalse(refused.reached, "A login owing its arrival must reach nothing of the application");
        assertEquals(403, held.status());
        assertTrue(held.body().contains("\"ARRIVAL_DUE\""), held.body());

        Orders.keysToNote(HOST_REALM, session);
        Orders.keysNoted(HOST_REALM, session);
        Arrival.done(HOST_REALM, session);
        RecordingChain through = run(new FakeHttp.Request().session(session).servlet("private", PrivateServlet.class),
                new FakeHttp.Response());

        assertTrue(through.reached);
    }

    @Test
    @DisplayName("A Basic call for an account owing its arrival is refused, and leaves no session")
    void basicCallOwingTheArrivalIsRefused() throws Exception {
        FakeHttp.Request request = basic(registerOwingAnOrder(), PASSWORD);
        FakeHttp.Response response = new FakeHttp.Response();

        RecordingChain chain = run(request, response);

        assertFalse(chain.reached);
        assertEquals(403, response.status());
        assertTrue(response.body().contains("\"ARRIVAL_DUE\""), response.body());
        assertNull(request.currentSession(), "Nothing owed can be gone through by a single request");
    }

    @Test
    @DisplayName("A database failure while answering ends the request with 503 and a Retry-After — never a guess")
    void databaseFailureAnswers503() throws Exception {
        FakeHttp.Response response = new FakeHttp.Response();
        // Wrapped, as a servlet lets it out: the filter looks through the causes.
        FilterChain failing = (request, resp) -> {
            throw new ServletException(new DatabaseAccessException("[T10] database unavailable",
                    new SQLException("Database unavailable (simulated)", "08001")));
        };

        filter.doFilter(new FakeHttp.Request().servlet("public", PublicServlet.class).build(), response.build(), failing);

        assertEquals(503, response.status());
        assertTrue(response.body().contains("\"UNAVAILABLE\""), response.body());
        assertEquals(String.valueOf(ServletSecurityFilter.OUTAGE_RETRY_AFTER_SECONDS), response.header("Retry-After"));
    }

    @Test
    @DisplayName("Any other failure goes up as it is")
    void otherFailuresGoUp() {
        FilterChain failing = (request, resp) -> {
            throw new IllegalStateException("something else");
        };

        assertThrows(IllegalStateException.class, () -> filter.doFilter(
                new FakeHttp.Request().servlet("public", PublicServlet.class).build(), new FakeHttp.Response().build(), failing));
    }

    @Test
    @DisplayName("An HTTP Basic login renews the session id once, through the login itself")
    void basicLoginRenewsTheSessionId() throws Exception {
        String credentials = Base64.getEncoder()
                .encodeToString((registerReadyOnHost() + ":" + PASSWORD).getBytes(StandardCharsets.UTF_8));
        FakeHttp.Request request = new FakeHttp.Request().servlet("private", PrivateServlet.class)
                .header("Authorization", "Basic " + credentials);

        RecordingChain chain = run(request, new FakeHttp.Response());

        assertTrue(chain.reached);
        assertEquals(1, request.sessionIdChanges());
    }

    @Test
    @DisplayName("A Basic call that comes with a session is let through alone, the session left logged out")
    void basicCallLeavesAnExistingSessionAlone() throws Exception {
        HttpSession visitor = new FakeHttpSession();
        FakeHttp.Request request = basic(registerReadyOnHost(), PASSWORD).session(visitor);

        RecordingChain chain = run(request, new FakeHttp.Response());

        assertTrue(chain.reached);
        // Found on the runtime walkthrough: credentials a browser replayed reopened the realm, its
        // pages included, right after a logout.
        assertFalse(Auth.isAuthenticated(HOST_REALM, visitor),
                "A Basic call must not log in the visitor's session");
        assertEquals(0, request.sessionIdChanges());
    }

    @Test
    @DisplayName("A Basic call for an account with a second factor is told so, and nothing is recorded")
    void basicCallOwingASecondFactorIsTold() throws Exception {
        UserService users = AppContext.get().getUserService();
        String email = "filter-otp-" + UUID.randomUUID() + "@example.com";
        users.registerNewAccount(HOST_REALM, email, "u-" + UUID.randomUUID(), PASSWORD,
                users.generateNew2FaSecret(), Role.USER);
        HttpSession visitor = new FakeHttpSession();
        FakeHttp.Response response = new FakeHttp.Response();

        RecordingChain chain = run(basic(email, PASSWORD).session(visitor), response);

        assertFalse(chain.reached);
        assertEquals(403, response.status());
        assertTrue(response.body().contains("\"SECOND_FACTOR_REQUIRED\""), response.body());
        assertTrue(Auth.getAuthenticatedRealms(visitor).isEmpty());
        assertEquals(SecurityContext.AuthStatus.ANONYMOUS,
                SecurityContext.getHttp(visitor, AppContext.get().getConfig(HOST_REALM), HOST_REALM).getStatus(),
                "No code wait must remain in the session");
    }

    @Test
    @DisplayName("A token holding ADMIN opens an endpoint that asks USER")
    void adminTokenOpensAUserEndpoint() throws Exception {
        String idUser = Accounts.idUserForRescue(HOST_REALM, registerOnHost()).orElseThrow().idUser();
        AppContext.get().getRoleService().setRoles(HOST_REALM, idUser, Set.of(Role.ADMIN));
        String token = Tokens.issueWithoutProof(HOST_REALM, idUser, "admin-seul",
                com.projectt48.T10.security.T10Permissions.permissionsOfShipped(Role.ADMIN.id()), null).token();

        // PrivateServlet asks the default, USER.
        RecordingChain chain = run(new FakeHttp.Request().servlet("private", PrivateServlet.class)
                .header("Authorization", "Bearer " + token), new FakeHttp.Response());

        assertTrue(chain.reached, "ADMIN includes USER");
    }

    @Test
    @DisplayName("A remembered password does not excuse a page of another site; a token does")
    void onlyATokenExcusesAnotherSite() throws Exception {
        FakeHttp.Response refused = new FakeHttp.Response();
        assertFalse(run(from(new FakeHttpSession(), "Sec-Fetch-Site", "cross-site", PrivateServlet.class)
                .header("Authorization", "Basic eDp5"), refused).reached);
        assertTrue(refused.body().contains("\"CROSS_SITE\""), refused.body());

        FakeHttp.Response read = new FakeHttp.Response();
        run(from(new FakeHttpSession(), "Sec-Fetch-Site", "cross-site", PrivateServlet.class)
                .header("Authorization", "Bearer t10_x"), read);
        assertTrue(read.body().contains("\"INVALID_TOKEN\""), read.body());
    }

    @Test
    @DisplayName("A refusal has T10-rest's form: a type and a code for the program, a title in the caller's language")
    void aRefusalIsAProblem() throws Exception {
        FakeHttp.Response response = new FakeHttp.Response();
        run(new FakeHttp.Request().servlet("private", PrivateServlet.class).header("Accept-Language", "it-IT"), response);

        JsonObject body = JsonParser.parseString(response.body()).getAsJsonObject();
        assertEquals("application/problem+json", response.contentType());
        assertEquals("urn:t10:problem:unauthorized", body.get("type").getAsString());
        assertEquals("UNAUTHORIZED", body.get("code").getAsString());
        assertEquals(401, body.get("status").getAsInt());
        assertEquals(I18n.getInstance().get("account", "T10RestUnauthorized", Locale.ITALIAN),
                body.get("title").getAsString());
        for (ServletDenial denial : ServletDenial.values()) {
            assertNotEquals(denial.name(), ProblemBody.of(denial.getStatus(), denial.name(), denial.getTitleKey())
                    .get("title").getAsString(), "Said in words");
        }
    }

    @AccountRealm
    static class Resource {
    }

    @AccountRealm
    abstract static class ResourceBase {
    }

    @Test
    @DisplayName("@AccountRealm on what is neither a servlet nor a page is said to guard nothing")
    void annotationThatGuardsNothing() {
        assertEquals(List.of(Resource.class.getName()), T10ServletInitializer.warnOfUnguarded(
                Set.of(PrivateServlet.class, Resource.class, ResourceBase.class)));
        assertEquals(List.of(), T10ServletInitializer.warnOfUnguarded(null));
    }
}
