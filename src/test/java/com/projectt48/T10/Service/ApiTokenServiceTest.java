package com.projectt48.T10.Service;

import com.projectt48.T10.db.DatabaseTestBase;
import com.projectt48.T10.enums.Role;
import com.projectt48.T10.records.ApiTokenInfo;
import com.projectt48.T10.records.ApiTokenIssued;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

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
 * <p>
 * Two properties carry most of the weight. The token splits into a publicId stored in the clear and
 * a secret that is only ever hashed, so possession of the database must not yield a usable token.
 * And the roles recorded at creation are re-intersected with the account's CURRENT roles on every
 * verification, so demoting someone disarms the tokens they already issued — the alternative being
 * a credential that outlives the authority it was granted under, with nobody remembering it exists.
 */
class ApiTokenServiceTest extends DatabaseTestBase {

    private static final String REALM = "realm-api-tokens";

    private ApiTokenService service;
    private RoleService roleService;
    private String idUser;

    @BeforeEach
    void setUp() {
        roleService = new RoleService(dbManager);
        service = new ApiTokenService(dbManager, roleService);
        idUser = "user-" + UUID.randomUUID();
        roleService.setRoles(REALM, idUser, Set.of(Role.USER, Role.ADMIN));
    }

    // ===== Issuance and verification =====

    @Test
    @DisplayName("A freshly issued token verifies, and carries the prefix that makes it recognisable")
    void issuedTokenVerifies() {
        ApiTokenIssued issued = service.issue(REALM, idUser, "ci", Set.of(Role.USER), -1);

        assertTrue(issued.token().startsWith(ApiTokenService.TOKEN_PREFIX),
                "Le préfixe est ce qui rend un jeton T10 reconnaissable dans un journal ou une fuite");

        Optional<ApiTokenInfo> verified = service.verify(issued.token());
        assertTrue(verified.isPresent(), "Un jeton fraîchement émis doit se vérifier");
        assertEquals(idUser, verified.get().idUser());
        assertEquals(REALM, verified.get().realmId());
    }

    @Test
    @DisplayName("The secret half is never recoverable from what is stored")
    void secretIsNotStored() {
        ApiTokenIssued issued = service.issue(REALM, idUser, "ci", Set.of(Role.USER), -1);

        // Everything the store can hand back about the token, in one string.
        ApiTokenInfo stored = service.list(REALM, idUser).getFirst();
        String storedView = stored.publicId() + "|" + stored.label() + "|" + stored.roles();

        String secret = issued.token().substring(issued.token().lastIndexOf('_') + 1);
        assertFalse(storedView.contains(secret),
                "Le secret ne doit apparaître nulle part dans ce que le stockage restitue");
    }

    @Test
    @DisplayName("Two tokens issued back to back are different and independent")
    void tokensAreDistinct() {
        ApiTokenIssued first = service.issue(REALM, idUser, "un", Set.of(Role.USER), -1);
        ApiTokenIssued second = service.issue(REALM, idUser, "deux", Set.of(Role.USER), -1);

        assertNotEquals(first.token(), second.token());
        assertNotEquals(first.info().publicId(), second.info().publicId());

        service.revoke(REALM, idUser, first.info().publicId());
        assertTrue(service.verify(second.token()).isPresent(),
                "Révoquer un jeton ne doit pas toucher les autres");
    }

    // ===== What must be refused =====

    @Test
    @DisplayName("A wrong secret on a real publicId is refused")
    void wrongSecretRefused() {
        ApiTokenIssued issued = service.issue(REALM, idUser, "ci", Set.of(Role.USER), -1);
        String publicId = issued.info().publicId();

        String forged = ApiTokenService.TOKEN_PREFIX + publicId + "_secretQuiNEstPasLeBon";

        assertTrue(service.verify(forged).isEmpty(),
                "Connaître le publicId ne doit rien donner sans le secret");
    }

    @Test
    @DisplayName("Malformed values are refused rather than mistaken for a token")
    void malformedRefused() {
        assertTrue(service.verify(null).isEmpty());
        assertTrue(service.verify("").isEmpty());
        assertTrue(service.verify("pas-un-jeton").isEmpty(), "Sans préfixe");
        assertTrue(service.verify(ApiTokenService.TOKEN_PREFIX + "sansSeparateur").isEmpty());
        assertTrue(service.verify(ApiTokenService.TOKEN_PREFIX + "_secretSansPublicId").isEmpty());
        assertTrue(service.verify(ApiTokenService.TOKEN_PREFIX + "publicIdSansSecret_").isEmpty());
        assertTrue(service.verify(ApiTokenService.TOKEN_PREFIX + "inconnu_secret").isEmpty(), "publicId inconnu");
    }

