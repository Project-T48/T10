package com.projectt48.T10.functions;

import com.google.gson.Gson;
import com.projectt48.T10.context.SecurityContext;
import com.projectt48.T10.enums.CommonDir;
import com.projectt48.T10.security.CurrentHttpRequest;

import java.util.ArrayList;
import java.util.List;

/**
 * Append-only local audit trail for admin-panel actions (captcha config, realm config override,
 * default-realm change, DB target change, OIDC provider add/remove — see AdminCenter's forms).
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
        LocalFiles.appendLine(CommonDir.adminAuditLog, LOG_NAME, GSON.toJson(entry));
    }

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

    /** All recorded entries, oldest first — empty if nothing has been logged yet. */
    public static List<Entry> readAll() {
        List<Entry> entries = new ArrayList<>();
        for (String line : LocalFiles.readLines(CommonDir.adminAuditLog, LOG_NAME)) {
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
        return readAll().stream()
                .filter(entry -> (entry.realmId() == null) ? includeInstallationWide : entry.realmId().equals(realmId))
                .toList();
    }
}
