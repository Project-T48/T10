package com.projectt48.T10.records;

import jakarta.annotation.Nullable;

import java.io.Serializable;

/**
 * A realm's own version of a message (MailSupport#mail): what surrounds T10's words, or a message
 * entirely its own.
 *
 * @param before HTML put before T10's words — the document's start included — null for a whole message
 * @param after HTML put after them, null for a whole message
 * @param subject the subject of a whole message, null for a wrapping
 * @param text its plain text, null to have T10 draw it from the HTML
 * @param html its HTML, null for a message in plain text
 */
public record MailVersion(@Nullable String before, @Nullable String after, @Nullable String subject,
                          @Nullable String text, @Nullable String html) implements Serializable {

    /** T10's words in the realm's own presentation: a logo and colours before, a footer after. */
    public static MailVersion wrapping(String before, String after) {
        return new MailVersion(before == null ? "" : before, after == null ? "" : after, null, null, null);
    }

    /** A message entirely the realm's own; {@code text} may be null, {@code html} too, never both. */
    public static MailVersion message(String subject, @Nullable String text, @Nullable String html) {
        return new MailVersion(null, null, subject, text, html);
    }

    public boolean isWrapping() {
        return before != null;
    }
}
