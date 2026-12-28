package com.projectt48.T10.api;

import com.projectt48.T10.enums.HandOffStep;
import com.projectt48.T10.enums.PendingOrderType;
import com.projectt48.T10.interfaces.AuthResult;
import com.projectt48.T10.testing.AppContextTestBase;
import com.projectt48.T10.testing.FakeHttpSession;
import jakarta.servlet.http.HttpSession;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;

import java.time.Duration;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicBoolean;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * A login that leaves something owed is signed in, never authenticated (0.0.170): {@code Success} only
 * when nothing is owed, so an application that issues its own token on it cannot issue one to an
 * account that still owes its arrival — whoever wrote it.
 */
@Tag("credentials")
@Tag("slow")
class ArrivalHoldTest extends AppContextTestBase {

    private static final String PASSWORD = "MotDePasse2024!";

    private String email;
    private String idUser;

    @BeforeEach
    void accountWithAnOrderWaiting() {
        email = "arrivee-" + UUID.randomUUID() + "@example.com";
        idUser = Accounts.registerAccount(HOST_REALM, email, "u-" + UUID.randomUUID(), PASSWORD).orElseThrow().idUser();
        HttpSession first = goneThroughFirstLogin();
        // Collected at the next login: from then on, that login owes it.
        Orders.ask(HOST_REALM, PendingOrderType.resetKey, first);
        Auth.logout(HOST_REALM, first);
    }

    /** A new account's first login owes its first rescue keys: noted, then the arrival is done. */
    private HttpSession goneThroughFirstLogin() {
        HttpSession first = new FakeHttpSession();
        assertInstanceOf(AuthResult.ArrivalRequired.class, Auth.login(HOST_REALM, email, PASSWORD, null, null, first),
                "A new account owes its first keys");
        assertFalse(Orders.keysToNote(HOST_REALM, first).isEmpty());
        assertTrue(Orders.keysNoted(HOST_REALM, first));
        Arrival.done(HOST_REALM, first);
        assertTrue(Auth.isAuthenticated(HOST_REALM, first));
        return first;
    }

    @Test
    @DisplayName("Nothing owed any more: the next login is Success, usable at once")
    void nothingOwedIsSuccess() {
        // The order the set-up placed, collected and gone through.
        HttpSession held = heldSession();
        Orders.keysToNote(HOST_REALM, held);
        assertTrue(Orders.keysNoted(HOST_REALM, held));
        Arrival.done(HOST_REALM, held);
        Auth.logout(HOST_REALM, held);

        HttpSession session = new FakeHttpSession();
        assertInstanceOf(AuthResult.Success.class, Auth.login(HOST_REALM, email, PASSWORD, null, null, session));
        assertTrue(Auth.isAuthenticated(HOST_REALM, session));
        assertFalse(Arrival.isDue(HOST_REALM, session));
    }

    private HttpSession heldSession() {
        HttpSession session = new FakeHttpSession();
        AuthResult result = Auth.login(HOST_REALM, email, PASSWORD, null, null, session);
        AuthResult.ArrivalRequired held = assertInstanceOf(AuthResult.ArrivalRequired.class, result,
                "Something owed: never Success");
        assertEquals(idUser, held.idUser());
        assertEquals(HandOffStep.PENDING_ORDERS, held.step());
        return session;
    }

    @Test
    @DisplayName("A login owing its arrival is signed in, but no door takes it for authenticated")
    void owedLoginIsNotAuthenticated() {
        HttpSession session = heldSession();

        assertFalse(Auth.isAuthenticated(HOST_REALM, session));
        assertTrue(Arrival.isDue(HOST_REALM, session));
        assertFalse(Auth.holdsConnection(HOST_REALM, null, session));
        assertFalse(Auth.getAuthenticatedRealms(session).contains(HOST_REALM));
        assertEquals(Optional.of(HandOffStep.PENDING_ORDERS), Arrival.dueStep(HOST_REALM, session));
    }

