package com.projectt48.T10.records;

import jakarta.annotation.Nullable;

import java.util.Optional;
import java.util.regex.Pattern;

/**
 * What stands for a realm next to its name: the name of a Font Awesome icon (« house »), or an image
 * — a path of the application, an https address, or a file an administrator sent (RealmIconFile),
 * given here as a data: address. Any front end draws it from this.
 *
 * @param value the name, or the address
 * @param image whether it is an image
 */
public record RealmIcon(String value, boolean image) {

    /** Long enough for an address, short enough to stay a setting. */
    public static final int MAX_LENGTH = 500;

    /**
     * How a realm's setting says « the file sent for this realm »: followed by the file's digest, so
     * the configuration history tells one file from another without holding it. Never an address
     * {@link #parse} accepts.
     */
    public static final String FILE_PREFIX = "file:";

    private static final Pattern ICON_NAME = Pattern.compile("[a-z0-9]+(-[a-z0-9]+)*");
    private static final Pattern FORBIDDEN_IN_ADDRESS = Pattern.compile("[\\s\"'<>\\\\]");
    private static final String SECURE_WEB = "https://";

    /**
     * The icon this text names — empty for no text, and for anything else than a name or an address
     * an image may safely be taken from: no other scheme, no address of another host written
     * without https.
     */
    public static Optional<RealmIcon> parse(@Nullable String text) {
        if (text == null || text.isBlank() || text.length() > MAX_LENGTH) {
            return Optional.empty();
        }
        String value = text.trim();
        if (ICON_NAME.matcher(value).matches()) {
            return Optional.of(new RealmIcon(value, false));
        }
        boolean secure = value.startsWith(SECURE_WEB) && value.length() > SECURE_WEB.length();
        boolean local = !value.contains(":") && !value.startsWith("//");
        if ((secure || local) && !FORBIDDEN_IN_ADDRESS.matcher(value).find()) {
            return Optional.of(new RealmIcon(value, true));
        }
        return Optional.empty();
    }

    /** Whether this text names the file sent for the realm rather than an icon of its own. */
    public static boolean namesFile(@Nullable String text) {
        return text != null && text.startsWith(FILE_PREFIX);
    }

    /** Whether a realm's setting may hold this text: an icon, or the file sent for the realm. */
    public static boolean isStorable(@Nullable String text) {
        return namesFile(text) || parse(text).isPresent();
    }
}
