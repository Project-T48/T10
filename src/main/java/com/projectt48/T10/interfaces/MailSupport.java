package com.projectt48.T10.interfaces;

import com.projectt48.T10.records.MailRequest;
import com.projectt48.T10.records.MailServerSettings;
import com.projectt48.T10.records.MailVersion;

/**
 * What a realm says of the mail T10 sends for it — optional, like sending mail itself: a realm whose
 * class does not implement it and that no outgoing server was given sends nothing, and nothing else
 * changes for it.
 */
public interface MailSupport {

    /**
     * The outgoing mail server this realm starts with. A seed, recorded once: afterwards the DevCenter's
     * « Mail » screen alone decides, removing it included. Two realms giving the same server share it.
     * Read the password from the environment or the application's configuration, never write it in the
     * class. Null (the default): none, a developer sets one on the screen or nobody does.
     */
    default MailServerSettings mailServer() {
        return null;
    }

    /** Whether the realm starts by asking for confirmed addresses — a seed too, recorded with the server. */
    default boolean confirmedAddressRequired() {
        return false;
    }

    /**
     * The full address of the page where a code is typed, for the message to carry a link to it — never
     * the code nor the account. Said here because T10 never guesses it from a request, whose address can
     * be forged. https, or http on the local machine. Null (the default): no link.
     */
    default String codePage() {
        return null;
    }

    /**
     * The realm's own version of a message: null (the default) for T10's, {@link MailVersion#wrapping}
     * for T10's words in the realm's presentation, {@link MailVersion#message} for one entirely its own.
     * Called for each message sent, and for each preview. A version that fails, is empty or forgets the
     * code is set aside for T10's, and the log says why. For a message of the application (Mail#send,
     * type APPLICATION), only a wrapping is used.
     */
    default MailVersion mail(MailRequest request) {
        return null;
    }
}
