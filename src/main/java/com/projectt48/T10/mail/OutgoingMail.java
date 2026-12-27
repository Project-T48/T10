package com.projectt48.T10.mail;

import jakarta.annotation.Nullable;

/**
 * A message ready to go.
 *
 * @param html null for a message in plain text only
 */
public record OutgoingMail(String to, String subject, String text, @Nullable String html) {

    /** Neither the recipient nor the content: a code could be in it. */
    @Override
    public String toString() {
        return "OutgoingMail[]";
    }
}
