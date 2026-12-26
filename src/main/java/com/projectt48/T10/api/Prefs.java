package com.projectt48.T10.api;

import com.projectt48.T10.context.AppContext;
import com.projectt48.T10.functions.PreferenceByContext;
import com.projectt48.T10.functions.I18n;
import com.projectt48.T10.records.UserSettings;
import jakarta.servlet.http.HttpSession;

import java.util.Locale;
import java.util.Optional;

// =====================================================================
public final class Prefs {
    private Prefs() {
    }

    public static void updatePreferences(String idUser, boolean darkTheme, Locale language) {
        AppContext.get().getUserSettingService()
                .updateUserSettings(idUser, new UserSettings(idUser, language, darkTheme));
    }

    /** The language of an account, and nothing else: its theme stays what it is, chosen or the realm's. */
    public static void setLanguage(String idUser, Locale language) {
        AppContext.get().getUserSettingService()
                .saveUserSetting(idUser, UserSettings.KEY_LANGUAGE, language.toLanguageTag());
    }

    /**
     * The visitor's theme, and nothing else: remembered for their account when they are signed in, for
     * this session otherwise. What the page shows is the front end's (VaadinTheme in T10-vaadin).
     */
    public static void setDarkTheme(HttpSession session, boolean dark) {
        PreferenceByContext.setDarkTheme(session, dark);
    }

    /**
     * The visitor's look: plain, for work, or the usual one — remembered as {@link #setDarkTheme} does
     * the theme, and apart from it.
     */
    public static void setCompactDisplay(HttpSession session, boolean compact) {
        PreferenceByContext.setCompactDisplay(session, compact);
    }

    /** The look the visitor chose, empty when they never did: the application's own setting decides. */
    public static Optional<Boolean> isCompactDisplay(HttpSession session) {
        return PreferenceByContext.isCompactDisplay(session);
    }

    public static Optional<UserSettings> getPreferences(String idUser) {
        return Optional.ofNullable(AppContext.get().getUserSettingService().getUserSetting(idUser));
    }

    public static String translate(String realmId, String fileKey, String key, HttpSession session) {
        if (fileKey == null || fileKey.isBlank() || key == null || key.isBlank()) {
            return "";
        }

        String effectiveBundle = I18n.bundleFor(AppContext.get().getConfig(realmId), fileKey);
        Locale locale = I18n.getLocale(session);
        return I18n.getInstance().get(effectiveBundle, key, locale);
    }

    public static boolean isDarkTheme(HttpSession session) {
        return PreferenceByContext.isDarkTheme(session);
    }

    public static Locale getLocale(HttpSession session) {
        return PreferenceByContext.getLocale(session);
    }
}
