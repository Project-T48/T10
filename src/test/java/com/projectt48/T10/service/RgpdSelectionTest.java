package com.projectt48.T10.service;

import com.projectt48.T10.api.Accounts;
import com.projectt48.T10.enums.RgpdCategory;
import com.projectt48.T10.internal.RgpdRealmData;
import com.projectt48.T10.testing.AppContextTestBase;
import java.time.Duration;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Tag;

import java.util.EnumSet;
import java.util.List;
import java.util.Set;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** Covers narrowing a GDPR export to a subset of categories. */
@Tag("privacy")
class RgpdSelectionTest extends AppContextTestBase {

    private String idUser;

    @BeforeEach
    void setUp() {
        String unique = UUID.randomUUID().toString().substring(0, 8);
        idUser = Accounts.registerAccount(HOST_REALM, "rgpd-" + unique + "@exemple.test",
                        "rgpd-" + unique, "MotDePasseValide1!")
                .orElseThrow(() -> new IllegalStateException("The test account could not be created")).idUser();
    }

    private RgpdRealmData exportWith(Set<RgpdCategory> categories) {
        List<RgpdRealmData> entries = RgpdService.getUserInfoAllRealm(idUser, categories);
        assertEquals(1, entries.size(), "The test account is linked to a single realm only");
        return entries.getFirst();
    }

    @Test
    @DisplayName("Without a selection, everything is included and nothing is declared omitted")
    void completeByDefault() {
        RgpdRealmData entry = RgpdService.getUserInfoAllRealm(idUser).getFirst();

        assertEquals(RgpdCategory.all(), entry.includedCategories());
        assertTrue(entry.omittedCategories().isEmpty(),
                "A complete export must declare nothing omitted");
        assertNotNull(entry.email());
        assertNotNull(entry.roles());
        assertNotNull(entry.numberOfKey());
        assertNotNull(entry.apiTokens());
        assertEquals(Boolean.FALSE, entry.addressConfirmed());
        assertNotNull(entry.accountRequests());
        assertTrue(entry.passkeys().isEmpty());
        assertNotNull(entry.activity());
    }

    @Test
    @DisplayName("Activity tells of the devices, the connections and the blocks")
    void activityIsExported() {
        com.projectt48.T10.context.AppContext.get().getDeviceTokenService().verifyAndRotate(idUser, HOST_REALM, "");
        com.projectt48.T10.api.Admin.blockAccountWithoutProof(HOST_REALM, idUser, "somebody", Duration.ofMinutes(1));

        com.projectt48.T10.internal.RgpdActivity activity = exportWith(EnumSet.of(RgpdCategory.ACTIVITY)).activity();

        assertEquals(1, activity.recognizedDevices().size());
        assertEquals(1, activity.blocks().size());
        assertNotNull(activity.blocks().getFirst().until());
        assertTrue(activity.connections().isEmpty());
        assertNull(exportWith(EnumSet.of(RgpdCategory.IDENTITY)).activity());
    }

    @Test
    @DisplayName("The two category lists are complementary and cover every category")
    void listsAreComplementary() {
        RgpdRealmData entry = exportWith(EnumSet.of(RgpdCategory.IDENTITY, RgpdCategory.ROLES));

        assertEquals(EnumSet.of(RgpdCategory.IDENTITY, RgpdCategory.ROLES), entry.includedCategories());

        Set<RgpdCategory> union = EnumSet.copyOf(entry.includedCategories());
        union.addAll(entry.omittedCategories());
        assertEquals(RgpdCategory.all(), union,
                "Every category must be either declared included or declared omitted — never passed over in silence");

        Set<RgpdCategory> overlap = EnumSet.copyOf(entry.includedCategories());
        overlap.retainAll(entry.omittedCategories());
        assertTrue(overlap.isEmpty(), "A category cannot be both included and omitted");
    }

    @Test
    @DisplayName("An omitted category leaves its fields null, and says so")
    void omittedFieldsAreNullAndDeclared() {
        RgpdRealmData entry = exportWith(EnumSet.of(RgpdCategory.IDENTITY));

        assertNotNull(entry.email(), "The identity was requested");
        assertNotNull(entry.username());

        assertNull(entry.roles());
        assertNull(entry.numberOfKey());
        assertNull(entry.apiTokens());
        assertNull(entry.otp());
        assertNull(entry.settingRecord());

        assertTrue(entry.omittedCategories().containsAll(EnumSet.of(
                        RgpdCategory.ROLES, RgpdCategory.RESCUE_KEYS,
                        RgpdCategory.API_TOKENS, RgpdCategory.PREFERENCES, RgpdCategory.AUTHENTICATION)),
                "Each null field must have its category named in the omissions: "
                        + "without that, null reads as \"nothing to declare\" instead of \"not exported\"");
    }

    @Test
    @DisplayName("The account keys are present whatever is selected — a document nobody can attribute is useless")
    void identityKeysAlwaysPresent() {
        RgpdRealmData entry = exportWith(EnumSet.of(RgpdCategory.PREFERENCES));

        assertEquals(idUser, entry.idUser());
        assertEquals(HOST_REALM, entry.idRealm());
    }

    @Test
    @DisplayName("Authentication and rescue keys can be exported without the identity")
    void categoriesAreIndependent() {
        RgpdRealmData entry = exportWith(EnumSet.of(RgpdCategory.AUTHENTICATION, RgpdCategory.RESCUE_KEYS));

        assertNotNull(entry.otp());
        assertNotNull(entry.levelPasswordCrypt());
        assertNotNull(entry.numberOfKey());

        assertNull(entry.email(), "The identity was not requested");
        assertNull(entry.username());
        assertTrue(entry.omittedCategories().contains(RgpdCategory.IDENTITY));
    }

    @Test
    @DisplayName("A null or empty selection means everything, not nothing")
    void emptySelectionMeansEverything() {
        for (Set<RgpdCategory> selection : List.<Set<RgpdCategory>>of(Set.of())) {
            RgpdRealmData entry = exportWith(selection);
            assertEquals(RgpdCategory.all(), entry.includedCategories(),
                    "An empty export would be a document with no purpose — far more likely a calling error");
            assertTrue(entry.omittedCategories().isEmpty());
        }

        RgpdRealmData nullSelection = RgpdService.getUserInfoAllRealm(idUser, null).getFirst();
        assertEquals(RgpdCategory.all(), nullSelection.includedCategories());
        assertFalse(nullSelection.omittedCategories().contains(RgpdCategory.IDENTITY));
    }
}
