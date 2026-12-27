package com.projectt48.T10.api;

import com.projectt48.T10.context.AppContext;
import com.projectt48.T10.functions.I18n;
import com.projectt48.T10.records.MailResult;
import jakarta.annotation.Nullable;

/**
 * The application's own messages, sent through the outgoing mail server its realm carries — set in the
 * DevCenter or given by the realm's class (MailSupport). Whom to write to, and how often, is the
 * application's affair: T10 counts only the codes it sends itself.
 */
public final class Mail {

    private Mail() {
    }

    /** Whether this realm sends mail: it carries a server, and the application has the mail library. */
    public static boolean isAvailable(String realmId) {
        return AppContext.get().getMailService().isAvailable(realmId);
    }

    /**
     * Sends one message to one address, and waits for the server's answer — up to some 25 seconds when it
     * gives none: call it off the request's thread when nobody waits for the outcome. What people typed
     * must come escaped in {@code html}. A realm that wraps its mail (MailSupport#mail) wraps this one too.
     *
     * @param text the plain text, drawn from {@code html} when null
     * @param html the HTML, null for a message in plain text
     * @return never an exception: refused at once for an address or a subject holding a line break, or
     * a message with no content
     */
    public static MailResult send(String realmId, String recipient, String subject, @Nullable String text,
                                  @Nullable String html) {
        return AppContext.get().getMailService().sendForApplication(realmId, recipient, subject, text, html,
                I18n.getLocale(realmId, null));
    }
}
