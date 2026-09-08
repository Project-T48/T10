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
        // already sufficient here — documented exception, not an oversight.
        //
        // Asks for the theme KEY, not for the settings record: the record answers "light" for
        // someone who only ever saved a language, which is indistinguishable from a real choice
        // and made the realm's own withDarkTheme() unreachable for that user, on every realm.
        // Only an actual choice outranks the realm — see docs/06-LANGUE-ET-THEME.md.
        return AppContext.get().getUserSettingService().getThemePreference(idUser)
                .orElseGet(() -> AppContext.get().getConfig(secContext.getRealmId()).isDarkTheme());
    }

    /**
     * Delegates entirely to {@link i18n#getLocale(HttpSession)}, the only implementation kept —
     * this method used to duplicate the same LocaleSupport resolution logic, uncached and with a
     * different fallback (Locale.getDefault() instead of i18n.DEFAULT_LOCALE), causing
     * inconsistencies.
     */
    public static Locale getLocale(@NonNull HttpSession session) {
        return i18n.getLocale(session);
    }


}