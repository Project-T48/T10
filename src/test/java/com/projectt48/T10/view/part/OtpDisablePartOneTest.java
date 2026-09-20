package com.projectt48.T10.view.part;

import com.projectt48.T10.api.Accounts;
import com.projectt48.T10.testing.AppContextTestBase;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.util.Optional;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Which account the "disable two-factor authentication" form may act on.
 * <p>
 * Opened from account settings, it switched off the second factor of whichever account the typed email
 * and password designated: from any account of the realm, knowing another account's password was enough
 * to remove that account's second factor — without its code, which is the one thing the second factor
 * exists to require.
 */
class OtpDisablePartOneTest extends AppContextTestBase {

    private static final String PASSWORD = "MotDePasse2024!";

    private record Account(String email, String idUser) {
    }

    private static Account register() {
        String email = "otp-off-" + UUID.randomUUID() + "@example.com";
        String idUser = Accounts.registerAccount(HOST_REALM, email, "u-" + UUID.randomUUID(), PASSWORD)
                .orElseThrow(() -> new AssertionError("La création du compte de test a échoué")).idUser();
        return new Account(email, idUser);
    }

    @Test
    @DisplayName("From account settings, another account's email and password designate nothing")
    void settingsActOnTheLoggedInAccountOnly() {
        Account loggedIn = register();
        Account other = register();

        assertTrue(OtpDisablePartOne.confirmedAccount(HOST_REALM, other.email(), PASSWORD, loggedIn.idUser()).isEmpty(),
                "Le mot de passe d'un autre compte ne doit pas désactiver son second facteur depuis ce compte-ci");
    }

    @Test
    @DisplayName("From account settings, the logged-in account's own credentials designate it")
    void settingsAcceptTheOwnCredentials() {
        Account loggedIn = register();

        assertEquals(Optional.of(loggedIn.idUser()),
                OtpDisablePartOne.confirmedAccount(HOST_REALM, loggedIn.email(), PASSWORD, loggedIn.idUser()));
    }

    @Test
    @DisplayName("From the login page, the email and password designate their account")
    void loginPageDesignatesByCredentials() {
        // The recovery path, where nobody is logged in: the form then always asks for a rescue key too.
        Account account = register();

        assertEquals(Optional.of(account.idUser()),
                OtpDisablePartOne.confirmedAccount(HOST_REALM, account.email(), PASSWORD, null));
    }

    @Test
    @DisplayName("A wrong password designates nothing")
    void wrongPasswordDesignatesNothing() {
        Account account = register();

        assertTrue(OtpDisablePartOne.confirmedAccount(HOST_REALM, account.email(), "MauvaisMotDePasse1!", null).isEmpty());
    }
}
