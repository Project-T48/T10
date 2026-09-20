package com.projectt48.T10.api;

import com.projectt48.T10.context.AppContext;
import com.projectt48.T10.enums.Role;
import com.projectt48.T10.enums.StatusAccountInVerify;
import com.projectt48.T10.interfaces.AuthResult;
import com.projectt48.T10.interfaces.IdentityProofRefusedException;
import com.projectt48.T10.records.AccountRequest;
import com.projectt48.T10.records.ConsumedRequest;
import com.projectt48.T10.testing.AppContextTestBase;
import com.projectt48.T10.testing.FakeHttpSession;
import jakarta.servlet.http.HttpSession;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Registering with an address that already belongs to somebody: the request waits for its owner, and
 * nothing else makes it an account.
 * <p>
 * A registration used to join an existing identity by its address, which nobody verified: whoever
 * typed a person's address shared that person's identity from then on. It now files a request, which
 * only the owner of the address settles — approving it is also how that owner gives themselves an
 * account on one more realm.
 */
class AccountRequestTest extends AppContextTestBase {

    private static final String PASSWORD = "MotDePasse2024!";
    private static final String OTHER_PASSWORD = "AutreMotDePasse2024!";

    private String email;
    private String idUser;
    private HttpSession session;

    @BeforeAll
    static void secondRealm() {
        registerSecondHostRealm();
    }

    @BeforeEach
    void accountOnHost() {
        // A fresh account per test: the password check counts failures per email.
        email = "demande-" + UUID.randomUUID() + "@example.com";
        idUser = Accounts.registerAccount(HOST_REALM, email, "u-" + UUID.randomUUID(), PASSWORD).orElseThrow().idUser();
        session = new FakeHttpSession();
    }

    private void logInOnHost() {
        assertInstanceOf(AuthResult.Success.class, Auth.login(HOST_REALM, email, PASSWORD, null, null, session));
    }

    private List<String> realms() {
        return AppContext.get().getUserService().realmIds(idUser);
    }

    private AccountRequest registerOnSecondRealm(String username) {
        return Accounts.registerAccount(SECOND_HOST_REALM, email, username, OTHER_PASSWORD).orElseThrow();
    }

    @Test
    @DisplayName("A registration on an address known elsewhere files a request and creates nothing")
    void registrationOnAKnownAddressCreatesNothing() {
        AccountRequest request = registerOnSecondRealm("u-" + UUID.randomUUID());

        assertTrue(request.isPending(), "La demande attend son propriétaire");
        assertFalse(request.isCreated());
        assertEquals(List.of(HOST_REALM), realms(), "Aucun compte n'a été créé sur le second realm");
    }

    @Test
    @DisplayName("An address registers once: the second attempt answers with the request already filed")
    void oneRegistrationOnly() {
        AccountRequest first = registerOnSecondRealm("u-" + UUID.randomUUID());

        AccountRequest second = registerOnSecondRealm("un-tout-autre-nom-" + UUID.randomUUID());

        assertTrue(second.alreadyFiled(), "La deuxième inscription ne dépose rien");
        assertEquals(first.idRequest(), second.idRequest());
        assertEquals(StatusAccountInVerify.noVerified, second.status());
        assertEquals(1, AppContext.get().getUserVerifiedService().getPendingForEmail(email).size());
    }

    @Test
    @DisplayName("Approving from an account they hold gives the owner the account on the other realm")
    void theOwnerApprovesTheRequest() {
        logInOnHost();
        String username = "u-" + UUID.randomUUID();
        AccountRequest request = registerOnSecondRealm(username);

        assertEquals(idUser, Accounts.approveAccountRequest(HOST_REALM, request.idRequest(), rescueKeyOf(HOST_REALM, session), session)
                .orElseThrow());

        AuthResult.Success onSecondRealm = assertInstanceOf(AuthResult.Success.class,
                Auth.login(SECOND_HOST_REALM, email, OTHER_PASSWORD, null, null, new FakeHttpSession()));
        assertEquals(idUser, onSecondRealm.idUser(), "La même identité, avec le mot de passe de l'inscription");
        assertEquals(username, Accounts.getUsername(SECOND_HOST_REALM, idUser));
        assertTrue(Roles.hasRole(SECOND_HOST_REALM, idUser, Role.USER));
        assertFalse(Auth.isAuthenticated(SECOND_HOST_REALM, session), "Valider ne connecte pas au realm rejoint");
    }

