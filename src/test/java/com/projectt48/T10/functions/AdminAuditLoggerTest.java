package com.projectt48.T10.functions;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * The admin audit trail. It writes to a single fixed file name, so tests can't get a private log —
 * each one tags its entries with a unique marker and filters readAll() on it instead.
 */
class AdminAuditLoggerTest {

    private static List<AdminAuditLogger.Entry> entriesTagged(String marker) {
        return AdminAuditLogger.readAll().stream()
                .filter(e -> e.details() != null && e.details().contains(marker))
                .toList();
    }

    @Test
    @DisplayName("A logged action is readable back with all its fields")
    void loggedActionRoundTrips() {
        String marker = "marqueur-" + UUID.randomUUID();
        AdminAuditLogger.log("admin-1", "realm-A", "realm.save", "champ=appName " + marker);

        List<AdminAuditLogger.Entry> found = entriesTagged(marker);
        assertEquals(1, found.size(), "L'entrée doit être relue exactement une fois");

        AdminAuditLogger.Entry entry = found.getFirst();
        assertEquals("admin-1", entry.adminIdUser());
        assertEquals("realm-A", entry.realmId());
        assertEquals("realm.save", entry.action());
        assertTrue(entry.timestampEpochMs() > 0, "L'horodatage doit être renseigné");
    }

    @Test
    @DisplayName("Entries are returned oldest-first")
    void entriesAreChronological() {
        String marker = "ordre-" + UUID.randomUUID();
        AdminAuditLogger.log("admin-1", "realm-A", "action.1", "premiere " + marker);
        AdminAuditLogger.log("admin-1", "realm-A", "action.2", "deuxieme " + marker);
        AdminAuditLogger.log("admin-1", "realm-A", "action.3", "troisieme " + marker);

        List<AdminAuditLogger.Entry> found = entriesTagged(marker);

        assertEquals(List.of("action.1", "action.2", "action.3"),
                found.stream().map(AdminAuditLogger.Entry::action).toList(),
                "readAll() rend les entrées de la plus ancienne à la plus récente (AuditLogViewer les inverse)");
    }

    @Test
    @DisplayName("An unresolvable admin is recorded as \"unknown\" rather than dropped")
    void nullAdminBecomesUnknown() {
        // A failed identity lookup must never suppress the audit entry itself — losing the record
        // of an action is worse than not knowing exactly who performed it.
        String marker = "admin-inconnu-" + UUID.randomUUID();
        AdminAuditLogger.log(null, "realm-A", "db.save", marker);

        assertEquals("unknown", entriesTagged(marker).getFirst().adminIdUser());
    }

    @Test
    @DisplayName("A host-wide action may carry no realm")
    void nullRealmIsAllowed() {
        // Changing the DB target isn't scoped to any single realm.
        String marker = "sans-realm-" + UUID.randomUUID();
        AdminAuditLogger.log("admin-1", null, "db.save", marker);

        AdminAuditLogger.Entry entry = entriesTagged(marker).getFirst();
        assertNotNull(entry);
        assertEquals("db.save", entry.action());
    }

    @Test
    @DisplayName("Details containing JSON-ish characters survive the round-trip")
    void detailsWithSpecialCharactersSurvive() {
        // Each entry is one JSON object per line; unescaped quotes or newlines in the details
        // would corrupt the line and make it silently unreadable on the way back.
        String marker = "special-" + UUID.randomUUID();
        String details = marker + " roles=[\"USER\",\"ADMIN\"] motif=\"changement d'équipe\"";
        AdminAuditLogger.log("admin-1", "realm-A", "user.roleChange", details);

        assertEquals(details, entriesTagged(marker).getFirst().details());
    }

    @Test
    @DisplayName("currentAdminIdUser returns null outside a session rather than throwing")
    void currentAdminIdUserIsSafeOutsideASession() {
        // Called from every admin form; with no Vaadin session in scope it must degrade to null
        // (logged as "unknown"), never break the action being audited.
        assertEquals(null, AdminAuditLogger.currentAdminIdUser());
    }

    @Test
    @DisplayName("An administrator reads their realm's entries, and the installation-wide ones only as a developer")
    void readingForARealmKeepsToThatRealm() {
        // One file for every realm: its screens used to show an administrator what was done on all of them.
        String marker = "portee-" + UUID.randomUUID();
        String realmA = "realm-A-" + marker;
        String realmB = "realm-B-" + marker;
        AdminAuditLogger.log("admin-1", realmA, "user.block", "a " + marker);
        AdminAuditLogger.log("admin-2", realmB, "user.block", "b " + marker);
        AdminAuditLogger.log("dev-1", null, "db.save", "installation " + marker);

        List<String> forAdministrator = AdminAuditLogger.readForRealm(realmA, false).stream()
                .map(AdminAuditLogger.Entry::details)
                .filter(details -> details != null && details.contains(marker))
                .toList();
        List<String> forDeveloper = AdminAuditLogger.readForRealm(realmA, true).stream()
                .map(AdminAuditLogger.Entry::details)
                .filter(details -> details != null && details.contains(marker))
                .toList();

        assertEquals(List.of("a " + marker), forAdministrator,
                "Ni un autre realm, ni l'installation, pour un administrateur");
        assertEquals(List.of("a " + marker, "installation " + marker), forDeveloper,
                "Son realm et l'installation pour un développeur, jamais un autre realm");
    }
}
