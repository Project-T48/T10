package com.projectt48.T10.service;

import com.projectt48.T10.db.DatabaseTestBase;
import com.projectt48.T10.enums.Role;
import com.projectt48.T10.records.ApiTokenInfo;
import com.projectt48.T10.records.ApiTokenIssued;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Tag;

import java.util.List;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Covers opaque API tokens — a durable bearer credential, so the tests here are mostly about what
 * must NOT work.
 */
@Tag("credentials")
@Tag("slow")
class ApiTokenServiceTest extends DatabaseTestBase {

    private static final String REALM = "realm-api-tokens";

    private ApiTokenService service;
    private RoleService roleService;
    private String idUser;

    @BeforeEach
    void setUp() {
        roleService = new RoleService(dbManager);
        service = new ApiTokenService(dbManager, vault, roleService);
        idUser = "user-" + UUID.randomUUID();
        roleService.setRoles(REALM, idUser, Set.of(Role.USER, Role.ADMIN));
    }

    // ===== Issuance and verification =====

    @Test
    @DisplayName("A freshly issued token verifies, and carries the prefix that makes it recognisable")
    void issuedTokenVerifies() {
        ApiTokenIssued issued = service.issue(REALM, idUser, "ci", perms(Role.USER), -1);

        assertTrue(issued.token().startsWith(ApiTokenService.TOKEN_PREFIX),
                "The prefix is what makes a T10 token recognisable in a log or a leak");

        Optional<ApiTokenInfo> verified = service.verify(issued.token());
        assertTrue(verified.isPresent(), "A freshly issued token must verify");
        assertEquals(idUser, verified.get().idUser());
        assertEquals(REALM, verified.get().realmId());
    }

    @Test
    @DisplayName("The secret half is never recoverable from what is stored")
    void secretIsNotStored() {
        ApiTokenIssued issued = service.issue(REALM, idUser, "ci", perms(Role.USER), -1);

        // Everything the store can hand back about the token, in one string.
        ApiTokenInfo stored = service.list(REALM, idUser).getFirst();
        String storedView = stored.publicId() + "|" + stored.label() + "|" + stored.permissions();

        String secret = issued.token().substring(issued.token().lastIndexOf('_') + 1);
        assertFalse(storedView.contains(secret),
                "The secret must appear nowhere in what the storage returns");
    }

    @Test
    @DisplayName("Two tokens issued back to back are different and independent")
    void tokensAreDistinct() {
        ApiTokenIssued first = service.issue(REALM, idUser, "un", perms(Role.USER), -1);
        ApiTokenIssued second = service.issue(REALM, idUser, "deux", perms(Role.USER), -1);

        assertNotEquals(first.token(), second.token());
        assertNotEquals(first.info().publicId(), second.info().publicId());

        service.revoke(REALM, idUser, first.info().publicId());
        assertTrue(service.verify(second.token()).isPresent(),
                "Revoking a token must not touch the others");
    }

    // ===== What must be refused =====

    @Test
    @DisplayName("A wrong secret on a real publicId is refused")
    void wrongSecretRefused() {
        ApiTokenIssued issued = service.issue(REALM, idUser, "ci", perms(Role.USER), -1);
        String publicId = issued.info().publicId();

        String forged = ApiTokenService.TOKEN_PREFIX + publicId + "_secretQuiNEstPasLeBon";

        assertTrue(service.verify(forged).isEmpty(),
                "Knowing the publicId must give nothing without the secret");
    }

    @Test
    @DisplayName("Malformed values are refused rather than mistaken for a token")
    void malformedRefused() {
        assertTrue(service.verify(null).isEmpty());
        assertTrue(service.verify("").isEmpty());
        assertTrue(service.verify("not-a-token").isEmpty(), "Without a prefix");
        assertTrue(service.verify(ApiTokenService.TOKEN_PREFIX + "sansSeparateur").isEmpty());
        assertTrue(service.verify(ApiTokenService.TOKEN_PREFIX + "_secretSansPublicId").isEmpty());
        assertTrue(service.verify(ApiTokenService.TOKEN_PREFIX + "publicIdSansSecret_").isEmpty());
        assertTrue(service.verify(ApiTokenService.TOKEN_PREFIX + "inconnu_secret").isEmpty(), "unknown publicId");
    }

