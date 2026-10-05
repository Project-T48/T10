package com.projectt48.T10.service;

import com.projectt48.T10.records.AccountBlock;
import com.projectt48.T10.db.DatabaseTestBase;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Tag;

import java.util.Optional;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Covers the admin user-blocking rules, notably the one that isn't obvious from the schema: a
 * global block (idRealm NULL) takes priority over a realm-scoped one when both exist for the same
 * user — enforced by findActive's ORDER BY, which a later query rewrite could silently drop.
 */
@Tag("administration")
class UserBlockServiceTest extends DatabaseTestBase {

    private static final String REALM_A = "realm-A";
    private static final String REALM_B = "realm-B";
    private static final String ADMIN = "admin-idUser";

    private static final long ONE_HOUR = 3_600_000L;
    private static final long PERMANENT = -1L;

    private UserBlockService service;
    private String idUser;

    @BeforeEach
    void setUp() {
        service = new UserBlockService(dbManager);
        // Fresh subject per test: the vault/table is shared across the whole class.
        idUser = "user-" + UUID.randomUUID();
    }

    @Test
    @DisplayName("An unblocked user has no active block")
    void noBlockByDefault() {
        assertTrue(service.getActiveBlock(idUser, REALM_A).isEmpty());
    }

    @Test
    @DisplayName("A realm-scoped block applies to that realm only")
    void realmScopedBlockIsIsolated() {
        service.setBlock(idUser, REALM_A, ADMIN, ONE_HOUR);

        assertTrue(service.getActiveBlock(idUser, REALM_A).isPresent(),
                "The targeted realm must be blocked");
        assertTrue(service.getActiveBlock(idUser, REALM_B).isEmpty(),
                "The other realms must not be affected");
    }

    @Test
    @DisplayName("A global block applies to every realm")
    void globalBlockAppliesEverywhere() {
        service.setBlock(idUser, null, ADMIN, ONE_HOUR);

        assertTrue(service.getActiveBlock(idUser, REALM_A).isPresent());
        assertTrue(service.getActiveBlock(idUser, REALM_B).isPresent());
    }

    @Test
    @DisplayName("A global block wins over a realm-scoped one on the same user")
    void globalBlockTakesPriorityOverRealmScoped() {
        // The explicit rule of the design: query by realm, but prioritize the nullable row.
        service.setBlock(idUser, REALM_A, ADMIN, ONE_HOUR);
        service.setBlock(idUser, null, ADMIN, PERMANENT);

        AccountBlock effective = service.getActiveBlock(idUser, REALM_A)
                .orElseThrow(() -> new AssertionError("A block should be active"));

        assertNull(effective.idRealm(), "The block kept must be the global block (idRealm null)");
        assertTrue(effective.isPermanent(), "And therefore carry the duration of the global block");
    }

    @Test
    @DisplayName("Unblocking one scope leaves the other in place")
    void clearingOneScopeLeavesTheOther() {
        service.setBlock(idUser, REALM_A, ADMIN, ONE_HOUR);
        service.setBlock(idUser, null, ADMIN, ONE_HOUR);

        service.clearBlock(idUser, null); // lifts the global block only

        AccountBlock remaining = service.getActiveBlock(idUser, REALM_A)
                .orElseThrow(() -> new AssertionError("The realm's own block must remain"));
        assertEquals(REALM_A, remaining.idRealm());

        assertTrue(service.getActiveBlock(idUser, REALM_B).isEmpty(),
                "The non-targeted realm becomes free again once the global is lifted");
    }

    @Test
    @DisplayName("Re-blocking the same scope replaces rather than accumulates")
    void reBlockingSameScopeReplaces() {
        service.setBlock(idUser, REALM_A, ADMIN, ONE_HOUR);
        service.setBlock(idUser, REALM_A, ADMIN, PERMANENT);

        AccountBlock effective = service.getActiveBlock(idUser, REALM_A).orElseThrow();
        assertTrue(effective.isPermanent(),
                "The second block must replace the first, not add to it");
    }

    @Test
    @DisplayName("A permanent block never expires")
    void permanentBlockNeverExpires() {
        service.setBlock(idUser, REALM_A, ADMIN, PERMANENT);

        AccountBlock effective = service.getActiveBlock(idUser, REALM_A).orElseThrow();
        assertEquals(-1L, effective.timestampEnd(), "The sentinel -1 must be kept as it is");
        assertTrue(effective.isPermanent());
    }

    @Test
    @DisplayName("An expired block stops applying on its own")
    void expiredBlockNoLongerApplies() {
        // A duration already in the past: getActiveBlock filters on timestampEnd, so no cleanup job
        // is needed for a block to lapse.
        service.setBlock(idUser, REALM_A, ADMIN, -ONE_HOUR);

        assertTrue(service.getActiveBlock(idUser, REALM_A).isEmpty(),
                "A block whose deadline has passed must no longer apply");
    }

    @Test
    @DisplayName("The issuing admin is recorded for the audit trail")
    void issuingAdminIsRecorded() {
        service.setBlock(idUser, REALM_A, ADMIN, ONE_HOUR);

        assertEquals(ADMIN, service.getActiveBlock(idUser, REALM_A).orElseThrow().idUserOrderBlock(),
                "The admin behind the block must be kept");
    }

    @Test
    @DisplayName("GDPR deletion removes every block for the user")
    void deleteAllRemovesEveryScope() {
        service.setBlock(idUser, REALM_A, ADMIN, ONE_HOUR);
        service.setBlock(idUser, REALM_B, ADMIN, ONE_HOUR);
        service.setBlock(idUser, null, ADMIN, ONE_HOUR);

        service.deleteAll(idUser);

        assertTrue(service.getActiveBlock(idUser, REALM_A).isEmpty());
        assertTrue(service.getActiveBlock(idUser, REALM_B).isEmpty());
    }

    @Test
    @DisplayName("Blocks are scoped to their own user")
    void blocksAreScopedToTheirUser() {
        String T10User = "user-" + UUID.randomUUID();
        service.setBlock(idUser, null, ADMIN, PERMANENT);

        assertFalse(service.getActiveBlock(T10User, REALM_A).isPresent(),
                "Blocking one user must not block another");
    }

    @Test
    @DisplayName("Clearing a scope that was never blocked is harmless")
    void clearingAnAbsentBlockIsHarmless() {
        Optional<AccountBlock> before = service.getActiveBlock(idUser, REALM_A);
        service.clearBlock(idUser, REALM_A);
        service.clearBlock(idUser, null);

        assertEquals(before.isPresent(), service.getActiveBlock(idUser, REALM_A).isPresent());
    }
}
