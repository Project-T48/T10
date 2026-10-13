package com.projectt48.T10.security;

import com.projectt48.T10.api.Accounts;
import com.projectt48.T10.api.Admin;
import com.projectt48.T10.api.Auth;
import com.projectt48.T10.api.Realms;
import com.projectt48.T10.api.Tokens;
import com.projectt48.T10.context.AppContext;
import com.projectt48.T10.context.SecurityContext;
import com.projectt48.T10.enums.Role;
import com.projectt48.T10.enums.RouteAccess;
import com.projectt48.T10.enums.SessionTimeout;
import com.projectt48.T10.interfaces.AccountRealm;
import com.projectt48.T10.interfaces.AuthResult;
import com.projectt48.T10.interfaces.DatabaseAccessException;
import com.projectt48.T10.service.UserService;
import com.projectt48.T10.testing.AppContextTestBase;
import com.projectt48.T10.testing.FakeHttp;
import com.projectt48.T10.testing.FakeHttpSession;
import com.vaadin.flow.server.VaadinServlet;
import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.ServletRequest;
import jakarta.servlet.ServletResponse;
import jakarta.servlet.http.HttpServlet;
import jakarta.servlet.http.HttpSession;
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

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * The HTTP boundary end to end, on fake requests: the session rules, the Vaadin tab check and the
 * protected-servlet guard, in the order the filter runs them.
 */
@Tag("access")
@Tag("slow")
class ServletSecurityFilterTest extends AppContextTestBase {

    private static final String PASSWORD = "MotDePasse2024!";
    private static final String VAADIN = "vaadinServlet";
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

    private static void loginOnHost(HttpSession session) {
        assertInstanceOf(AuthResult.Success.class,
                Auth.login(HOST_REALM, registerOnHost(), PASSWORD, null, null, session));
    }

    private static FakeHttp.Request vaadin(HttpSession session, String query) {
        return new FakeHttp.Request().method("POST").query(query).session(session)
                .servlet(VAADIN, VaadinServlet.class);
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

        filter.doFilter(vaadin(null, "v-r=uidl&v-uiId=0").build(), response.build(), chain);

        assertEquals(List.of(true), committedWhenRun);
    }

    @Test
    @DisplayName("A message from a tab nobody declared is refused before Vaadin")
    void undeclaredTabIsRefused() throws Exception {
        FakeHttp.Response response = new FakeHttp.Response();

        RecordingChain chain = run(vaadin(new FakeHttpSession(), "v-r=uidl&v-uiId=0"), response);

        assertFalse(chain.reached);
        assertEquals(200, response.status());
        assertEquals("{\"meta\":{\"sessionExpired\":true}}", response.body());
    }

    @Test
    @DisplayName("A message from a declared tab reaches Vaadin, and moves the last activity of its page's realm")
    void declaredTabGoesThrough() throws Exception {
        HttpSession session = new FakeHttpSession();
        OpenTabs.declare(session, VAADIN, 0, OpenTabs.Requirement.publicPage(HOST_REALM));
        long earlier = System.currentTimeMillis() - 2 * MINUTE;
        session.setAttribute(RealmIdleExpiry.activityAttribute(HOST_REALM), earlier);

        RecordingChain chain = run(vaadin(session, "v-r=uidl&v-uiId=0"), new FakeHttp.Response());

        assertTrue(chain.reached);
        assertTrue(RealmIdleExpiry.lastActivity(session, HOST_REALM) > earlier);
    }

    @Test
    @DisplayName("A message from a tab moves its page's realm only")
    void tabActivityCountsForItsRealmOnly() throws Exception {
        HttpSession session = new FakeHttpSession();
        OpenTabs.declare(session, VAADIN, 0, OpenTabs.Requirement.publicPage(HOST_REALM));
        long earlier = System.currentTimeMillis() - 2 * MINUTE;
        session.setAttribute(RealmIdleExpiry.activityAttribute(TECHNICAL_REALM), earlier);

        run(vaadin(session, "v-r=uidl&v-uiId=0"), new FakeHttp.Response());

        assertEquals(earlier, RealmIdleExpiry.lastActivity(session, TECHNICAL_REALM),
                "Working on a page of one realm must not keep another realm open");
    }

