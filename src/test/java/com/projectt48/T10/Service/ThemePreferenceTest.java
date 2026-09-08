package com.projectt48.T10.Service;

import com.projectt48.T10.db.DatabaseTestBase;
import com.projectt48.T10.records.UserSettingRecord;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.util.Optional;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * The difference between "chose light" and "never chose" — which decides whether the realm's own
 * {@code AppConfig.withDarkTheme()} is ever reachable.
 * <p>
 * {@code darkTheme} on the settings record is a primitive, so the record cannot express the
 * second state: a row set carrying only a language came back as a theme choice and outranked the
 * realm's value for that person, on every realm they visit. The theme is therefore read by its
 * own key.
 */
class ThemePreferenceTest extends DatabaseTestBase {

    private final UserSetting settings = new UserSetting(dbManager);
    private final String idUser = "theme-" + UUID.randomUUID();

    @AfterEach
    void removeSettings() {
        settings.deleteUserSetting(idUser);
    }

    @Test
    @DisplayName("A user who saved only a language has made no theme choice")
    void languageOnlyIsNotAThemeChoice() {
        settings.saveUserSetting(idUser, UserSettingRecord.KEY_LANGUAGE, "fr");

        assertTrue(settings.getThemePreference(idUser).isEmpty(),
                "Une ligne de langue ne doit pas valoir choix de thème");

        // The record still answers — and answers something nobody chose. That is exactly why the
        // resolution reads the key instead.
        assertNotNull(settings.getUserSetting(idUser),
                "L'enregistrement existe bien : c'est sa réponse sur le thème qui est inventée");
    }

    @Test
    @DisplayName("An explicit choice is read back, in both directions")
    void explicitChoiceIsReadBack() {
        settings.saveUserSetting(idUser, UserSettingRecord.KEY_THEME, "false");
        assertEquals(Optional.of(false), settings.getThemePreference(idUser));

        settings.saveUserSetting(idUser, UserSettingRecord.KEY_THEME, "true");
        assertEquals(Optional.of(true), settings.getThemePreference(idUser));
    }

    @Test
    @DisplayName("No settings at all is no choice")
    void noSettingsIsNoChoice() {
        assertTrue(settings.getThemePreference(idUser).isEmpty());
        assertTrue(settings.getThemePreference(null).isEmpty());
        assertTrue(settings.getThemePreference("  ").isEmpty());
    }

    @Test
    @DisplayName("Saving both preferences together records a real theme choice")
    void updatingBothRecordsAChoice() {
        // Prefs.updatePreferences writes the pair, so anyone who has used the preferences screen
        // does have an explicit theme — the realm's value stops applying to them, by design.
        settings.updateUserSettings(idUser, new UserSettingRecord(idUser, null, true));

        assertEquals(Optional.of(true), settings.getThemePreference(idUser));
    }
}
