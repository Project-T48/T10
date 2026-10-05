package com.projectt48.T10.api;

import com.projectt48.T10.enums.MenuSection;
import com.projectt48.T10.realm.T11;
import com.projectt48.T10.realm.T12;
import com.projectt48.T10.realm.T13;
import com.projectt48.T10.realm.T14;
import com.projectt48.T10.records.AccountMenu;
import com.projectt48.T10.records.AppConfig;
import com.projectt48.T10.records.MenuEntry;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * What the account menu offers a visitor, decided apart from any session: which rows, in which
 * sections, in which order — the part an application drawing its own menu relies on.
 */
@Tag("administration")
class MenuModelTest {

    private static final AppConfig ALPHA = new AppConfig(T11.class).withAppName("Alpha");
    private static final AppConfig BETA = new AppConfig(T12.class).withAppName("Beta");
    private static final AppConfig GAMMA = new AppConfig(T13.class).withAppName("Gamma");

    // Each text says where it came from, so that a test can tell whose language a label is in.
    private static final MenuModel.Labels LABELS = (realmId, key) -> realmId + ":" + key;

    private static AccountMenu build(List<AppConfig> configs, Set<String> signedIn, String adminRealm,
                                     String devRealm, String currentRealmId) {
        return MenuModel.build(configs, signedIn, adminRealm, devRealm, currentRealmId, LABELS);
    }

    private static List<MenuSection> sections(AccountMenu menu) {
        return menu.groups().stream().map(AccountMenu.Group::section).toList();
    }

    private static List<String> labels(AccountMenu menu, MenuSection section) {
        return menu.groups().stream()
                .filter(group -> group.section() == section)
                .flatMap(group -> group.entries().stream())
                .map(MenuEntry::label)
                .toList();
    }

    @Test
    @DisplayName("The sections come in a fixed order, whatever order the realms were registered in")
    void sectionOrderDoesNotDependOnRealmOrder() {
        // The first realm listed is one to sign in to, the second one already signed in: the menu
        // used to list its sections in the order it met them, available before active.
        AccountMenu menu = build(List.of(ALPHA, BETA), Set.of(BETA.getRealmId()), null, null, ALPHA.getRealmId());

        assertEquals(List.of(MenuSection.ACTIVE, MenuSection.AVAILABLE), sections(menu));
        assertEquals(List.of("Beta"), labels(menu, MenuSection.ACTIVE));
        assertEquals(List.of("Alpha"), labels(menu, MenuSection.AVAILABLE));
    }

    @Test
    @DisplayName("The panels come first, each named in the language of the realm it is reached through")
    void panelsComeFirstAndSpeakTheLanguageOfTheirRealm() {
        AccountMenu menu = build(List.of(ALPHA, BETA, GAMMA), Set.of(BETA.getRealmId(), GAMMA.getRealmId()),
                GAMMA.getRealmId(), BETA.getRealmId(), ALPHA.getRealmId());

        assertEquals(List.of(MenuSection.ADMIN, MenuSection.DEV, MenuSection.ACTIVE, MenuSection.AVAILABLE),
                sections(menu));
        assertEquals(List.of(GAMMA.getRealmId() + ":T10AdminCenterMenuLabel"), labels(menu, MenuSection.ADMIN));
        assertEquals(List.of(BETA.getRealmId() + ":T10DevCenterMenuLabel"), labels(menu, MenuSection.DEV));
        MenuEntry admin = menu.groups().get(0).entries().get(0);
        assertEquals(GAMMA.getRealmId(), admin.realmId(), "The panel opens through the realm where the visitor administers");
        assertFalse(admin.current(), "A panel is not the page the visitor is on");
    }

    @Test
    @DisplayName("Without a role on any signed-in realm there is no panel")
    void noPanelWithoutTheRole() {
        AccountMenu menu = build(List.of(ALPHA), Set.of(ALPHA.getRealmId()), null, null, ALPHA.getRealmId());

        assertEquals(List.of(MenuSection.ACTIVE), sections(menu));
    }

