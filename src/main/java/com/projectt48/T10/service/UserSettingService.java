package com.projectt48.T10.service;

import com.projectt48.T10.db.AccountDbManager;
import com.projectt48.T10.db.UserSettingDataBase;
import com.projectt48.T10.records.UserSettingRecord;
import jakarta.annotation.Nullable;

import java.util.Locale;
import java.util.Optional;

public class UserSettingService {

    private final UserSettingDataBase settingRepository;

    public UserSettingService(AccountDbManager dbManager) {
        this.settingRepository = new UserSettingDataBase(dbManager);
    }

    public @Nullable UserSettingRecord getUserSetting(String idUser) {
        if (idUser == null || idUser.isBlank()) return null;
        return settingRepository.findUserSettings(idUser);
    }

    /**
     * The theme this user chose, empty when they never chose one — in which case the realm's own
     * {@code AppConfig.withDarkTheme()} decides (see PreferenceByContext#isDarkTheme).
     */
    public Optional<Boolean> getThemePreference(String idUser) {
        if (idUser == null || idUser.isBlank()) {
            return Optional.empty();
        }
        return settingRepository.findThemePreference(idUser);
    }

    public void saveUserSetting(String idUser, String key, String value) {
        if (idUser != null && !idUser.isBlank() && key != null && !key.isBlank()) {
            settingRepository.saveOrUpdateSetting(idUser, key, value);
        }
    }

    public void updateUserSettings(String idUser, UserSettingRecord settings) {
        if (settings != null) {
            saveUserSetting(idUser, UserSettingRecord.KEY_THEME, String.valueOf(settings.darkTheme()));
            saveUserSetting(idUser, UserSettingRecord.KEY_LANGUAGE, settings.language() != null ? settings.language().toLanguageTag() : Locale.ENGLISH.toLanguageTag());
        }
    }

    /** Deletes idUser's settings. */
    public void deleteUserSetting(String idUser) {
        if (idUser == null || idUser.isBlank()) return;
        settingRepository.deleteByUser(idUser);
    }
}