package com.projectt48.T10.mail;

import com.projectt48.T10.api.Admin;
import com.projectt48.T10.api.Auth;
import com.projectt48.T10.api.Otp;
import com.projectt48.T10.api.RescueKeys;
import com.projectt48.T10.context.AppContext;
import com.projectt48.T10.enums.MailType;
import com.projectt48.T10.functions.I18n;
import com.projectt48.T10.internal.ConnectionChannel;
import com.projectt48.T10.testing.FakeHttpSession;
import jakarta.servlet.http.HttpSession;
import java.time.Duration;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

@Tag("slow")
class SecurityAlertsTest extends MailTestBase {

    private String subjectOf(MailType type) {
        return MailActions.preview(HOST_REALM, MAIL_REALM, type, I18n.getLocale(MAIL_REALM, (String) null)).subject();
    }

    private long told(String email, MailType type) {
        smtp.countTo(email);
        String subject = subjectOf(type);
        return smtp.received().stream().filter(mail -> mail.to().equals(email) && subject.equals(mail.header("Subject"))).count();
    }

    private static HttpSession client(String name) {
        HttpSession session = new FakeHttpSession();
        session.setAttribute(ConnectionChannel.ATTRIBUTE, new ConnectionChannel("REST", name));
        return session;
    }

    @Test
    @DisplayName("What happens to an account is told to its holder, once, and never its secrets")
    void told() {
        String email = freshAddress();
        String idUser = account(email, false);
        firstKeysNoted(MAIL_REALM, idUser);
        assertEquals(0, smtp.countTo(email), "The first keys are not news");
        RescueKeys.regenerateRescueKeysWithoutProof(MAIL_REALM, idUser);
        assertEquals(1, told(email, MailType.RESCUE_KEYS_RENEWED));
        String secret = Otp.generateNewOtpSecret();
        Otp.updateTwoFactorSecretWithoutProof(MAIL_REALM, idUser, secret);
        assertEquals(1, told(email, MailType.SECOND_FACTOR_ADDED));
        Otp.updateTwoFactorSecretWithoutProof(MAIL_REALM, idUser, null);
        assertEquals(1, told(email, MailType.SECOND_FACTOR_REMOVED));
        Otp.updateTwoFactorSecretWithoutProof(MAIL_REALM, idUser, null);
        assertEquals(1, told(email, MailType.SECOND_FACTOR_REMOVED), "There was none left to remove");
        Admin.blockAccountWithoutProof(MAIL_REALM, idUser, "somebody-else", Duration.ofMinutes(1));
        assertEquals(1, told(email, MailType.ACCOUNT_BLOCKED));
        AppContext.get().getUserBlockService().setBlock(idUser, null, idUser, 60_000);
        assertEquals(1, told(email, MailType.EMERGENCY_LOCK));
        assertTrue(smtp.received().stream().noneMatch(mail -> mail.part("text/plain").contains(secret)
                || mail.part("text/html").contains("href")), "No secret, no link");
    }

    @Test
    @DisplayName("A new device is told; the first one, and one already seen, are not")
    void newDevice() {
        String email = freshAddress();
        account(email, false);
        Auth.login(MAIL_REALM, email, GOOD_PASSWORD, "10.2.0.1", null, client("One/1"));
        Auth.login(MAIL_REALM, email, GOOD_PASSWORD, "10.2.0.1", null, client("One/1"));
        assertEquals(0, told(email, MailType.NEW_DEVICE));
        Auth.login(MAIL_REALM, email, GOOD_PASSWORD, "10.2.0.1", null, client("Two/1"));
        assertEquals(1, told(email, MailType.NEW_DEVICE));
        Auth.login(MAIL_REALM, email, GOOD_PASSWORD, "10.2.0.1", null, client("Two/1"));
        Auth.login(MAIL_REALM, email, GOOD_PASSWORD, "10.2.0.1", null, client("One/1"));
        assertEquals(1, told(email, MailType.NEW_DEVICE));
    }

    @Test
    @DisplayName("Failed logins make one message, not one each")
    void failedLogins() {
        String email = freshAddress();
        String idUser = account(email, false);
        for (int i = 0; i < 4 * SecurityAlerts.FAILURES; i++) {
            SecurityAlerts.loginFailed(MAIL_REALM, idUser);
        }
        assertEquals(1, told(email, MailType.FAILED_LOGINS));
    }

    @Test
    @DisplayName("A server that is down undoes nothing, and T10's made-up address is never written to")
    void harmless() {
        String email = freshAddress();
        String idUser = account(email, false);
        String made = "x" + System.nanoTime() + "@test.t10.local";
        Otp.updateTwoFactorSecretWithoutProof(MAIL_REALM, account(made, false), Otp.generateNewOtpSecret());
        assertEquals(0, smtp.countTo(made));
        smtp.close();
        assertTrue(Otp.updateTwoFactorSecretWithoutProof(MAIL_REALM, idUser, Otp.generateNewOtpSecret()));
        assertTrue(Otp.isUseOtp(MAIL_REALM, idUser));
    }
}
