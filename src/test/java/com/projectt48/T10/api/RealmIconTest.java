package com.projectt48.T10.api;

import com.projectt48.T10.context.AppContext;
import com.projectt48.T10.records.AppConfig;
import com.projectt48.T10.records.MenuEntry;
import com.projectt48.T10.records.RealmConfigOverride;
import com.projectt48.T10.records.RealmDisplay;
import com.projectt48.T10.records.RealmIcon;
import com.projectt48.T10.internal.RealmIconFile;
import com.projectt48.T10.realm.T20;
import com.projectt48.T10.testing.AppContextTestBase;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.nio.charset.StandardCharsets;
import java.util.Arrays;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** What stands for a realm: a name or an address, or an image sent from T10's screen. */
class RealmIconTest extends AppContextTestBase {

    private static final byte[] PNG = {(byte) 0x89, 'P', 'N', 'G', 0x0D, 0x0A, 0x1A, 0x0A, 1, 2, 3};
    private static final byte[] JPEG = {(byte) 0xFF, (byte) 0xD8, (byte) 0xFF, 0x10};
    private static final byte[] WEBP = "RIFF0000WEBPVP8 ".getBytes(StandardCharsets.US_ASCII);

    @AfterEach
    void dropWhatTheseTestsStored() {
        Realms.resetRealmConfigOverride(HOST_REALM);
    }

    @Test
    @DisplayName("A name of icon, a path and an https address are icons")
    void acceptedIcons() {
        assertEquals(Optional.of(new RealmIcon("house", false)), RealmIcon.parse("house"));
        assertEquals(Optional.of(new RealmIcon("user-shield", false)), RealmIcon.parse(" user-shield "));
        assertEquals(Optional.of(new RealmIcon("/icons/alpha.png", true)), RealmIcon.parse("/icons/alpha.png"));
        assertEquals(Optional.of(new RealmIcon("icons/alpha.svg", true)), RealmIcon.parse("icons/alpha.svg"));
        assertEquals(Optional.of(new RealmIcon("https://cdn.example/a.png", true)),
                RealmIcon.parse("https://cdn.example/a.png"));
    }

    @Test
    @DisplayName("Anything a page could be made to run or to fetch from elsewhere is refused")
    void refusedIcons() {
        for (String refused : List.of("javascript:alert(1)", "data:text/html,x", "http://cdn.example/a.png",
                "//cdn.example/a.png", "https://", "a b.png", "/a\".png", "/a<b.png", "/a'.png", "\\\\host\\a.png",
                "x".repeat(RealmIcon.MAX_LENGTH + 1) + ".png", "file:abc")) {
            assertTrue(RealmIcon.parse(refused).isEmpty(), refused);
        }
        assertTrue(RealmIcon.parse(null).isEmpty());
        assertTrue(RealmIcon.parse("  ").isEmpty());
    }

    @Test
    @DisplayName("A file's type comes from its content, and only three types pass")
    void fileTypeComesFromTheContent() {
        assertEquals("image/png", RealmIconFile.of(PNG).contentType());
        assertEquals("image/jpeg", RealmIconFile.of(JPEG).contentType());
        assertEquals("image/webp", RealmIconFile.of(WEBP).contentType());
        for (byte[] refused : List.of(new byte[0], "<svg onload='x'/>".getBytes(StandardCharsets.UTF_8),
                "GIF89a".getBytes(StandardCharsets.US_ASCII), "RIFF0000WAVE".getBytes(StandardCharsets.US_ASCII))) {
            assertThrows(IllegalArgumentException.class, () -> RealmIconFile.of(refused));
        }
        assertThrows(IllegalArgumentException.class, () -> RealmIconFile.of((byte[]) null));
    }

    @Test
    @DisplayName("A file is refused past its limit, and accepted right at it")
    void fileSizeIsBounded() {
        byte[] atTheLimit = Arrays.copyOf(PNG, RealmIconFile.MAX_BYTES);
        assertEquals("image/png", RealmIconFile.of(atTheLimit).contentType());
        assertThrows(IllegalArgumentException.class,
                () -> RealmIconFile.of(Arrays.copyOf(PNG, RealmIconFile.MAX_BYTES + 1)));
    }

    @Test
    @DisplayName("The class's icon is read, and a wrong one fails the realm")
    void declaredIcon() {
        AppConfig config = new AppConfig(T20.class);
        assertNull(config.getIcon());
        assertEquals("house", config.withIcon("house").getIcon());
        assertNull(config.withIcon("  ").getIcon());
        assertThrows(IllegalArgumentException.class, () -> config.withIcon("javascript:alert(1)"));
    }

    @Test
    @DisplayName("An icon set on the screen is live at once, and removing it means none")
    void iconOfTheScreen() {
        assertTrue(Realms.getRealmIcon(HOST_REALM).isEmpty());
        Realms.setRealmIcon(HOST_REALM, "house");
        assertEquals(Optional.of(new RealmIcon("house", false)), Realms.getRealmIcon(HOST_REALM));
        Realms.setRealmIcon(HOST_REALM, "");
        assertTrue(Realms.getRealmIcon(HOST_REALM).isEmpty());
        assertThrows(IllegalArgumentException.class, () -> Realms.setRealmIcon(HOST_REALM, "javascript:alert(1)"));
    }

