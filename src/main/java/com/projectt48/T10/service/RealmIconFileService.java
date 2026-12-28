package com.projectt48.T10.service;

import com.projectt48.T10.db.DbManager;
import com.projectt48.T10.internal.RealmIconFile;

import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.concurrent.ConcurrentHashMap;

import static com.projectt48.T10.db.JdbcSupport.executeUpdate;
import static com.projectt48.T10.db.JdbcSupport.querySingle;

/**
 * The image an administrator sent for a realm, kept in the configuration database: it goes wherever
 * that database goes. A table of its own rather than a realm setting: an image does not fit there.
 */
public class RealmIconFileService {

    private final DbManager configuration;
    private final Map<String, Optional<RealmIconFile>> cache = new ConcurrentHashMap<>();

    public RealmIconFileService(DbManager configuration) {
        this.configuration = Objects.requireNonNull(configuration, "configuration");
    }

    public void save(String realmId, RealmIconFile file) {
        String error = "Error saving the icon of the realm " + realmId;
        int updated = executeUpdate(configuration,
                "UPDATE confRealmIcon SET contentType = ?, base64Content = ?, digest = ? WHERE realmId = ?", error,
                file.contentType(), file.base64(), file.digest(), realmId);
        if (updated == 0) {
            executeUpdate(configuration,
                    "INSERT INTO confRealmIcon (realmId, contentType, base64Content, digest) VALUES (?, ?, ?, ?)",
                    error, realmId, file.contentType(), file.base64(), file.digest());
        }
        cache.put(realmId, Optional.of(file));
    }

    public Optional<RealmIconFile> load(String realmId) {
        return cache.computeIfAbsent(realmId, id -> querySingle(configuration,
                "SELECT contentType, base64Content, digest FROM confRealmIcon WHERE realmId = ?",
                rs -> new RealmIconFile(rs.getString("contentType"), rs.getString("base64Content"),
                        rs.getString("digest")), id));
    }

    public void remove(String realmId) {
        executeUpdate(configuration, "DELETE FROM confRealmIcon WHERE realmId = ?",
                "Error deleting the icon of the realm " + realmId, realmId);
        cache.remove(realmId);
    }

    /** Forgets what was read: the configuration database was replaced (PendingRestore). */
    public void forgetCache() {
        cache.clear();
    }
}
