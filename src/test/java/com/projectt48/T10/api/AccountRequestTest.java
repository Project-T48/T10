package com.projectt48.T10.api;

import com.projectt48.T10.context.AppContext;
import com.projectt48.T10.db.JdbcSupport;
import com.projectt48.T10.enums.PendingOrderType;
import com.projectt48.T10.enums.Role;
import com.projectt48.T10.enums.StatusAccountInVerify;
import com.projectt48.T10.exceptions.AccountAwaitingValidationException;
import com.projectt48.T10.exceptions.AddressHasIdentityException;
import com.projectt48.T10.exceptions.UnknownRealmException;
import com.projectt48.T10.security.T10Permissions;
import com.projectt48.T10.interfaces.AuthResult;
import com.projectt48.T10.policy.SecretCipher;
import com.projectt48.T10.exceptions.IdentityProofRefusedException;
import com.projectt48.T10.records.AccountRequest;
import com.projectt48.T10.service.AccountVerifiedService;
import com.projectt48.T10.testing.AppContextTestBase;
import com.projectt48.T10.testing.FakeHttpSession;
import jakarta.servlet.http.HttpSession;
import java.util.Optional;
import java.util.Set;
import java.util.concurrent.Callable;
import java.util.concurrent.CyclicBarrier;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.stream.Stream;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Tag;

import java.util.List;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Registering with an address that already belongs to somebody: the request waits for its owner,
 * and nothing else makes it an account.
 */
