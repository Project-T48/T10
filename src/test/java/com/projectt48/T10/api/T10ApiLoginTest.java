package com.projectt48.T10.api;

import com.projectt48.T10.context.AppContext;
import com.projectt48.T10.enums.Role;
import com.projectt48.T10.interfaces.AuthResult;
import com.projectt48.T10.testing.AppContextTestBase;
import com.projectt48.T10.testing.FakeHttpSession;
import jakarta.servlet.http.HttpSession;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * The full login orchestration, exercised through the same public entry point the Vaadin views
 * call — every layer real (database, hashing, rate limiter, brute-force guard, device tokens,
 * blocks), only the servlet session faked.
 * <p>
 * This is where the pieces tested separately elsewhere have to agree with each other: a block must
 * win over correct credentials, a device token must rotate only on success, and a failed password
 * must not consume the device token a later successful login depends on.
 */
class T10ApiLoginTest extends AppContextTestBase {

    private static final String PASSWORD = "MotDePasse2024!";

    private HttpSession session;
    private String email;
    private String idUser;

    @BeforeEach
    void createAccount() {
        session = new FakeHttpSession();
        // A fresh account per test: BruteForceGuard keys on the email, so a failed-login test
        // would otherwise throttle the next test's legitimate login.
        email = "login-" + UUID.randomUUID() + "@example.com";
        idUser = Accounts.registerAccount(HOST_REALM, email, "u-" + UUID.randomUUID(), PASSWORD)
                .orElseThrow(() -> new AssertionError("La création du compte de test a échoué")).idUser();
    }

    private AuthResult login(String password) {
        return Auth.login(HOST_REALM, email, password, null, null, session);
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
    @DisplayName("An unknown email is rejected the same way as a wrong password")
    void unknownEmailIsIndistinguishable() {
        // Deliberately identical: distinguishing them would turn the login form into an
        // account-enumeration oracle.
        AuthResult result = Auth.login(HOST_REALM, "inconnu-" + UUID.randomUUID() + "@example.com",
                PASSWORD, null, null, session);

        assertInstanceOf(AuthResult.InvalidCredentials.class, result);
    }

    @Test
    @DisplayName("Login is refused on a realm where it is disabled")
    void loginDisabledRealmRefuses() {
        assertInstanceOf(AuthResult.LoginDisabled.class,
                Auth.login(TECHNICAL_REALM, email, PASSWORD, null, null, session),
                "Le realm technique doit refuser toute connexion");
    }

    /** A login whose client sent the device-token header — blank, the way a client enrols. */
    private AuthResult loginEnrollingDevice() {
        return Auth.login(HOST_REALM, email, PASSWORD, null, "", session);
    }

    @Test
    @DisplayName("A client that sends the device-token header is issued a token")
    void clientSendingTheHeaderIsIssuedADeviceToken() {
        AuthResult.Success success = assertInstanceOf(AuthResult.Success.class, loginEnrollingDevice());

        assertNotNull(success.deviceToken(),
                "Un client qui envoie l'en-tête doit recevoir un jeton");
        assertTrue(AppContext.get().getDeviceTokenService()
                .isRecognized(idUser, HOST_REALM, success.deviceToken()));
    }

    @Test
    @DisplayName("A login without the header is issued no device token")
    void loginWithoutTheHeaderIsIssuedNoDeviceToken() {
        // A browser page or an HTTP Basic call: it could not keep a token, and issuing one at each of its
        // logins cost a hash and a stored row every time, for ever.
        AuthResult.Success success = assertInstanceOf(AuthResult.Success.class, login(PASSWORD));

        assertEquals(null, success.deviceToken(), "Sans l'en-tête, aucun jeton ne doit être émis");
    }

    @Test
    @DisplayName("Presenting a device token rotates it")
    void presentedDeviceTokenIsRotated() {
        String first = assertInstanceOf(AuthResult.Success.class, loginEnrollingDevice()).deviceToken();

        AuthResult.Success second = assertInstanceOf(AuthResult.Success.class,
                Auth.login(HOST_REALM, email, PASSWORD, null, first, new FakeHttpSession()));

        assertNotEquals(first, second.deviceToken(), "Chaque connexion doit émettre un jeton neuf");
        assertFalse(AppContext.get().getDeviceTokenService().isRecognized(idUser, HOST_REALM, first),
                "L'ancien jeton doit être invalidé : usage unique");
    }

    @Test
    @DisplayName("A failed login never consumes the device token")
    void failedLoginDoesNotBurnTheDeviceToken() {
        String token = assertInstanceOf(AuthResult.Success.class, loginEnrollingDevice()).deviceToken();

        Auth.login(HOST_REALM, email, "MauvaisMotDePasse1!", null, token, new FakeHttpSession());

        // Otherwise one wrong keystroke would de-recognize a legitimate device and silently
        // tighten its rate limit from then on.
        assertTrue(AppContext.get().getDeviceTokenService().isRecognized(idUser, HOST_REALM, token),
                "Un mot de passe erroné ne doit pas invalider le jeton de l'appareil");
    }

    @Test
    @DisplayName("A device token is scoped to the realm that issued it")
    void deviceTokenIsRealmScoped() {
        String token = assertInstanceOf(AuthResult.Success.class, loginEnrollingDevice()).deviceToken();

        assertFalse(AppContext.get().getDeviceTokenService().isRecognized(idUser, TECHNICAL_REALM, token),
                "Un jeton émis sur un realm ne doit pas être reconnu sur un autre");
    }

    @Test
    @DisplayName("A blocked account is refused despite correct credentials")
    void blockedAccountIsRefused() {
        AppContext.get().getUserBlockService().setBlock(idUser, HOST_REALM, "admin-1", 3_600_000L);

        AuthResult.Blocked blocked = assertInstanceOf(AuthResult.Blocked.class, login(PASSWORD),
                "Un compte bloqué doit être refusé même avec le bon mot de passe");

        assertTrue(blocked.unblockAtEpochMs() > System.currentTimeMillis(),
                "L'échéance communiquée doit être dans le futur");
        assertFalse(Auth.isAuthenticated(HOST_REALM, session),
                "Aucune session ne doit être ouverte pour un compte bloqué");
    }

    @Test
    @DisplayName("A blocked account is told so whatever the password — the answer confirms none")
    void blockIsToldBeforeThePassword() {
        AppContext.get().getUserBlockService().setBlock(idUser, HOST_REALM, "admin-1", 3_600_000L);

        // Told only after a right password, "blocked" confirmed that password to whoever was trying them.
        assertInstanceOf(AuthResult.Blocked.class, login("MauvaisMotDePasse1!"));
        assertFalse(Auth.isAuthenticated(HOST_REALM, session));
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
                "Une fois débloqué, le compte doit pouvoir se reconnecter");
    }

