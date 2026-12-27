package com.projectt48.T10.api;

import com.projectt48.T10.context.AppContext;
import com.projectt48.T10.functions.PreferenceByContext;
import com.projectt48.T10.interfaces.AuthResult;
import com.projectt48.T10.testing.AppContextTestBase;
import com.projectt48.T10.testing.FakeHttpSession;
import jakarta.servlet.http.HttpSession;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;

import java.util.Locale;
import java.util.Optional;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** Which theme a visitor gets: their account's, else the one chosen in the session, else the realm's. */
@Tag("credentials")
@Tag("slow")
class ThemeChoiceTest extends AppContextTestBase {

    private static final String PASSWORD = "MotDePasse2024!";

    private String email;
    private String idUser;

    @BeforeEach
    void account() {
        email = "theme-" + UUID.randomUUID() + "@example.com";
        idUser = Accounts.registerAccount(HOST_REALM, email, "t-" + UUID.randomUUID(), PASSWORD).orElseThrow().idUser();
        firstKeysNoted(HOST_REALM, idUser);
    }

    private void login(HttpSession session) {
        assertInstanceOf(AuthResult.Success.class, Auth.login(HOST_REALM, email, PASSWORD, null, null, session));
    }

    private Optional<Boolean> saved() {
        return AppContext.get().getUserSettingService().getThemePreference(idUser);
    }

    @Test
    @DisplayName("Signed out, the choice lives in the session; signed in, it goes to the account, whose own prevails")
    void sessionThenAccount() {
        HttpSession session = new FakeHttpSession();
        boolean realms = Prefs.isDarkTheme(session);
        Prefs.setDarkTheme(session, !realms);
        assertEquals(!realms, Prefs.isDarkTheme(session));
        assertEquals(realms, Prefs.isDarkTheme(new FakeHttpSession()), "This visitor's alone");

        login(session);
        assertTrue(saved().isEmpty(), "Signing in is no choice for the account");
        assertEquals(!realms, Prefs.isDarkTheme(session), "What the visitor sees does not jump");

        Prefs.setDarkTheme(session, realms);
        assertEquals(Optional.of(realms), saved());
        assertEquals(realms, Prefs.isDarkTheme(session), "The account's own choice prevails");
    }

    @Test
    @DisplayName("An account signing in is told of once, for its theme to be shown")
    void takenOnceAtSignIn() {
        HttpSession session = new FakeHttpSession();
        assertFalse(PreferenceByContext.takeSignIn(session));
        AppContext.get().getUserSettingService().saveUserSetting(idUser, "themeMode", "true");
        login(session);
        assertTrue(PreferenceByContext.takeSignIn(session));
        assertEquals(Optional.of(true), PreferenceByContext.accountTheme(session));
        assertFalse(PreferenceByContext.takeSignIn(session), "Once per account");
    }

    @Test
    @DisplayName("The compact look is remembered like the theme, and apart from it")
    void compactDisplay() {
        HttpSession session = new FakeHttpSession();
        assertTrue(Prefs.isCompactDisplay(session).isEmpty(), "The application decides");
        Prefs.setCompactDisplay(session, true);
        assertEquals(Optional.of(true), Prefs.isCompactDisplay(session));

        login(session);
        assertEquals(Optional.of(true), Prefs.isCompactDisplay(session), "What the visitor sees does not jump");
        Prefs.setCompactDisplay(session, false);
        assertEquals(Optional.of(false), Prefs.isCompactDisplay(session), "The account's own choice prevails");
        assertTrue(saved().isEmpty(), "No theme chosen by the way");

        HttpSession elsewhere = new FakeHttpSession();
        login(elsewhere);
        assertEquals(Optional.of(false), Prefs.isCompactDisplay(elsewhere));
    }

    @Test
    @DisplayName("The accent colour is remembered like the theme, the application's own included")
    void accentColour() {
        HttpSession session = new FakeHttpSession();
        assertTrue(Prefs.getAccent(session).isEmpty(), "The application decides");
        Prefs.setAccent(session, "PINK");
        login(session);
        assertEquals(Optional.of("PINK"), Prefs.getAccent(session), "What the visitor sees does not jump");
        Prefs.setAccent(session, "INDIGO");
        HttpSession elsewhere = new FakeHttpSession();
        login(elsewhere);
        assertEquals(Optional.of("INDIGO"), Prefs.getAccent(elsewhere));

        Prefs.setAccent(elsewhere, "");
        assertEquals(Optional.of(""), Prefs.getAccent(session), "Back to the application's, over the session's");
        assertThrows(IllegalArgumentException.class, () -> Prefs.setAccent(session, "red;}"));
        assertTrue(saved().isEmpty(), "No theme chosen by the way");
    }

    @Test
    @DisplayName("Changing the language leaves the theme alone, chosen or not — and the reverse")
    void languageAndThemeApart() {
        HttpSession session = new FakeHttpSession();
        login(session);
        Prefs.setLanguage(idUser, Locale.ENGLISH);
        assertTrue(saved().isEmpty(), "The realm's theme still decides");

        Prefs.setDarkTheme(session, false);
        Prefs.setLanguage(idUser, Locale.FRENCH);
        assertEquals(Optional.of(false), saved());
        Prefs.setDarkTheme(session, true);
        assertEquals(Locale.FRENCH, Prefs.getPreferences(idUser).orElseThrow().language());
    }
}
