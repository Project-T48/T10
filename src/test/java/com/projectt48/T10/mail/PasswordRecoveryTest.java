package com.projectt48.T10.mail;

import com.projectt48.T10.api.Accounts;
import com.projectt48.T10.api.Auth;
import com.projectt48.T10.api.PasswordRecovery;
import com.projectt48.T10.api.RescueKeys;
import com.projectt48.T10.enums.MailType;
import com.projectt48.T10.enums.RecoveryResult;
import com.projectt48.T10.interfaces.AuthResult;
import com.projectt48.T10.testing.FakeHttpSession;
import jakarta.servlet.http.HttpSession;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Locale;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

@Tag("slow")
class PasswordRecoveryTest extends MailTestBase {

    private static final String NEW_PASSWORD = "Another-password-2";

    private static RecoveryResult complete(String code, String key, HttpSession session) {
        return PasswordRecovery.complete(MAIL_REALM, code, key, NEW_PASSWORD, NEW_PASSWORD, session);
    }

    private static List<String> keys(String idUser) {
        return RescueKeys.regenerateRescueKeysWithoutProof(MAIL_REALM, idUser);
    }

    /** Waits for the background to have settled what this session may do without a code. */
    private static void awaitWithoutCode(HttpSession session, String guardId) throws InterruptedException {
        for (int i = 0; i < 500 && MailCodeActions.whyWithoutCode(session, MAIL_REALM, guardId) == null; i++) {
            Thread.sleep(10);
        }
    }

    @Test
    @DisplayName("The code and a rescue key change the password; neither alone does, and a mistake spends nothing")
    void codeAndKey() throws InterruptedException {
        String email = freshAddress();
        String idUser = account(email, true);
        List<String> keys = keys(idUser);
        int alerts = smtp.countTo(email);
        HttpSession session = new FakeHttpSession();
        assertEquals(RecoveryResult.NOT_STARTED, complete("12345678", keys.get(0), session));
        assertTrue(PasswordRecovery.start(MAIL_REALM, email, "10.0.0.1", session));
        String code = smtp.awaitTo(email, alerts + 1).code();

        assertEquals(RecoveryResult.PROOF_REFUSED, complete(null, keys.get(0), session), "The key alone");
        assertEquals(RecoveryResult.PROOF_REFUSED, complete(code, "not-a-key", session), "The code alone");
        assertEquals(RecoveryResult.PASSWORD_REFUSED,
                PasswordRecovery.complete(MAIL_REALM, code, keys.get(0), "short", "short", session));
        assertEquals(RecoveryResult.PASSWORD_REFUSED,
                PasswordRecovery.complete(MAIL_REALM, code, keys.get(0), NEW_PASSWORD, NEW_PASSWORD + "x", session));
        assertEquals(keys.size(), RescueKeys.countRemainingRescueKeys(MAIL_REALM, idUser), "No key spent yet");
        // The wrong key a moment ago is made to wait, as at any other door.
        Thread.sleep(3_000);
        assertTrue(PasswordRecovery.check(MAIL_REALM, code, keys.get(0), session));
        assertEquals(keys.size(), RescueKeys.countRemainingRescueKeys(MAIL_REALM, idUser), "Checking spends nothing");
        // Asked from another session, the same code opens nothing.
        HttpSession thief = new FakeHttpSession();
        assertEquals(RecoveryResult.NOT_STARTED, complete(code, keys.get(0), thief));

        assertEquals(RecoveryResult.CHANGED, complete(code.substring(0, 4) + " " + code.substring(4), keys.get(0), session));
        assertEquals(keys.size() - 1, RescueKeys.countRemainingRescueKeys(MAIL_REALM, idUser));
        assertEquals(RecoveryResult.NOT_STARTED, complete(code, keys.get(1), session), "Used once");
        accepted(Auth.login(MAIL_REALM, email, NEW_PASSWORD, "10.0.0.1", null, new FakeHttpSession()));
        String subject = MailActions.preview(HOST_REALM, MAIL_REALM, MailType.PASSWORD_CHANGED, Locale.FRENCH).subject();
        smtp.awaitTo(email, alerts + 2);
        assertTrue(smtp.received().stream().anyMatch(mail -> mail.to().equals(email)
                && subject.equals(mail.header("Subject"))), "The holder is told");
    }

    @Test
    @DisplayName("One address alone does not use up what a mailbox may be sent")
    void oneAddressDoesNotShutTheOthersOut() {
        String email = freshAddress();
        account(email, true);
        for (int i = 0; i < MailQuota.PER_MAILBOX_AND_IP; i++) {
            assertTrue(PasswordRecovery.start(MAIL_REALM, email, "10.0.3.1", new FakeHttpSession()));
        }
        assertFalse(PasswordRecovery.start(MAIL_REALM, email, "10.0.3.1", new FakeHttpSession()));
        assertTrue(PasswordRecovery.start(MAIL_REALM, email, "10.0.3.2", new FakeHttpSession()));
    }

