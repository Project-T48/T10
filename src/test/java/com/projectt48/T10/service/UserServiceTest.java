package com.projectt48.T10.service;

import com.projectt48.T10.api.Accounts;
import com.projectt48.T10.api.Admin;
import com.projectt48.T10.context.AppContext;
import com.projectt48.T10.context.StartupWindowTesting;
import com.projectt48.T10.enums.Role;
import com.projectt48.T10.enums.StatusAccountInVerify;
import com.projectt48.T10.exceptions.AddressHasIdentityException;
import com.projectt48.T10.exceptions.RealmLoginDisabledException;
import com.projectt48.T10.exceptions.SelfRegistrationDisabledException;
import com.projectt48.T10.testing.AppContextTestBase;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Tag;

import java.util.UUID;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * The account service beneath the Accounts API: registration guards, credential verification, and
 * the cross-realm identity rule — one person, one global identity (keyed on email), with per-realm
 * usernames, passwords and roles hanging off it.
 */
@Tag("registration")
@Tag("slow")
class UserServiceTest extends AppContextTestBase {

    private static final String PASSWORD = "MotDePasse2024!";

    private UserService userService;
    private String email;
    private String username;

    @BeforeAll
    static void secondRealm() {
        registerSecondHostRealm();
    }

    @BeforeEach
    void setUp() {
        userService = AppContext.get().getUserService();
        email = "svc-" + UUID.randomUUID() + "@example.com";
        username = "u-" + UUID.randomUUID();
    }

    private String register() {
        return userService.registerNewAccount(HOST_REALM, email, username, PASSWORD, null, Role.USER);
    }

    @Test
    @DisplayName("Registration creates an account that authenticates")
    void registeredAccountAuthenticates() {
        String idUser = register();

        assertTrue(userService.authenticate(HOST_REALM, email, PASSWORD).isPresent());
        assertEquals(idUser, userService.authenticate(HOST_REALM, email, PASSWORD).orElseThrow().idUser());
    }

    @Test
    @DisplayName("Authentication fails on a wrong password")
    void wrongPasswordFailsAuthentication() {
        register();
        assertTrue(userService.authenticate(HOST_REALM, email, "MauvaisMotDePasse1!").isEmpty());
    }

    @Test
    @DisplayName("Self-registration is refused where the realm disabled it")
    void selfRegistrationCanBeDisabled() {
        assertThrows(SelfRegistrationDisabledException.class,
                () -> userService.registerNewAccount(TECHNICAL_REALM, email, username, PASSWORD, null, Role.USER),
                "The technical realm has registration disabled");
    }

    @Test
    @DisplayName("An admin account bypasses the self-registration lock")
    void adminRegistrationBypassesTheLock() {
        // How AdminAccountBootstrap seeds the first admin of a realm that doesn't accept public
        // sign-ups
        String idUser = userService.registerNewAccount(TECHNICAL_REALM, email, username, PASSWORD, null, Role.ADMIN);

        assertFalse(idUser.isBlank());
        assertTrue(AppContext.get().getRoleService().hasRole(TECHNICAL_REALM, idUser, Role.ADMIN));
    }

    @Test
    @DisplayName("Login is refused outright on a login-disabled realm")
    void authenticationRefusedOnLoginDisabledRealm() {
        userService.registerNewAccount(TECHNICAL_REALM, email, username, PASSWORD, null, Role.ADMIN);

        assertThrows(RealmLoginDisabledException.class,
                () -> userService.authenticate(TECHNICAL_REALM, email, PASSWORD),
                "A valid account must not be able to log in if the realm forbids login");
    }

    @Test
    @DisplayName("A duplicate username on the same realm is refused")
    void duplicateUsernameIsRefused() {
        register();

        assertThrows(IllegalArgumentException.class,
                () -> userService.registerNewAccount(HOST_REALM,
                        "autre-" + UUID.randomUUID() + "@example.com", username, PASSWORD, null, Role.USER));
    }

    @Test
    @DisplayName("A weak password is refused before anything is written")
    void weakPasswordIsRefused() {
        assertThrows(IllegalArgumentException.class,
                () -> userService.registerNewAccount(HOST_REALM, email, username, "faible", null, Role.USER));

        // Nothing must have been created on the way to the rejection.
        assertTrue(userService.email(userService.idUserForRescue(HOST_REALM, email) == null
                ? "" : userService.idUserForRescue(HOST_REALM, email).idUser()).isEmpty(),
                "No identity must remain after a refusal");
    }

    @Test
    @DisplayName("An admin provisioned at startup joins the identity its address has, through a request validated silently")
    void provisionedAdminJoinsTheExistingIdentity() {
        String first = register();
        // The host's bootstrap: nobody is there to approve at startup, but the registration's
        // checks still run and the request stays as the trace of the join.
        StartupWindowTesting.starting();
        String second = Admin.registerAdminAccount(TECHNICAL_REALM, email, "u-" + UUID.randomUUID(), PASSWORD)
                .orElseThrow();

        assertEquals(first, second, "The same email must keep a single idUser");
        assertEquals(2, userService.realmIds(first).size(), "Both realm links must exist");
        assertTrue(AppContext.get().getRoleService().hasRole(TECHNICAL_REALM, second, Role.ADMIN));
        assertTrue(AppContext.get().getAccountVerifiedService().getAllRecordsNoBlobForEmail(email).stream()
                        .anyMatch(request -> request.realmId().equals(TECHNICAL_REALM)
                                && request.statusRequest() == StatusAccountInVerify.verified),
                "The validated request must remain as a trace of the link");
    }

