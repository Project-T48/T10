package com.projectt48.T10.mail;

import com.projectt48.T10.db.DbManager;
import com.projectt48.T10.enums.MailProblem;
import com.projectt48.T10.enums.MailType;
import com.projectt48.T10.functions.MailAddress;
import com.projectt48.T10.records.MailResult;
import com.projectt48.T10.records.MailServerSettings;
import com.projectt48.logFacility.LogAPI;
import jakarta.annotation.Nullable;

import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Sends the messages of the realms that carry an outgoing mail server. A realm that carries none — or
 * an application without the mail library — has no mail at all, and everything answers so.
 */
public final class MailService {

    /** How long a server that failed is held for down, unless a message goes through meanwhile. */
    static final long DOWN_MS = 10 * 60 * 1000L;

    private final MailServerDataBase store;
    private final MailTexts texts;
    private final MailComposer composer;
    /** Since when each server is known to be down, by server. */
    private final Map<String, Long> downSince = new ConcurrentHashMap<>();

    public MailService(DbManager configuration, DbManager vault) {
        this.store = new MailServerDataBase(configuration, vault);
        this.texts = new MailTexts(this.store);
        this.composer = new MailComposer(this.texts);
    }

    MailServerDataBase store() {
        return store;
    }

    MailTexts texts() {
        return texts;
    }

    MailComposer composer() {
        return composer;
    }

    /** Whether this realm sends mail: it carries a server, and the application has the library. */
    public boolean isAvailable(String realmId) {
        return realmId != null && MailLibrary.isPresent() && store.carriedBy(realmId).isPresent();
    }

    /** Whether this realm asks for confirmed addresses — never without a server to confirm them with. */
    public boolean isAddressRequired(String realmId) {
        return realmId != null && MailLibrary.isPresent()
                && store.carriedBy(realmId).map(MailServerDataBase.Carried::addressRequired).orElse(false);
    }

    /** Whether this realm's server failed lately, for everybody. */
    public boolean isDown(String realmId) {
        return store.carriedBy(realmId).map(carried -> downSince.get(carried.serverId()))
                .map(since -> System.currentTimeMillis() - since < DOWN_MS).orElse(false);
    }

    /** One of T10's messages, written then sent. It waits for the server's answer. */
    MailResult send(String realmId, MailType type, String to, Locale language, MailData data) {
        if (!isAvailable(realmId)) {
            return MailResult.of(MailLibrary.isPresent() ? MailProblem.NO_SERVER : MailProblem.LIBRARY);
        }
        return send(realmId, composer.compose(realmId, type, to, language, data).mail());
    }

    /** The application's own message (api.Mail). */
    public MailResult sendForApplication(String realmId, String to, String subject, @Nullable String text,
                                         @Nullable String html, Locale language) {
        String recipient = to == null ? null : to.strip();
        if (!MailAddress.isValid(recipient) || to.chars().anyMatch(Character::isISOControl)
                || subject == null || subject.isBlank() || subject.chars().anyMatch(Character::isISOControl)
                || (text == null || text.isBlank()) && (html == null || html.isBlank())) {
            LogAPI.warnFor("T10", "MailService", "[T10] Message of the application refused on " + realmId
                    + ": address, subject or content missing, or a line break in the address or the subject.");
            return MailResult.of(MailProblem.INVALID);
        }
        if (!isAvailable(realmId)) {
            return MailResult.of(MailLibrary.isPresent() ? MailProblem.NO_SERVER : MailProblem.LIBRARY);
        }
        return send(realmId, composer.application(realmId, recipient, subject.strip(),
                text == null || text.isBlank() ? null : text, html == null || html.isBlank() ? null : html, language));
    }

    MailResult send(String realmId, OutgoingMail mail) {
        Optional<MailServerDataBase.Stored> server = store.serverOf(realmId);
        if (server.isEmpty()) {
            return MailResult.of(MailProblem.NO_SERVER);
        }
        MailResult result;
        if (!MailAddress.isValid(mail.to())) {
            result = MailResult.of(MailProblem.INVALID);
        } else if (!server.get().passwordReads()) {
            LogAPI.warnFor("T10", "MailService", "[T10] The password of the mail server of " + realmId + " cannot be read ("
                    + server.get().password() + "): nothing is sent until it is, or is entered again.");
            result = MailResult.of(MailProblem.PASSWORD_UNREADABLE);
        } else {
            result = SmtpTransport.send(named(server.get().settings(), realmId), mail);
        }
        if (result.isAccepted()) {
            downSince.remove(server.get().serverId());
        } else if (result.problem().isServerDown()) {
            downSince.put(server.get().serverId(), System.currentTimeMillis());
        }
        return result;
    }

    /** A message sent with settings not recorded yet: the wizard's trial. */
    MailResult tryOut(MailServerSettings settings, OutgoingMail mail) {
        if (!MailLibrary.isPresent()) {
            return MailResult.of(MailProblem.LIBRARY);
        }
        return MailAddress.isValid(mail.to()) ? SmtpTransport.send(settings, mail) : MailResult.of(MailProblem.INVALID);
    }

    /** What was known of this server no longer holds: its settings changed. */
    void forgetDown(String serverId) {
        downSince.remove(serverId);
    }

    /** The sender's name, the realm's when the server was given none. */
    private static MailServerSettings named(MailServerSettings settings, String realmId) {
        if (settings.senderName() != null) {
            return settings;
        }
        String name = com.projectt48.T10.context.AppContext.get().getConfig(realmId).getAppName();
        return new MailServerSettings(settings.host(), settings.port(), settings.encryption(), settings.username(),
                settings.password(), settings.senderAddress(), name == null || name.isBlank() ? null
                : name.replaceAll("\\p{Cntrl}+", " ").strip());
    }
}
