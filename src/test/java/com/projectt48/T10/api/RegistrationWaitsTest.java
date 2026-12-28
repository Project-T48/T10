package com.projectt48.T10.api;

import com.projectt48.T10.context.AppContext;
import com.projectt48.T10.exceptions.AddressHasIdentityException;
import com.projectt48.T10.interfaces.AuthResult;
import com.projectt48.T10.records.AccountRequest;
import com.projectt48.T10.records.OidcIdentity;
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
        assertTrue(filed.isPending(), "The realm validates its registrations: the request must wait");

        // Found on the runtime walkthrough: the right password was answered "wrong credentials".
        assertInstanceOf(AuthResult.AwaitingValidation.class,
                Auth.login(VERIFYING_REALM, email, PASSWORD, null, null, new FakeHttpSession()));
        assertInstanceOf(AuthResult.InvalidCredentials.class,
                Auth.login(VERIFYING_REALM, email, "not-the-right-password", null, null, new FakeHttpSession()),
                "Without the right password, nothing must reveal that a registration is waiting");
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
                Map.of("email", email), PROVIDER, identity()).orElseThrow();

        assertTrue(arrival.waiting(), "No account must exist before the holder's agreement");
        assertTrue(Accounts.idUserForRescue(SECOND_HOST_REALM, email).isEmpty());
        assertTrue(AppContext.get().getAccountVerifiedService().getPendingForRealm(SECOND_HOST_REALM).stream()
                        .anyMatch(request -> request.email().equals(email)),
                "The request must wait for the holder, like a registration by password");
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
        assertTrue(Accounts.getAccountRequest(join.realmId(), email, join.idRequest()).orElseThrow().isPending(),
                "The request must still wait for its holder");
    }

    @Test
    @DisplayName("A provider's arrival on a realm that validates its sign-ups waits, and is linked once validated")
    void providerArrivalOnAVerifyingRealmWaits() {
        String email = address();
        OidcIdentity identity = identity();
        ApiSupport.FederatedArrival arrival = ApiSupport.resolveOrCreateFederatedAccount(VERIFYING_REALM, email,
                Map.of(), PROVIDER, identity).orElseThrow();

        assertTrue(arrival.waiting());
        assertTrue(AppContext.get().getOidcLinkService().find(VERIFYING_REALM, identity).isEmpty(),
                "No link before the account exists");

        // The identity waited with the request: the account the validation creates is linked.
        String idRequest = AppContext.get().getAccountVerifiedService().getPendingForRealm(VERIFYING_REALM).stream()
                .filter(request -> request.email().equals(email)).findFirst().orElseThrow().idRequest();
        String idUser = Accounts.validateAccountRequest(VERIFYING_REALM, email, idRequest).orElseThrow();
        assertEquals(idUser, AppContext.get().getOidcLinkService().find(VERIFYING_REALM, identity)
                .orElseThrow().idUser());
    }

    @Test
    @DisplayName("A provider's new address on an open realm gets its account at once, linked, and the same one afterwards")
    void providerArrivalOnAnOpenRealmIsCreated() {
        String email = address();
        OidcIdentity identity = identity();

        ApiSupport.FederatedArrival first = ApiSupport.resolveOrCreateFederatedAccount(HOST_REALM, email,
                Map.of("email", email), PROVIDER, identity).orElseThrow();
        ApiSupport.FederatedArrival again = ApiSupport.resolveOrCreateFederatedAccount(HOST_REALM, email,
                Map.of("email", email), PROVIDER, identity).orElseThrow();

        assertFalse(first.waiting());
        assertEquals(first.idUser(), again.idUser());
        assertEquals(first.idUser(), AppContext.get().getOidcLinkService().find(HOST_REALM, identity)
                .orElseThrow().idUser(), "The account the provider created is linked at its creation");
    }

    private static OidcIdentity identity() {
        return new OidcIdentity(PROVIDER.issuer(), "sub-" + UUID.randomUUID(), PROVIDER.providerId());
    }
}
