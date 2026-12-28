package com.projectt48.T10.api;

import com.projectt48.T10.context.AppContext;
import com.projectt48.T10.context.SecurityContext;
import com.projectt48.T10.enums.LoginPath;
import com.projectt48.T10.enums.Role;
import com.projectt48.T10.functions.I18n;
import com.projectt48.T10.interfaces.AuthResult;
import com.projectt48.T10.records.LoginAttempt;
import com.projectt48.T10.records.UserId;
import com.projectt48.T10.records.UserSettings;
import com.projectt48.T10.security.ConnectionRegistry;
import com.projectt48.T10.testing.AppContextTestBase;
import com.projectt48.T10.testing.FakeHttpSession;
import jakarta.servlet.http.HttpSession;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Tag;

import java.util.List;
import java.util.Locale;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * The full login orchestration, exercised through the same public entry point the Vaadin views call
 * — every layer real (database, hashing, rate limiter, brute-force guard, device tokens, blocks),
 * only the servlet session faked.
 */
@Tag("authentication")
@Tag("slow")
class T10ApiLoginTest extends AppContextTestBase {

    private static final String PASSWORD = "MotDePasse2024!";

    private HttpSession session;
    private String email;
    private String idUser;

    @BeforeEach
    void createAccount() {
        session = new FakeHttpSession();
        // A fresh account per test: BruteForceGuard keys on the email, so a failed-login test would
        // otherwise throttle the next test's legitimate login.
        email = "login-" + UUID.randomUUID() + "@example.com";
        idUser = Accounts.registerAccount(HOST_REALM, email, "u-" + UUID.randomUUID(), PASSWORD)
                .orElseThrow(() -> new AssertionError("Creating the test account failed")).idUser();
    }

    /** The login, gone through to the end when it is accepted (signedIn): its arrival passed. */
    private AuthResult login(String password) {
        return pastArrival(Auth.login(HOST_REALM, email, password, null, null, session));
    }

    private AuthResult pastArrival(AuthResult result) {
        return result instanceof AuthResult.ArrivalRequired ? signedIn(result, HOST_REALM, session) : result;
    }

    @Test
    @DisplayName("Correct credentials authenticate the session")
    void correctCredentialsAuthenticate() {
        AuthResult.Success success = assertInstanceOf(AuthResult.Success.class, login(PASSWORD));

        assertEquals(idUser, success.idUser());
        assertTrue(Auth.isAuthenticated(HOST_REALM, session));
    }

    @Test
    @DisplayName("A wrong password is rejected and leaves the session anonymous")
    void wrongPasswordIsRejected() {
        assertInstanceOf(AuthResult.InvalidCredentials.class, login("MauvaisMotDePasse1!"));
        assertFalse(Auth.isAuthenticated(HOST_REALM, session));
    }

    @Test
    @DisplayName("An account with no saved setting gets the realm's language, as for the theme; a saved one prevails")
    void languageFallsBackOnTheRealm() {
        AppContext.get().getUserSettingService().deleteUserSetting(idUser);
        Locale realmLanguage = I18n.getLocale(HOST_REALM, null);
        assertNotNull(realmLanguage);
        assertEquals(realmLanguage, Accounts.getUserInfo(HOST_REALM, idUser).orElseThrow().language(),
                "Nothing saved: the language the pages serve on this realm, never null");

        List<Locale> offered = I18n.getAvailableLocalesForRealm(AppContext.get().getConfig(HOST_REALM));
        Locale other = offered.stream().filter(l -> !l.equals(realmLanguage)).findFirst().orElse(null);
        if (other != null) {
            AppContext.get().getUserSettingService().saveUserSetting(idUser, UserSettings.KEY_LANGUAGE, other.toLanguageTag());
            assertEquals(other, Accounts.getUserInfo(HOST_REALM, idUser).orElseThrow().language(),
                    "A saved language the realm offers prevails");
        }
    }

    @Test
    @DisplayName("A refused login is said in T10's log with the means, the channel and the identity, never the address")
    void refusedLoginIsLogged() {
        AuthResult refused = login("MauvaisMotDePasse1!");
        assertInstanceOf(AuthResult.InvalidCredentials.class, refused);

        String line = ApiSupport.refusalLine(HOST_REALM, "password", refused, "identity " + idUser, session);
        assertEquals("[T10] Login refused on " + HOST_REALM + " (password, browser): invalid credentials — identity "
                + idUser + ".", line);
        session.setAttribute(com.projectt48.T10.internal.ConnectionChannel.ATTRIBUTE,
                new com.projectt48.T10.internal.ConnectionChannel("REST", "cli"));
        assertTrue(ApiSupport.refusalLine(HOST_REALM, "password", new AuthResult.Blocked(0), null, session)
                .contains("(password, REST — cli): account blocked"));
        assertEquals(null, ApiSupport.refusalLine(HOST_REALM, "password", new AuthResult.AwaitingOtp(idUser), null,
                session), "A step that goes on is not a refusal");
    }

