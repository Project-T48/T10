package com.projectt48.T10.functions;

import com.projectt48.T10.context.AppContext;
import com.projectt48.T10.context.SecurityContext;
import jakarta.servlet.http.HttpSession;
import org.jspecify.annotations.NonNull;

import java.util.Locale;

import static com.projectt48.T10.context.SecurityContext.getSecContext;

public class PreferenceByContext {

    public static boolean isDarkTheme(@NonNull HttpSession session) {

        SecurityContext secContext = getSecContext(session);
        String idUser = secContext.getUserId();
        if (idUser == null) {
            idUser = SecurityContext.getSharedUserId(session);
        }

        // Direct service access (not Prefs.getPreferences) is deliberate: called on every
        // navigation/render, and the facade would redundantly rebuild username+roles for data
        // already sufficient here
        return AppContext.get().getUserSettingService().getThemePreference(idUser)
                .orElseGet(() -> AppContext.get().getConfig(secContext.getRealmId()).isDarkTheme());
    }

    public static Locale getLocale(@NonNull HttpSession session) {
        return i18n.getLocale(session);
    }

}