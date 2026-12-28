package com.projectt48.T10.mail;

import com.projectt48.T10.api.Mail;
import com.projectt48.T10.context.AppContext;
import com.projectt48.T10.db.JdbcSupport;
import com.projectt48.T10.db.LostSecrets;
import com.projectt48.T10.enums.MailEncryption;
import com.projectt48.T10.enums.MailOutcome;
import com.projectt48.T10.enums.MailProblem;
import com.projectt48.T10.enums.MailType;
import com.projectt48.T10.internal.SecretState;
import com.projectt48.T10.exceptions.GlobalSettingRefusedException;
import com.projectt48.T10.exceptions.SecretRequiredException;
import com.projectt48.T10.functions.GlobalEncryptCipher;
import com.projectt48.T10.realm.T22;
import com.projectt48.T10.records.MailServerSettings;
import com.projectt48.T10.internal.MailServerView;
import com.projectt48.T10.records.MailVersion;
import com.projectt48.T10.testing.FakeSmtpServer;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

@Tag("platform")
class MailServerTest extends MailTestBase {

    @Test
    @DisplayName("The application sends through the realm's server, in both versions")
    void applicationSends() {
        assertTrue(Mail.isAvailable(MAIL_REALM));
        assertTrue(Mail.send(MAIL_REALM, "somebody@example.com", "Été à venir", "Bonjour é", "<p>Bonjour é</p>").isAccepted());
        FakeSmtpServer.Received mail = smtp.awaitTo("somebody@example.com", 1);
        assertEquals("Été à venir", mail.header("Subject"));
        assertEquals("Bonjour é", mail.part("text/plain").strip());
        assertEquals("<p>Bonjour é</p>", mail.part("text/html").strip());
        assertEquals("noreply@example.com", mail.from());
        assertTrue(mail.header("From").contains("Realm with mail"), "The realm's name when the server has none");
    }

    @Test
    @DisplayName("A realm without a server sends nothing, and says so")
    void noServer() {
        assertFalse(Mail.isAvailable(HOST_REALM));
        assertEquals(MailOutcome.NO_SERVER, Mail.send(HOST_REALM, "a@example.com", "s", "t", null).outcome());
    }

    @Test
    @DisplayName("A line break in the address or the subject is refused before anything is tried")
    void headerInjection() {
        for (String address : new String[]{"a@example.com\r\nBcc: b@example.com", "a@example.com, b@example.com",
                "a@example.com\n", "a b@example.com", "", null}) {
            assertEquals(MailProblem.INVALID, Mail.send(MAIL_REALM, address, "s", "t", null).problem(), address);
        }
        assertEquals(MailProblem.INVALID, Mail.send(MAIL_REALM, "a@example.com", "s\r\nBcc: b@example.com", "t", null).problem());
        assertEquals(MailProblem.INVALID, Mail.send(MAIL_REALM, "a@example.com", "s", null, " ").problem());
        assertEquals(0, smtp.countTo("a@example.com"));
    }

    @Test
    @DisplayName("Each failure is told apart, and only the server's own holds it for down")
    void failures() {
        smtp.refuseRecipient("gone@example.com");
        assertEquals(MailProblem.RECIPIENT, Mail.send(MAIL_REALM, "gone@example.com", "s", "t", null).problem());
        assertFalse(AppContext.get().getMailService().isDown(MAIL_REALM));
        smtp.refuseMessages(true);
        assertEquals(MailProblem.MESSAGE, Mail.send(MAIL_REALM, "a@example.com", "s", "t", null).problem());
        smtp.refuseMessages(false);

        MailServerSettings good = settings(smtp.port());
        assertEquals(MailProblem.CREDENTIALS, MailActions.tryServer(HOST_REALM, null, good.withPassword("wrong"),
                "a@example.com", Locale.FRENCH).problem());
        // STARTTLS asked for, not offered: never sent in clear.
        int before = smtp.received().size();
        assertEquals(MailProblem.ENCRYPTION, MailActions.tryServer(HOST_REALM, null, new MailServerSettings("localhost",
                smtp.port(), MailEncryption.STARTTLS, good.username(), good.password(), good.senderAddress(), null),
                "a@example.com", Locale.FRENCH).problem());
        assertEquals(before, smtp.received().size());

        smtp.close();
        assertEquals(MailProblem.CONNECTION, Mail.send(MAIL_REALM, "a@example.com", "s", "t", null).problem());
        assertTrue(AppContext.get().getMailService().isDown(MAIL_REALM));
    }