@Tag("registration")
@Tag("slow")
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
        email = "request-" + UUID.randomUUID() + "@example.com";
        idUser = Accounts.registerAccount(HOST_REALM, email, "u-" + UUID.randomUUID(), PASSWORD).orElseThrow().idUser();
        session = new FakeHttpSession();
    }

    private void logInOnHost() {
        signedIn(Auth.login(HOST_REALM, email, PASSWORD, null, null, session), HOST_REALM, session);
    }

    private List<String> realms() {
        return AppContext.get().getUserService().realmIds(idUser);
    }

    private AccountRequest registerOnSecondRealm(String username) {
        return Accounts.registerAccount(SECOND_HOST_REALM, email, username, OTHER_PASSWORD).orElseThrow();
    }

    /**
     * Gives this identity an account on the realm that validates its sign-ups: it takes both
     * agreements, the owner's and the realm's.
     */
    private void joinVerifyingRealm(String username) {
        AccountRequest request = Accounts.registerAccount(VERIFYING_REALM, email, username, OTHER_PASSWORD).orElseThrow();
        assertTrue(Accounts.approveAccountRequest(HOST_REALM, request.idRequest(), rescueKeyOf(HOST_REALM, session),
                session).isEmpty(), "The holder's agreement alone is not enough on a realm that validates its registrations");
        assertTrue(Accounts.validateAccountRequest(VERIFYING_REALM, email, request.idRequest()).isPresent());
    }

    private AccountRequest current(AccountRequest request) {
        return Accounts.getAccountRequest(request.realmId(), request.email(), request.idRequest()).orElseThrow();
    }

    @Test
    @DisplayName("A registration on an address known elsewhere files a request and creates nothing")
    void registrationOnAKnownAddressCreatesNothing() {
        AccountRequest request = registerOnSecondRealm("u-" + UUID.randomUUID());

        assertTrue(request.isPending(), "The request is waiting for its owner");
        assertFalse(request.isCreated());
        assertEquals(List.of(HOST_REALM), realms(), "No account was created on the second realm");
    }

    @Test
    @DisplayName("An address registers once: the second attempt answers with the request already filed")
    void oneRegistrationOnly() {
        AccountRequest first = registerOnSecondRealm("u-" + UUID.randomUUID());

        AccountRequest second = registerOnSecondRealm("a-completely-different-name-" + UUID.randomUUID());

        assertTrue(second.alreadyFiled(), "The second registration files nothing");
        assertEquals(first.idRequest(), second.idRequest());
        assertEquals(StatusAccountInVerify.noVerified, second.status());
        assertEquals(1, AppContext.get().getAccountVerifiedService().getAwaitingUserForEmail(email).size());
    }

    @Test
    @DisplayName("Approving from an account they hold gives the owner the account on the other realm")
    void theOwnerApprovesTheRequest() {
        logInOnHost();
        String username = "u-" + UUID.randomUUID();
        AccountRequest request = registerOnSecondRealm(username);

        assertEquals(idUser, Accounts.approveAccountRequest(HOST_REALM, request.idRequest(), rescueKeyOf(HOST_REALM, session), session)
                .orElseThrow());

        AuthResult.Success onSecondRealm = accepted(Auth.login(SECOND_HOST_REALM, email, OTHER_PASSWORD, null, null, new FakeHttpSession()));
        assertEquals(idUser, onSecondRealm.idUser(), "The same identity, with the registration password");
        assertEquals(username, Accounts.getUsername(SECOND_HOST_REALM, idUser));
        assertTrue(Roles.hasRole(SECOND_HOST_REALM, idUser, Role.USER));
        assertFalse(Auth.isAuthenticated(SECOND_HOST_REALM, session), "Validating does not sign in to the joined realm");
    }

    @Test
    @DisplayName("The password filed with the request is the one that opens the account")
    void theFiledPasswordIsTheAccountsPassword() {
        logInOnHost();
        AccountRequest request = registerOnSecondRealm("u-" + UUID.randomUUID());
        Accounts.approveAccountRequest(HOST_REALM, request.idRequest(), rescueKeyOf(HOST_REALM, session), session).orElseThrow();

        assertInstanceOf(AuthResult.InvalidCredentials.class,
                Auth.login(SECOND_HOST_REALM, email, PASSWORD, null, null, new FakeHttpSession()),
                "The password of the original realm does not open the created account");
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
                Accounts.getAccountRequest(request.realmId(), email, request.idRequest()).orElseThrow().status(),
                "The request is refused before anyone asked anything");
        assertEquals(SECOND_HOST_REALM, consumed.realmId());
        assertEquals(List.of(HOST_REALM), realms(), "Nothing is created by reading the details");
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
                Accounts.getAccountRequest(request.realmId(), email, request.idRequest()).orElseThrow().status());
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
                "The order was paid when the details were opened: what follows does not pay again");
    }

    @Test
    @DisplayName("Asking for rescue keys is paid for by the next connection, not by this one")
    void keysAreHandedOverAtTheNextConnection() {
        logInOnHost();
        // The first connection hands over the keys ordered when the account was created.
        assertFalse(Orders.keysToNote(HOST_REALM, session).isEmpty());
        assertTrue(Orders.keysNoted(HOST_REALM, session));
        Orders.ask(HOST_REALM, PendingOrderType.resetKey, session);

        // Not in this session, and that is the entire mechanism: the order was placed after it
        // opened, so nothing about it has been proved.
        assertTrue(Orders.keysToNote(HOST_REALM, session).isEmpty(),
                "An order placed in this session is not collected in this session");

        // Signing in again is the proof
        HttpSession later = new FakeHttpSession();
        signedIn(Auth.login(HOST_REALM, email, PASSWORD, null, null, later), HOST_REALM, later);

        assertFalse(Orders.keysToNote(HOST_REALM, later).isEmpty(),
                "Signing in again pays the order, and the keys are handed over");
        assertTrue(Orders.keysNoted(HOST_REALM, later));
        assertTrue(Orders.keysToNote(HOST_REALM, later).isEmpty(),
                "And only once: the order is consumed by being executed");
    }

    @Test
    @DisplayName("Rescue keys are valid only once noted: until then the old ones work, and leaving shows the same set again")
    void keysAreStoredOnlyOnceNoted() {
        logInOnHost();
        List<String> first = Orders.keysToNote(HOST_REALM, session);
        assertFalse(first.isEmpty());
        assertEquals(first, Orders.keysToNote(HOST_REALM, session), "The same keys on every page of this connection");
        assertEquals(0, RescueKeys.countRemainingRescueKeys(HOST_REALM, idUser), "None valid before they are noted");

        // Gone without noting them — logged out, a closed tab, an expired session: the order is
        // still there, and so is the set it showed.
        Auth.logout(HOST_REALM, session);
        HttpSession again = new FakeHttpSession();
        signedIn(Auth.login(HOST_REALM, email, PASSWORD, null, null, again), HOST_REALM, again);
        List<String> second = Orders.keysToNote(HOST_REALM, again);
        assertEquals(first, second, "The next connection shows the same set: a copy made before leaving stays right");
        assertTrue(Orders.keysNoted(HOST_REALM, again));
        assertEquals(second.size(), RescueKeys.countRemainingRescueKeys(HOST_REALM, idUser));
        assertTrue(RescueKeys.verifyRescueKey(HOST_REALM, idUser, second.getFirst(), false));
        // (A wrong key is checked only once, last: the brute-force guard delays the next try.)

        // A replacement: the noted keys keep working until the new ones are noted in turn.
        Orders.ask(HOST_REALM, PendingOrderType.resetKey, again);
        HttpSession third = new FakeHttpSession();
        signedIn(Auth.login(HOST_REALM, email, PASSWORD, null, null, third), HOST_REALM, third);
        List<String> replacing = Orders.keysToNote(HOST_REALM, third);
        assertFalse(replacing.isEmpty());
        assertTrue(RescueKeys.verifyRescueKey(HOST_REALM, idUser, second.getFirst(), false),
                "Shown but not noted: the old keys still work");
        assertTrue(Orders.keysNoted(HOST_REALM, third));
        assertTrue(RescueKeys.verifyRescueKey(HOST_REALM, idUser, replacing.getFirst(), false));
        assertFalse(RescueKeys.verifyRescueKey(HOST_REALM, idUser, second.getFirst(), false),
                "Noted: the replaced set is gone");
    }

    @Test
    @DisplayName("The set shown is kept in the order's sealed document until noted, and goes with the order")
    void keptKeysAreSealedInTheOrder() {
        logInOnHost();
        assertTrue(orderBlobs().isEmpty(), "Nothing kept before anything is shown");
        List<String> shown = Orders.keysToNote(HOST_REALM, session);
        List<String> blobs = orderBlobs();
        assertEquals(1, blobs.size(), "The set shown is kept with its order");
        assertTrue(SecretCipher.isSealed(blobs.getFirst()), "Sealed, like a registration request's document");
        assertFalse(blobs.getFirst().contains(shown.getFirst()), "No key in clear");

        HttpSession again = new FakeHttpSession();
        signedIn(Auth.login(HOST_REALM, email, PASSWORD, null, null, again), HOST_REALM, again);
        assertEquals(shown, Orders.keysToNote(HOST_REALM, again));
        assertEquals(blobs, orderBlobs(), "Shown again: the document is not rewritten");

        assertTrue(Orders.keysNoted(HOST_REALM, again));
        assertTrue(orderBlobs().isEmpty(), "Noted: the order goes, and its document with it");
    }

    /** The documents this account's orders keep on the host realm. */
    private List<String> orderBlobs() {
        return JdbcSupport.queryList(AppContext.get().getDatabases().accounts(),
                "SELECT blobOrder FROM userPendingOrder WHERE realmId = ? AND idUser = ? AND blobOrder IS NOT NULL",
                rs -> rs.getString(1), HOST_REALM, idUser);
    }

    @Test
    @DisplayName("A settled request is kept, and the owner still sees it")
    void settledRequestsAreKept() {
        logInOnHost();
        AccountRequest request = registerOnSecondRealm("u-" + UUID.randomUUID());
        Accounts.refuseAccountRequest(HOST_REALM, request.idRequest(), rescueKeyOf(HOST_REALM, session), session);

        assertTrue(Accounts.myAccountRequests(HOST_REALM, session).stream()
                        .anyMatch(listed -> listed.idRequest().equals(request.idRequest())),
                "My account's table also shows the settled requests");
        assertTrue(Accounts.myPendingAccountRequests(HOST_REALM, session).isEmpty(),
                "It is no longer waiting for anything, though");
        assertThrows(IllegalArgumentException.class,
                () -> AppContext.get().getAccountVerifiedService().delete(request.idRequest(), email),
                "A settled request cannot be deleted");
    }

    @Test
    @DisplayName("A request filed on somebody else's address is not theirs to approve")
    void anotherAccountApprovesNothing() {
        AccountRequest request = registerOnSecondRealm("u-" + UUID.randomUUID());

        String otherEmail = "voisin-" + UUID.randomUUID() + "@example.com";
        Accounts.registerAccount(HOST_REALM, otherEmail, "u-" + UUID.randomUUID(), PASSWORD).orElseThrow();
        HttpSession other = new FakeHttpSession();
        signedIn(Auth.login(HOST_REALM, otherEmail, PASSWORD, null, null, other), HOST_REALM, other);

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
                Accounts.getAccountRequest(request.realmId(), email, request.idRequest()).orElseThrow().status());
    }

    @Test
    @DisplayName("Once refused, registering again says so rather than filing a second request")
    void refusedRequestBlocksASecondRegistration() {
        logInOnHost();
        AccountRequest request = registerOnSecondRealm("u-" + UUID.randomUUID());
        Accounts.refuseAccountRequest(HOST_REALM, request.idRequest(), rescueKeyOf(HOST_REALM, session), session);

        AccountRequest again = registerOnSecondRealm("u-" + UUID.randomUUID());

        assertTrue(again.alreadyFiled());
        assertTrue(again.isRejected(), "The screen says 'refused', it does not file again");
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
        // An address nobody holds: what waits on it waits for the realm, not for an owner
        String unknown = "request-admin-" + UUID.randomUUID() + "@example.com";
        AccountRequest filed = Accounts.registerAccount(VERIFYING_REALM, unknown, "u-" + UUID.randomUUID(), PASSWORD)
                .orElseThrow();
        assertTrue(filed.isPending());

        Roles.addRole(HOST_REALM, idUser, Role.ADMIN);
        logInOnHost();

        assertThrows(IllegalArgumentException.class,
                () -> Admin.validateAccountRequest(HOST_REALM, unknown, filed.idRequest(), session),
                "Administering a realm gives no say over another's requests");
        assertThrows(IllegalArgumentException.class,
                () -> Admin.rejectAccountRequest(HOST_REALM, unknown, filed.idRequest(), session));
        assertEquals(StatusAccountInVerify.noVerified,
                Accounts.getAccountRequest(filed.realmId(), unknown, filed.idRequest()).orElseThrow().status(),
                "A refusal must not write anything");
        assertTrue(AppContext.get().getUserService().idUserByEmail(unknown).isEmpty(),
                "No account must exist for this address");
    }

    @Test
    @DisplayName("A realm's administrator refuses a sign-up, and lifts the refusal, there and nowhere else")
    void anAdministratorRefusesThenLiftsOnTheirRealm() {
        registerVerifyingHostRealm();
        logInOnHost();
        joinVerifyingRealm("adm-" + UUID.randomUUID());
        Roles.addRole(VERIFYING_REALM, idUser, Role.ADMIN);
        signedIn(Auth.login(VERIFYING_REALM, email, OTHER_PASSWORD, null, null, session), VERIFYING_REALM, session);

        String unknown = "refusal-admin-" + UUID.randomUUID() + "@example.com";
        AccountRequest filed = Accounts.registerAccount(VERIFYING_REALM, unknown, "u-" + UUID.randomUUID(), PASSWORD)
                .orElseThrow();
        assertTrue(Admin.listAccountRequests(VERIFYING_REALM, session).stream()
                .anyMatch(request -> request.idRequest().equals(filed.idRequest())));

        Admin.rejectAccountRequest(VERIFYING_REALM, unknown, filed.idRequest(), session);
        assertTrue(Admin.listRefusedAccountRequests(VERIFYING_REALM, session).stream()
                .anyMatch(request -> request.idRequest().equals(filed.idRequest())));
        assertTrue(Accounts.registerAccount(VERIFYING_REALM, unknown, "u-" + UUID.randomUUID(), PASSWORD)
                .orElseThrow().isRejected(), "Refused, the address does not file again");

        // Not an administrator anywhere: nothing to read, nothing to lift.
        HttpSession stranger = new FakeHttpSession();
        assertThrows(IllegalArgumentException.class, () -> Admin.listRefusedAccountRequests(VERIFYING_REALM, stranger));
        assertThrows(IllegalArgumentException.class,
                () -> Admin.reopenAccountRequest(VERIFYING_REALM, unknown, filed.idRequest(), stranger));
        Roles.addRole(HOST_REALM, idUser, Role.ADMIN);
        IllegalArgumentException elsewhere = assertThrows(IllegalArgumentException.class,
                () -> Admin.reopenAccountRequest(HOST_REALM, unknown, filed.idRequest(), session));
        assertTrue(elsewhere.getMessage().contains("not found on this realm"), elsewhere.getMessage());

        Admin.reopenAccountRequest(VERIFYING_REALM, unknown, filed.idRequest(), session);

        assertTrue(Admin.listRefusedAccountRequests(VERIFYING_REALM, session).stream()
                .noneMatch(request -> request.idRequest().equals(filed.idRequest())));
        AccountRequest again = Accounts.registerAccount(VERIFYING_REALM, unknown, "u-" + UUID.randomUUID(), PASSWORD)
                .orElseThrow();
        assertTrue(again.isPending(), "The refusal lifted, a new registration waits again");
        assertFalse(filed.idRequest().equals(again.idRequest()));
    }

    @Test
    @DisplayName("Only a verified registration opens a session; a filed request stays two stages")
    void onlyACreatedAccountOpensItsSession() {
        // Created outright: the credentials were just given, in this session, and the account
        // exists.
        HttpSession fresh = new FakeHttpSession();
        String plain = "open-" + UUID.randomUUID() + "@example.com";
        assertTrue(Accounts.registerAccountAndOpenSession(HOST_REALM, plain, "u-" + UUID.randomUUID(),
                PASSWORD, fresh).orElseThrow().isCreated());
        assertTrue(Arrival.isDue(HOST_REALM, fresh), "Opened, and held at its arrival: the first keys");

        // Filed, not created: the realm confirms its registrations, so somebody else decides later.
        registerVerifyingHostRealm();
        HttpSession waiting = new FakeHttpSession();
        String pending = "attente-" + UUID.randomUUID() + "@example.com";
        AccountRequest filed = Accounts.registerAccountAndOpenSession(VERIFYING_REALM, pending,
                "u-" + UUID.randomUUID(), PASSWORD, waiting).orElseThrow();
        assertTrue(filed.isPending());
        assertFalse(filed.isCreated());
        assertFalse(Auth.isAuthenticated(VERIFYING_REALM, waiting),
                "A waiting request opens nothing: there is no account yet");
    }

    @Test
    @DisplayName("The summary creates the account without signing in; signing in is a choice, made once")
    void theSummaryDoesNotSignIn() {
        HttpSession browser = new FakeHttpSession();
        String email = "resume-" + UUID.randomUUID() + "@example.com";
        AccountRequest filed = Accounts.fileRegistration(HOST_REALM, email, "u-" + UUID.randomUUID(),
                PASSWORD, null).orElseThrow();

        AccountRequest created = Accounts.commitRegistration(HOST_REALM, email, filed.idRequest(), browser)
                .orElseThrow();
        assertTrue(created.isCreated());
        assertFalse(Auth.isAuthenticated(HOST_REALM, browser), "The summary signs nobody in by itself");
        assertTrue(AppContext.get().getPendingOrderService().isWaiting(HOST_REALM, created.idUser(), PendingOrderType.addKey),
                "No session, no keys: they wait for the first login");

        assertFalse(Accounts.signInAfterRegistration(HOST_REALM, new FakeHttpSession()),
                "Another browser does not benefit from the registration");
        assertTrue(Accounts.signInAfterRegistration(HOST_REALM, browser));
        assertTrue(Arrival.isDue(HOST_REALM, browser), "Signed in, held at its arrival: the first keys");
        assertFalse(Accounts.signInAfterRegistration(HOST_REALM, browser), "Only once");
    }

    @Test
    @DisplayName("The orders ready at a connection are shown once, and a connection with none shows nothing")
    void readyOrdersAreOfferedOncePerConnection() {
        // The new account owes its first keys: the first page after this login shows them.
        logInOnHost();
        assertTrue(Orders.takeOffer(HOST_REALM, session));
        assertFalse(Orders.takeOffer(HOST_REALM, session), "Once per login, not on every page");

        Orders.keysToNote(HOST_REALM, session);
        Orders.keysNoted(HOST_REALM, session);
        HttpSession next = new FakeHttpSession();
        signedIn(Auth.login(HOST_REALM, email, PASSWORD, null, null, next), HOST_REALM, next);
        assertFalse(Orders.takeOffer(HOST_REALM, next), "Nothing is waiting: nothing to show");
    }

    @Test
    @DisplayName("A refusal has no end date: waiting never lifts it")
    void aRefusalDoesNotExpire() {
        logInOnHost();
        AccountRequest request = registerOnSecondRealm("u-" + UUID.randomUUID());
        Accounts.refuseAccountRequest(HOST_REALM, request.idRequest(), rescueKeyOf(HOST_REALM, session), session);

        // Filing again answers with the refusal already there, and names no date to come back on.
        AccountRequest again = registerOnSecondRealm("u-" + UUID.randomUUID());
        assertTrue(again.isRejected());
        assertTrue(again.alreadyFiled());
        assertEquals(AccountVerifiedService.BLOCKED_UNTIL_LIFTED, again.expiresAt(),
                "No date lifts a refusal");
        assertEquals(List.of(HOST_REALM), realms());
    }

    @Test
    @DisplayName("Only the owner of the address lifts a refusal — and the trace survives it")
    void theOwnerLiftsTheRefusal() {
        logInOnHost();
        AccountRequest request = registerOnSecondRealm("u-" + UUID.randomUUID());
        Accounts.refuseAccountRequest(HOST_REALM, request.idRequest(), rescueKeyOf(HOST_REALM, session), session);

        Accounts.reopenRefusedRequest(HOST_REALM, request.idRequest(), rescueKeyOf(HOST_REALM, session), session);

        // Kept, not deleted: what was filed and refused there stays readable.
        assertEquals(StatusAccountInVerify.reopened,
                Accounts.getAccountRequest(request.realmId(), email, request.idRequest()).orElseThrow().status());

        // And the address may file again
        AccountRequest fresh = registerOnSecondRealm("u-" + UUID.randomUUID());
        assertTrue(fresh.isPending(), "The refusal lifted, a new request is filed");
        assertFalse(fresh.alreadyFiled());
        assertFalse(request.idRequest().equals(fresh.idRequest()), "It is a new row");
    }

    @Test
    @DisplayName("Lifting a refusal costs a rescue key, as every order does")
    void reopeningNeedsARescueKey() {
        logInOnHost();
        AccountRequest request = registerOnSecondRealm("u-" + UUID.randomUUID());
        Accounts.refuseAccountRequest(HOST_REALM, request.idRequest(), rescueKeyOf(HOST_REALM, session), session);

        // On its own, and last: one wrong key arms the progressive delay, so a good one offered
        // straight after is refused for being too soon (BruteForceGuard)
        assertThrows(IdentityProofRefusedException.class,
                () -> Accounts.reopenRefusedRequest(HOST_REALM, request.idRequest(), "wrong-key", session));
        assertEquals(StatusAccountInVerify.rejected,
                Accounts.getAccountRequest(request.realmId(), email, request.idRequest()).orElseThrow().status(),
                "A refused key lifts nothing");
    }

    @Test
    @DisplayName("A known address on a realm that validates waits for both agreements: owner first, realm last")
    void bothAgreementsOwnerFirst() {
        registerVerifyingHostRealm();
        logInOnHost();
        AccountRequest request = Accounts.registerAccount(VERIFYING_REALM, email, "u-" + UUID.randomUUID(), OTHER_PASSWORD)
                .orElseThrow();
        assertTrue(request.awaitsUser() && request.awaitsAdmin(), "Both agreements are awaited");

        assertTrue(Accounts.approveAccountRequest(HOST_REALM, request.idRequest(), rescueKeyOf(HOST_REALM, session),
                session).isEmpty(), "No account without the realm's agreement");
        AccountRequest halfway = current(request);
        assertTrue(halfway.isPending());
        assertFalse(halfway.awaitsUser(), "The holder's agreement is recorded");
        assertTrue(halfway.awaitsAdmin());
        assertFalse(realms().contains(VERIFYING_REALM));

        assertTrue(Accounts.validateAccountRequest(VERIFYING_REALM, email, request.idRequest()).isPresent());
        assertTrue(realms().contains(VERIFYING_REALM), "The last agreement creates the account");
        assertEquals(StatusAccountInVerify.verified, current(request).status());
    }

    @Test
    @DisplayName("The same, realm first: whichever agrees last creates the account")
    void bothAgreementsRealmFirst() {
        registerVerifyingHostRealm();
        logInOnHost();
        AccountRequest request = Accounts.registerAccount(VERIFYING_REALM, email, "u-" + UUID.randomUUID(), OTHER_PASSWORD)
                .orElseThrow();

        assertTrue(Accounts.validateAccountRequest(VERIFYING_REALM, email, request.idRequest()).isEmpty(),
                "No account without the holder's agreement");
        assertTrue(current(request).awaitsUser());
        assertFalse(current(request).awaitsAdmin());
        assertFalse(realms().contains(VERIFYING_REALM));

        assertTrue(Accounts.approveAccountRequest(HOST_REALM, request.idRequest(), rescueKeyOf(HOST_REALM, session),
                session).isPresent());
        assertTrue(realms().contains(VERIFYING_REALM));
    }

    @Test
    @DisplayName("Who refused is known, and only they lift their refusal")
    void eachPartyLiftsOnlyItsOwnRefusal() {
        registerVerifyingHostRealm();
        logInOnHost();
        AccountRequest byOwner = Accounts.registerAccount(VERIFYING_REALM, email, "u-" + UUID.randomUUID(), OTHER_PASSWORD)
                .orElseThrow();
        Accounts.refuseAccountRequest(HOST_REALM, byOwner.idRequest(), rescueKeyOf(HOST_REALM, session), session);

        assertTrue(current(byOwner).refusedByUser());
        assertFalse(current(byOwner).refusedByAdmin());
        assertThrows(IllegalArgumentException.class, () -> Accounts.reopenAccountRequest(byOwner.realmId(), email, byOwner.idRequest()),
                "The realm does not lift the holder's refusal");
        Accounts.reopenRefusedRequest(HOST_REALM, byOwner.idRequest(), rescueKeyOf(HOST_REALM, session), session);
        assertEquals(StatusAccountInVerify.reopened, current(byOwner).status());

        AccountRequest byRealm = Accounts.registerAccount(VERIFYING_REALM, email, "u-" + UUID.randomUUID(), OTHER_PASSWORD)
                .orElseThrow();
        Accounts.rejectAccountRequest(byRealm.realmId(), email, byRealm.idRequest());

        assertTrue(current(byRealm).refusedByAdmin());
        assertFalse(current(byRealm).refusedByUser());
        assertThrows(IllegalArgumentException.class, () -> Accounts.reopenRefusedRequest(HOST_REALM,
                byRealm.idRequest(), rescueKeyOf(HOST_REALM, session), session), "The holder does not lift the realm's refusal");
        Accounts.reopenAccountRequest(byRealm.realmId(), email, byRealm.idRequest());
        assertEquals(StatusAccountInVerify.reopened, current(byRealm).status());
    }

    @Test
    @DisplayName("A realm that does not validate its sign-ups has no say in a request on a known address")
    void anOpenRealmLeavesTheOwnerAlone() {
        logInOnHost();
        AccountRequest request = registerOnSecondRealm("u-" + UUID.randomUUID());
        assertTrue(request.awaitsUser());
        assertFalse(request.awaitsAdmin(), "Realm agreement not required: given at filing");

        assertThrows(AddressHasIdentityException.class,
                () -> Accounts.validateAccountRequest(SECOND_HOST_REALM, email, request.idRequest()));
        assertThrows(IllegalArgumentException.class, () -> Accounts.rejectAccountRequest(request.realmId(), email, request.idRequest()));
        assertTrue(current(request).isPending(), "Nothing was written");
    }

    @Test
    @DisplayName("An account asked for from 'Mon compte' on a realm that validates waits for the realm alone")
    void ownAccountOnAVerifyingRealmWaitsForTheRealm() {
        registerVerifyingHostRealm();
        logInOnHost();
        String username = "moi-" + UUID.randomUUID();

        assertThrows(AccountAwaitingValidationException.class, () -> Accounts.joinRealm(HOST_REALM, VERIFYING_REALM, username, OTHER_PASSWORD, null, rescueKeyOf(HOST_REALM, session), session));
        assertFalse(realms().contains(VERIFYING_REALM));
        AccountRequest filed = AppContext.get().getAccountVerifiedService().getAwaitingAdminForRealm(VERIFYING_REALM)
                .stream().filter(request -> request.email().equals(email)).findFirst()
                .map(request -> Accounts.getAccountRequest(request.realmId(), email, request.idRequest()).orElseThrow())
                .orElseThrow();
        assertFalse(filed.awaitsUser(), "The holder has already given their agreement by asking for it");

        String created = Accounts.validateAccountRequest(VERIFYING_REALM, email, filed.idRequest()).orElseThrow();
        assertEquals(idUser, created, "The account joins the identity that asked for it");
        assertEquals(username, Accounts.getUsername(VERIFYING_REALM, idUser));
    }

    @Test
    @DisplayName("Approved after its detail was read, a request waits again for the realm, with the owner's agreement")
    void aDetailApprovedWaitsForTheRealm() {
        registerVerifyingHostRealm();
        logInOnHost();
        AccountRequest request = Accounts.registerAccount(VERIFYING_REALM, email, "u-" + UUID.randomUUID(), OTHER_PASSWORD)
                .orElseThrow();
        ConsumedRequest consumed = Accounts.consumeAccountRequestDetails(HOST_REALM, request.idRequest(),
                rescueKeyOf(HOST_REALM, session), session);
        assertTrue(current(request).refusedByUser(), "Reading the details refuses");

        assertTrue(Accounts.approveConsumedAccountRequest(HOST_REALM, consumed, session).isEmpty());
        AccountRequest waiting = current(request);
        assertTrue(waiting.isPending(), "The request is waiting again");
        assertFalse(waiting.refusedByUser());
        assertFalse(waiting.awaitsUser());
        assertTrue(waiting.awaitsAdmin());

        assertTrue(Accounts.validateAccountRequest(VERIFYING_REALM, email, request.idRequest()).isPresent());
        assertTrue(realms().contains(VERIFYING_REALM));
    }

    @Test
    @DisplayName("Refusing a request to create one's own account keeps the refusal as written, on a realm that validates too")
    void refuseAndCreateKeepsTheRefusal() {
        registerVerifyingHostRealm();
        logInOnHost();
        AccountRequest intruder = Accounts.registerAccount(VERIFYING_REALM, email, "intrus-" + UUID.randomUUID(),
                OTHER_PASSWORD).orElseThrow();
        ConsumedRequest consumed = Accounts.consumeAccountRequestDetails(HOST_REALM, intruder.idRequest(),
                rescueKeyOf(HOST_REALM, session), session);
        Accounts.dismissConsumedAccountRequest(consumed);
        String username = "moi-" + UUID.randomUUID();

        assertThrows(AccountAwaitingValidationException.class, () -> Accounts.createAccountForConsumedRequest(HOST_REALM, consumed, username,
                                OTHER_PASSWORD, session));

        assertTrue(current(intruder).refusedByUser(), "The refusal written against the intruder holds: nobody lifted it");
        assertEquals(StatusAccountInVerify.rejected, current(intruder).status());
        List<AccountRequest> own = AppContext.get().getAccountVerifiedService().getAwaitingAdminForRealm(VERIFYING_REALM)
                .stream().filter(request -> request.email().equals(email))
                .map(request -> Accounts.getAccountRequest(request.realmId(), email, request.idRequest()).orElseThrow())
                .toList();
        assertEquals(1, own.size(), "A request for oneself, waiting only for the realm");
        assertEquals(username, own.getFirst().usernameRequested());
        assertFalse(own.getFirst().awaitsUser());
    }

    @Test
    @DisplayName("An account that can no longer be created takes its request away, refusing nobody")
    void aCreationThatFailsDeletesTheRequest() {
        logInOnHost();
        String taken = "pris-" + UUID.randomUUID();
        AccountRequest request = registerOnSecondRealm(taken);
        // Somebody else takes that identifier on the realm while the request waits.
        Accounts.registerAccount(SECOND_HOST_REALM, "autre-" + UUID.randomUUID() + "@example.com", taken, PASSWORD)
                .orElseThrow();

        assertThrows(IllegalArgumentException.class, () -> Accounts.approveAccountRequest(HOST_REALM,
                request.idRequest(), rescueKeyOf(HOST_REALM, session), session));

        assertTrue(Accounts.getAccountRequest(request.realmId(), email, request.idRequest()).isEmpty(), "Deleted, not refused");
        assertTrue(registerOnSecondRealm("u-" + UUID.randomUUID()).isPending(), "The address can file again");
    }

    @Test
    @DisplayName("Reopening applies to a refusal and to nothing else")
    void onlyARefusalReopens() {
        logInOnHost();
        AccountRequest waiting = registerOnSecondRealm("u-" + UUID.randomUUID());

        assertThrows(IllegalArgumentException.class,
                () -> Accounts.reopenRefusedRequest(HOST_REALM, waiting.idRequest(),
                        rescueKeyOf(HOST_REALM, session), session),
                "A waiting request is settled, not reopened");
    }

    /** Two callers at the same instant: what each of them got, a refusal as its exception. */
    private static List<Object> together(Callable<?> one, Callable<?> other) throws Exception {
        CyclicBarrier start = new CyclicBarrier(2);
        try (ExecutorService both = Executors.newFixedThreadPool(2)) {
            List<Future<Object>> answers = Stream.of(one, other).map(caller -> both.submit(() -> {
                start.await();
                try {
                    return (Object) caller.call();
                } catch (IllegalArgumentException refused) {
                    return refused;
                }
            })).toList();
            return List.of(answers.get(0).get(), answers.get(1).get());
        }
    }

    @Test
    @DisplayName("The holder and the realm agreeing at the same instant make one account, never a request left behind")
    void bothAgreementsTogether() throws Exception {
        registerVerifyingHostRealm();
        AccountVerifiedService service = AppContext.get().getAccountVerifiedService();
        for (int round = 0; round < 3; round++) {
            String address = "ensemble-" + UUID.randomUUID() + "@example.com";
            String holder = Accounts.registerAccount(HOST_REALM, address, "u-" + UUID.randomUUID(), PASSWORD)
                    .orElseThrow().idUser();
            AccountRequest request = Accounts.registerAccount(VERIFYING_REALM, address, "u-" + UUID.randomUUID(),
                    OTHER_PASSWORD).orElseThrow();

            List<Object> answers = together(() -> service.approveByUser(request.idRequest(), address),
                    () -> service.approveByAdmin(request.idRequest(), address));

            assertEquals(1, answers.stream().filter(Optional.of(holder)::equals).count(), answers.toString());
            accepted(Auth.login(VERIFYING_REALM, address, OTHER_PASSWORD, null, null, new FakeHttpSession()));
        }
    }

    @Test
    @DisplayName("Settled twice at the same instant, a request makes one account and one refusal")
    void theSameAgreementTwice() throws Exception {
        AccountRequest request = registerOnSecondRealm("u-" + UUID.randomUUID());
        AccountVerifiedService service = AppContext.get().getAccountVerifiedService();

        List<Object> answers = together(() -> service.approveByUser(request.idRequest(), email),
                () -> service.approveByUser(request.idRequest(), email));

        assertEquals(1, answers.stream().filter(Optional.of(idUser)::equals).count(), answers.toString());
        assertEquals(1, answers.stream().filter(IllegalArgumentException.class::isInstance).count(), answers.toString());
        accepted(Auth.login(SECOND_HOST_REALM, email, OTHER_PASSWORD, null, null, new FakeHttpSession()));
    }

    @Test
    @DisplayName("Once an account, a request takes nothing with it: neither refused, nor read, nor deleted")
    void aSettledRequestLeavesTheAccountItsPassword() {
        AccountRequest request = registerOnSecondRealm("u-" + UUID.randomUUID());
        AccountVerifiedService service = AppContext.get().getAccountVerifiedService();
        service.approveByUser(request.idRequest(), email);

        assertThrows(IllegalArgumentException.class, () -> service.refuseByUser(request.idRequest(), email));
        assertThrows(IllegalArgumentException.class, () -> service.consumeDetails(request.idRequest(), email));
        assertThrows(IllegalArgumentException.class, () -> service.delete(request.idRequest(), email));
        service.releaseAbandonedVaultMaterial(SECOND_HOST_REALM);
        service.deleteExpired(SECOND_HOST_REALM);

        accepted(Auth.login(SECOND_HOST_REALM, email, OTHER_PASSWORD, null, null, new FakeHttpSession()));
    }

    @Test
    @DisplayName("A request is settled on the realm it was filed for, and on no other")
    void aRequestOfAnotherRealm() {
        AccountRequest request = registerOnSecondRealm("u-" + UUID.randomUUID());

        assertThrows(IllegalArgumentException.class,
                () -> Accounts.validateAccountRequest(HOST_REALM, email, request.idRequest()));
        assertThrows(IllegalArgumentException.class,
                () -> Accounts.commitRegistrationWithoutProof(HOST_REALM, email, request.idRequest()));
        assertTrue(current(request).isPending());
    }

    @Test
    @DisplayName("A rescue key is spent for what can be done, not for a slip")
    void aKeyIsNotSpentForNothing() {
        logInOnHost();
        String key = rescueKeyOf(HOST_REALM, session);

        assertThrows(UnknownRealmException.class, () -> Accounts.joinRealm(HOST_REALM, "NoSuchRealm",
                "u-" + UUID.randomUUID(), OTHER_PASSWORD, null, key, session));
        assertThrows(IllegalArgumentException.class, () -> Accounts.joinRealm(HOST_REALM, HOST_REALM,
                "u-" + UUID.randomUUID(), OTHER_PASSWORD, null, key, session), "Already there");
        assertThrows(IllegalArgumentException.class, () -> Tokens.issue(HOST_REALM, "ci",
                Set.of(T10Permissions.ACCOUNTS_MANAGE), null, key, session), "Not held");

        assertTrue(RescueKeys.verifyRescueKey(HOST_REALM, idUser, key, true), "Still good");
    }
}
