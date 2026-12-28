package com.projectt48.T10.internal;

import com.projectt48.T10.records.RealmIcon;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.Arrays;
import java.util.Base64;
import java.util.HexFormat;
import java.util.Optional;

/**
 * The image an administrator sent for a realm (confRealmIcon). Its type is read from its content,
 * never from what the browser announces, and limited to what cannot carry a script: an SVG can.
 *
 * @param contentType image/png, image/jpeg or image/webp
 * @param base64 the file
 * @param digest the start of its SHA-256, what the configuration history shows of it
 */
public record RealmIconFile(String contentType, String base64, String digest) {

    /** The largest image accepted, in bytes. */
    public static final int MAX_BYTES = 256 * 1024;

    private static final int DIGEST_LENGTH = 16;
    private static final byte[] PNG = {(byte) 0x89, 'P', 'N', 'G', 0x0D, 0x0A, 0x1A, 0x0A};
    private static final byte[] JPEG = {(byte) 0xFF, (byte) 0xD8, (byte) 0xFF};
    private static final byte[] RIFF = "RIFF".getBytes(StandardCharsets.US_ASCII);
    private static final byte[] WEBP = "WEBP".getBytes(StandardCharsets.US_ASCII);
    private static final int WEBP_MARK_OFFSET = 8;

    /**
     * This file, as a realm's icon.
     *
     * @throws IllegalArgumentException empty, larger than {@link #MAX_BYTES}, or neither a PNG, a
     * JPEG nor a WebP
     */
    public static RealmIconFile of(byte[] content) {
        if (content == null || content.length == 0) {
            throw new IllegalArgumentException("[T10] Icon refused: the file is empty.");
        }
        if (content.length > MAX_BYTES) {
            throw new IllegalArgumentException("[T10] Icon refused: " + content.length
                    + " bytes, " + MAX_BYTES + " at most.");
        }
        String contentType = contentTypeOf(content).orElseThrow(() -> new IllegalArgumentException(
                "[T10] Icon refused: neither a PNG, a JPEG nor a WebP."));
        return new RealmIconFile(contentType, Base64.getEncoder().encodeToString(content), digestOf(content));
    }

    /** The address a page gives this image, which needs nothing more from the server. */
    public String dataAddress() {
        return "data:" + contentType + ";base64," + base64;
    }

    /** What a realm's setting holds in place of this image (RealmIcon#FILE_PREFIX). */
    public String marker() {
        return RealmIcon.FILE_PREFIX + digest;
    }

    private static Optional<String> contentTypeOf(byte[] content) {
        if (startsWith(content, PNG, 0)) {
            return Optional.of("image/png");
        }
        if (startsWith(content, JPEG, 0)) {
            return Optional.of("image/jpeg");
        }
        if (startsWith(content, RIFF, 0) && startsWith(content, WEBP, WEBP_MARK_OFFSET)) {
            return Optional.of("image/webp");
        }
        return Optional.empty();
    }

    private static boolean startsWith(byte[] content, byte[] mark, int offset) {
        return content.length >= offset + mark.length
                && Arrays.equals(content, offset, offset + mark.length, mark, 0, mark.length);
    }

    private static String digestOf(byte[] content) {
        try {
            return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(content))
                    .substring(0, DIGEST_LENGTH);
        } catch (NoSuchAlgorithmException impossible) {
            throw new IllegalStateException("SHA-256 is missing from this JVM.", impossible);
        }
    }
}