    @Test
    @DisplayName("Settings are recorded only once a trial went through, and only from the default realm")
    void triedFirst() {
        MailServerSettings other = new MailServerSettings("localhost", smtp.port(), MailEncryption.NONE,
                FakeSmtpServer.USER, "never tried", "noreply@example.com", null);
        assertThrows(IllegalStateException.class, () -> MailActions.save(HOST_REALM, null, other, Set.of(MAIL_REALM)));
        assertThrows(IllegalStateException.class, () -> MailActions.save(HOST_REALM, serverId, other, Set.of(MAIL_REALM)));
        assertThrows(GlobalSettingRefusedException.class, () -> MailActions.servers(MAIL_REALM));
        assertThrows(IllegalArgumentException.class, () -> new MailServerSettings("mail.example.com", 25,
                MailEncryption.NONE, null, null, "noreply@example.com", null).checked(), "In clear, to elsewhere");
    }

    @Test
    @DisplayName("The password is sealed in the vault, never shown, kept when none is given, and gone with the server")
    void password() {
        MailServerView shown = MailActions.servers(HOST_REALM).getFirst();
        assertNull(shown.settings().password());
        assertEquals(SecretState.PRESENT, shown.password());
        assertFalse(settings(1).toString().contains(FakeSmtpServer.PASSWORD));
        String sealed = JdbcSupport.querySingle(databases.configuration(), "SELECT smtpPassword FROM confMailServer",
                rs -> rs.getString(1)).orElseThrow();
        assertFalse(sealed.contains(FakeSmtpServer.PASSWORD));
        String key = GlobalEncryptCipher.vaultRefOf(sealed);

        // Only the realms change: no trial asked for again, the password stays.
        MailActions.save(HOST_REALM, serverId, shown.settings(), Set.of());
        assertFalse(Mail.isAvailable(MAIL_REALM));
        MailActions.save(HOST_REALM, serverId, shown.settings(), Set.of(MAIL_REALM));
        assertTrue(Mail.send(MAIL_REALM, "a@example.com", "s", "t", null).isAccepted());

        // Elsewhere, or less protected: the recorded password is not sent there, it is asked again.
        MailServerSettings kept = shown.settings();
        assertThrows(SecretRequiredException.class, () -> MailActions.tryServer(HOST_REALM, serverId,
                new MailServerSettings("127.0.0.1", kept.port(), kept.encryption(), kept.username(), null,
                        kept.senderAddress(), null), "a@example.com", Locale.FRENCH));

        MailActions.remove(HOST_REALM, serverId);
        assertEquals(0, JdbcSupport.querySingle(vault, "SELECT COUNT(*) FROM confEncryptKeyVault WHERE idTransaction = ?",
                rs -> rs.getInt(1), key).orElseThrow());
    }

    @Test
    @DisplayName("A password the vault lost is seen, and sends nothing rather than failing")
    void lostPassword() {
        String sealed = JdbcSupport.querySingle(databases.configuration(), "SELECT smtpPassword FROM confMailServer",
                rs -> rs.getString(1)).orElseThrow();
        GlobalEncryptCipher.deleteVaultEntry(vault, sealed);
        assertEquals(SecretState.LOST, MailActions.servers(HOST_REALM).getFirst().password());
        assertEquals(MailProblem.PASSWORD_UNREADABLE, Mail.send(MAIL_REALM, "a@example.com", "s", "t", null).problem());
        assertTrue(LostSecrets.scan(databases).stream().anyMatch(found -> "confMailServer".equals(found.reference().table())));
    }

    @Test
    @DisplayName("A realm carries one server: given to another, it leaves the first")
    void oneServerPerRealm() {
        try (FakeSmtpServer second = new FakeSmtpServer()) {
            String other = record(settings(second.port()), Set.of(MAIL_REALM));
            assertTrue(Mail.send(MAIL_REALM, "a@example.com", "s", "t", null).isAccepted());
            assertEquals(1, second.received().stream().filter(mail -> mail.to().equals("a@example.com")).count());
            MailActions.servers(HOST_REALM).forEach(server -> assertEquals(
                    server.serverId().equals(other) ? Set.of(MAIL_REALM) : Set.of(), server.realms()));
        }
    }

