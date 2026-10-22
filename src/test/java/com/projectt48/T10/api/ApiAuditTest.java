package com.projectt48.T10.api;

import com.projectt48.T10.context.AppContext;
import com.projectt48.T10.db.InstallationActions;
import com.projectt48.T10.db.TransferLimit;
import com.projectt48.T10.enums.ConfigOrigin;
import com.projectt48.T10.exceptions.GlobalSettingRefusedException;
import com.projectt48.T10.functions.AdminAuditLogger;
import com.projectt48.T10.functions.ConfigHistory;
import com.projectt48.T10.records.ConfigChange;
import com.projectt48.T10.records.ConfigHistoryEntry;
import com.projectt48.T10.testing.AppContextTestBase;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;

import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * A change of configuration is written by T10's API, once, whoever asks — in the configuration
 * history, not the audit log: a front-end calling the API records nothing itself, and a refused
 * call records nothing at all.
 */
@Tag("administration")
class ApiAuditTest extends AppContextTestBase {

    @AfterEach
    void forgetWhatTheseTestsWrote() {
        TransferLimit.forget(HOST_REALM);
    }

    private static List<ConfigHistoryEntry> since(long start, String realmId) {
        return AppContext.get().getConfigHistoryService().history(realmId).stream()
                .filter(entry -> entry.changedAt() >= start && entry.origin() == ConfigOrigin.ADMIN)
                .toList();
    }

    @Test
    @DisplayName("An API call records the fields it changed once, the application's code as the actor outside a request")
    void apiCallIsRecordedOnce() {
        long start = System.currentTimeMillis();
        long before = TransferLimit.maxBytes(HOST_REALM);
        long bytes = 2 * Uploads.MIN_BYTES + 7;

        Uploads.setMaxBytes(HOST_REALM, bytes);

        List<ConfigHistoryEntry> recorded = since(start, HOST_REALM);
        assertEquals(1, recorded.size(), "Recorded once, by the API itself");
        assertEquals(List.of(ConfigChange.of("uploadMaxBytes", before, bytes)), recorded.getFirst().changes(),
                "The one field changed, before and after");
        assertEquals(AdminAuditLogger.CODE, recorded.getFirst().actor(), "No request: the code acted");
        assertTrue(AdminAuditLogger.readAll().stream()
                        .noneMatch(entry -> entry.timestampEpochMs() >= start && HOST_REALM.equals(entry.realmId())),
                "A change of configuration is in the history only, never in the audit log");
    }

    @Test
    @DisplayName("A refused API call records nothing")
    void refusedCallIsNotRecorded() {
        long start = System.currentTimeMillis();

        assertThrows(IllegalArgumentException.class, () -> Uploads.setMaxBytes(HOST_REALM, Uploads.MIN_BYTES - 1));
        assertThrows(GlobalSettingRefusedException.class,
                () -> InstallationActions.setLostSecretRepair(SECOND_HOST_REALM, true));

        assertEquals(List.of(), since(start, HOST_REALM));
        assertEquals(List.of(), since(start, ConfigHistory.INSTALLATION));
    }
}
