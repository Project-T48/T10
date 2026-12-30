package com.projectt48.T10.mail;

import com.projectt48.T10.enums.MailEncryption;
import com.projectt48.T10.enums.MailProblem;
import com.projectt48.T10.records.MailResult;
import com.projectt48.T10.records.MailServerSettings;
import com.projectt48.logFacility.LogAPI;
import jakarta.mail.AuthenticationFailedException;
import jakarta.mail.Message;
import jakarta.mail.MessagingException;
import jakarta.mail.Session;
import jakarta.mail.Transport;
import jakarta.mail.internet.InternetAddress;
import jakarta.mail.internet.MimeBodyPart;
import jakarta.mail.internet.MimeMessage;
import jakarta.mail.internet.MimeMultipart;
import org.eclipse.angus.mail.smtp.SMTPAddressFailedException;
import org.eclipse.angus.mail.smtp.SMTPSenderFailedException;
import org.eclipse.angus.mail.util.MailConnectException;

import javax.net.ssl.SSLException;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.Date;
import java.util.Properties;

/**
 * The one class that speaks to the mail library: loaded at the first message only, so that T10 lives
 * without it (MailLibrary).
 */
final class SmtpTransport {

    private static final String CONNECT_TIMEOUT_MS = "10000";
    private static final String ANSWER_TIMEOUT_MS = "15000";

    private SmtpTransport() {
        // utility class
    }

    static MailResult send(MailServerSettings server, OutgoingMail mail) {
        // The library finds its parts through the thread's class loader, which a background thread
        // of a container may not have.
        Thread thread = Thread.currentThread();
        ClassLoader before = thread.getContextClassLoader();
        thread.setContextClassLoader(Session.class.getClassLoader());
        boolean connected = false;
        try {
            Session session = Session.getInstance(properties(server));
            MimeMessage message = message(session, server, mail);
            try (Transport transport = session.getTransport("smtp")) {
                transport.connect(server.host(), server.port(), server.username(),
                        server.username() == null ? null : server.password());
                connected = true;
                transport.sendMessage(message, message.getAllRecipients());
            }
            return MailResult.ACCEPTED;
        } catch (MessagingException | IOException | RuntimeException failure) {
            MailProblem problem = problemOf(failure, connected);
            // The server's own words, never the message: a code could be in it.
            LogAPI.warnFor("T10", "SmtpTransport", "[T10] Mail not accepted by " + server.host() + ":" + server.port() + " ("
                    + problem + "): " + firstLine(failure));
            return MailResult.of(problem);
        } finally {
            thread.setContextClassLoader(before);
        }
    }

    private static Properties properties(MailServerSettings server) {
        Properties settings = new Properties();
        settings.put("mail.smtp.host", server.host());
        settings.put("mail.smtp.port", String.valueOf(server.port()));
        settings.put("mail.smtp.auth", String.valueOf(server.username() != null));
        settings.put("mail.smtp.connectiontimeout", CONNECT_TIMEOUT_MS);
        settings.put("mail.smtp.timeout", ANSWER_TIMEOUT_MS);
        settings.put("mail.smtp.writetimeout", ANSWER_TIMEOUT_MS);
        // The certificate must be that server's.
        settings.put("mail.smtp.ssl.checkserveridentity", "true");
        if (server.encryption() == MailEncryption.STARTTLS) {
            settings.put("mail.smtp.starttls.enable", "true");
            // Required: a server that does not offer it is refused, never spoken to in clear.
            settings.put("mail.smtp.starttls.required", "true");
        } else if (server.encryption() == MailEncryption.TLS) {
            settings.put("mail.smtp.ssl.enable", "true");
        }
        return settings;
    }

    private static MimeMessage message(Session session, MailServerSettings server, OutgoingMail mail)
            throws MessagingException, IOException {
        String utf8 = StandardCharsets.UTF_8.name();
        MimeMessage message = new MimeMessage(session);
        InternetAddress from = new InternetAddress(server.senderAddress(), true);
        if (server.senderName() != null) {
            from.setPersonal(server.senderName(), utf8);
        }
        message.setFrom(from);
        message.setRecipient(Message.RecipientType.TO, new InternetAddress(mail.to(), true));
        message.setSubject(mail.subject(), utf8);
        message.setSentDate(new Date());
        // No automatic answer to a message nobody reads the answers of.
        message.setHeader("Auto-Submitted", "auto-generated");
        if (mail.html() == null) {
            message.setText(mail.text(), utf8);
        } else {
            MimeBodyPart text = new MimeBodyPart();
            text.setText(mail.text(), utf8);
            MimeBodyPart html = new MimeBodyPart();
            html.setText(mail.html(), utf8, "html");
            // The richest last: what a reader shows when it can.
            message.setContent(new MimeMultipart("alternative", text, html));
        }
        message.saveChanges();
        return message;
    }

    private static MailProblem problemOf(Exception failure, boolean connected) {
        for (Throwable cause = failure; cause != null; cause = next(cause)) {
            switch (cause) {
                case AuthenticationFailedException ignored -> {
                    return MailProblem.CREDENTIALS;
                }
                case SMTPSenderFailedException ignored -> {
                    return MailProblem.SENDER;
                }
                case SMTPAddressFailedException ignored -> {
                    return MailProblem.RECIPIENT;
                }
                case SSLException ignored -> {
                    return MailProblem.ENCRYPTION;
                }
                case MailConnectException ignored -> {
                    return MailProblem.CONNECTION;
                }
                case IOException ignored -> {
                    return MailProblem.CONNECTION;
                }
                default -> {
                    // Its cause may say more.
                }
            }
        }
        if (connected) {
            return MailProblem.MESSAGE;
        }
        String said = String.valueOf(failure.getMessage());
        return said.contains("STARTTLS") || said.contains("TLS") ? MailProblem.ENCRYPTION : MailProblem.CONNECTION;
    }

    private static Throwable next(Throwable cause) {
        if (cause instanceof MessagingException mail && mail.getNextException() != null) {
            return mail.getNextException();
        }
        return cause.getCause() == cause ? null : cause.getCause();
    }

    private static String firstLine(Exception failure) {
        String said = failure.getMessage() == null ? failure.getClass().getSimpleName() : failure.getMessage().strip();
        return said.lines().findFirst().orElse("");
    }
}