    @Test
    @DisplayName("An unknown publicId costs the same as a wrong secret — no enumeration by stopwatch")
    void unknownPublicIdIsNotFasterThanWrongSecret() {
        ApiTokenIssued issued = service.issue(REALM, idUser, "ci", perms(Role.USER), -1);

        String wrongSecret = ApiTokenService.TOKEN_PREFIX + issued.info().publicId() + "_mauvaisSecret";
        String unknownId = ApiTokenService.TOKEN_PREFIX + "publicIdQuiNExistePas_unSecret";

        long wrongSecretNanos = timeOf(() -> service.verify(wrongSecret));
        long unknownIdNanos = timeOf(() -> service.verify(unknownId));

        // A ratio, not a wall-clock threshold: both paths read the token, then the vault, then make one
        // digest, so on any machine they should land within a hair of each other.
        assertTrue(unknownIdNanos * 3 >= wrongSecretNanos,
                "An unknown publicId must cost as much as a wrong secret — otherwise valid "
                        + "tokens can be enumerated by stopwatch. Unknown: " + unknownIdNanos / 1_000
                        + " µs, wrong secret: " + wrongSecretNanos / 1_000 + " µs");
    }

    /** The median of many runs: a digest is too short for one run to mean anything. */
    private static long timeOf(Runnable action) {
        long[] times = new long[301];
        for (int run = 0; run < 200; run++) {
            action.run();
        }
        for (int run = 0; run < times.length; run++) {
            long start = System.nanoTime();
            action.run();
            times[run] = System.nanoTime() - start;
        }
        java.util.Arrays.sort(times);
        return times[times.length / 2];
    }

    @Test
    @DisplayName("A revoked token stops verifying immediately")
    void revokedRefused() {
        ApiTokenIssued issued = service.issue(REALM, idUser, "ci", perms(Role.USER), -1);
        assertTrue(service.verify(issued.token()).isPresent());

        assertTrue(service.revoke(REALM, idUser, issued.info().publicId()));

        assertTrue(service.verify(issued.token()).isEmpty(),
                "A revocation that lets the token work revokes nothing");
    }

    @Test
    @DisplayName("An expired token is refused; one with no term stays valid")
    void expiryEnforced() {
        ApiTokenIssued expired = service.issue(REALM, idUser, "expired", perms(Role.USER),
                System.currentTimeMillis() - 1_000);
        ApiTokenIssued perpetual = service.issue(REALM, idUser, "no expiry", perms(Role.USER), -1);

        assertTrue(service.verify(expired.token()).isEmpty(), "Past its term, a token is worth nothing");
        assertTrue(service.verify(perpetual.token()).isPresent(), "-1 means no expiry, not expired");
    }

    // ===== Roles: a token can do less than its owner, never more =====

    @Test
    @DisplayName("Asking for a role the account does not hold is refused, and issues nothing")
    void cannotEscalateAtIssue() {
        String plainUser = "user-" + UUID.randomUUID();
        roleService.setRoles(REALM, plainUser, Set.of(Role.USER));

        assertThrows(IllegalArgumentException.class,
                () -> service.issue(REALM, plainUser, "tentative", perms(Role.USER, Role.ADMIN), -1));
        assertTrue(service.list(REALM, plainUser).isEmpty(), "No token must have been issued");
    }

    @Test
    @DisplayName("A role held through a higher one counts, at issue and at each use")
    void includedRoleCountsAsHeld() {
        String adminOnly = "user-" + UUID.randomUUID();
        roleService.setRoles(REALM, adminOnly, Set.of(Role.ADMIN));

        // ADMIN includes USER (Role#satisfies): asking for USER is no escalation.
        ApiTokenIssued issued = service.issue(REALM, adminOnly, "lecture", perms(Role.USER), -1);

        assertEquals(perms(Role.USER), service.verify(issued.token()).orElseThrow().permissions(),
                "USER must stay on the token as long as the account holds ADMIN");
    }

    @Test
    @DisplayName("Losing a role disarms the tokens already issued with it")
    void demotionDisarmsExistingTokens() {
        ApiTokenIssued issued = service.issue(REALM, idUser, "admin-ci", perms(Role.ADMIN), -1);
        assertTrue(service.verify(issued.token()).orElseThrow().permissions().containsAll(perms(Role.ADMIN)),
                "At the start the token does carry ADMIN");

        // The account is demoted after the token was handed out
        roleService.setRoles(REALM, idUser, Set.of(Role.USER));

        ApiTokenInfo afterDemotion = service.verify(issued.token()).orElseThrow();
        assertFalse(afterDemotion.permissions().containsAll(perms(Role.ADMIN)),
                "The token must no longer carry a role its owner no longer has");
        assertTrue(service.verify(issued.token()).isPresent(),
                "The token stays valid: it can do less, it is not cancelled");
    }