    @Test
    @DisplayName("An unknown publicId costs the same as a wrong secret — no enumeration by stopwatch")
    void unknownPublicIdIsNotFasterThanWrongSecret() {
        ApiTokenIssued issued = service.issue(REALM, idUser, "ci", Set.of(Role.USER), -1);

        String wrongSecret = ApiTokenService.TOKEN_PREFIX + issued.info().publicId() + "_mauvaisSecret";
        String unknownId = ApiTokenService.TOKEN_PREFIX + "publicIdQuiNExistePas_unSecret";

        long wrongSecretNanos = timeOf(() -> service.verify(wrongSecret));
        long unknownIdNanos = timeOf(() -> service.verify(unknownId));

        // A ratio, not a wall-clock threshold: both paths run exactly one PBKDF2, so on any machine
        // they should land within a hair of each other. The bar is set at a third to leave room for
        // scheduling noise while still catching the real failure, which is not a small drift — it is
        // the dummy hash disappearing, taking the unknown-id path from seconds to milliseconds.
        assertTrue(unknownIdNanos * 3 >= wrongSecretNanos,
                "Un publicId inconnu doit coûter autant qu'un mauvais secret — sinon on énumère les "
                        + "jetons valides au chronomètre. Inconnu : " + unknownIdNanos / 1_000_000
                        + " ms, mauvais secret : " + wrongSecretNanos / 1_000_000 + " ms");
    }

    private static long timeOf(Runnable action) {
        long start = System.nanoTime();
        action.run();
        return System.nanoTime() - start;
    }

    @Test
    @DisplayName("A revoked token stops verifying immediately")
    void revokedRefused() {
        ApiTokenIssued issued = service.issue(REALM, idUser, "ci", Set.of(Role.USER), -1);
        assertTrue(service.verify(issued.token()).isPresent());

        assertTrue(service.revoke(REALM, idUser, issued.info().publicId()));

        assertTrue(service.verify(issued.token()).isEmpty(),
                "Une révocation qui laisse le jeton fonctionner ne révoque rien");
    }

    @Test
    @DisplayName("An expired token is refused; one with no term stays valid")
    void expiryEnforced() {
        ApiTokenIssued expired = service.issue(REALM, idUser, "périmé", Set.of(Role.USER),
                System.currentTimeMillis() - 1_000);
        ApiTokenIssued perpetual = service.issue(REALM, idUser, "sans terme", Set.of(Role.USER), -1);

        assertTrue(service.verify(expired.token()).isEmpty(), "Passé son terme, un jeton ne vaut plus rien");
        assertTrue(service.verify(perpetual.token()).isPresent(), "-1 signifie sans terme, pas expiré");
    }

    // ===== Roles: a token can do less than its owner, never more =====

    @Test
    @DisplayName("Asking for a role the account does not hold is refused, and issues nothing")
    void cannotEscalateAtIssue() {
        String plainUser = "user-" + UUID.randomUUID();
        roleService.setRoles(REALM, plainUser, Set.of(Role.USER));

        // Refused rather than narrowed to USER, as it used to be: an account must not be able to
        // declare a right it does not have, even one that would have been dropped.
        assertThrows(IllegalArgumentException.class,
                () -> service.issue(REALM, plainUser, "tentative", Set.of(Role.USER, Role.ADMIN), -1));
        assertTrue(service.list(REALM, plainUser).isEmpty(), "Aucun jeton ne doit avoir été émis");
    }

    @Test
    @DisplayName("Losing a role disarms the tokens already issued with it")
    void demotionDisarmsExistingTokens() {
        ApiTokenIssued issued = service.issue(REALM, idUser, "admin-ci", Set.of(Role.ADMIN), -1);
        assertTrue(service.verify(issued.token()).orElseThrow().roles().contains(Role.ADMIN),
                "Au départ le jeton porte bien ADMIN");

        // The account is demoted after the token was handed out — nobody goes back through the
        // tokens, which is exactly the case this must survive.
        roleService.setRoles(REALM, idUser, Set.of(Role.USER));

        ApiTokenInfo afterDemotion = service.verify(issued.token()).orElseThrow();
        assertFalse(afterDemotion.roles().contains(Role.ADMIN),
                "Le jeton ne doit plus porter un rôle que son propriétaire n'a plus");
        assertTrue(service.verify(issued.token()).isPresent(),
                "Le jeton reste valide : il peut moins, il n'est pas annulé");
    }