    @Test
    @DisplayName("Held at the arrival, the account's own doors stay shut: no API token comes of it")
    void heldSessionIssuesNoToken() {
        HttpSession session = heldSession();

        assertThrows(IllegalArgumentException.class,
                () -> Tokens.issue(HOST_REALM, "ci", Set.of(), Duration.ofDays(1), "any-key", session));
    }

    @Test
    @DisplayName("The arrival's own work is open to it, and once done the realm becomes usable")
    void arrivalDoneMakesTheRealmUsable() {
        HttpSession session = heldSession();

        List<String> keys = Orders.keysToNote(HOST_REALM, session);
        assertFalse(keys.isEmpty(), "Keys are handed over during the arrival");
        assertTrue(Orders.keysNoted(HOST_REALM, session));
        assertFalse(Auth.isAuthenticated(HOST_REALM, session), "Nothing is usable before the arrival says so");

        Arrival.done(HOST_REALM, session);

        assertTrue(Auth.isAuthenticated(HOST_REALM, session));
        assertFalse(Arrival.isDue(HOST_REALM, session));
        assertTrue(Auth.holdsConnection(HOST_REALM, null, session));
    }

    @Test
    @DisplayName("A password to replace comes first: neither the keys nor the data are given to whoever holds only it")
    void nothingIsGivenBeforeThePassword() {
        com.projectt48.T10.context.AppContext.get().getUserService().demandPasswordChange(HOST_REALM, idUser);
        HttpSession session = new FakeHttpSession();
        AuthResult.ArrivalRequired held = assertInstanceOf(AuthResult.ArrivalRequired.class,
                Auth.login(HOST_REALM, email, PASSWORD, null, null, session));
        assertEquals(HandOffStep.PASSWORD_ROTATION, held.step());

        assertTrue(Orders.keysToNote(HOST_REALM, session).isEmpty());
        assertFalse(Orders.keysNoted(HOST_REALM, session));
        assertFalse(Arrival.keysReady(HOST_REALM, session));
        assertTrue(Arrival.offeredOrders(HOST_REALM, session).isEmpty());
        assertTrue(Arrival.isDue(HOST_REALM, session));
    }

    @Test
    @DisplayName("The keys shown are never kept in the session, and only the session that showed them notes them")
    void keysStayOutOfTheSession() {
        HttpSession session = heldSession();
        List<String> keys = Orders.keysToNote(HOST_REALM, session);

        java.util.Collections.list(session.getAttributeNames()).forEach(name ->
                keys.forEach(key -> assertFalse(String.valueOf(session.getAttribute(name)).contains(key), name)));
        assertEquals(keys, Orders.keysToNote(HOST_REALM, session), "The same until noted");
        assertFalse(Orders.keysNoted(HOST_REALM, heldSession()), "Shown elsewhere, not here");
        assertTrue(Orders.keysNoted(HOST_REALM, session));
    }

    @Test
    @DisplayName("Leaving from the arrival leaves nothing owed nor open")
    void logoutFromTheArrival() {
        HttpSession session = heldSession();

        Auth.logout(HOST_REALM, session);

        assertFalse(Arrival.isDue(HOST_REALM, session));
        assertFalse(Auth.isAuthenticated(HOST_REALM, session));
    }

    @Test
    @DisplayName("A single request (Basic) for an account owing something is refused and opens no session")
    void singleRequestOwingIsRefused() {
        AtomicBoolean asked = new AtomicBoolean();

        AuthResult result = Auth.authenticateRequest(HOST_REALM, email, PASSWORD, null, () -> {
            asked.set(true);
            return new FakeHttpSession();
        });

        AuthResult.ArrivalRequired held = assertInstanceOf(AuthResult.ArrivalRequired.class, result);
        assertEquals(HandOffStep.PENDING_ORDERS, held.step());
        assertFalse(asked.get(), "No session is opened for what a single request cannot go through");
    }
}