    @Test
    @DisplayName("The password filed with the request is the one that opens the account")
    void theFiledPasswordIsTheAccountsPassword() {
        logInOnHost();
        AccountRequest request = registerOnSecondRealm("u-" + UUID.randomUUID());
        Accounts.approveAccountRequest(HOST_REALM, request.idRequest(), rescueKeyOf(HOST_REALM, session), session).orElseThrow();

        assertInstanceOf(AuthResult.InvalidCredentials.class,
                Auth.login(SECOND_HOST_REALM, email, PASSWORD, null, null, new FakeHttpSession()),
                "Le mot de passe du realm d'origine n'ouvre pas le compte créé");
    }

    @Test
    @DisplayName("A wrong rescue key proves nothing, and creates nothing")
    void wrongRescueKeyApprovesNothing() {
        logInOnHost();
        AccountRequest request = registerOnSecondRealm("u-" + UUID.randomUUID());

        assertThrows(IdentityProofRefusedException.class,
                () -> Accounts.approveAccountRequest(HOST_REALM, request.idRequest(), "MauvaiseCle", session));

        assertEquals(List.of(HOST_REALM), realms());
    }

    @Test
    @DisplayName("Without a login on the account's realm, nothing is approved")
    void approvingNeedsALogin() {
        AccountRequest request = registerOnSecondRealm("u-" + UUID.randomUUID());

        assertThrows(IllegalArgumentException.class,
                () -> Accounts.approveAccountRequest(HOST_REALM, request.idRequest(), "peu-importe", session));

        assertEquals(List.of(HOST_REALM), realms());
    }

    @Test
    @DisplayName("Reading a request's detail refuses it there and then")
    void readingTheDetailRefusesTheRequest() {
        logInOnHost();
        AccountRequest request = registerOnSecondRealm("u-" + UUID.randomUUID());

        ConsumedRequest consumed = Accounts.consumeAccountRequestDetails(HOST_REALM, request.idRequest(), rescueKeyOf(HOST_REALM, session), session);

        assertEquals(StatusAccountInVerify.rejected,
                Accounts.getAccountRequest(email, request.idRequest()).orElseThrow().status(),
                "La demande est refusée avant qu'on ait demandé quoi que ce soit");
        assertEquals(SECOND_HOST_REALM, consumed.realmId());
        assertEquals(List.of(HOST_REALM), realms(), "Rien n'est créé par la lecture du détail");
    }

    @Test
    @DisplayName("Abandoned after its detail was read, the request stays refused")
    void abandoningTheDetailLeavesItRefused() {
        logInOnHost();
        AccountRequest request = registerOnSecondRealm("u-" + UUID.randomUUID());
        Accounts.consumeAccountRequestDetails(HOST_REALM, request.idRequest(), rescueKeyOf(HOST_REALM, session), session);

        // Nothing else happens: the session dies, the window closes, the server restarts.
        assertThrows(IllegalArgumentException.class,
                () -> Accounts.approveAccountRequest(HOST_REALM, request.idRequest(), "peu-importe", session));
        assertEquals(List.of(HOST_REALM), realms());
    }

    @Test
    @DisplayName("The copy handed out with the detail is what creates the account after all")
    void theConsumedCopyStillCreatesTheAccount() {
        logInOnHost();
        String username = "u-" + UUID.randomUUID();
        AccountRequest request = registerOnSecondRealm(username);
        ConsumedRequest consumed = Accounts.consumeAccountRequestDetails(HOST_REALM, request.idRequest(), rescueKeyOf(HOST_REALM, session), session);

        assertEquals(idUser, Accounts.approveConsumedAccountRequest(HOST_REALM, consumed, session).orElseThrow());

        assertEquals(username, Accounts.getUsername(SECOND_HOST_REALM, idUser));
        assertEquals(StatusAccountInVerify.verified,
                Accounts.getAccountRequest(email, request.idRequest()).orElseThrow().status());
    }

