package com.projectt48.T10.functions;

import com.google.gson.Gson;
import com.projectt48.T10.context.AppContext;
import com.projectt48.T10.context.SecurityContext;
import com.projectt48.T10.enums.CommonDir;
import com.projectt48.T10.projectfiles.Journal;
import com.projectt48.T10.projectfiles.ProjectFilesException;
import com.projectt48.T10.security.CurrentHttpRequest;
import com.projectt48.logFacility.LogAPI;
import jakarta.servlet.http.HttpSession;

import java.util.ArrayList;
import java.util.List;
import java.util.Optional;

/**
 * Append-only local audit trail of administration actions — written by T10's API itself
 * ({@link #record}), never by a front-end: an action is recorded once, whoever asked for it.
 */
public final class AdminAuditLogger {

    private static final Gson GSON = new Gson();
    private static final String LOG_NAME = "adminAudit.log";

    /** Beyond it, the full file is set aside, and the oldest of them removed: some 250 000 entries kept. */
    private static final long MAX_BYTES = 5L * 1024 * 1024;
    private static final int FULL_FILES_KEPT = 9;

    private AdminAuditLogger() {
        // utility class
    }

    public record Entry(long timestampEpochMs, String adminIdUser, String realmId, String action, String details) {
    }

    /**
     * @param adminIdUser the acting admin's idUser
     * @param realmId the realm affected
     * @param action a short stable identifier (e.g. "captcha.save", "realm.setDefault")
     * @param details free-form human-readable summary of what changed
     */
    public static void log(String adminIdUser, String realmId, String action, String details) {
        Entry entry = new Entry(
                System.currentTimeMillis(),
                adminIdUser != null ? adminIdUser : "unknown",
                realmId,
                action,
                details
        );
        // One line per entry, not a file per object: written by gson, as it is read back.
        try {
            journal().append(GSON.toJson(entry));
        } catch (ProjectFilesException e) {
            LogAPI.errorFor("T10", "AdminAuditLogger", "[T10] Audit entry not written (" + action + "): " + e.getMessage(), e);
        }
    }

    private static Journal journal() {
        return journal(FULL_FILES_KEPT);
    }

    private static Journal journal(int full) {
        return T10Instance.files().journal(CommonDir.adminAuditLog, LOG_NAME).limitedTo(MAX_BYTES, full);
    }

    /**
     * Records an action done through T10's API — the one place it is recorded, whatever front-end
     * asked (a Vaadin screen, a REST call, the application's code). The actor is the account of the
     * request's session, {@link #CODE} outside any request.
     */
    public static void record(String realmId, String action, String details) {
        log(actorOf(requestSession(), realmId), realmId, action, details);
    }

    /** The same, the actor read from this session — the one the API call was given. */
    public static void record(HttpSession session, String realmId, String action, String details) {
        log(actorOf(session, realmId), realmId, action, details);
    }

    /**
     * Who acts on this realm through this session: the account it is signed in to there — a session may
     * hold another on the realm it displays — else the one it displays, else the one it holds anywhere,
     * else the request's, else {@link #CODE}.
     *
     * @param realmId null, or no realm, for what belongs to the whole installation
     */
    public static String actorOf(HttpSession session, String realmId) {
        String actor = accountOf(session, realmId);
        if (actor == null) {
            HttpSession asking = requestSession();
            actor = asking != session ? accountOf(asking, realmId) : null;
        }
        return actor != null ? actor : CODE;
    }

    private static String accountOf(HttpSession session, String realmId) {
        if (session == null) {
            return null;
        }
        try {
            Optional<SecurityContext> there = Optional.ofNullable(realmId).flatMap(AppContext.get()::findConfig)
                    .map(config -> SecurityContext.getHttp(session, config, config.getRealmId()))
                    .filter(SecurityContext::isSignedIn);
            if (there.isPresent()) {
                return there.get().getUserId();
            }
            String displayed = SecurityContext.getSecContext(session).getUserId();
            return displayed != null ? displayed : SecurityContext.getSharedUserId(session);
        } catch (RuntimeException unusable) {
            return null;
        }
    }

    private static HttpSession requestSession() {
        try {
            return CurrentHttpRequest.session();
        } catch (RuntimeException outsideAnyRequest) {
            return null;
        }
    }

    /** The actor of an action asked outside any request: the application's own code. */
    public static final String CODE = "code";

    /**
     * The current session's authenticated idUser, resolved for logging purposes — null if the
     * session is unusable/anonymous (shouldn't happen from an ADMIN-gated admin form, but never
     * throws either way, since a failed audit-identity lookup shouldn't block the actual action).
     */
    public static String currentAdminIdUser() {
        try {
            return SecurityContext.getSecContext(CurrentHttpRequest.session()).getUserId();
        } catch (RuntimeException e) {
            return null;
        }
    }

    /** All the entries kept, oldest first — empty if nothing has been logged yet. */
    public static List<Entry> readAll() {
        return read(FULL_FILES_KEPT);
    }

    /** The entries of the current file and of the {@code full} files before it, oldest first. */
    private static List<Entry> read(int full) {
        List<Entry> entries = new ArrayList<>();
        List<String> lines;
        try {
            lines = journal(full).lines();
        } catch (ProjectFilesException e) {
            LogAPI.errorFor("T10", "AdminAuditLogger", "[T10] Audit trail unreadable: " + e.getMessage(), e);
            return entries;
        }
        for (String line : lines) {
            if (line != null && !line.isBlank()) {
                try {
                    entries.add(GSON.fromJson(line, Entry.class));
                } catch (RuntimeException ignored) {
                    // A malformed line (e.g. truncated by a crash mid-write) is skipped rather than
                    // failing the whole read
                }
            }
        }
        return entries;
    }

    /**
     * The entries an administrator of realmId may read, oldest first: that realm's own, and — only
     * with {@code includeInstallationWide} — the actions that concern no single realm (a database
     * target saved, for instance).
     */
    public static List<Entry> readForRealm(String realmId, boolean includeInstallationWide) {
        return ofRealm(readAll(), realmId, includeInstallationWide);
    }

    /**
     * The {@code count} most recent of them, the latest first — the full files being read only when the
     * current one does not hold as many.
     */
    public static List<Entry> readLatest(String realmId, boolean includeInstallationWide, int count) {
        List<Entry> found = ofRealm(read(0), realmId, includeInstallationWide);
        if (found.size() < count) {
            found = readForRealm(realmId, includeInstallationWide);
        }
        return found.reversed().stream().limit(count).toList();
    }

    private static List<Entry> ofRealm(List<Entry> entries, String realmId, boolean includeInstallationWide) {
        return entries.stream()
                .filter(entry -> (entry.realmId() == null) ? includeInstallationWide : entry.realmId().equals(realmId))
                .toList();
    }
}
