package com.projectt48.T10.mail;

import com.projectt48.T10.api.Accounts;
import com.projectt48.T10.api.AddressConfirmation;
import com.projectt48.T10.api.Arrival;
import com.projectt48.T10.api.Auth;
import com.projectt48.T10.api.Roles;
import com.projectt48.T10.enums.HandOffStep;
import com.projectt48.T10.enums.MailCodeState;
import com.projectt48.T10.enums.Role;
import com.projectt48.T10.exceptions.AddressNotConfirmedException;
import com.projectt48.T10.interfaces.AuthResult;
import com.projectt48.T10.records.AccountRequest;
import com.projectt48.T10.testing.FakeHttpSession;
import jakarta.servlet.http.HttpSession;
import java.util.Set;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

@Tag("slow")
class AddressConfirmationTest extends MailTestBase {

    private AuthResult login(String email, HttpSession session) {
        return Auth.login(MAIL_REALM, email, GOOD_PASSWORD, "10.1.0.1", null, session);
    }

    @Test
    @DisplayName("Nothing asked by default; an account confirms its address by itself")
    void fromMyAccount() {
        String email = freshAddress();
        String idUser = account(email, false);
        firstKeysNoted(MAIL_REALM, idUser);
        HttpSession session = new FakeHttpSession();
        assertInstanceOf(AuthResult.Success.class, login(email, session));
        assertTrue(AddressConfirmation.isAvailable(MAIL_REALM, session));
        int before = smtp.countTo(email);
        assertEquals(MailCodeState.SENT, AddressConfirmation.request(MAIL_REALM, "10.1.0.1", session));
        String code = smtp.awaitTo(email, before + 1).code();
        assertFalse(AddressConfirmation.confirm(MAIL_REALM, "1" + code.substring(1).replace('1', '2') + "9", session));
        assertFalse(AddressConfirmation.isConfirmed(MAIL_REALM, idUser));
        assertTrue(AddressConfirmation.confirm(MAIL_REALM, code, session));
        assertTrue(AddressConfirmation.isConfirmed(MAIL_REALM, idUser));
        assertEquals(MailCodeState.NOT_NEEDED, AddressConfirmation.request(MAIL_REALM, "10.1.0.1", session));
    }

    @Test
    @DisplayName("Asked by the realm, a login is held until the address is confirmed")
    void heldAtLogin() {
        MailActions.requireAddress(HOST_REALM, MAIL_REALM, true);
        String email = freshAddress();
        String idUser = account(email, false);
        firstKeysNoted(MAIL_REALM, idUser);
        HttpSession session = new FakeHttpSession();
        AuthResult.ArrivalRequired held = assertInstanceOf(AuthResult.ArrivalRequired.class, login(email, session));
        assertEquals(HandOffStep.CONFIRM_ADDRESS, held.step());
        assertFalse(Auth.isAuthenticated(MAIL_REALM, session));
        assertThrows(IllegalStateException.class, () -> Arrival.done(MAIL_REALM, session));
        assertFalse(AddressConfirmation.goOnWithout(MAIL_REALM, session), "Nothing asked for yet");
        int before = smtp.countTo(email);
        assertEquals(MailCodeState.SENT, AddressConfirmation.request(MAIL_REALM, "10.1.0.2", session));
        assertFalse(AddressConfirmation.goOnWithout(MAIL_REALM, session), "The code is on its way");
        assertTrue(AddressConfirmation.confirm(MAIL_REALM, smtp.awaitTo(email, before + 1).code(), session));
        Arrival.done(MAIL_REALM, session);
        assertTrue(Auth.isAuthenticated(MAIL_REALM, session));
        assertInstanceOf(AuthResult.Success.class, login(email, new FakeHttpSession()));
    }

