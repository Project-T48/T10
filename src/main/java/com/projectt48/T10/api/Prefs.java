package com.projectt48.T10.api;

import com.projectt48.T10.context.AppContext;
import com.projectt48.T10.functions.PreferenceByContext;
import com.projectt48.T10.functions.VaadinSessionBridge;
import com.projectt48.T10.functions.i18n;
import com.projectt48.T10.records.UserSettingRecord;
import com.vaadin.flow.server.VaadinSession;
import jakarta.servlet.http.HttpSession;

import java.util.Locale;
import java.util.Map;
import java.util.Optional;

// =====================================================================
public final class Prefs {
    private Prefs() {
        // groupe statique, non instanciable
    }


    // ===== Preferences (global, NOT scoped by realmId) =====

    /**
     * Updates idUser's theme and language — shared across all their realms.
     */
    public static void updatePreferences(String idUser, boolean darkTheme, Locale language) {
        AppContext.get().getUserSettingService()
                .updateUserSettings(idUser, new UserSettingRecord(idUser, language, darkTheme));
    }


    /**
     * FAMILY 1: idUser's saved preferences, empty if none have been saved yet (normal for a
     * freshly created account, before any updatePreferences() call) — caller falls back to its
     * own defaults.
     */
    public static Optional<UserSettingRecord> getPreferences(String idUser) {
        return Optional.ofNullable(AppContext.get().getUserSettingService().getUserSetting(idUser));
    }


    /**
     * If fileKey isn't registered in this realm's AppConfig#getTranslationFiles(), falls back
     * to fileKey itself as the bundle name — covers "account", T10's reserved namespace for its
     * internal screens (login, OTP, recovery...), resolved via T10's embedded translations
     * without needing a translationFiles entry.
     * <p>
     * Null/blank fileKey or key return "" rather than throwing (consistent with i18n#get()):
     * translationFiles is an immutable map whose .get(null) would NPE, and a host that never
     * declared any translationFiles (a valid setup) must not crash on a malformed call.
     */
    public static String translate(String realmId, String fileKey, String key, HttpSession session) {
        if (fileKey == null || fileKey.isBlank() || key == null || key.isBlank()) {
            return "";
        }

        Map<String, String> translationFiles = AppContext.get().getConfig(realmId).getTranslationFiles();
        String bundlePath = translationFiles != null ? translationFiles.get(fileKey) : null;
        String effectiveBundle = (bundlePath != null) ? bundlePath : fileKey;

        Locale locale = i18n.getLocale(session);
        return i18n.getInstance().get(effectiveBundle, key, locale);
    }


    public static boolean isDarkTheme(HttpSession session) {
        return PreferenceByContext.isDarkTheme(session);
    }


    public static Locale getLocale(HttpSession session) {
        return PreferenceByContext.getLocale(session);
    }

    // ----- Surcharges VaadinSession -----
    // Le pont vers HttpSession est le seul travail : l'implementation vit dans la
    // surcharge HttpSession ci-dessus. Adjacentes par construction, pour qu'ajouter
    // une methode a session rende sa jumelle evidente.

    public static String translate(String realmId, String fileKey, String key, VaadinSession session) {
        return translate(realmId, fileKey, key, VaadinSessionBridge.toHttpSession(session));
    }

    public static boolean isDarkTheme(VaadinSession session) {
        return isDarkTheme(VaadinSessionBridge.toHttpSession(session));
    }

    public static Locale getLocale(VaadinSession session) {
        return getLocale(VaadinSessionBridge.toHttpSession(session));
    }
}