    @Test
    @DisplayName("Once the application serves requests, provisioning on a known address waits for its owner")
    void provisioningAfterStartupWaitsForTheOwner() {
        String first = register();
        StartupWindowTesting.serving();

        assertTrue(Admin.registerAdminAccount(TECHNICAL_REALM, email, "u-" + UUID.randomUUID(), PASSWORD).isEmpty(),
                "Outside startup, nothing must be attached without the holder");
        assertEquals(1, userService.realmIds(first).size());
        assertTrue(AppContext.get().getAccountVerifiedService().getAllRecordsNoBlobForEmail(email).stream()
                        .anyMatch(request -> request.realmId().equals(TECHNICAL_REALM) && request.isPending()),
                "The request must wait for the holder, like any other");
    }

    @Test
    @DisplayName("An admin provisioned on a new address is created at once, startup or not")
    void provisioningANewAddressIsCreated() {
        StartupWindowTesting.serving();

        String idUser = Admin.registerAdminAccount(TECHNICAL_REALM, email, username, PASSWORD).orElseThrow();

        assertTrue(AppContext.get().getRoleService().hasRole(TECHNICAL_REALM, idUser, Role.ADMIN));
    }

    @Test
    @DisplayName("An address that already has an identity is refused: only its owner joins it, by identity")
    void aKnownAddressIsNeverJoinedByAddress() {
        String first = register();

        // Found on the runtime walkthrough: a provider's return joined an identity through this
        // method, its owner never asked.
        assertThrows(AddressHasIdentityException.class, () -> userService.registerNewAccount(SECOND_HOST_REALM,
                email, "u-" + UUID.randomUUID(), PASSWORD, null, Role.USER));
        assertEquals(1, userService.realmIds(first).size(), "Nothing must have been attached");

        // The owner, proven by the caller, joins by identity.
        String second = userService.addRealmToIdentity(SECOND_HOST_REALM, first, "u-" + UUID.randomUUID(),
                PASSWORD, null, Role.USER);
        assertEquals(first, second);
        assertEquals(2, userService.realmIds(first).size());
    }

    @Test
    @DisplayName("A username is realm-local, an email is global")
    void usernameIsRealmLocalEmailIsGlobal() {
        register();

        // The same username is free on another realm...
        String otherEmail = "autre-" + UUID.randomUUID() + "@example.com";
        assertFalse(userService.registerNewAccount(TECHNICAL_REALM, otherEmail, username, PASSWORD, null, Role.ADMIN)
                .isBlank(), "The same user name must be free on another realm");

        // ...whereas the email resolves to one identity regardless of realm.
        assertTrue(userService.email(userService.idUserForRescue(HOST_REALM, email).idUser())
                .equalsIgnoreCase(email));
    }

    @Test
    @DisplayName("isFirstRun reflects whether the realm has any user")
    void firstRunReflectsPopulation() {
        // HOST_REALM already has accounts from other tests, so it can never be a first run.
        assertFalse(Accounts.isFirstRun(HOST_REALM));
    }

    @Test
    @DisplayName("A password change invalidates the old one")
    void passwordChangeInvalidatesTheOldPassword() {
        String idUser = register();
        String newPassword = "NouveauMotDePasse2024!";

        assertTrue(Accounts.updatePasswordWithoutProof(HOST_REALM, idUser, newPassword, newPassword));

        assertTrue(userService.authenticate(HOST_REALM, email, newPassword).isPresent(),
                "The new password must work");
        assertTrue(userService.authenticate(HOST_REALM, email, PASSWORD).isEmpty(),
                "The old password must no longer work");
    }

    @Test
    @DisplayName("A password change is refused when the confirmation differs")
    void passwordChangeRequiresMatchingConfirmation() {
        String idUser = register();

        assertFalse(Accounts.updatePasswordWithoutProof(HOST_REALM, idUser, "NouveauMotDePasse2024!", "AutreMotDePasse2024!"));
        assertTrue(userService.authenticate(HOST_REALM, email, PASSWORD).isPresent(),
                "The original password must remain valid after a refusal");
    }

    @Test
    @DisplayName("An account without 2FA reports OTP as disabled")
    void otpDisabledByDefault() {
        String idUser = register();
        assertFalse(userService.isUseOtp(HOST_REALM, idUser));
    }

    @Test
    @DisplayName("Rescue lookup only resolves accounts present on that realm")
    void rescueLookupIsRealmScoped() {
        register();

        assertFalse(userService.idUserForRescue(HOST_REALM, email) == null,
                "The account must be resolved on its own realm");
        assertTrue(userService.idUserForRescue(TECHNICAL_REALM, email) == null,
                "It must not be resolved on a realm where it is not registered");
    }

    @Test
    @DisplayName("An unknown email resolves to nothing rather than throwing")
    void unknownEmailResolvesToNothing() {
        assertTrue(userService.idUserForRescue(HOST_REALM, "never-seen-" + UUID.randomUUID() + "@example.com") == null);
        assertTrue(userService.idUserForRescue(HOST_REALM, null) == null);
        assertTrue(userService.idUserForRescue(HOST_REALM, "  ") == null);
    }

    @Test
    @DisplayName("A TOTP code is validated against its own secret")
    void temporaryOtpCodeIsValidatedAgainstItsSecret() {
        // Used by the enrolment flow before the secret is persisted: the user must prove they can
        // already produce a valid code, otherwise 2FA would be enabled on an unusable secret.
        assertFalse(userService.verifyTemporary2FaCode("JBSWY3DPEHPK3PXP", "000000"),
                "An arbitrary code must not validate a secret");
        assertFalse(userService.verifyTemporary2FaCode(null, "123456"));
        assertFalse(userService.verifyTemporary2FaCode("JBSWY3DPEHPK3PXP", null));
    }
}