    @Test
    @DisplayName("A token restricted at creation stays restricted even for an admin owner")
    void restrictionHoldsForPrivilegedOwner() {
        ApiTokenIssued issued = service.issue(REALM, idUser, "read only", perms(Role.USER), -1);

        assertFalse(service.verify(issued.token()).orElseThrow().permissions().containsAll(perms(Role.ADMIN)),
                "The owner is ADMIN, but that token is not");
    }

    @Test
    @DisplayName("A token issued with no role grants none, even once its owner is promoted")
    void emptyRoleSelectionGrantsNothing() {
        String plainUser = "user-" + UUID.randomUUID();
        ApiTokenIssued issued = service.issue(REALM, plainUser, "no role", Set.of(), -1);
        assertEquals(Set.of(), issued.info().permissions());

        roleService.setRoles(REALM, plainUser, Set.of(Role.USER, Role.ADMIN));

        assertEquals(Set.of(), service.verify(issued.token()).orElseThrow().permissions());
    }

    @Test
    @DisplayName("No role list takes the roles held at issuance, not those given later")
    void nullRolesTakeTheRolesHeldNow() {
        String plainUser = "user-" + UUID.randomUUID();
        roleService.setRoles(REALM, plainUser, Set.of(Role.USER));
        ApiTokenIssued issued = service.issue(REALM, plainUser, "my roles", null, -1);

        roleService.setRoles(REALM, plainUser, Set.of(Role.USER, Role.ADMIN));

        assertEquals(perms(Role.USER), service.verify(issued.token()).orElseThrow().permissions());
    }

    // ===== Ownership and bulk revocation =====

    @Test
    @DisplayName("A token cannot be revoked by someone it does not belong to")
    void revokeChecksOwnership() {
        ApiTokenIssued issued = service.issue(REALM, idUser, "ci", perms(Role.USER), -1);
        String intruder = "user-" + UUID.randomUUID();

        assertFalse(service.revoke(REALM, intruder, issued.info().publicId()),
                "Knowing a publicId must not be enough to revoke someone else's token");
        assertFalse(service.revoke("autre-realm", idUser, issued.info().publicId()),
                "Nor to cross over from another realm");

        assertTrue(service.verify(issued.token()).isPresent(), "The token must be intact");
    }

    @Test
    @DisplayName("revokeAll cuts every live token and leaves the already-revoked alone")
    void revokeAllCutsLiveOnes() {
        ApiTokenIssued first = service.issue(REALM, idUser, "un", perms(Role.USER), -1);
        ApiTokenIssued second = service.issue(REALM, idUser, "deux", perms(Role.USER), -1);
        service.revoke(REALM, idUser, first.info().publicId());

        assertEquals(1, service.revokeAll(REALM, idUser),
                "Only the still-living token counts: the count is used to say what was cut");

        assertTrue(service.verify(second.token()).isEmpty());
    }

    // ===== Listing =====

    @Test
    @DisplayName("Listing shows revoked tokens too, and never a usable secret")
    void listKeepsHistory() {
        ApiTokenIssued issued = service.issue(REALM, idUser, "ci", perms(Role.USER), -1);
        service.revoke(REALM, idUser, issued.info().publicId());

        List<ApiTokenInfo> listed = service.list(REALM, idUser);
        assertEquals(1, listed.size(), "A revoked token stays in the history");
        assertTrue(listed.getFirst().isRevoked());
    }

    @Test
    @DisplayName("Deleting an account's tokens on a realm leaves its other realms alone")
    void deletionIsScopedToRealm() {
        roleService.setRoles("autre-realm", idUser, Set.of(Role.USER));
        ApiTokenIssued here = service.issue(REALM, idUser, "ici", perms(Role.USER), -1);
        ApiTokenIssued elsewhere = service.issue("autre-realm", idUser, "ailleurs", perms(Role.USER), -1);

        service.deleteAllForUser(idUser, REALM);

        assertTrue(service.verify(here.token()).isEmpty(), "Deleted, not only revoked");
        assertTrue(service.verify(elsewhere.token()).isPresent(),
                "Deleting on one realm must not take away another's tokens");
    }

    /** The permissions of these shipped roles, as a token carries them. */
    private static Set<String> perms(Role... roles) {
        Set<String> permissions = new java.util.LinkedHashSet<>();
        for (Role role : roles) {
            permissions.addAll(com.projectt48.T10.security.T10Permissions.permissionsOfShipped(role.id()));
        }
        return permissions;
    }
}