    @Test
    @DisplayName("Every order spends one rescue key, a refusal included")
    void everyOrderSpendsOneKey() {
        logInOnHost();
        AccountRequest request = registerOnSecondRealm("u-" + UUID.randomUUID());
        String key = rescueKeyOf(HOST_REALM, session);
        int before = RescueKeys.countRemainingRescueKeys(HOST_REALM, idUser);

        Accounts.refuseAccountRequest(HOST_REALM, request.idRequest(), key, session);

        assertEquals(before - 1, RescueKeys.countRemainingRescueKeys(HOST_REALM, idUser));
    }

    @Test
    @DisplayName("Reading a detail then acting on it costs one key, not two")
    void theDetailOrderIsPaidOnce() {
        logInOnHost();
        AccountRequest request = registerOnSecondRealm("u-" + UUID.randomUUID());
        String key = rescueKeyOf(HOST_REALM, session);
        int before = RescueKeys.countRemainingRescueKeys(HOST_REALM, idUser);

        ConsumedRequest consumed = Accounts.consumeAccountRequestDetails(HOST_REALM, request.idRequest(), key, session);
        Accounts.approveConsumedAccountRequest(HOST_REALM, consumed, session).orElseThrow();

        assertEquals(before - 1, RescueKeys.countRemainingRescueKeys(HOST_REALM, idUser),
                "L'ordre a été payé à l'ouverture du détail : ce qui suit ne repaie pas");
    }

    @Test
    @DisplayName("Regenerating rescue keys asks the account to prove itself again")
    void regeneratingAsksForTheAccountsOwnCredentials() {
        logInOnHost();

        List<String> keys = RescueKeys.regenerateRescueKeys(HOST_REALM, PASSWORD, null, true, session);
        assertFalse(keys.isEmpty(), "Le mot de passe du compte connecté suffit, et lui seul");

        // Wrong password last, and not the other way round: a failed attempt arms the progressive
        // delay of the brute-force guard, exactly as it does on the login page.
        assertThrows(IdentityProofRefusedException.class,
                () -> RescueKeys.regenerateRescueKeys(HOST_REALM, "MauvaisMotDePasse1!", null, true, session));
    }

    @Test
    @DisplayName("A settled request is kept, and the owner still sees it")
    void settledRequestsAreKept() {
        logInOnHost();
        AccountRequest request = registerOnSecondRealm("u-" + UUID.randomUUID());
        Accounts.refuseAccountRequest(HOST_REALM, request.idRequest(), rescueKeyOf(HOST_REALM, session), session);

        assertTrue(Accounts.myAccountRequests(HOST_REALM, session).stream()
                        .anyMatch(listed -> listed.idRequest().equals(request.idRequest())),
                "Le tableau de Mon compte montre aussi les demandes réglées");
        assertTrue(Accounts.myPendingAccountRequests(HOST_REALM, session).isEmpty(),
                "Elle n'attend plus rien pour autant");
        assertThrows(IllegalArgumentException.class,
                () -> AppContext.get().getUserVerifiedService().delete(request.idRequest(), email),
                "Une demande réglée ne se supprime pas");
    }

    @Test
    @DisplayName("A request filed on somebody else's address is not theirs to approve")
    void anotherAccountApprovesNothing() {
        AccountRequest request = registerOnSecondRealm("u-" + UUID.randomUUID());

        String otherEmail = "voisin-" + UUID.randomUUID() + "@example.com";
        Accounts.registerAccount(HOST_REALM, otherEmail, "u-" + UUID.randomUUID(), PASSWORD).orElseThrow();
        HttpSession other = new FakeHttpSession();
        assertInstanceOf(AuthResult.Success.class, Auth.login(HOST_REALM, otherEmail, PASSWORD, null, null, other));

        assertThrows(IllegalArgumentException.class,
                () -> Accounts.approveAccountRequest(HOST_REALM, request.idRequest(), rescueKeyOf(HOST_REALM, other), other));
        assertEquals(List.of(HOST_REALM), realms());
    }