    @Test
    @DisplayName("A heartbeat reaches Vaadin but does not move any realm's last activity")
    void heartbeatIsNotActivity() throws Exception {
        HttpSession session = new FakeHttpSession();
        OpenTabs.declare(session, VAADIN, 0, OpenTabs.Requirement.publicPage(HOST_REALM));
        long earlier = System.currentTimeMillis() - 2 * MINUTE;
        session.setAttribute(RealmIdleExpiry.activityAttribute(HOST_REALM), earlier);

        RecordingChain chain = run(vaadin(session, "v-r=heartbeat&v-uiId=0"), new FakeHttp.Response());

        assertTrue(chain.reached);
        assertEquals(earlier, RealmIdleExpiry.lastActivity(session, HOST_REALM));
    }

    @Test
    @DisplayName("A tab whose realm is logged out is refused; its heartbeat gets 403")
    void loggedOutRealmTabIsRefused() throws Exception {
        HttpSession session = new FakeHttpSession();
        OpenTabs.declare(session, VAADIN, 0, OpenTabs.Requirement.realm(HOST_REALM, Role.GUEST));
        FakeHttp.Response response = new FakeHttp.Response();

        RecordingChain chain = run(vaadin(session, "v-r=heartbeat&v-uiId=0"), response);

        assertFalse(chain.reached);
        assertEquals(403, response.status());
    }

    @Test
    @DisplayName("A download for a tab whose realm is logged out is refused")
    void downloadForClosedTabIsRefused() throws Exception {
        HttpSession session = new FakeHttpSession();
        OpenTabs.declare(session, VAADIN, 0, OpenTabs.Requirement.realm(HOST_REALM, Role.GUEST));
        FakeHttp.Response response = new FakeHttp.Response();

        RecordingChain chain = run(new FakeHttp.Request().session(session).servlet(VAADIN, VaadinServlet.class)
                .pathInfo("/VAADIN/dynamic/resource/0/key/report.pdf"), response);

        assertFalse(chain.reached);
        assertEquals(403, response.status());
    }

    @Test
    @DisplayName("A page load and a new tab reach Vaadin: the navigation guard decides as it navigates")
    void pageLoadAndNewTabGoThrough() throws Exception {
        HttpSession session = new FakeHttpSession();

        assertTrue(run(new FakeHttp.Request().session(session).servlet(VAADIN, VaadinServlet.class).uri("/admin"),
                new FakeHttp.Response()).reached);
        assertTrue(run(vaadin(session, "v-r=init&location=admin"), new FakeHttp.Response()).reached);
    }

    @Test
    @DisplayName("Without a session, Vaadin answers for itself")
    void noSessionGoesThrough() throws Exception {
        assertTrue(run(vaadin(null, "v-r=uidl&v-uiId=0"), new FakeHttp.Response()).reached);
    }

    @Test
    @DisplayName("The session rules run first: a realm idle past its timeout closes, and its tab is refused")
    void idleRealmTabIsRefused() throws Exception {
        Realms.setSessionTimeout(HOST_REALM, SessionTimeout.FIVE_MINUTES);
        HttpSession session = new FakeHttpSession();
        loginOnHost(session);
        OpenTabs.declare(session, VAADIN, 0, OpenTabs.Requirement.realm(HOST_REALM, Role.GUEST));
        session.setAttribute(RealmIdleExpiry.activityAttribute(HOST_REALM), System.currentTimeMillis() - 6 * MINUTE);

        RecordingChain chain = run(vaadin(session, "v-r=uidl&v-uiId=0"), new FakeHttp.Response());

        assertFalse(chain.reached);
        assertFalse(Auth.isAuthenticated(HOST_REALM, session));
        assertTrue(Auth.consumeSessionExpired(HOST_REALM, session));
    }

