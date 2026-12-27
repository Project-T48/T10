package com.projectt48.T10.enums;

/** What became of a message handed over for sending. */
public enum MailOutcome {
    /** The server took it. Whether it reached the mailbox is not known here. */
    ACCEPTED,
    /** The realm carries no outgoing mail server: nothing was tried. */
    NO_SERVER,
    /** The server was reached and refused — or the message could not be sent as it was given. */
    REFUSED,
    /** The server could not be reached, or not safely. */
    UNREACHABLE
}
