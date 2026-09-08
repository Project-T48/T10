package com.projectt48.T10.records;

import com.projectt48.T10.enums.Length;
import com.projectt48.T10.functions.IdUtil;
import org.jetbrains.annotations.Contract;

import java.io.Serializable;
import java.util.Locale;

public record UserSettingRecord(
        String idUser,
        Locale language,
        boolean darkTheme
) implements Serializable {
    public static final String KEY_ID_USER = "idUser";
    public static final String KEY_LANGUAGE = "language";
    public static final String KEY_THEME = "themeMode";
    private static final long serialVersionUID = 1L;

    /**
     * Compact constructor with null-safety guards.
     */
    public UserSettingRecord {
        if (language == null) {
            language = Locale.FRENCH;
        }
    }

    /**
     * Static factory for the app's default instance, e.g. UserSettingRecord.defaultSetting().language().
     *
     * idUser is populated with a generated id (via IdUtil, idMedium format) rather than null:
     * persisting this instance directly (without calling withIdUser() first) used to fail
     * confusingly — either a NOT NULL constraint violation or a silently empty query.
     */
    public static UserSettingRecord defaultSetting() {
        return new UserSettingRecord(
                IdUtil.generate(Length.idMedium),
                Locale.FRENCH,
                true
        );
    }

    @Contract(pure = true)
    public UserSettingRecord withIdUser(String newIdUser) {
        return new UserSettingRecord(newIdUser, this.language, this.darkTheme );
    }

    @Contract(pure = true)
    public UserSettingRecord withLanguage(Locale newLanguage) {
        return new UserSettingRecord(this.idUser, newLanguage, this.darkTheme);
    }

    @Contract(pure = true)
    public UserSettingRecord withThemeMode(boolean newThemeMode) {
        return new UserSettingRecord(this.idUser, this.language, newThemeMode);
    }
}