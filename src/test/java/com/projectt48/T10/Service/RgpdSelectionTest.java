package com.projectt48.T10.Service;

import com.projectt48.T10.api.Accounts;
import com.projectt48.T10.enums.RgpdCategory;
import com.projectt48.T10.records.RGPD;
import com.projectt48.T10.testing.AppContextTestBase;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.util.EnumSet;
import java.util.List;
import java.util.Set;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Covers narrowing a GDPR export to a subset of categories.
 * <p>
 * The property that matters most is not what a narrowed export contains but what it SAYS about
 * itself: a partial document that does not declare itself partial reads exactly like a complete
 * one, and whoever receives it — an authority, in the case this feature exists for — has no way to
 * tell. So {@code omittedCategories} is asserted as carefully as the data itself.
 * <p>
 * The second property is that null means "not exported", never "none held". Those two are
 * indistinguishable to a reader unless the category lists separate them, which is why every test
 * here checks the field and the declaration together.
 */
class RgpdSelectionTest extends AppContextTestBase {

    private String idUser;

    @BeforeEach
    void setUp() {
        String unique = UUID.randomUUID().toString().substring(0, 8);
        idUser = Accounts.registerAccount(HOST_REALM, "rgpd-" + unique + "@exemple.test",
                        "rgpd-" + unique, "MotDePasseValide1!")
                .orElseThrow(() -> new IllegalStateException("Le compte de test n'a pas pu être créé")).idUser();
    }

    private RGPD exportWith(Set<RgpdCategory> categories) {
        List<RGPD> entries = Rgpd.getUserInfoAllRealm(idUser, categories);
        assertEquals(1, entries.size(), "Le compte de test n'est lié qu'à un seul realm");
        return entries.getFirst();
    }

    @Test
    @DisplayName("Without a selection, everything is included and nothing is declared omitted")
    void completeByDefault() {
        RGPD entry = Rgpd.getUserInfoAllRealm(idUser).getFirst();

        assertEquals(RgpdCategory.all(), entry.includedCategories());
        assertTrue(entry.omittedCategories().isEmpty(),
                "Un export complet ne doit rien déclarer d'omis");
        assertNotNull(entry.email());
        assertNotNull(entry.roles());
        assertNotNull(entry.numberOfKey());
        assertNotNull(entry.apiTokens());
    }

    @Test
    @DisplayName("The two category lists are complementary and cover every category")
    void listsAreComplementary() {
        RGPD entry = exportWith(EnumSet.of(RgpdCategory.IDENTITY, RgpdCategory.ROLES));

        assertEquals(EnumSet.of(RgpdCategory.IDENTITY, RgpdCategory.ROLES), entry.includedCategories());

        Set<RgpdCategory> union = EnumSet.copyOf(entry.includedCategories());
        union.addAll(entry.omittedCategories());
        assertEquals(RgpdCategory.all(), union,
                "Toute catégorie doit être soit déclarée incluse, soit déclarée omise — jamais passée sous silence");

        Set<RgpdCategory> overlap = EnumSet.copyOf(entry.includedCategories());
        overlap.retainAll(entry.omittedCategories());
        assertTrue(overlap.isEmpty(), "Une catégorie ne peut pas être à la fois incluse et omise");
    }

    @Test
    @DisplayName("An omitted category leaves its fields null, and says so")
    void omittedFieldsAreNullAndDeclared() {
        RGPD entry = exportWith(EnumSet.of(RgpdCategory.IDENTITY));

        assertNotNull(entry.email(), "L'identité était demandée");
        assertNotNull(entry.username());

        assertNull(entry.roles());
        assertNull(entry.numberOfKey());
        assertNull(entry.apiTokens());
        assertNull(entry.otp());
        assertNull(entry.settingRecord());

        assertTrue(entry.omittedCategories().containsAll(EnumSet.of(
                        RgpdCategory.ROLES, RgpdCategory.RESCUE_KEYS,
                        RgpdCategory.API_TOKENS, RgpdCategory.PREFERENCES, RgpdCategory.AUTHENTICATION)),
                "Chaque champ nul doit avoir sa catégorie nommée dans les omissions : "
                        + "sans ça, nul se lit « rien à déclarer » au lieu de « non exporté »");
    }

    @Test
    @DisplayName("The account keys are present whatever is selected — a document nobody can attribute is useless")
    void identityKeysAlwaysPresent() {
        RGPD entry = exportWith(EnumSet.of(RgpdCategory.PREFERENCES));

        assertEquals(idUser, entry.idUser());
        assertEquals(HOST_REALM, entry.idRealm());
    }

    @Test
    @DisplayName("Authentication and rescue keys can be exported without the identity")
    void categoriesAreIndependent() {
        RGPD entry = exportWith(EnumSet.of(RgpdCategory.AUTHENTICATION, RgpdCategory.RESCUE_KEYS));

        assertNotNull(entry.otp());
        assertNotNull(entry.levelPasswordCrypt());
        assertNotNull(entry.numberOfKey());

        assertNull(entry.email(), "L'identité n'était pas demandée");
        assertNull(entry.username());
        assertTrue(entry.omittedCategories().contains(RgpdCategory.IDENTITY));
    }

    @Test
    @DisplayName("A null or empty selection means everything, not nothing")
    void emptySelectionMeansEverything() {
        for (Set<RgpdCategory> selection : List.<Set<RgpdCategory>>of(Set.of())) {
            RGPD entry = exportWith(selection);
            assertEquals(RgpdCategory.all(), entry.includedCategories(),
                    "Un export vide serait un document sans objet — bien plus probablement une erreur d'appel");
            assertTrue(entry.omittedCategories().isEmpty());
        }

        RGPD nullSelection = Rgpd.getUserInfoAllRealm(idUser, null).getFirst();
        assertEquals(RgpdCategory.all(), nullSelection.includedCategories());
        assertFalse(nullSelection.omittedCategories().contains(RgpdCategory.IDENTITY));
    }
}
