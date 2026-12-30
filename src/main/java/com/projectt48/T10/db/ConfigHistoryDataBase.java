package com.projectt48.T10.db;

import com.google.gson.Gson;
import com.google.gson.JsonParseException;
import com.google.gson.reflect.TypeToken;
import com.projectt48.T10.enums.ConfigOrigin;
import com.projectt48.T10.records.ConfigChange;
import com.projectt48.T10.records.ConfigHistoryEntry;
import com.projectt48.logFacility.LogAPI;

import java.lang.reflect.Type;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.util.List;
import java.util.Objects;

import static com.projectt48.T10.db.JdbcSupport.executeUpdate;
import static com.projectt48.T10.db.JdbcSupport.queryList;
import static com.projectt48.T10.db.JdbcSupport.querySingle;

/** The configuration history (confConfigHistory): one row per change, never updated. */
public class ConfigHistoryDataBase {

    private static final Gson GSON = new Gson();
    private static final Type CHANGES = new TypeToken<List<ConfigChange>>() { }.getType();
    private static final String COLUMNS = "SELECT realmId, instance, origin, configId, actor, application, changedAt, changes"
            + " FROM confConfigHistory";

    private final DbManager dbManager;

    public ConfigHistoryDataBase(DbManager dbManager) {
        this.dbManager = Objects.requireNonNull(dbManager, "dbManager");
    }

    public void insert(ConfigHistoryEntry entry) {
        executeUpdate(dbManager,
                "INSERT INTO confConfigHistory (realmId, instance, origin, configId, actor, application, changedAt, changes)"
                        + " VALUES (?, ?, ?, ?, ?, ?, ?, ?)",
                "Error recording a change of configuration of " + entry.realmId(),
                entry.realmId(), entry.instance(), entry.origin().name(), entry.configId(), entry.actor(),
                entry.application(), entry.changedAt(), GSON.toJson(entry.changes(), CHANGES));
    }

    /** Whether this realm has any history in this instance — none before its first start. */
    public boolean hasAny(String realmId, String instance) {
        return querySingle(dbManager, "SELECT COUNT(*) AS count FROM confConfigHistory WHERE realmId = ? AND instance = ?",
                rs -> rs.getInt("count") > 0, realmId, instance).orElse(false);
    }

    /** Whether this configId was already applied to this realm in this instance. */
    public boolean wasApplied(String realmId, String instance, String configId) {
        return querySingle(dbManager, "SELECT COUNT(*) AS count FROM confConfigHistory"
                        + " WHERE realmId = ? AND instance = ? AND origin = ? AND configId = ?",
                rs -> rs.getInt("count") > 0, realmId, instance, ConfigOrigin.CODE.name(), configId).orElse(false);
    }

    /** This realm's history in this instance, newest first. */
    public List<ConfigHistoryEntry> list(String realmId, String instance) {
        return queryList(dbManager, COLUMNS + " WHERE realmId = ? AND instance = ? ORDER BY changedAt DESC, id DESC",
                ConfigHistoryDataBase::entry, realmId, instance);
    }

    /** Every realm's history in this instance, and the installation's, newest first. */
    public List<ConfigHistoryEntry> listAll(String instance) {
        return queryList(dbManager, COLUMNS + " WHERE instance = ? ORDER BY changedAt DESC, id DESC", ConfigHistoryDataBase::entry,
                instance);
    }

    private static ConfigHistoryEntry entry(ResultSet rs) throws SQLException {
        return new ConfigHistoryEntry(rs.getString("realmId"), rs.getString("instance"),
                ConfigOrigin.valueOf(rs.getString("origin")), rs.getString("configId"), rs.getString("actor"),
                rs.getString("application"), rs.getLong("changedAt"), changes(rs.getString("changes")));
    }

    private static List<ConfigChange> changes(String json) {
        try {
            List<ConfigChange> read = GSON.fromJson(json, CHANGES);
            return read == null ? List.of() : read;
        } catch (JsonParseException unreadable) {
            LogAPI.warnFor("T10", "ConfigHistoryDataBase", "[T10] A row of the configuration history is unreadable: "
                    + unreadable.getMessage());
            return List.of();
        }
    }
}