    @Test
    @DisplayName("A token restricted at creation stays restricted even for an admin owner")
    void restrictionHoldsForPrivilegedOwner() {
        ApiTokenIssued issued = service.issue(REALM, idUser, "lecture seule", Set.of(Role.USER), -1);

        assertFalse(service.verify(issued.token()).orElseThrow().roles().contains(Role.ADMIN),
                "Le propriétaire est ADMIN, mais ce jeton-là ne l'est pas");
    }

    @Test
    @DisplayName("A token issued with no role grants none, even once its owner is promoted")
    void emptyRoleSelectionGrantsNothing() {
        String plainUser = "user-" + UUID.randomUUID();
        ApiTokenIssued issued = service.issue(REALM, plainUser, "sans rôle", Set.of(), -1);
        assertEquals(Set.of(), issued.info().roles());

        // Empty used to mean "whatever the account holds at each use": promoted later, the owner
        // turned this token into an ADMIN one without ever asking for it.
        roleService.setRoles(REALM, plainUser, Set.of(Role.USER, Role.ADMIN));

        assertEquals(Set.of(), service.verify(issued.token()).orElseThrow().roles());
    }

    @Test
    @DisplayName("No role list takes the roles held at issuance, not those given later")
    void nullRolesTakeTheRolesHeldNow() {
        String plainUser = "user-" + UUID.randomUUID();
        roleService.setRoles(REALM, plainUser, Set.of(Role.USER));
        ApiTokenIssued issued = service.issue(REALM, plainUser, "mes rôles", null, -1);

        roleService.setRoles(REALM, plainUser, Set.of(Role.USER, Role.ADMIN));

        assertEquals(Set.of(Role.USER), service.verify(issued.token()).orElseThrow().roles());
    }

    // ===== Ownership and bulk revocation =====

    @Test
    @DisplayName("A token cannot be revoked by someone it does not belong to")
    void revokeChecksOwnership() {
        ApiTokenIssued issued = service.issue(REALM, idUser, "ci", Set.of(Role.USER), -1);
        String intruder = "user-" + UUID.randomUUID();

        assertFalse(service.revoke(REALM, intruder, issued.info().publicId()),
                "Connaître un publicId ne doit pas suffire à révoquer le jeton d'autrui");
        assertFalse(service.revoke("autre-realm", idUser, issued.info().publicId()),
                "Ni le franchir depuis un autre realm");

        assertTrue(service.verify(issued.token()).isPresent(), "Le jeton doit être intact");
    }

    @Test
    @DisplayName("revokeAll cuts every live token and leaves the already-revoked alone")
    void revokeAllCutsLiveOnes() {
        ApiTokenIssued first = service.issue(REALM, idUser, "un", Set.of(Role.USER), -1);
        ApiTokenIssued second = service.issue(REALM, idUser, "deux", Set.of(Role.USER), -1);
        service.revoke(REALM, idUser, first.info().publicId());

        assertEquals(1, service.revokeAll(REALM, idUser),
                "Seul le jeton encore vivant compte : le compte rendu sert à dire ce qui a été coupé");

        assertTrue(service.verify(second.token()).isEmpty());
    }

    // ===== Listing =====

    @Test
    @DisplayName("Listing shows revoked tokens too, and never a usable secret")
    void listKeepsHistory() {
        ApiTokenIssued issued = service.issue(REALM, idUser, "ci", Set.of(Role.USER), -1);
        service.revoke(REALM, idUser, issued.info().publicId());

        List<ApiTokenInfo> listed = service.list(REALM, idUser);
        assertEquals(1, listed.size(), "Un jeton révoqué reste dans l'historique");
        assertTrue(listed.getFirst().isRevoked());
    }

    @Test
    @DisplayName("Deleting an account's tokens on a realm leaves its other realms alone")
    void deletionIsScopedToRealm() {
        roleService.setRoles("autre-realm", idUser, Set.of(Role.USER));
        ApiTokenIssued here = service.issue(REALM, idUser, "ici", Set.of(Role.USER), -1);
        ApiTokenIssued elsewhere = service.issue("autre-realm", idUser, "ailleurs", Set.of(Role.USER), -1);

        service.deleteAllForUser(idUser, REALM);

        assertTrue(service.verify(here.token()).isEmpty(), "Supprimé, pas seulement révoqué");
        assertTrue(service.verify(elsewhere.token()).isPresent(),
                "La suppression sur un realm ne doit pas emporter les jetons d'un autre");
    }
}