    @Test
    @DisplayName("Saving the other settings keeps the icon and the look")
    void otherSettingsKeepTheIconAndTheLook() {
        Realms.setRealmIcon(HOST_REALM, "house");
        AppConfig current = Realms.getRealmConfig(HOST_REALM).orElseThrow();
        Realms.setRealmDisplay(HOST_REALM, new RealmDisplay(true, "INDIGO"));
        Realms.setRealmConfigOverride(HOST_REALM, "Renommé", current.isDarkTheme(), current.isSelfRegistrationAllowed(),
                !current.isLoginAllowed(), current.getSessionTimeout());
        assertEquals(Optional.of(new RealmIcon("house", false)), Realms.getRealmIcon(HOST_REALM));
        assertEquals(new RealmDisplay(true, "INDIGO"), Realms.getRealmConfig(HOST_REALM).orElseThrow().getDisplay());
        assertEquals(new RealmDisplay(true, "INDIGO"), AppContext.get().getRealmConfigOverrideService().getOverride(HOST_REALM)
                .orElseThrow().displayOver(RealmDisplay.NONE), "Stored, not only live");
        Realms.setRealmDisplay(HOST_REALM, RealmDisplay.NONE);
        assertEquals(RealmDisplay.NONE, Realms.getRealmConfig(HOST_REALM).orElseThrow().getDisplay());
    }

    @Test
    @DisplayName("A row stored before the look existed leaves the class's in place")
    void lookNeverStored() {
        RealmDisplay declared = new RealmDisplay(true, "PINK");
        RealmConfigOverride before = new RealmConfigOverride(HOST_REALM, "Realm", false, true, false, false, 30, 0, 0, null, null, null, null, null);
        assertEquals(declared, before.displayOver(declared));
        assertEquals(RealmDisplay.NONE, before.withDisplay(RealmDisplay.NONE).displayOver(declared), "Chosen: none");
        assertThrows(IllegalArgumentException.class, () -> new RealmDisplay(false, "red;}"));
    }

    @Test
    @DisplayName("An image sent is given as a data address, and the realm's settings hold only its digest")
    void imageSent() {
        Realms.setRealmIconFile(HOST_REALM, PNG);
        RealmIcon icon = Realms.getRealmIcon(HOST_REALM).orElseThrow();
        assertTrue(icon.image());
        assertTrue(icon.value().startsWith("data:image/png;base64,"));
        assertTrue(Realms.hasRealmIconFile(HOST_REALM));

        String stored = Realms.getRealmConfig(HOST_REALM).orElseThrow().getIcon();
        assertTrue(RealmIcon.namesFile(stored));
        assertEquals(RealmIconFile.of(PNG).marker(), stored);
        Object inHistory = AppContext.get().settingsInForce(HOST_REALM).get("icon");
        assertEquals(stored, inHistory, "The history shows the digest, never the image");
    }

    @Test
    @DisplayName("An image read back from the database is the one sent")
    void imageReadBack() {
        Realms.setRealmIconFile(HOST_REALM, JPEG);
        AppContext.get().getRealmIconFileService().forgetCache();
        assertEquals(RealmIconFile.of(JPEG), AppContext.get().getRealmIconFileService().load(HOST_REALM).orElseThrow());
    }

    @Test
    @DisplayName("A name of icon replaces the image sent, which goes with it")
    void textReplacesTheImage() {
        Realms.setRealmIconFile(HOST_REALM, PNG);
        Realms.setRealmIcon(HOST_REALM, "house");
        assertEquals(Optional.of(new RealmIcon("house", false)), Realms.getRealmIcon(HOST_REALM));
        assertTrue(AppContext.get().getRealmIconFileService().load(HOST_REALM).isEmpty());
        assertFalse(Realms.hasRealmIconFile(HOST_REALM));
    }

    @Test
    @DisplayName("Resetting the realm's settings takes the image away")
    void resetTakesTheImage() {
        Realms.setRealmIconFile(HOST_REALM, PNG);
        Realms.resetRealmConfigOverride(HOST_REALM);
        assertTrue(Realms.getRealmIcon(HOST_REALM).isEmpty());
        assertTrue(AppContext.get().getRealmIconFileService().load(HOST_REALM).isEmpty());
    }

    @Test
    @DisplayName("A stored icon no version wrote reads as never set: the realm starts anyway")
    void unreadableStoredIcon() {
        RealmConfigOverride stored = new RealmConfigOverride(HOST_REALM, "App", false, true, false, false, 30, 0, 0,
                "javascript:alert(1)", null, null, null, null);
        assertNull(stored.icon());
        assertFalse(stored.hasIcon());
        assertTrue(stored.withIcon(RealmConfigOverride.NO_ICON).hasIcon());
    }

    @Test
    @DisplayName("The account menu shows a realm's icon, a panel has none")
    void menuShowsTheIcon() {
        Realms.setRealmIcon(HOST_REALM, "house");
        AppConfig host = Realms.getRealmConfig(HOST_REALM).orElseThrow();
        var menu = MenuModel.build(List.of(host), Set.of(HOST_REALM), HOST_REALM, null, HOST_REALM, (realm, key) -> key,
                realm -> Realms.getRealmIcon(realm).orElse(null));
        Map<Boolean, List<MenuEntry>> entries = menu.groups().stream().flatMap(group -> group.entries().stream())
                .collect(java.util.stream.Collectors.partitioningBy(entry -> entry.icon() != null));
        assertEquals("house", entries.get(true).getFirst().icon().value());
        assertNotNull(entries.get(false).getFirst(), "The panel's row");
    }
}