    @Test
    @DisplayName("Every message reads, in every language, its code in both versions and no variable left")
    void everyMessage() {
        T22.page = "https://app.example.com/account/code";
        for (Locale language : MailActions.languages(MAIL_REALM)) {
            for (MailType type : MailType.ofT10()) {
                MailActions.Preview preview = MailActions.preview(HOST_REALM, MAIL_REALM, type, language);
                String all = preview.subject() + preview.text() + preview.html();
                assertFalse(all.contains("[account"), type + " " + language + ": " + all);
                assertFalse(preview.text().matches("(?s).*\\{[a-z]+}.*"), type + " " + language + ": " + preview.text());
                assertEquals(type.carriesCode(), preview.text().contains("12345678"), type.name());
                assertEquals(type.carriesCode(), preview.html().contains("12345678"), type.name());
                assertEquals(type.carriesCode(), preview.html().contains("https://app.example.com/account/code"), type.name());
                assertTrue(preview.text().contains("Realm with mail"));
            }
        }
        T22.page = "http://app.example.com/code";
        assertFalse(MailActions.preview(HOST_REALM, MAIL_REALM, MailType.CONFIRM_ADDRESS, Locale.FRENCH).text()
                .contains("http"), "Not https: no link");
    }

    @Test
    @DisplayName("The realm's own version is used; one that fails, is empty or forgets the code is not")
    void ownVersions() {
        T22.version = request -> MailVersion.wrapping("<html><body><b>LOGO</b>", "<i>FOOT</i></body></html>");
        MailActions.Preview wrapped = MailActions.preview(HOST_REALM, MAIL_REALM, MailType.CONFIRM_ADDRESS, Locale.FRENCH);
        assertTrue(wrapped.html().startsWith("<html><body><b>LOGO</b>") && wrapped.html().contains("12345678")
                && wrapped.html().endsWith("<i>FOOT</i></body></html>"));
        assertTrue(Mail.send(MAIL_REALM, "w@example.com", "s", "1 < 2", null).isAccepted());
        assertTrue(smtp.awaitTo("w@example.com", 1).part("text/html").contains("LOGO"));
        assertTrue(smtp.awaitTo("w@example.com", 1).part("text/html").contains("1 &lt; 2"));

        T22.version = request -> request.type() == MailType.CONFIRM_ADDRESS
                ? MailVersion.message("Mine", null, "<style>p{}</style><p>Your code:</p><p>" + request.code() + "</p>") : null;
        MailActions.Preview own = MailActions.preview(HOST_REALM, MAIL_REALM, MailType.CONFIRM_ADDRESS, Locale.FRENCH);
        assertEquals("Mine", own.subject());
        assertEquals("Your code:\n\n12345678", own.text());
        assertNull(own.ownRefused());

        Map.<String, java.util.function.Function<com.projectt48.T10.records.MailRequest, MailVersion>>of(
                "fails", request -> { throw new IllegalStateException("template " + request.code()); },
                "empty", request -> MailVersion.message("Mine", " ", null),
                "no subject", request -> MailVersion.message(null, request.code(), null),
                "line break", request -> MailVersion.message("a\nBcc: x", request.code(), null),
                "no code", request -> MailVersion.message("Mine", "Hello", null),
                "code in one version only", request -> MailVersion.message("Mine", request.code(), "<p>Hello</p>"))
                .forEach((name, version) -> {
                    T22.version = version;
                    MailActions.Preview kept = MailActions.preview(HOST_REALM, MAIL_REALM, MailType.CONFIRM_ADDRESS,
                            Locale.FRENCH);
                    assertNotNull(kept.ownRefused(), name);
                    assertFalse(kept.ownRefused().contains("12345678"), "Never the code");
                    assertTrue(kept.text().contains("12345678") && !kept.subject().equals("Mine"), name);
                });
    }