    @Test
    @DisplayName("Refused by its owner, a request never becomes an account")
    void refusedRequestNeverBecomesAnAccount() {
        logInOnHost();
        AccountRequest request = registerOnSecondRealm("u-" + UUID.randomUUID());

        Accounts.refuseAccountRequest(HOST_REALM, request.idRequest(), rescueKeyOf(HOST_REALM, session), session);

        assertThrows(IllegalArgumentException.class,
                () -> Accounts.approveAccountRequest(HOST_REALM, request.idRequest(), rescueKeyOf(HOST_REALM, session), session));
        assertEquals(List.of(HOST_REALM), realms());
        assertEquals(StatusAccountInVerify.rejected,
                Accounts.getAccountRequest(email, request.idRequest()).orElseThrow().status());
    }

    @Test
    @DisplayName("Once refused, registering again says so rather than filing a second request")
    void refusedRequestBlocksASecondRegistration() {
        logInOnHost();
        AccountRequest request = registerOnSecondRealm("u-" + UUID.randomUUID());
        Accounts.refuseAccountRequest(HOST_REALM, request.idRequest(), rescueKeyOf(HOST_REALM, session), session);

        AccountRequest again = registerOnSecondRealm("u-" + UUID.randomUUID());

        assertTrue(again.alreadyFiled());
        assertTrue(again.isRejected(), "L'écran dit « refusée », il ne redépose pas");
        assertEquals(request.idRequest(), again.idRequest());
    }

    @Test
    @DisplayName("A request waiting on this address is listed for its owner, and only for them")
    void theOwnerSeesTheirRequests() {
        logInOnHost();
        AccountRequest request = registerOnSecondRealm("u-" + UUID.randomUUID());

        List<AccountRequest> mine = Accounts.myPendingAccountRequests(HOST_REALM, session);

        assertEquals(1, mine.size());
        assertEquals(request.idRequest(), mine.getFirst().idRequest());
        assertEquals(SECOND_HOST_REALM, mine.getFirst().realmId());
    }

    @Test
    @DisplayName("A realm closed to sign-ups files nothing")
    void closedRealmFilesNothing() {
        assertTrue(Accounts.registerAccount(TECHNICAL_REALM, email, "u-" + UUID.randomUUID(), OTHER_PASSWORD).isEmpty());
        assertEquals(List.of(HOST_REALM), realms());
    }

    @Test
    @DisplayName("An address that already has an account on the realm is refused, not filed")
    void anAccountOnTheRealmIsNotFiledAgain() {
        assertThrows(IllegalArgumentException.class,
                () -> Accounts.registerAccount(HOST_REALM, email, "u-" + UUID.randomUUID(), PASSWORD));
    }

    @Test
    @DisplayName("An administrator settles the requests of their own realm, and of no other")
    void anAdministratorSettlesOnlyTheirOwnRealm() {
        registerVerifyingHostRealm();
        // An address nobody holds: what waits on it waits for the realm, not for an owner — exactly
        // the case an administrator is there to settle. On ANOTHER realm than the one they administer.
        String unknown = "demande-admin-" + UUID.randomUUID() + "@example.com";
        AccountRequest filed = Accounts.registerAccount(VERIFYING_REALM, unknown, "u-" + UUID.randomUUID(), PASSWORD)
                .orElseThrow();
        assertTrue(filed.isPending());

        Roles.addRole(HOST_REALM, idUser, Role.ADMIN);
        logInOnHost();

        assertThrows(IllegalArgumentException.class,
                () -> Admin.validateAccountRequest(HOST_REALM, unknown, filed.idRequest(), session),
                "Administrer un realm ne donne pas de voix sur les demandes d'un autre");
        assertThrows(IllegalArgumentException.class,
                () -> Admin.rejectAccountRequest(HOST_REALM, unknown, filed.idRequest(), session));
        assertEquals(StatusAccountInVerify.noVerified,
                Accounts.getAccountRequest(unknown, filed.idRequest()).orElseThrow().status(),
                "Un refus ne doit rien écrire");
        assertTrue(AppContext.get().getUserService().idUserByEmail(unknown).isEmpty(),
                "Aucun compte ne doit exister pour cette adresse");
    }
}
