package com.projectt48.T10.db;

import com.google.gson.Gson;
import com.google.gson.JsonParseException;
import com.projectt48.logFacility.LogAPI;

import java.util.Objects;
import java.util.Optional;

import static com.projectt48.T10.db.JdbcSupport.executeUpdate;
import static com.projectt48.T10.db.JdbcSupport.querySingle;

/**
 * A realm's settings changed from the admin panel, over what its code declares (confRealmSetting):
 * one value per setting name, stored as JSON — any setting, without a table of its own. A field the
 * stored value lacks reads as never set, so a setting gaining a field leaves older values valid.
 */
public class RealmSettingDataBase {

    private static final Gson GSON = new Gson();

    private final DbManager dbManager;

    public RealmSettingDataBase(DbManager dbManager) {
        this.dbManager = Objects.requireNonNull(dbManager, "dbManager");
    }

    /** Writes this setting of this realm, replacing what was there. */
    public void save(String realmId, String settingName, Object value) {
        String json = GSON.toJson(Objects.requireNonNull(value, "value"));
        int updated = executeUpdate(dbManager,
                "UPDATE confRealmSetting SET settingJson = ? WHERE realmId = ? AND settingName = ?",
                "Erreur lors de l'enregistrement du réglage " + settingName + " du realm " + realmId,
                json, realmId, settingName);
        if (updated == 0) {
            executeUpdate(dbManager,
                    "INSERT INTO confRealmSetting (realmId, settingName, settingJson) VALUES (?, ?, ?)",
                    "Erreur lors de l'enregistrement du réglage " + settingName + " du realm " + realmId,
                    realmId, settingName, json);
        }
    }

    /**
     * This setting of this realm, or empty when never set — or when what is stored no longer reads
     * as the setting, which is then said and left to the code.
     */
    public <T> Optional<T> load(String realmId, String settingName, Class<T> type) {
        Optional<String> json = querySingle(dbManager,
                "SELECT settingJson FROM confRealmSetting WHERE realmId = ? AND settingName = ?",
                rs -> rs.getString("settingJson"), realmId, settingName);
        if (json.isEmpty()) {
            return Optional.empty();
        }
        try {
            return Optional.ofNullable(GSON.fromJson(json.get(), type));
        } catch (JsonParseException | IllegalArgumentException unreadable) {
            LogAPI.warn("RealmSettingDataBase", "[T10] Réglage " + settingName + " du realm " + realmId
                    + " illisible, ignoré : le code du realm décide. " + unreadable.getMessage());
            return Optional.empty();
        }
    }

    /** Forgets this setting of this realm: its code decides again. */
    public void remove(String realmId, String settingName) {
        executeUpdate(dbManager, "DELETE FROM confRealmSetting WHERE realmId = ? AND settingName = ?",
                "Erreur lors de la suppression du réglage " + settingName + " du realm " + realmId,
                realmId, settingName);
    }
}
