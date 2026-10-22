package com.projectt48.T10.service;

import com.projectt48.T10.db.ConfigHistoryDataBase;
import com.projectt48.T10.db.DbManager;
import com.projectt48.T10.enums.ConfigOrigin;
import com.projectt48.T10.functions.T10Instance;
import com.projectt48.T10.records.ConfigChange;
import com.projectt48.T10.records.ConfigHistoryEntry;
import jakarta.annotation.Nullable;

import java.util.List;

/**
 * The configuration history, kept in the configuration database: every change of a realm's
 * configuration — or of the installation's — whatever made it, in this instance (T10Instance).
 */
public class ConfigHistoryService {

    private final ConfigHistoryDataBase repository;

    public ConfigHistoryService(DbManager configuration) {
        this.repository = new ConfigHistoryDataBase(configuration);
    }

    /** The realm class's values applied — configId null for the values of a first start. */
    public void recordCode(String realmId, @Nullable String configId, @Nullable String application,
                           List<ConfigChange> changes) {
        repository.insert(new ConfigHistoryEntry(realmId, T10Instance.id(), ConfigOrigin.CODE, configId, null,
                application, System.currentTimeMillis(), changes));
    }

    /** An administrator's change, from a screen or the API; nothing when nothing changed. */
    public void recordAdmin(String realmId, String actor, List<ConfigChange> changes) {
        if (changes.isEmpty()) {
            return;
        }
        repository.insert(new ConfigHistoryEntry(realmId, T10Instance.id(), ConfigOrigin.ADMIN, null, actor,
                null, System.currentTimeMillis(), changes));
    }

    /** Whether this realm has a history in this instance — none before its first start. */
    public boolean hasHistory(String realmId) {
        return repository.hasAny(realmId, T10Instance.id());
    }

    /** Whether this configId was already applied to this realm in this instance. */
    public boolean wasApplied(String realmId, String configId) {
        return repository.wasApplied(realmId, T10Instance.id(), configId);
    }

    /** Every realm's history in this instance, and the installation's, newest first. */
    public List<ConfigHistoryEntry> historyAll() {
        return repository.listAll(T10Instance.id());
    }

    /** This realm's history in this instance, newest first. */
    public List<ConfigHistoryEntry> history(String realmId) {
        return repository.list(realmId, T10Instance.id());
    }
}