    @Test
    @DisplayName("An immediate retry after a failure is throttled")
    void repeatedFailuresTriggerTheBruteForceGuard() {
        assertInstanceOf(AuthResult.InvalidCredentials.class, login("Mauvais1!"));

        // BruteForceGuard throttles from the first failure onwards, so the immediate retry comes
        // back as Locked with a delay rather than as another InvalidCredentials.
        AuthResult.Locked locked = assertInstanceOf(AuthResult.Locked.class, login("Mauvais2!"),
                "Une seconde tentative immédiate doit être temporisée");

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
        assertTrue(Accounts.getCurrentUser(HOST_REALM, session).isEmpty(), "avant connexion");

        login(PASSWORD);

        var user = Accounts.getCurrentUser(HOST_REALM, session)
                .orElseThrow(() -> new AssertionError("L'utilisateur connecté doit être exposé"));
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
                "Un rôle ne doit pas traverser les realms");
    }

    @Test
    @DisplayName("Rescue keys authenticate once and are then consumed")
    void rescueKeysAreSingleUse() {
        List<String> keys = RescueKeys.regenerateRescueKeys(HOST_REALM, idUser);
        assertFalse(keys.isEmpty(), "La régénération doit produire des clés");

        String key = keys.getFirst();
        assertTrue(RescueKeys.verifyRescueKey(HOST_REALM, idUser, key, true),
                "La clé doit être acceptée une première fois");
        assertFalse(RescueKeys.verifyRescueKey(HOST_REALM, idUser, key, true),
                "Une clé de secours consommée ne doit plus être réutilisable");
    }

    @Test
    @DisplayName("A rescue key from another account is refused")
    void rescueKeyIsScopedToItsAccount() {
        String otherIdUser = Accounts.registerAccount(HOST_REALM,
                        "autre-" + UUID.randomUUID() + "@example.com", "u-" + UUID.randomUUID(), PASSWORD)
                .orElseThrow().idUser();
        String key = RescueKeys.regenerateRescueKeys(HOST_REALM, otherIdUser).getFirst();

        assertFalse(RescueKeys.verifyRescueKey(HOST_REALM, idUser, key, false),
                "La clé d'un compte ne doit jamais déverrouiller un autre compte");
    }

    @Test
    @DisplayName("Registering the same email twice on one realm is refused")
    void duplicateRegistrationIsRefused() {
        // Surfaces as an exception, not an empty Optional: the caller is expected to show the
        // reason to the user, and an empty Optional would be indistinguishable from the
        // registration-closed case.
        IllegalArgumentException refused = assertThrows(IllegalArgumentException.class,
                () -> Accounts.registerAccount(HOST_REALM, email, "autre-nom", PASSWORD));

        assertTrue(refused.getMessage().toLowerCase().contains("email"),
                "Le message doit désigner l.email en cause : " + refused.getMessage());
    }

    @Test
    @DisplayName("A password failing the policy is refused at registration")
    void weakPasswordIsRefusedAtRegistration() {
        assertThrows(IllegalArgumentException.class,
                () -> Accounts.registerAccount(HOST_REALM, "faible-" + UUID.randomUUID() + "@example.com",
                        "u-" + UUID.randomUUID(), "court"));
    }
}
