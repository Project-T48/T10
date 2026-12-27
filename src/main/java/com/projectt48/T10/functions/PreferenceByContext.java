package com.projectt48.T10.functions;

import com.projectt48.T10.context.AppContext;
import com.projectt48.T10.context.SecurityContext;
import com.projectt48.T10.records.RealmDisplay;
import com.projectt48.T10.records.UserSettings;
import jakarta.servlet.http.HttpSession;
import jakarta.annotation.Nonnull;
import jakarta.annotation.Nullable;

import java.util.Locale;
import java.util.Optional;

import static com.projectt48.T10.context.SecurityContext.getSecContext;

public class PreferenceByContext {

    /** The theme a visitor chose in this session, signed in to nothing. */
    private static final String SESSION_THEME = "T10_CHOSEN_DARK_THEME";
    /** The look a visitor chose in this session, signed in to nothing. */
    private static final String SESSION_COMPACT = "T10_CHOSEN_COMPACT_DISPLAY";
    /** The accent colour a visitor chose in this session, signed in to nothing. */
    private static final String SESSION_ACCENT = "T10_CHOSEN_ACCENT";
    /** The account last told of by takeSignIn. */
    private static final String SIGN_IN_TAKEN = "T10_DISPLAY_SHOWN_FOR";

    private static @Nullable String idUser(HttpSession session) {
        String idUser = getSecContext(session).getUserId();
        return idUser != null ? idUser : SecurityContext.getSharedUserId(session);
    }

    /** The theme to show: the account's own choice, else the one made in this session, else the realm's. */
    public static boolean isDarkTheme(@Nonnull HttpSession session) {
        // Direct service access (not Prefs.getPreferences) is deliberate: called on every
        // navigation/render, and the facade would redundantly rebuild username+roles for data
        // already sufficient here
        return AppContext.get().getUserSettingService().getThemePreference(idUser(session))
                .orElseGet(() -> session.getAttribute(SESSION_THEME) instanceof Boolean chosen ? chosen
                        : AppContext.get().getConfig(getSecContext(session).getRealmId()).isDarkTheme());
    }

    /** Remembers the visitor's choice: for their account when signed in, for this session otherwise. */
    public static void setDarkTheme(@Nonnull HttpSession session, boolean dark) {
        remember(session, SESSION_THEME, UserSettings.KEY_THEME, dark);
    }

    /**
     * Whether the visitor chose the compact look, for work: the account's choice, else the one made in this
     * session — empty when neither was made, the application's own setting deciding then.
     */
    public static Optional<Boolean> isCompactDisplay(@Nonnull HttpSession session) {
        return AppContext.get().getUserSettingService().getCompactDisplay(idUser(session))
                .or(() -> Optional.ofNullable((Boolean) session.getAttribute(SESSION_COMPACT)));
    }

    /** Remembers the look chosen, as {@link #setDarkTheme} the theme. */
    public static void setCompactDisplay(@Nonnull HttpSession session, boolean compact) {
        remember(session, SESSION_COMPACT, UserSettings.KEY_COMPACT, compact);
    }

    /**
     * The name of the accent colour chosen: the account's, else the one of this session — empty when
     * neither was made; an empty name chooses the default one again.
     */
    public static Optional<String> getAccent(@Nonnull HttpSession session) {
        return AppContext.get().getUserSettingService().getAccent(idUser(session))
                .or(() -> Optional.ofNullable((String) session.getAttribute(SESSION_ACCENT)));
    }

    /** Remembers the accent colour chosen, as {@link #setDarkTheme} the theme. */
    public static void setAccent(@Nonnull HttpSession session, @Nonnull String accent) {
        if (!RealmDisplay.isAccentName(accent)) {
            throw new IllegalArgumentException("Not the name of an accent colour");
        }
        remember(session, SESSION_ACCENT, UserSettings.KEY_ACCENT, accent);
    }

    /** How the pages of the realm the visitor is on look, to whoever chose nothing. */
    public static RealmDisplay getRealmDisplay(@Nonnull HttpSession session) {
        return AppContext.get().getConfig(getSecContext(session).getRealmId()).getDisplay();
    }

    private static void remember(HttpSession session, String attribute, String key, Object value) {
        String idUser = idUser(session);
        if (idUser == null) {
            session.setAttribute(attribute, value);
        } else {
            AppContext.get().getUserSettingService().saveUserSetting(idUser, key, String.valueOf(value));
        }
    }

    /**
     * Whether an account has signed in since the last call: its theme and look are then to be shown, on a
     * page of the application's own too. True once per account.
     */
    public static boolean takeSignIn(@Nonnull HttpSession session) {
        String idUser = idUser(session);
        if (idUser == null || idUser.equals(session.getAttribute(SIGN_IN_TAKEN))) {
            return false;
        }
        session.setAttribute(SIGN_IN_TAKEN, idUser);
        return true;
    }

    /** The theme the signed-in account chose, empty when it never did or nobody is signed in. */
    public static Optional<Boolean> accountTheme(@Nonnull HttpSession session) {
        return AppContext.get().getUserSettingService().getThemePreference(idUser(session));
    }

    public static Locale getLocale(@Nonnull HttpSession session) {
        return I18n.getLocale(session);
    }

}