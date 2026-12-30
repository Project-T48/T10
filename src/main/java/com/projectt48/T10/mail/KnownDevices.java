package com.projectt48.T10.mail;

import com.projectt48.T10.context.AppContext;
import com.projectt48.T10.enums.MailType;
import com.projectt48.T10.records.AccountBlob;
import com.projectt48.T10.internal.ConnectionChannel;
import com.projectt48.T10.security.CurrentHttpRequest;
import com.projectt48.logFacility.LogAPI;
import jakarta.annotation.Nullable;
import jakarta.servlet.http.HttpSession;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.security.SecureRandom;
import java.util.Base64;

/**
 * Tells a login from a device the account never used, on a realm that sends mail. A browser is known by
 * a cookie of its own, set at its first login there — a random value that opens nothing and says
 * nothing — a REST client by the name it gives. Only digests are kept, with the account.
 */
public final class KnownDevices {

    /** The browser's cookie: never a credential, only « this browser again ». */
    public static final String COOKIE = "T10_BROWSER";
    private static final int COOKIE_SECONDS = 400 * 24 * 60 * 60;

    private KnownDevices() {
        // utility class
    }

    /** Called at each login accepted. Never fails it. */
    public static void loggedIn(String realmId, String idUser, HttpSession session) {
        try {
            if (!AppContext.get().getMailService().isAvailable(realmId)) {
                // No message to send: nothing to recognise, and no cookie.
                return;
            }
            String digest = digest(identityOf(session));
            AccountBlob known = AppContext.get().getUserService().accountBlob(realmId, idUser);
            if (known.knowsDevice(digest)) {
                return;
            }
            AppContext.get().getUserService().updateAccountBlob(realmId, idUser, blob -> blob.withDevice(digest));
            // The first one recorded is not news: a new account, or one older than this memory.
            if (known.knownDevices() != null) {
                SecurityAlerts.tell(realmId, idUser, MailType.NEW_DEVICE);
            }
        } catch (RuntimeException failure) {
            LogAPI.warnFor("T10", "KnownDevices", "[T10] Device of a login not looked at on " + realmId + ": " + failure.getMessage());
        }
    }

    private static String identityOf(@Nullable HttpSession session) {
        if (session != null && session.getAttribute(ConnectionChannel.ATTRIBUTE) instanceof ConnectionChannel channel) {
            return "client:" + channel.name() + ":" + channel.client();
        }
        String cookie = CurrentHttpRequest.cookie(COOKIE);
        if (cookie != null && cookie.matches("[A-Za-z0-9_-]{32}")) {
            return "browser:" + cookie;
        }
        byte[] random = new byte[24];
        new SecureRandom().nextBytes(random);
        String fresh = Base64.getUrlEncoder().withoutPadding().encodeToString(random);
        if (CurrentHttpRequest.setCookie(COOKIE, fresh, COOKIE_SECONDS)) {
            return "browser:" + fresh;
        }
        // No answer to put a cookie on (a login over a WebSocket): what the browser says of itself.
        return "declared:" + SecurityAlerts.currentDevice();
    }

    private static String digest(String identity) {
        try {
            byte[] sha = MessageDigest.getInstance("SHA-256").digest(identity.getBytes(StandardCharsets.UTF_8));
            return Base64.getUrlEncoder().withoutPadding().encodeToString(sha);
        } catch (NoSuchAlgorithmException impossible) {
            throw new IllegalStateException(impossible);
        }
    }
}