    @Test
    @DisplayName("An unknown email is rejected the same way as a wrong password")
    void unknownEmailIsIndistinguishable() {
        // Deliberately identical: distinguishing them would turn the login form into an
        // account-enumeration oracle.
        AuthResult result = Auth.login(HOST_REALM, "unknown-" + UUID.randomUUID() + "@example.com",
                PASSWORD, null, null, session);

        assertInstanceOf(AuthResult.InvalidCredentials.class, result);
    }

    @Test
    @DisplayName("Login is refused on a realm where it is disabled")
    void loginDisabledRealmRefuses() {
        assertInstanceOf(AuthResult.LoginDisabled.class,
                Auth.login(TECHNICAL_REALM, email, PASSWORD, null, null, session),
                "The technical realm must refuse every login");
    }

    @Test
    @DisplayName("A realm where login is disabled refuses a passkey too")
    void loginDisabledRealmRefusesAPasskey() {
        session.setAttribute(ApiSupport.webAuthnChallengeKey(TECHNICAL_REALM, "auth"), new byte[32]);

        // Code review 0.0.155: the switch only stopped passwords.
        assertInstanceOf(AuthResult.LoginDisabled.class,
                Passkeys.loginWithPasskey(TECHNICAL_REALM, "https://localhost", "localhost", "{}", session));
        assertFalse(Auth.isAuthenticated(TECHNICAL_REALM, session));
    }

    @Test
    @DisplayName("A realm where login is disabled refuses a provider's return too")
    void loginDisabledRealmRefusesAProviderReturn() {
        String state = "state-" + UUID.randomUUID();
        session.setAttribute(ApiSupport.oidcStateKey(TECHNICAL_REALM, "provider"),
                new com.projectt48.T10.service.OidcService.AuthorizationRequest("https://idp", state, "nonce",
                        "verifier", "https://localhost/oidc-callback"));

        assertInstanceOf(AuthResult.LoginDisabled.class,
                Oidc.handleOidcCallback(TECHNICAL_REALM, "provider", "code", state, session));
        assertFalse(Auth.isAuthenticated(TECHNICAL_REALM, session));
    }

    @Test
    @DisplayName("A probe whose provider is gone by its return says so instead of failing the request")
    void probeOfAProviderGoneMeanwhileFails() {
        String state = "state-" + UUID.randomUUID();
        session.setAttribute(ApiSupport.oidcStateKey(HOST_REALM, "gone"),
                new com.projectt48.T10.service.OidcService.AuthorizationRequest("https://idp", state, "nonce",
                        "verifier", "https://localhost/oidc-callback"));

        // Code review 0.0.155: the container answered 500.
        var result = Oidc.handleOidcProbe(HOST_REALM, "gone", "code", state, session);

        assertFalse(result.succeeded());
        assertEquals(result, Oidc.consumeProbeResult(session).orElseThrow(),
                "The screen that launched the probe must find its answer");
    }

    /** A login whose client sent the device-token header — blank, the way a client enrols. */
    private AuthResult loginEnrollingDevice() {
        return pastArrival(Auth.login(HOST_REALM, email, PASSWORD, null, "", session));
    }

    @Test
    @DisplayName("A client that sends the device-token header is issued a token")
    void clientSendingTheHeaderIsIssuedADeviceToken() {
        AuthResult.Success success = assertInstanceOf(AuthResult.Success.class, loginEnrollingDevice());

        assertNotNull(success.deviceToken(),
                "A client sending the header must receive a token");
        assertTrue(AppContext.get().getDeviceTokenService()
                .isRecognized(idUser, HOST_REALM, success.deviceToken()));
    }

    @Test
    @DisplayName("A login without the header is issued no device token")
    void loginWithoutTheHeaderIsIssuedNoDeviceToken() {
        // A browser page or an HTTP Basic call: it could not keep a token, and issuing one at each
        // of its logins cost a hash and a stored row every time, for ever.
        AuthResult.Success success = assertInstanceOf(AuthResult.Success.class, login(PASSWORD));

        assertEquals(null, success.deviceToken(), "Without the header, no token must be issued");
    }

    @Test
    @DisplayName("Presenting a device token rotates it")
    void presentedDeviceTokenIsRotated() {
        String first = assertInstanceOf(AuthResult.Success.class, loginEnrollingDevice()).deviceToken();

        AuthResult.Success second = accepted(Auth.login(HOST_REALM, email, PASSWORD, null, first, new FakeHttpSession()));

        assertNotEquals(first, second.deviceToken(), "Every login must issue a new token");
        assertFalse(AppContext.get().getDeviceTokenService().isRecognized(idUser, HOST_REALM, first),
                "The old token must be invalidated: single use");
    }