    @Test
    @DisplayName("The password the account has is refused, and nothing is spent")
    void theSamePasswordIsRefused() throws InterruptedException {
        String email = freshAddress();
        String idUser = account(email, false);
        List<String> keys = keys(idUser);
        HttpSession session = new FakeHttpSession();
        PasswordRecovery.start(MAIL_REALM, email, "10.0.4.1", session);
        awaitWithoutCode(session, idUser);
        assertEquals(RecoveryResult.CHANGED, complete("", keys.get(0), session));

        HttpSession again = new FakeHttpSession();
        PasswordRecovery.start(MAIL_REALM, email, "10.0.4.1", again);
        awaitWithoutCode(again, idUser);
        assertEquals(RecoveryResult.PASSWORD_UNCHANGED, complete("", keys.get(1), again));
        assertEquals(keys.size() - 1, RescueKeys.countRemainingRescueKeys(MAIL_REALM, idUser));
    }

    @Test
    @DisplayName("Five wrong codes and the right one is no longer good; another cancels the one before")
    void tries() {
        String email = freshAddress();
        String key = keys(account(email, true)).get(0);
        int before = smtp.countTo(email);
        HttpSession session = new FakeHttpSession();
        PasswordRecovery.start(MAIL_REALM, email, "10.0.0.2", session);
        String code = smtp.awaitTo(email, before + 1).code();
        String wrong = code.equals("00000000") ? "00000001" : "00000000";
        for (int i = 0; i < MailCodes.TRIES; i++) {
            assertFalse(PasswordRecovery.check(MAIL_REALM, wrong, key, session));
        }
        assertFalse(PasswordRecovery.check(MAIL_REALM, code, key, session));
        PasswordRecovery.start(MAIL_REALM, email, "10.0.0.2", session);
        // Between the two, the failures were told to the holder.
        assertNull(smtp.awaitTo(email, before + 2).code());
        String second = smtp.awaitTo(email, before + 3).code();
        assertNotEquals(code, second);
        assertFalse(PasswordRecovery.check(MAIL_REALM, code, key, session));
        assertTrue(PasswordRecovery.check(MAIL_REALM, second, key, session));
    }

    @Test
    @DisplayName("The key alone is enough for an address never confirmed, or when the message cannot be sent")
    void keyAlone() throws InterruptedException {
        String unconfirmed = freshAddress();
        String idUser = account(unconfirmed, false);
        String key = keys(idUser).get(0);
        HttpSession session = new FakeHttpSession();
        PasswordRecovery.start(MAIL_REALM, unconfirmed, "10.0.0.3", session);
        awaitWithoutCode(session, idUser);
        assertEquals(RecoveryResult.CHANGED, complete("", key, session));

        String confirmed = freshAddress();
        String other = account(confirmed, true);
        String otherKey = keys(other).get(0);
        smtp.close();
        HttpSession down = new FakeHttpSession();
        PasswordRecovery.start(MAIL_REALM, confirmed, "10.0.0.3", down);
        awaitWithoutCode(down, other);
        assertEquals(RecoveryResult.CHANGED, complete(null, otherKey, down));
    }

    @Test
    @DisplayName("A limit reached is not an outage: the key alone still opens nothing, whoever's session it was")
    void limitIsNoOutage() throws InterruptedException {
        // An outage on one account must not serve another in the same session.
        String unconfirmed = freshAddress();
        String mine = account(unconfirmed, false);
        HttpSession session = new FakeHttpSession();
        PasswordRecovery.start(MAIL_REALM, unconfirmed, "10.0.0.4", session);
        awaitWithoutCode(session, mine);

        String email = freshAddress();
        String key = keys(account(email, true)).get(0);
        for (int i = 0; i < MailQuota.PER_MAILBOX; i++) {
            assertTrue(PasswordRecovery.start(MAIL_REALM, email, "10.0.1." + i, new FakeHttpSession()));
        }
        assertFalse(PasswordRecovery.start(MAIL_REALM, email.replace("@", "+label@"), "10.0.2.1", new FakeHttpSession()));
        assertFalse(PasswordRecovery.start(MAIL_REALM, email, "10.0.2.2", session));
        assertEquals(RecoveryResult.PROOF_REFUSED, complete(null, key, session));
    }

    @Test
    @DisplayName("An address nobody has is answered the same, limits included, and receives nothing")
    void unknownAddress() {
        String nobody = freshAddress();
        HttpSession session = new FakeHttpSession();
        for (int i = 0; i < MailQuota.PER_MAILBOX_AND_IP; i++) {
            assertTrue(PasswordRecovery.start(MAIL_REALM, nobody, "10.0.3.1", session));
        }
        assertFalse(PasswordRecovery.start(MAIL_REALM, nobody, "10.0.3.1", session));
        assertEquals(RecoveryResult.PROOF_REFUSED, complete(null, "any-key", session));
        assertEquals(0, smtp.countTo(nobody));
    }

    @Test
    @DisplayName("Without a mail server, a rescue key is enough, as before")
    void withoutMail() {
        String email = freshAddress();
        String key = keys(account(email, true)).get(0);
        MailActions.remove(HOST_REALM, serverId);
        assertFalse(PasswordRecovery.usesCode(MAIL_REALM));
        HttpSession session = new FakeHttpSession();
        assertTrue(PasswordRecovery.start(MAIL_REALM, email, "10.0.0.5", session));
        assertEquals(RecoveryResult.CHANGED, complete(null, key, session));
        assertInstanceOf(AuthResult.InvalidCredentials.class,
                Auth.login(MAIL_REALM, email, GOOD_PASSWORD, "10.0.0.5", null, new FakeHttpSession()));
        assertTrue(Accounts.idUserForRescue(MAIL_REALM, email).isPresent());
    }
}