    @Test
    @DisplayName("A server that is down keeps no existing account out, and a limit reached does not open the way")
    void downOrLimited() {
        MailActions.requireAddress(HOST_REALM, MAIL_REALM, true);
        String email = freshAddress();
        firstKeysNoted(MAIL_REALM, account(email, false));
        HttpSession limited = new FakeHttpSession();
        login(email, limited);
        for (int i = 0; i < MailQuota.PER_MAILBOX_AND_IP; i++) {
            AddressConfirmation.request(MAIL_REALM, "10.1.0.3", limited);
        }
        assertEquals(MailCodeState.LIMITED, AddressConfirmation.request(MAIL_REALM, "10.1.0.3", limited));
        assertFalse(AddressConfirmation.goOnWithout(MAIL_REALM, limited));

        MailQuota.forgetAll();
        smtp.close();
        assertEquals(MailCodeState.OUTAGE, AddressConfirmation.request(MAIL_REALM, "10.1.0.3", limited));
        assertTrue(AddressConfirmation.goOnWithout(MAIL_REALM, limited));
        Arrival.done(MAIL_REALM, limited);
        assertTrue(Auth.isAuthenticated(MAIL_REALM, limited));
        // Known to be down: the next login is not even held.
        assertInstanceOf(AuthResult.Success.class, login(email, new FakeHttpSession()));
    }

    @Test
    @DisplayName("Who may change the mail settings is never held, and the rule leaves with the server")
    void neverLocksTheRepair() {
        // The mail settings are changed from the default realm: a developer there is let in.
        MailActions.save(HOST_REALM, serverId, settings(smtp.port()).withPassword(null), Set.of(MAIL_REALM, HOST_REALM));
        MailActions.requireAddress(HOST_REALM, HOST_REALM, true);
        String dev = freshAddress();
        String idDev = Accounts.registerAccount(HOST_REALM, dev, dev.substring(0, dev.indexOf('@')), GOOD_PASSWORD)
                .orElseThrow().idUser();
        firstKeysNoted(HOST_REALM, idDev);
        assertInstanceOf(AuthResult.ArrivalRequired.class,
                Auth.login(HOST_REALM, dev, GOOD_PASSWORD, "10.1.0.5", null, new FakeHttpSession()));
        Roles.addRole(HOST_REALM, idDev, Role.DEV);
        assertInstanceOf(AuthResult.Success.class,
                Auth.login(HOST_REALM, dev, GOOD_PASSWORD, "10.1.0.5", null, new FakeHttpSession()));

        MailActions.requireAddress(HOST_REALM, MAIL_REALM, true);
        String email = freshAddress();
        firstKeysNoted(MAIL_REALM, account(email, false));
        HttpSession held = new FakeHttpSession();
        assertInstanceOf(AuthResult.ArrivalRequired.class, login(email, held));
        MailActions.remove(HOST_REALM, serverId);
        assertFalse(AddressConfirmation.isOwed(MAIL_REALM, held));
        assertInstanceOf(AuthResult.Success.class, login(email, new FakeHttpSession()));
    }

    @Test
    @DisplayName("A registration becomes an account once its address is confirmed, and is confirmed with it")
    void registration() {
        MailActions.requireAddress(HOST_REALM, MAIL_REALM, true);
        String email = freshAddress();
        HttpSession session = new FakeHttpSession();
        AccountRequest filed = Accounts.fileRegistration(MAIL_REALM, email, "named" + System.nanoTime(), GOOD_PASSWORD, null)
                .orElseThrow();
        assertThrows(AddressNotConfirmedException.class,
                () -> Accounts.commitRegistration(MAIL_REALM, email, filed.idRequest(), session));
        assertEquals(MailCodeState.SENT,
                AddressConfirmation.requestForRegistration(MAIL_REALM, email, "10.1.0.4", session));
        String code = smtp.awaitTo(email, 1).code();
        assertFalse(AddressConfirmation.confirmForRegistration(MAIL_REALM, freshAddress(), code, session),
                "Another address than the one written to");
        assertTrue(AddressConfirmation.confirmForRegistration(MAIL_REALM, email, code, session));
        String idUser = Accounts.commitRegistration(MAIL_REALM, email, filed.idRequest(), session).orElseThrow().idUser();
        assertTrue(AddressConfirmation.isConfirmed(MAIL_REALM, idUser));
    }
}
