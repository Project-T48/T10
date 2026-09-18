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

    public static void updatePreferences(String idUser, boolean darkTheme, Locale language) {
        AppContext.get().getUserSettingService()
                .updateUserSettings(idUser, new UserSettingRecord(idUser, language, darkTheme));
    }


    public static Optional<UserSettingRecord> getPreferences(String idUser) {
        return Optional.ofNullable(AppContext.get().getUserSettingService().getUserSetting(idUser));
    }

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