    @Test
    @DisplayName("A failed login never consumes the device token")
    void failedLoginDoesNotBurnTheDeviceToken() {
        String token = assertInstanceOf(AuthResult.Success.class, loginEnrollingDevice()).deviceToken();

        Auth.login(HOST_REALM, email, "MauvaisMotDePasse1!", null, token, new FakeHttpSession());

        // Otherwise one wrong keystroke would de-recognize a legitimate device and silently tighten
        // its rate limit from then on.
        assertTrue(AppContext.get().getDeviceTokenService().isRecognized(idUser, HOST_REALM, token),
                "A wrong password must not invalidate the device's token");
    }

    @Test
    @DisplayName("A device token is scoped to the realm that issued it")
    void deviceTokenIsRealmScoped() {
        String token = assertInstanceOf(AuthResult.Success.class, loginEnrollingDevice()).deviceToken();

        assertFalse(AppContext.get().getDeviceTokenService().isRecognized(idUser, TECHNICAL_REALM, token),
                "A token issued on one realm must not be recognised on another");
    }

    @Test
    @DisplayName("A blocked account is refused despite correct credentials")
    void blockedAccountIsRefused() {
        AppContext.get().getUserBlockService().setBlock(idUser, HOST_REALM, "admin-1", 3_600_000L);

        AuthResult.Blocked blocked = assertInstanceOf(AuthResult.Blocked.class, login(PASSWORD),
                "A blocked account must be refused even with the right password");

        assertTrue(blocked.unblockAtEpochMs() > System.currentTimeMillis(),
                "The communicated deadline must be in the future");
        assertFalse(Auth.isAuthenticated(HOST_REALM, session),
                "No session must be opened for a blocked account");
    }

    @Test
    @DisplayName("A blocked account is told so only after its right password")
    void blockIsToldOnlyAfterThePassword() {
        AppContext.get().getUserBlockService().setBlock(idUser, HOST_REALM, "admin-1", 3_600_000L);

        // Code review 0.0.155, the owner's choice: told before the password, "blocked" said to
        // anyone that the account exists and is blocked. The brute-force guard still applies.
        assertInstanceOf(AuthResult.InvalidCredentials.class, login("MauvaisMotDePasse1!"));
        assertFalse(Auth.isAuthenticated(HOST_REALM, session));
    }

    @Test
    @DisplayName("A failed password names the account to the failure listeners")
    void loginFailureNamesTheAccount() throws InterruptedException {
        java.util.concurrent.BlockingQueue<LoginAttempt> attempts = new java.util.concurrent.LinkedBlockingQueue<>();
        Events.onLoginFailure((realmId, attempt) -> {
            if (email.equals(attempt.identifier())) {
                attempts.add(attempt);
            }
        });

        login("MauvaisMotDePasse1!");

        LoginAttempt attempt = attempts.poll(10, java.util.concurrent.TimeUnit.SECONDS);
        assertNotNull(attempt, "The listener must be told");
        assertEquals(LoginPath.PASSWORD, attempt.path());
        assertEquals(idUser, attempt.idUser(), "Every path names the account when it is known");
    }

    @Test
    @DisplayName("Signing another account in over an open connection closes that one first")
    void anotherAccountOverAnOpenConnectionClosesIt() {
        assertInstanceOf(AuthResult.Success.class, login(PASSWORD));
        String other = Accounts.registerAccount(HOST_REALM, "autre-" + UUID.randomUUID() + "@example.com",
                "u-" + UUID.randomUUID(), PASSWORD).orElseThrow().idUser();

        // Code review 0.0.155: the code wait of another account kept the first one listed and
        // shared.
        ApiSupport.securityContext(HOST_REALM, session).setAwaiting2Fa(new UserId(other), session);

        assertTrue(ConnectionRegistry.of(idUser, HOST_REALM, null).isEmpty(),
                "The first account's connection must be gone from its list");
        assertEquals(null, SecurityContext.getSharedUserId(session));
    }

    @Test
    @DisplayName("A globally blocked account is refused on every realm")
    void globallyBlockedAccountIsRefusedEverywhere() {
        AppContext.get().getUserBlockService().setBlock(idUser, null, "admin-1", -1L);

        assertInstanceOf(AuthResult.Blocked.class, login(PASSWORD));
    }

    @Test
    @DisplayName("Unblocking restores the ability to log in")
    void unblockingRestoresLogin() {
        AppContext.get().getUserBlockService().setBlock(idUser, HOST_REALM, "admin-1", 3_600_000L);
        assertInstanceOf(AuthResult.Blocked.class, login(PASSWORD));

        AppContext.get().getUserBlockService().clearBlock(idUser, HOST_REALM);

        assertInstanceOf(AuthResult.Success.class, login(PASSWORD),
                "Once unblocked, the account must be able to log in again");
    }

