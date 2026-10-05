package com.projectt48.T10.db;

import com.projectt48.T10.functions.GlobalEncryptCipher;
import com.projectt48.T10.policy.PasswordHasher;
import com.projectt48.T10.records.UserCredentials;
import com.projectt48.T10.records.UserSearchResult;
import com.projectt48.globalEncryptCore.enumClass.enumAlgoSymmetric;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Tag;

import java.util.List;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Covers the admin user-management search: the first (and only) LIKE/LIMIT query in the codebase,
 * plus the exclusion of the acting admin from their own list — the guard that stops an admin from
 * blocking or demoting themselves out of the panel.
 */
@Tag("platform")
class UserDataBaseSearchTest extends DatabaseTestBase {

    private static final String RUN_ID = UUID.randomUUID().toString().substring(0, 8);
    private static final String REALM = "realm-search-" + RUN_ID;
    private static final String OTHER_REALM = "realm-other-" + RUN_ID;

    private static final String ALICE_EMAIL = "alice-" + RUN_ID + "@example.com";
    private static final String BOB_EMAIL = "bob-" + RUN_ID + "@example.com";
    private static final String CAROL_EMAIL = "carol-" + RUN_ID + "@elsewhere.test";

    private static UserDataBase userDataBase;
    private static String aliceId;
    private static String bobId;

    @BeforeAll
    static void seedUsers() {
        userDataBase = new UserDataBase(dbManager, vault);

        aliceId = createUser("alice-" + RUN_ID, ALICE_EMAIL, REALM);
        bobId = createUser("bob-" + RUN_ID, BOB_EMAIL, REALM);
        createUser("carol-" + RUN_ID, CAROL_EMAIL, OTHER_REALM);
    }

    private static String createUser(String username, String email, String realmId) {
        String idUser = "user-" + UUID.randomUUID();
        userDataBase.createGlobalUser(idUser, email);
        userDataBase.linkUserToRealm(realmId,
                new UserCredentials(idUser, username, "MotDePasse2024!", null),
                PasswordHasher.DEFAULT_LEVEL, PasswordHasher.DEFAULT_TYPE_HASH,
                GlobalEncryptCipher.DEFAULT_LEVEL, enumAlgoSymmetric.AES);
        return idUser;
    }

    @Test
    @DisplayName("A blank query lists the realm's users")
    void blankQueryListsRealmUsers() {
        List<UserSearchResult> results = userDataBase.searchUsers(null, REALM, "", 200);

        assertEquals(2, results.size(), "The test realm contains exactly two users");
        assertTrue(containsEmail(results, ALICE_EMAIL));
        assertTrue(containsEmail(results, BOB_EMAIL));
    }

    @Test
    @DisplayName("Search matches a partial email")
    void searchMatchesPartialEmail() {
        List<UserSearchResult> results = userDataBase.searchUsers(null, REALM, "alice-" + RUN_ID, 200);

        assertTrue(containsEmail(results, ALICE_EMAIL));
        assertFalse(containsEmail(results, BOB_EMAIL));
    }

    @Test
    @DisplayName("Search matches a partial username")
    void searchMatchesPartialUsername() {
        List<UserSearchResult> results = userDataBase.searchUsers(null, REALM, "bob-" + RUN_ID, 200);

        assertTrue(containsEmail(results, BOB_EMAIL));
        assertFalse(containsEmail(results, ALICE_EMAIL));
    }

    @Test
    @DisplayName("Search matches a partial idUser")
    void searchMatchesPartialIdUser() {
        String fragment = aliceId.substring(aliceId.length() - 8);
        List<UserSearchResult> results = userDataBase.searchUsers(null, REALM, fragment, 200);

        assertTrue(results.stream().anyMatch(u -> u.idUser().equals(aliceId)),
                "The search must also cover the idUser");
    }

    @Test
    @DisplayName("Results never leak users from another realm")
    void resultsAreScopedToTheRealm() {
        List<UserSearchResult> results = userDataBase.searchUsers(null, REALM, "", 200);

        assertFalse(containsEmail(results, CAROL_EMAIL),
                "An admin must only see the users of their realm");
    }

    @Test
    @DisplayName("The excluded user is filtered out in SQL")
    void excludedUserIsFilteredOut() {
        // The acting admin excluding themselves
        List<UserSearchResult> results = userDataBase.searchUsers(aliceId, REALM, "", 200);

        assertFalse(results.stream().anyMatch(u -> u.idUser().equals(aliceId)),
                "The excluded user must not appear");
        assertTrue(results.stream().anyMatch(u -> u.idUser().equals(bobId)),
                "The other users must remain visible");
    }

    @Test
    @DisplayName("A null or blank exclusion excludes nobody")
    void blankExclusionExcludesNobody() {
        assertTrue(userDataBase.searchUsers(null, REALM, "", 200).stream()
                        .anyMatch(u -> u.idUser().equals(aliceId)),
                "exclusion null");
        assertTrue(userDataBase.searchUsers("   ", REALM, "", 200).stream()
                        .anyMatch(u -> u.idUser().equals(aliceId)),
                "empty exclusion");
    }

    @Test
    @DisplayName("The limit bounds the result set")
    void limitBoundsResults() {
        assertEquals(1, userDataBase.searchUsers(null, REALM, "", 1).size(),
                "The query must be bounded by the requested LIMIT");
    }

    @Test
    @DisplayName("countUsers counts only the given realm")
    void countUsersIsRealmScoped() {
        assertEquals(2, userDataBase.countUsers(REALM));
        assertEquals(1, userDataBase.countUsers(OTHER_REALM));
        assertEquals(0, userDataBase.countUsers("realm-without-user-" + RUN_ID));
    }

    @Test
    @DisplayName("Email lookup is case-insensitive")
    void emailLookupIsCaseInsensitive() {
        // confUser.email is the global identity: "Alice@Example.com" and "alice@example.com" must
        // resolve to the same account, or the same person could register twice.
        assertTrue(userDataBase.findIdUserByEmail(ALICE_EMAIL.toUpperCase()).isPresent(),
                "The search by email must be case-insensitive");
    }

    private static boolean containsEmail(List<UserSearchResult> results, String email) {
        return results.stream().anyMatch(u -> email.equals(u.email()));
    }
}
