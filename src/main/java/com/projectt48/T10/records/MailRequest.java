package com.projectt48.T10.records;

import com.projectt48.T10.enums.MailType;
import jakarta.annotation.Nullable;

import java.io.Serializable;
import java.time.Instant;
import java.util.Locale;

/**
 * A message about to be written, as MailSupport is told of it. What people typed or their browser
 * declared — {@code name}, {@code device} — is given escaped, ready for HTML; the {@code plain} ones
 * are for the text version, never for HTML.
 *
 * @param language the language of whoever receives it
 * @param name the account's name, null when the message is for no account yet
 * @param code the code to type — the message must show it — null when the message carries none
 * @param codeMinutes how long the code is good for
 * @param link the page where the code is typed (MailSupport#codePage), null when none is declared
 * @param at when what is said happened
 * @param device the browser or client concerned, null when not known
 * @param failures how many logins failed, for that alert only
 * @param subject the subject T10 would give it
 * @param text what T10 would say, in plain text, without the code
 * @param sample whether it is a preview: made-up values, sent to nobody's account
 */
public record MailRequest(MailType type, String realmId, String realmName, Locale language,
                          @Nullable String name, @Nullable String plainName,
                          @Nullable String code, int codeMinutes, @Nullable String link,
                          Instant at, @Nullable String device, @Nullable String plainDevice, int failures,
                          String subject, String text, boolean sample) implements Serializable {

    /** Without the code: a developer's log is a log too. */
    @Override
    public String toString() {
        return "MailRequest[" + type + ", realm=" + realmId + ", language=" + language + "]";
    }
}
