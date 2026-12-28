package com.projectt48.T10.records;

import com.projectt48.T10.internal.Length;
import com.projectt48.T10.functions.RandomText;
import org.jetbrains.annotations.Contract;

import java.io.Serializable;
import java.util.Locale;

public record UserSettings(
        String idUser,
        Locale language,
        boolean darkTheme
) implements Serializable {
    public static final String KEY_ID_USER = "idUser";
    public static final String KEY_LANGUAGE = "language";
    public static final String KEY_THEME = "themeMode";
    /** The compact look, for work (Prefs#setCompactDisplay) — read apart from this record. */
    public static final String KEY_COMPACT = "compactDisplay";
    /** The accent colour, by its name (Prefs#setAccent) — read apart from this record. */
    public static final String KEY_ACCENT = "accentColor";
    private static final long serialVersionUID = 1L;

    /** Compact constructor with null-safety guards. */
    public UserSettings {
        if (language == null) {
            language = Locale.FRENCH;
        }
    }

    @Contract(pure = true)
    public UserSettings withLanguage(Locale newLanguage) {
        return new UserSettings(this.idUser, newLanguage, this.darkTheme);
    }

    @Contract(pure = true)
    public UserSettings withThemeMode(boolean newThemeMode) {
        return new UserSettings(this.idUser, this.language, newThemeMode);
    }
}