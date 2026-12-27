package com.projectt48.T10.enums;

/** How the connection to an outgoing mail server is protected — always, but to this very machine. */
public enum MailEncryption {
    /** Opened in clear, then encrypted before anything is said: required, never optional. */
    STARTTLS(587),
    /** Encrypted from the first byte. */
    TLS(465),
    /** Never encrypted: accepted to the local machine only, for trials. */
    NONE(25);

    private final int usualPort;

    MailEncryption(int usualPort) {
        this.usualPort = usualPort;
    }

    /** The port such a server usually listens on — what the screen offers. */
    public int usualPort() {
        return usualPort;
    }
}
