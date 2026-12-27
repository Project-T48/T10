package com.projectt48.T10.mail;

import jakarta.annotation.Nullable;

import java.time.Instant;

/** What a message of T10's is about — as it is, never escaped yet. */
record MailData(@Nullable String name, @Nullable String code, int codeMinutes, Instant at, @Nullable String device,
                int failures, boolean sample) {

    static MailData code(@Nullable String name, String code, int minutes) {
        return new MailData(name, code, minutes, Instant.now(), null, 0, false);
    }

    static MailData alert(String name, @Nullable String device, int failures) {
        return new MailData(name, null, 0, Instant.now(), device, failures, false);
    }

    @Override
    public String toString() {
        return "MailData[]";
    }
}