    @Test
    @DisplayName("A protected servlet refuses an anonymous caller with 401")
    void protectedServletRefusesAnonymous() throws Exception {
        FakeHttp.Response response = new FakeHttp.Response();

        RecordingChain chain = run(new FakeHttp.Request().session(new FakeHttpSession())
                .servlet("private", PrivateServlet.class), response);

        assertFalse(chain.reached);
        assertEquals(401, response.status());
        assertTrue(response.body().contains("\"unauthorized\""), response.body());
        assertFalse(response.header("WWW-Authenticate").contains("invalid_token"));
        // Found on the runtime walkthrough: announcing Basic made the browser open its own login
        // box, then replay what was typed there after a logout.
        assertFalse(response.header("WWW-Authenticate").contains("Basic"), response.header("WWW-Authenticate"));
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
        assertTrue(response.body().contains("\"invalid_credentials\""), response.body());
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
        assertTrue(wrongPassword.body().contains("\"invalid_credentials\""), wrongPassword.body());
        assertEquals(wrongPassword.body(), unknownAccount.body(),
                "Nothing must distinguish an unknown account from a wrong password");
    }

    @Test
    @DisplayName("A blocked account's Basic call is told 403 account_blocked with the right password, and nothing else")
    void blockedAccountBasicCallIsTold() throws Exception {
        String email = registerOnHost();
        String idUser = Accounts.idUserForRescue(HOST_REALM, email).orElseThrow().idUser();
        Admin.blockAccount(HOST_REALM, idUser, "filter-test", MINUTE);
        try {
            FakeHttp.Response rightPassword = new FakeHttp.Response();
            RecordingChain chain = run(basic(email, PASSWORD), rightPassword);

            assertFalse(chain.reached);
            assertEquals(403, rightPassword.status());
            assertTrue(rightPassword.body().contains("\"account_blocked\""), rightPassword.body());

            // After the right one, so the brute-force delay does not answer first.
            FakeHttp.Response wrongPassword = new FakeHttp.Response();
            RecordingChain refused = run(basic(email, "not-the-right-password"), wrongPassword);

            // Code review 0.0.155: a wrong password must not learn that the account exists and is
            // blocked.
            assertFalse(refused.reached);
            assertEquals(401, wrongPassword.status());
            assertTrue(wrongPassword.body().contains("\"invalid_credentials\""), wrongPassword.body());
        } finally {
            Admin.unblockAccount(HOST_REALM, idUser);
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
        String token = Tokens.issue(HOST_REALM, idUser, "ci", null, null).token();
        Admin.blockAccount(HOST_REALM, idUser, "filter-test", MINUTE);
        try {
            String forged = token.substring(0, token.lastIndexOf('_') + 1) + "x".repeat(32);
            FakeHttp.Response response = new FakeHttp.Response();

            run(new FakeHttp.Request().servlet("private", PrivateServlet.class)
                    .header("Authorization", "Bearer " + forged), response);

            assertEquals(401, response.status());
            assertTrue(response.body().contains("\"invalid_credentials\""), response.body());
        } finally {
            Admin.unblockAccount(HOST_REALM, idUser);
        }
    }

    @Test
    @DisplayName("A blocked account's token is told 403 account_blocked")
    void blockedAccountTokenIsTold() throws Exception {
        String idUser = Accounts.idUserForRescue(HOST_REALM, registerOnHost()).orElseThrow().idUser();
        String token = Tokens.issue(HOST_REALM, idUser, "ci", null, null).token();
        Admin.blockAccount(HOST_REALM, idUser, "filter-test", MINUTE);
        try {
            FakeHttp.Response response = new FakeHttp.Response();

            RecordingChain chain = run(new FakeHttp.Request().servlet("private", PrivateServlet.class)
                    .header("Authorization", "Bearer " + token), response);

            assertFalse(chain.reached);
            assertEquals(403, response.status());
            assertTrue(response.body().contains("\"account_blocked\""), response.body());
        } finally {
            Admin.unblockAccount(HOST_REALM, idUser);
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
        assertTrue(response.body().contains("\"unavailable\""), response.body());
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
                .encodeToString((registerOnHost() + ":" + PASSWORD).getBytes(StandardCharsets.UTF_8));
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
        FakeHttp.Request request = basic(registerOnHost(), PASSWORD).session(visitor);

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
        assertTrue(response.body().contains("\"second_factor_required\""), response.body());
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
        String token = Tokens.issue(HOST_REALM, idUser, "admin-seul", Set.of(Role.ADMIN), null).token();

        // PrivateServlet asks the default, USER.
        RecordingChain chain = run(new FakeHttp.Request().servlet("private", PrivateServlet.class)
                .header("Authorization", "Bearer " + token), new FakeHttp.Response());

        assertTrue(chain.reached, "ADMIN includes USER");
    }
}
