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
                "Le realm visé doit être bloqué");
        assertTrue(service.getActiveBlock(idUser, REALM_B).isEmpty(),
                "Les autres realms ne doivent pas être affectés");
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
                .orElseThrow(() -> new AssertionError("Un blocage devrait être actif"));

        assertNull(effective.idRealm(), "Le blocage retenu doit être le blocage global (idRealm null)");
        assertTrue(effective.isPermanent(), "Et donc porter la durée du blocage global");
    }

    @Test
    @DisplayName("Unblocking one scope leaves the other in place")
    void clearingOneScopeLeavesTheOther() {
        service.setBlock(idUser, REALM_A, ADMIN, ONE_HOUR);
        service.setBlock(idUser, null, ADMIN, ONE_HOUR);

        service.clearBlock(idUser, null); // lève le blocage global uniquement

        AccountBlock remaining = service.getActiveBlock(idUser, REALM_A)
                .orElseThrow(() -> new AssertionError("Le blocage propre au realm doit subsister"));
        assertEquals(REALM_A, remaining.idRealm());

        assertTrue(service.getActiveBlock(idUser, REALM_B).isEmpty(),
                "Le realm non visé redevient libre une fois le global levé");
    }

    @Test
    @DisplayName("Re-blocking the same scope replaces rather than accumulates")
    void reBlockingSameScopeReplaces() {
        service.setBlock(idUser, REALM_A, ADMIN, ONE_HOUR);
        service.setBlock(idUser, REALM_A, ADMIN, PERMANENT);

        AccountBlock effective = service.getActiveBlock(idUser, REALM_A).orElseThrow();
        assertTrue(effective.isPermanent(),
                "Le second blocage doit remplacer le premier, pas s'y ajouter");
    }

    @Test
    @DisplayName("A permanent block never expires")
    void permanentBlockNeverExpires() {
        service.setBlock(idUser, REALM_A, ADMIN, PERMANENT);

        AccountBlock effective = service.getActiveBlock(idUser, REALM_A).orElseThrow();
        assertEquals(-1L, effective.timestampEnd(), "La sentinelle -1 doit être conservée telle quelle");
        assertTrue(effective.isPermanent());
    }

    @Test
    @DisplayName("An expired block stops applying on its own")
    void expiredBlockNoLongerApplies() {
        // A duration already in the past: getActiveBlock filters on timestampEnd, so no cleanup job
        // is needed for a block to lapse.
        service.setBlock(idUser, REALM_A, ADMIN, -ONE_HOUR);

        assertTrue(service.getActiveBlock(idUser, REALM_A).isEmpty(),
                "Un blocage dont l'échéance est passée ne doit plus s'appliquer");
    }

    @Test
    @DisplayName("The issuing admin is recorded for the audit trail")
    void issuingAdminIsRecorded() {
        service.setBlock(idUser, REALM_A, ADMIN, ONE_HOUR);

        assertEquals(ADMIN, service.getActiveBlock(idUser, REALM_A).orElseThrow().idUserOrderBlock(),
                "L'admin à l'origine du blocage doit être conservé");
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
                "Bloquer un utilisateur ne doit pas en bloquer un autre");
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
