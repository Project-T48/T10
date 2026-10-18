package com.projectt48.T10.api;

import com.projectt48.T10.db.InstallationActions;
import com.projectt48.T10.db.TransferLimit;
import com.projectt48.T10.exceptions.GlobalSettingRefusedException;
import com.projectt48.T10.functions.AdminAuditLogger;
import com.projectt48.T10.testing.AppContextTestBase;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;

import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

/**
 * The audit is written by T10's API, once, whoever asks: a front-end calling the API records
 * nothing itself, and a refused call records nothing at all.
 */
@Tag("administration")
class ApiAuditTest extends AppContextTestBase {

    @AfterEach
    void forgetWhatTheseTestsWrote() {
        TransferLimit.forget(HOST_REALM);
    }

    private static List<AdminAuditLogger.Entry> since(long start, String realmId, String action) {
        return AdminAuditLogger.readAll().stream()
                .filter(entry -> entry.timestampEpochMs() >= start)
                .filter(entry -> realmId.equals(entry.realmId()) && action.equals(entry.action()))
                .toList();
    }

    @Test
    @DisplayName("An API call records its action once, the application's code as the actor outside a request")
    void apiCallIsRecordedOnce() {
        long start = System.currentTimeMillis();
        long bytes = 2 * Uploads.MIN_BYTES + 7;

        Uploads.setMaxBytes(HOST_REALM, bytes);

        List<AdminAuditLogger.Entry> recorded = since(start, HOST_REALM, "realm.uploadMax");
        assertEquals(1, recorded.size(), "Recorded once, by the API itself");
        assertEquals("bytes=" + bytes, recorded.getFirst().details());
        assertEquals(AdminAuditLogger.CODE, recorded.getFirst().adminIdUser(), "No request: the code acted");
    }

    @Test
    @DisplayName("A refused API call records nothing")
    void refusedCallIsNotRecorded() {
        long start = System.currentTimeMillis();

        assertThrows(IllegalArgumentException.class, () -> Uploads.setMaxBytes(HOST_REALM, Uploads.MIN_BYTES - 1));
        assertThrows(GlobalSettingRefusedException.class,
                () -> InstallationActions.setLostSecretRepair(SECOND_HOST_REALM, true));

        assertEquals(List.of(), since(start, HOST_REALM, "realm.uploadMax"));
        assertEquals(List.of(), since(start, SECOND_HOST_REALM, "vault.lost.repair"));
    }
}