    @Test
    @DisplayName("What people typed reaches HTML escaped")
    void escaped() {
        T22.version = request -> MailVersion.message("s", request.plainName(), "<p>" + request.name() + "</p>");
        OutgoingMail mail = AppContext.get().getMailService().composer().compose(MAIL_REALM, MailType.PASSWORD_CHANGED,
                "a@example.com", Locale.FRENCH, MailData.alert("<b>{realm}</b>", "<script>", 0)).mail();
        assertEquals("<p>&lt;b&gt;{realm}&lt;/b&gt;</p>", mail.html());
        T22.version = request -> null;
        mail = AppContext.get().getMailService().composer().compose(MAIL_REALM, MailType.PASSWORD_CHANGED,
                "a@example.com", Locale.FRENCH, MailData.alert("<b>{realm}</b>", "<script>", 0)).mail();
        assertFalse(mail.html().contains("<b>{") || mail.html().contains("<script>"));
        assertTrue(mail.text().contains("<b>{realm}</b>"), "A value holding braces is not a variable");
    }

    @Test
    @DisplayName("Texts change by realm and language, all or none, and go back to the delivered ones")
    void texts() {
        // Delivered in five languages: each names what it must, and nothing that would come out empty.
        for (Locale language : List.of(Locale.FRENCH, Locale.ENGLISH, Locale.GERMAN, Locale.ITALIAN)) {
            for (String one : MailTexts.keys()) {
                assertEquals(java.util.Optional.empty(),
                        MailTexts.problem(one, MailTexts.delivered(MAIL_REALM, one, language)), language + " " + one);
            }
        }
        assertEquals(MailTexts.Problem.UNKNOWN_VARIABLE, MailTexts.problem("T10MailPasswordChangedBody", "{count}").orElseThrow());
        assertEquals(MailTexts.Problem.UNKNOWN_VARIABLE, MailTexts.problem("T10MailConfirmAddressBody", "{name}").orElseThrow());
        assertEquals(MailTexts.Problem.MISSING_VARIABLE, MailTexts.problem("T10MailFailedLoginsBody", "Refus.").orElseThrow());
        assertEquals(MailTexts.Problem.MISSING_VARIABLE, MailTexts.problem("T10MailAlertDetail", "{date}").orElseThrow());
        assertEquals(java.util.Optional.empty(), MailTexts.problem("T10MailFailedLoginsBody", "{count} refus, {device}."));

        String key = "T10MailConfirmAddressBody";
        assertEquals(Map.of(key, MailTexts.Problem.MARKUP), MailActions.saveTexts(HOST_REALM, MAIL_REALM, Locale.FRENCH,
                Map.of(key, "<b>gras</b>", "T10MailFooter", "Bon")));
        assertTrue(MailActions.changedTexts(HOST_REALM, MAIL_REALM, Locale.FRENCH).isEmpty(), "None written");
        assertEquals(MailTexts.Problem.UNKNOWN_VARIABLE, MailTexts.problem(key, "Bonjour {nom}").orElseThrow());
        assertEquals(MailTexts.Problem.CONTROL_CHARACTER,
                MailTexts.problem("T10MailConfirmAddressSubject", "a\nBcc: b").orElseThrow());
        assertEquals(MailTexts.Problem.EMPTY, MailTexts.problem(key, " ").orElseThrow());

        assertTrue(MailActions.saveTexts(HOST_REALM, MAIL_REALM, Locale.FRENCH, Map.of(key, "Le mien pour {realm}.")).isEmpty());
        assertTrue(MailActions.preview(HOST_REALM, MAIL_REALM, MailType.CONFIRM_ADDRESS, Locale.FRENCH).text()
                .contains("Le mien pour Realm with mail."));
        assertFalse(MailActions.preview(HOST_REALM, MAIL_REALM, MailType.CONFIRM_ADDRESS, Locale.ENGLISH).text()
                .contains("Le mien"));
        MailActions.restoreTexts(HOST_REALM, MAIL_REALM, Locale.FRENCH, Set.of(key));
        assertFalse(MailActions.preview(HOST_REALM, MAIL_REALM, MailType.CONFIRM_ADDRESS, Locale.FRENCH).text()
                .contains("Le mien"));
    }
}
