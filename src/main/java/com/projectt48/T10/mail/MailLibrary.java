package com.projectt48.T10.mail;

/**
 * Whether the application brought a mail library: an optional dependency of T10, only for those who
 * send mail. Asked without loading anything of it, so that T10 starts the same without it.
 */
public final class MailLibrary {

    /** What an application adds to its pom.xml. */
    public static final String COORDINATES = "org.eclipse.angus:jakarta.mail:2.0.5";

    private static final boolean PRESENT = find();

    private MailLibrary() {
        // utility class
    }

    public static boolean isPresent() {
        return PRESENT;
    }

    private static boolean find() {
        try {
            Class.forName("jakarta.mail.Session", false, MailLibrary.class.getClassLoader());
            // The API alone sends nothing.
            Class.forName("org.eclipse.angus.mail.smtp.SMTPTransport", false, MailLibrary.class.getClassLoader());
            return true;
        } catch (ClassNotFoundException | LinkageError absent) {
            return false;
        }
    }
}
