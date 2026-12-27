package com.projectt48.T10.enums;

/** Why a message was not accepted — for a screen to say it, and the log. */
public enum MailProblem {
    /** The realm carries no server. */
    NO_SERVER(MailOutcome.NO_SERVER, false),
    /** The mail library is not among the application's dependencies. */
    LIBRARY(MailOutcome.NO_SERVER, false),
    /** The server's password was lost from the vault, or cannot be opened for now. */
    PASSWORD_UNREADABLE(MailOutcome.UNREACHABLE, true),
    /** No machine of that name, nothing listening there, or no answer in time. */
    CONNECTION(MailOutcome.UNREACHABLE, true),
    /** No encryption offered, or a certificate that is not that server's. */
    ENCRYPTION(MailOutcome.UNREACHABLE, true),
    /** The user name or the password is refused. */
    CREDENTIALS(MailOutcome.REFUSED, true),
    /** The server refuses this sender. */
    SENDER(MailOutcome.REFUSED, true),
    /** The server refuses this recipient. */
    RECIPIENT(MailOutcome.REFUSED, false),
    /** The server refuses the message. */
    MESSAGE(MailOutcome.REFUSED, false),
    /** The address or the subject given cannot be sent as it is: nothing was tried. */
    INVALID(MailOutcome.REFUSED, false);

    private final MailOutcome outcome;
    private final boolean serverDown;

    MailProblem(MailOutcome outcome, boolean serverDown) {
        this.outcome = outcome;
        this.serverDown = serverDown;
    }

    public MailOutcome outcome() {
        return outcome;
    }

    /** Whether no other message would go through either: the server's own fault, not this message's. */
    public boolean isServerDown() {
        return serverDown;
    }
}
