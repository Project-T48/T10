package com.projectt48.T10.api;

import com.projectt48.T10.context.AppContext;
import com.projectt48.T10.interfaces.AddressHasIdentityException;
import com.projectt48.T10.interfaces.AuthResult;
import com.projectt48.T10.records.AccountRequest;
import com.projectt48.T10.records.OidcProviderConfig;
import com.projectt48.T10.testing.AppContextTestBase;
import com.projectt48.T10.testing.FakeHttpSession;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Map;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * A registration that waits, seen from the two doors an account is reached by: a password login,
 * and an identity provider's return.
 */
@Tag("registration")
@Tag("slow")
class RegistrationWaitsTest extends AppContextTestBase {

    private static final String PASSWORD = "MotDePasse2024!";

    private static final OidcProviderConfig PROVIDER = new OidcProviderConfig("essai", "Essai", "client", "secret",
            "https://idp.example/auth", "https://idp.example/token", "https://idp.example/jwks",
            "https://idp.example", List.of("openid", "email"), null, false);

    @BeforeAll
    static void realms() {
        registerSecondHostRealm();
        registerVerifyingHostRealm();
    }

    private static String address() {
        return "attente-" + UUID.randomUUID() + "@example.com";
    }

    @Test
    @DisplayName("The password a waiting registration was filed with is told it waits; another is told it is wrong")
    void waitingRegistrationIsToldAtLogin() {
        String email = address();
        AccountRequest filed = Accounts.registerAccount(VERIFYING_REALM, email, "u-" + UUID.randomUUID(), PASSWORD)
                .orElseThrow();
        assertTrue(filed.isPending(), "Le realm valide ses inscriptions : la demande doit attendre");

        // Found on the runtime walkthrough: the right password was answered "wrong credentials".
        assertInstanceOf(AuthResult.AwaitingValidation.class,
                Auth.login(VERIFYING_REALM, email, PASSWORD, null, null, new FakeHttpSession()));
        assertInstanceOf(AuthResult.InvalidCredentials.class,
                Auth.login(VERIFYING_REALM, email, "pas-le-bon-mot-de-passe", null, null, new FakeHttpSession()),
                "Sans le bon mot de passe, rien ne doit dire qu'une inscription attend");
    }

    @Test
    @DisplayName("A provider's address that already belongs to an identity elsewhere files a request, and opens nothing")
    void providerArrivalOnAnotherIdentityWaits() {
        String email = address();
        String owner = Accounts.registerAccount(HOST_REALM, email, "u-" + UUID.randomUUID(), PASSWORD)
                .orElseThrow().idUser();

        // Found on the runtime walkthrough: the provider's return created the account at once,
        // joining an identity whose owner was never asked.
        ApiSupport.FederatedArrival arrival = ApiSupport.resolveOrCreateFederatedAccount(SECOND_HOST_REALM, email,
                Map.of("email", email), PROVIDER).orElseThrow();

        assertTrue(arrival.waiting(), "Aucun compte ne doit exister avant l'accord du titulaire");
        assertTrue(Accounts.idUserForRescue(SECOND_HOST_REALM, email).isEmpty());
        assertTrue(AppContext.get().getAccountVerifiedService().getPendingForRealm(SECOND_HOST_REALM).stream()
                        .anyMatch(request -> request.email().equals(email)),
                "La demande doit attendre le titulaire, comme une inscription par mot de passe");
        assertEquals(owner, Accounts.idUserForRescue(HOST_REALM, email).orElseThrow().idUser());
    }

    @Test
    @DisplayName("The host's code cannot validate a request that joins an identity: only its owner can")
    void hostCannotValidateAJoin() {
        String email = address();
        Accounts.registerAccount(HOST_REALM, email, "u-" + UUID.randomUUID(), PASSWORD).orElseThrow();
        AccountRequest join = Accounts.registerAccount(SECOND_HOST_REALM, email, "u-" + UUID.randomUUID(), PASSWORD)
                .orElseThrow();
        assertTrue(join.isPending());

        assertThrows(AddressHasIdentityException.class,
                () -> Accounts.validateAccountRequest(SECOND_HOST_REALM, email, join.idRequest()));
        assertTrue(Accounts.idUserForRescue(SECOND_HOST_REALM, email).isEmpty());
        assertTrue(Accounts.getAccountRequest(email, join.idRequest()).orElseThrow().isPending(),
                "La demande doit toujours attendre son titulaire");
    }

    @Test
    @DisplayName("A provider's arrival on a realm that validates its sign-ups waits too")
    void providerArrivalOnAVerifyingRealmWaits() {
        ApiSupport.FederatedArrival arrival = ApiSupport.resolveOrCreateFederatedAccount(VERIFYING_REALM, address(),
                Map.of(), PROVIDER).orElseThrow();

        assertTrue(arrival.waiting());
    }

    @Test
    @DisplayName("A provider's new address on an open realm gets its account at once, and the same one afterwards")
    void providerArrivalOnAnOpenRealmIsCreated() {
        String email = address();

        ApiSupport.FederatedArrival first = ApiSupport.resolveOrCreateFederatedAccount(HOST_REALM, email,
                Map.of("email", email), PROVIDER).orElseThrow();
        ApiSupport.FederatedArrival again = ApiSupport.resolveOrCreateFederatedAccount(HOST_REALM, email,
                Map.of("email", email), PROVIDER).orElseThrow();

        assertFalse(first.waiting());
        assertEquals(first.idUser(), again.idUser());
    }
}