    @Test
    @DisplayName("An immediate retry after a failure is throttled")
    void repeatedFailuresTriggerTheBruteForceGuard() {
        assertInstanceOf(AuthResult.InvalidCredentials.class, login("Mauvais1!"));

        // BruteForceGuard throttles from the first failure onwards, so the immediate retry comes
        // back as Locked with a delay rather than as another InvalidCredentials.
        AuthResult.Locked locked = assertInstanceOf(AuthResult.Locked.class, login("Mauvais2!"),
                "A second immediate attempt must be delayed");

        assertTrue(locked.retryAfterSeconds() > 0);
    }

    @Test
    @DisplayName("Logout returns the session to anonymous")
    void logoutDeauthenticates() {
        login(PASSWORD);
        assertTrue(Auth.isAuthenticated(HOST_REALM, session));

        Auth.logout(HOST_REALM, session);

        assertFalse(Auth.isAuthenticated(HOST_REALM, session));
        assertTrue(Accounts.getCurrentUser(HOST_REALM, session).isEmpty());
    }

    @Test
    @DisplayName("getCurrentUser exposes the authenticated identity")
    void currentUserIsExposedAfterLogin() {
        assertTrue(Accounts.getCurrentUser(HOST_REALM, session).isEmpty(), "before login");

        login(PASSWORD);

        var user = Accounts.getCurrentUser(HOST_REALM, session)
                .orElseThrow(() -> new AssertionError("The logged-in user must be exposed"));
        assertEquals(idUser, user.idUser());
        assertEquals(HOST_REALM, user.realmId());
    }

    @Test
    @DisplayName("verifyOtp refuses when no login is pending")
    void verifyOtpWithoutPendingLoginIsRefused() {
        // Guards against skipping straight to the OTP step to obtain a session without ever
        // presenting a password.
        assertInstanceOf(AuthResult.InvalidCredentials.class,
                Auth.verifyOtp(HOST_REALM, "123456", null, null, session));
        assertFalse(Auth.isAuthenticated(HOST_REALM, session));
    }

    @Test
    @DisplayName("Roles are readable through the API and stay realm-scoped")
    void rolesAreReadableAndScoped() {
        Roles.addRole(HOST_REALM, idUser, Role.ADMIN);

        assertTrue(Roles.hasRole(HOST_REALM, idUser, Role.ADMIN));
        assertFalse(Roles.hasRole(TECHNICAL_REALM, idUser, Role.ADMIN),
                "A role must not cross realms");
    }

    @Test
    @DisplayName("Rescue keys authenticate once and are then consumed")
    void rescueKeysAreSingleUse() {
        List<String> keys = RescueKeys.regenerateRescueKeysWithoutProof(HOST_REALM, idUser);
        assertFalse(keys.isEmpty(), "Regeneration must produce keys");

        String key = keys.getFirst();
        assertTrue(RescueKeys.verifyRescueKey(HOST_REALM, idUser, key, true),
                "The key must be accepted a first time");
        assertFalse(RescueKeys.verifyRescueKey(HOST_REALM, idUser, key, true),
                "A consumed rescue key must no longer be reusable");
    }

    @Test
    @DisplayName("A rescue key from another account is refused")
    void rescueKeyIsScopedToItsAccount() {
        String otherIdUser = Accounts.registerAccount(HOST_REALM,
                        "autre-" + UUID.randomUUID() + "@example.com", "u-" + UUID.randomUUID(), PASSWORD)
                .orElseThrow().idUser();
        String key = RescueKeys.regenerateRescueKeysWithoutProof(HOST_REALM, otherIdUser).getFirst();

        assertFalse(RescueKeys.verifyRescueKey(HOST_REALM, idUser, key, false),
                "One account's key must never unlock another account");
    }

    @Test
    @DisplayName("Registering the same email twice on one realm is refused")
    void duplicateRegistrationIsRefused() {
        // Surfaces as an exception, not an empty Optional: the caller is expected to show the
        // reason to the user, and an empty Optional would be indistinguishable from the
        // registration-closed case.
        IllegalArgumentException refused = assertThrows(IllegalArgumentException.class,
                () -> Accounts.registerAccount(HOST_REALM, email, "other-name", PASSWORD));

        assertTrue(refused.getMessage().toLowerCase().contains("email"),
                "The message must name the email concerned: " + refused.getMessage());
    }

    @Test
    @DisplayName("A password failing the policy is refused at registration")
    void weakPasswordIsRefusedAtRegistration() {
        assertThrows(IllegalArgumentException.class,
                () -> Accounts.registerAccount(HOST_REALM, "faible-" + UUID.randomUUID() + "@example.com",
                        "u-" + UUID.randomUUID(), "court"));
    }
}