    @Test
    @DisplayName("A technical realm is never offered, not even signed in")
    void technicalRealmIsNeverListed() {
        AppConfig technical = new AppConfig(T14.class).withAppName("Host").withTechnicalRealm();

        AccountMenu menu = build(List.of(ALPHA, technical), Set.of(technical.getRealmId()), null, null,
                ALPHA.getRealmId());

        assertEquals(List.of("Alpha"), labels(menu, MenuSection.AVAILABLE));
        assertTrue(labels(menu, MenuSection.ACTIVE).isEmpty());
    }

    @Test
    @DisplayName("A realm with login disabled is hidden, unless signed in to or still taking registrations")
    void loginDisabledRealmIsHiddenUnlessThereIsAReason() {
        AppConfig closed = new AppConfig(T12.class).withAppName("Closed").withLoginDisabled().withSelfRegistrationDisabled();
        AppConfig registering = new AppConfig(T13.class).withAppName("Registering").withLoginDisabled().withSelfRegistrationEnabled();

        assertTrue(build(List.of(closed), Set.of(), null, null, closed.getRealmId()).isEmpty(),
                "Nothing to offer: neither login nor registration");

        // Signed in: it stays, so that an existing session can still log out.
        AccountMenu signedIn = build(List.of(closed), Set.of(closed.getRealmId()), null, null, closed.getRealmId());
        assertEquals(List.of("Closed"), labels(signedIn, MenuSection.ACTIVE));

        AccountMenu taking = build(List.of(registering), Set.of(), null, null, registering.getRealmId());
        assertEquals(List.of("Registering"), labels(taking, MenuSection.AVAILABLE));
    }

    @Test
    @DisplayName("Only the realm of the page the visitor is on is marked current")
    void currentMarksTheRealmOfThePage() {
        AccountMenu menu = build(List.of(ALPHA, BETA), Set.of(ALPHA.getRealmId()), null, null, BETA.getRealmId());

        List<MenuEntry> entries = menu.groups().stream().flatMap(group -> group.entries().stream()).toList();
        assertEquals(2, entries.size());
        for (MenuEntry entry : entries) {
            assertEquals(entry.realmId().equals(BETA.getRealmId()), entry.current(), entry.label());
        }
    }

    @Test
    @DisplayName("Titles and logout texts speak the language of the realm the visitor works in")
    void textsFollowTheCurrentRealm() {
        AccountMenu menu = build(List.of(ALPHA, BETA), Set.of(ALPHA.getRealmId()), null, null, BETA.getRealmId());

        String beta = BETA.getRealmId();
        assertEquals(beta + ":T10MenuTitle", menu.title());
        assertEquals(beta + ":T10MenuToggle", menu.toggleLabel());
        assertEquals(beta + ":T10MenuLogout", menu.logoutLabel());
        assertEquals(beta + ":T10MenuLogoutAll", menu.logoutAllLabel());
        assertEquals(beta + ":T10MenuGroupActive", menu.groups().get(0).label());
    }

    @Test
    @DisplayName("Logging out is offered for a signed-in realm only; logging out of all, when there is one")
    void logoutIsOfferedForSignedInRealmsOnly() {
        AccountMenu none = build(List.of(ALPHA), Set.of(), null, null, ALPHA.getRealmId());
        assertFalse(none.canLogoutAll());
        assertFalse(none.groups().get(0).entries().get(0).canLogout());

        AccountMenu some = build(List.of(ALPHA), Set.of(ALPHA.getRealmId()), null, null, ALPHA.getRealmId());
        assertTrue(some.canLogoutAll());
        assertTrue(some.groups().get(0).entries().get(0).canLogout());

        // A panel is not a connection: with only a panel there is nothing to log out of.
        AccountMenu panelOnly = MenuModel.build(List.of(), Set.of(), ALPHA.getRealmId(), null, ALPHA.getRealmId(), LABELS);
        assertFalse(panelOnly.canLogoutAll());
        assertFalse(panelOnly.groups().get(0).entries().get(0).canLogout());
    }

    @Test
    @DisplayName("With nothing to offer the menu is the empty one, not a title over no rows")
    void nothingToOfferIsTheEmptyMenu() {
        AccountMenu menu = build(List.of(), Set.of(), null, null, ALPHA.getRealmId());

        assertTrue(menu.isEmpty());
        assertEquals(AccountMenu.empty(), menu);
    }
}
