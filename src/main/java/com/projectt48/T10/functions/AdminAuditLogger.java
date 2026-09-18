package com.projectt48.T10.functions;

import com.google.gson.Gson;
import com.projectt48.T10.context.SecurityContext;
import com.projectt48.T10.enums.CommonDir;

import java.util.ArrayList;
import java.util.List;

/**
 * Append-only local audit trail for admin-panel actions (captcha config, realm config override,
 * default-realm change, DB target change, OIDC provider add/remove — see AdminCenter's forms).
 * One JSON object per line in an ever-growing local file, not a DB table (see
 * utilSave#appendLine) — an admin action that breaks DB connectivity must still be traceable
 * afterward.
 * <p>
 * Deliberately scoped to admin-panel actions only, not general end-user activity (account
 * deletion, 2FA changes, etc.) — a narrower, well-defined surface matching what was just built,
 * not an attempt at a general-purpose application audit log.
 */
public final class AdminAuditLogger {

    private static final Gson GSON = new Gson();
    private static final String LOG_NAME = "adminAudit";

    private AdminAuditLogger() {
        // utility class
    }

    public record Entry(long timestampEpochMs, String adminIdUser, String realmId, String action, String details) {
    }

    /**
     * @param adminIdUser the acting admin's idUser — null if unresolvable (e.g. a host-wide
     *                     action with no single realm/session context), logged as "unknown"
     * @param realmId      the realm affected — null for host-wide actions (e.g. DB target change)
     * @param action       a short stable identifier (e.g. "captcha.save", "realm.setDefault")
     * @param details      free-form human-readable summary of what changed
     */
    public static void log(String adminIdUser, String realmId, String action, String details) {
        Entry entry = new Entry(
                System.currentTimeMillis(),
                adminIdUser != null ? adminIdUser : "unknown",
                realmId,
                action,
                details
        );
        utilSave.appendLine(CommonDir.adminAuditLog, LOG_NAME, GSON.toJson(entry));
    }

    /**
     * The current session's authenticated idUser, resolved for logging purposes — null if the
     * session is unusable/anonymous (shouldn't happen from an ADMIN-gated admin form, but never
     * throws either way, since a failed audit-identity lookup shouldn't block the actual action).
     */
    public static String currentAdminIdUser() {
        try {
            return SecurityContext.getSecContext(VaadinSessionBridge.currentHttpSession()).getUserId();
        } catch (RuntimeException e) {
            return null;
        }
    }

    /**
     * All recorded entries, oldest first — empty if nothing has been logged yet.
     */
    public static List<Entry> readAll() {
        List<Entry> entries = new ArrayList<>();
        for (String line : utilSave.readLines(CommonDir.adminAuditLog, LOG_NAME)) {
            if (line != null && !line.isBlank()) {
                try {
                    entries.add(GSON.fromJson(line, Entry.class));
                } catch (RuntimeException ignored) {
                    // A malformed line (e.g. truncated by a crash mid-write) is skipped rather
                    // than failing the whole read — the audit trail is best-effort, not a
                    // transactional record.
                }
            }
        }
        return entries;
    }

    /**
     * The entries an administrator of realmId may read, oldest first: that realm's own, and — only with
     * {@code includeInstallationWide} — the actions that concern no single realm (a database target
     * saved, for instance).
     * <p>
     * The trail is one file for the whole installation, and every administrator used to read all of
     * it: another realm's blocks, role changes and identity providers, and the address of the database.
     */
    public static List<Entry> readForRealm(String realmId, boolean includeInstallationWide) {
        return readAll().stream()
                .filter(entry -> (entry.realmId() == null) ? includeInstallationWide : entry.realmId().equals(realmId))
                .toList();
    }
}
