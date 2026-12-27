package com.projectt48.T10.enums;

/** What became of a code asked for. */
public enum MailCodeState {
    /** The server took the message: the code is on its way. */
    SENT,
    /** Too many codes asked for within the hour: none sent, the last one still stands. */
    LIMITED,
    /** The message could not be sent. */
    OUTAGE,
    /** This realm sends no mail, or this address cannot be written to. */
    NOT_AVAILABLE,
    /** The address is confirmed already. */
    NOT_NEEDED
}
