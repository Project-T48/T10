package com.projectt48.T10.records;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.util.HashMap;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;

/**
 * Which claim carries the address, and who decides.
 * <p>
 * OIDC says {@code email}, and a provider is free to send {@code upn}, {@code mail} or
 * {@code unique_name} instead — many do. T10 read the standard names and nothing else, so such a
 * provider failed at the very last step of a sign-in where everything had in fact worked, with
 * "identifiants incorrects" for an answer. The names are now the host's to declare.
 */
class OidcClaimNamesTest {

    private static OidcProviderConfig provider() {
        return new OidcProviderConfig("p", "P", "client", "secret",
                "https://idp/auth", "https://idp/token", "https://idp/jwks", "https://idp",
                null, null, false);
    }

    @Test
    @DisplayName("Without anything declared, the standard names are what is read")
    void standardNamesByDefault() {
        OidcProviderConfig config = provider();

        assertEquals(List.of("email"), config.emailClaims());
        assertEquals(List.of("email_verified"), config.emailVerifiedClaims());
        assertEquals(List.of("preferred_username"), config.usernameClaims());
    }

    @Test
    @DisplayName("Declared names are tried in order, and the first one present wins")
    void theFirstNamePresentWins() {
        OidcProviderConfig config = provider().withClaimNames(List.of("email", "upn", "mail"), null, null);
        Map<String, Object> claims = new HashMap<>();
        claims.put("upn", "personne@exemple.test");
        claims.put("mail", "autre@exemple.test");

        assertEquals("personne@exemple.test", OidcProviderConfig.firstPresent(claims, config.emailClaims()),
                "L'ordre déclaré décide, pas l'ordre du fournisseur");
    }

    @Test
    @DisplayName("A name present but empty is not an answer: the search goes on")
    void anEmptyClaimIsNotAnAnswer() {
        // A provider sending "email": null is saying it has none, not that the name is wrong.
        Map<String, Object> claims = new HashMap<>();
        claims.put("email", "");
        claims.put("upn", "personne@exemple.test");

        assertEquals("personne@exemple.test",
                OidcProviderConfig.firstPresent(claims, List.of("email", "upn")));

        Map<String, Object> literalNull = new HashMap<>();
        literalNull.put("email", "null");
        literalNull.put("upn", "personne@exemple.test");
        assertEquals("personne@exemple.test",
                OidcProviderConfig.firstPresent(literalNull, List.of("email", "upn")),
                "Un « null » textuel est ce qu'envoie un fournisseur, pas une adresse");
    }

    @Test
    @DisplayName("No name matches: nothing, and the caller decides what that means")
    void nothingMatchesIsNull() {
        Map<String, Object> claims = Map.of("sub", "1234", "name", "Personne");

        assertNull(OidcProviderConfig.firstPresent(claims, List.of("email", "upn")));
        assertNull(OidcProviderConfig.firstPresent(null, List.of("email")));
        assertNull(OidcProviderConfig.firstPresent(claims, null));
    }

    @Test
    @DisplayName("Declaring nothing, or only blanks, keeps the standard name")
    void blanksFallBackToTheStandardName() {
        OidcProviderConfig empty = provider().withClaimNames(List.of(), List.of(), List.of());
        assertEquals(List.of("email"), empty.emailClaims());

        OidcProviderConfig blanks = provider().withClaimNames(List.of(" ", ""), null, null);
        assertEquals(List.of("email"), blanks.emailClaims(),
                "Une liste qui ne contient aucun nom utilisable n'en est pas une");
    }

    @Test
    @DisplayName("A repeated name is kept once — the order of the first mention")
    void repeatedNamesAreKeptOnce() {
        OidcProviderConfig config = provider().withClaimNames(List.of("upn", "email", "upn"), null, null);

        assertEquals(List.of("upn", "email"), config.emailClaims());
    }
}
