package com.projectt48.T10.mail;

import com.projectt48.T10.db.DbManager;
import com.projectt48.T10.enums.MailEncryption;
import com.projectt48.T10.internal.SecretState;
import com.projectt48.T10.functions.GlobalEncryptCipher;
import com.projectt48.T10.records.MailServerSettings;

import java.sql.ResultSet;
import java.sql.SQLException;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;

import static com.projectt48.T10.db.JdbcSupport.executeUpdate;
import static com.projectt48.T10.db.JdbcSupport.queryList;
import static com.projectt48.T10.db.JdbcSupport.querySingle;

/** The outgoing mail servers, the realms that carry them, and the texts changed on screen (V5__mail.sql). */
final class MailServerDataBase {

    private static final String SERVER_COLUMNS = "s.serverId, s.smtpHost, s.smtpPort, s.encryption, s.smtpUser, "
            + "s.smtpPassword, s.senderAddress, s.senderName";

    private final DbManager dbManager;
    // The vault: the key of each server's password
    private final DbManager vault;

    MailServerDataBase(DbManager dbManager, DbManager vault) {
        this.dbManager = dbManager;
        this.vault = vault;
    }

    /**
     * A server as stored.
     *
     * @param password whether its password reads: NONE for a server that asks for none
     */
    record Stored(String serverId, MailServerSettings settings, SecretState password) {
        boolean passwordReads() {
            return password == SecretState.PRESENT || password == SecretState.NONE;
        }
    }

    /** What a realm carries. */
    record Carried(String serverId, boolean addressRequired) {
    }

    private Stored mapServer(ResultSet rs) throws SQLException {
        GlobalEncryptCipher.Read password = GlobalEncryptCipher.read(vault, rs.getString("smtpPassword"));
        return new Stored(rs.getString("serverId"), new MailServerSettings(rs.getString("smtpHost"),
                rs.getInt("smtpPort"), MailEncryption.valueOf(rs.getString("encryption")), rs.getString("smtpUser"),
                password.value(), rs.getString("senderAddress"), rs.getString("senderName")), password.state());
    }

    Optional<Stored> server(String serverId) {
        return querySingle(dbManager, "SELECT " + SERVER_COLUMNS + " FROM confMailServer s WHERE s.serverId = ?",
                this::mapServer, serverId);
    }

    Optional<Stored> serverOf(String realmId) {
        return querySingle(dbManager, "SELECT " + SERVER_COLUMNS + " FROM confMailServer s JOIN confMailRealm r "
                + "ON r.serverId = s.serverId WHERE r.realmId = ?", this::mapServer, realmId);
    }

    List<Stored> servers() {
        return queryList(dbManager, "SELECT " + SERVER_COLUMNS + " FROM confMailServer s ORDER BY s.id", this::mapServer);
    }

    Optional<Carried> carriedBy(String realmId) {
        return querySingle(dbManager, "SELECT r.serverId, r.addressRequired FROM confMailRealm r "
                        + "JOIN confMailServer s ON s.serverId = r.serverId WHERE r.realmId = ?",
                rs -> new Carried(rs.getString("serverId"), rs.getBoolean("addressRequired")), realmId);
    }

    /** What every realm carries, by realm. */
    Map<String, Carried> carried() {
        Map<String, Carried> byRealm = new HashMap<>();
        queryList(dbManager, "SELECT realmId, serverId, addressRequired FROM confMailRealm",
                rs -> Map.entry(rs.getString("realmId"),
                        new Carried(rs.getString("serverId"), rs.getBoolean("addressRequired"))))
                .forEach(entry -> byRealm.put(entry.getKey(), entry.getValue()));
        return byRealm;
    }

    void add(String serverId, String fromRealmId, MailServerSettings settings) {
        executeUpdate(dbManager, "INSERT INTO confMailServer (serverId, realmId, smtpHost, smtpPort, encryption, "
                        + "smtpUser, smtpPassword, senderAddress, senderName) VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?)",
                "Error saving the mail server", serverId, fromRealmId, settings.host(), settings.port(),
                settings.encryption().name(), settings.username(), seal(settings.password()),
                settings.senderAddress(), settings.senderName());
    }

    /** Replaces a server, its password too — the caller gives back the one recorded to keep it. */
    void update(String serverId, MailServerSettings settings) {
        Optional<String> previous = sealedPassword(serverId);
        executeUpdate(dbManager, "UPDATE confMailServer SET smtpHost = ?, smtpPort = ?, encryption = ?, smtpUser = ?, "
                        + "smtpPassword = ?, senderAddress = ?, senderName = ? WHERE serverId = ?",
                "Error updating the mail server", settings.host(), settings.port(), settings.encryption().name(),
                settings.username(), seal(settings.password()), settings.senderAddress(), settings.senderName(), serverId);
        // The key of the password replaced goes last: never a row naming a key that is gone.
        previous.ifPresent(sealed -> GlobalEncryptCipher.deleteVaultEntry(vault, sealed));
    }

    void remove(String serverId) {
        Optional<String> previous = sealedPassword(serverId);
        executeUpdate(dbManager, "DELETE FROM confMailRealm WHERE serverId = ?",
                "Error freeing the realms of a mail server", serverId);
        executeUpdate(dbManager, "DELETE FROM confMailServer WHERE serverId = ?", "Error deleting the mail server",
                serverId);
        previous.ifPresent(sealed -> GlobalEncryptCipher.deleteVaultEntry(vault, sealed));
    }

    private Optional<String> sealedPassword(String serverId) {
        return querySingle(dbManager, "SELECT smtpPassword FROM confMailServer WHERE serverId = ?",
                rs -> rs.getString("smtpPassword"), serverId);
    }

    private String seal(String password) {
        return GlobalEncryptCipher.encrypt(vault, password, GlobalEncryptCipher.DEFAULT_LEVEL,
                GlobalEncryptCipher.DEFAULT_ALGO);
    }

    /** Has this realm carry that server, whatever it carried — its other setting kept. */
    void carry(String realmId, String serverId) {
        int updated = executeUpdate(dbManager, "UPDATE confMailRealm SET serverId = ? WHERE realmId = ?",
                "Error giving a mail server to the realm " + realmId, serverId, realmId);
        if (updated == 0) {
            executeUpdate(dbManager, "INSERT INTO confMailRealm (realmId, serverId, addressRequired) VALUES (?, ?, ?)",
                    "Error giving a mail server to the realm " + realmId, realmId, serverId, false);
        }
    }

    void release(String realmId) {
        executeUpdate(dbManager, "DELETE FROM confMailRealm WHERE realmId = ?",
                "Error taking the mail server from the realm " + realmId, realmId);
    }

    boolean requireAddress(String realmId, boolean required) {
        return executeUpdate(dbManager, "UPDATE confMailRealm SET addressRequired = ? WHERE realmId = ?",
                "Error saving the address rule of the realm " + realmId, required, realmId) > 0;
    }

    /** The texts changed on screen for this realm and language, by key. */
    Map<String, String> texts(String realmId, String language) {
        Map<String, String> texts = new HashMap<>();
        queryList(dbManager, "SELECT textKey, textValue FROM confMailText WHERE realmId = ? AND language = ?",
                rs -> Map.entry(rs.getString("textKey"), rs.getString("textValue")), realmId, language)
                .forEach(entry -> texts.put(entry.getKey(), entry.getValue()));
        return texts;
    }

    void saveText(String realmId, String language, String key, String value) {
        int updated = executeUpdate(dbManager,
                "UPDATE confMailText SET textValue = ? WHERE realmId = ? AND language = ? AND textKey = ?",
                "Error saving a mail text", value, realmId, language, key);
        if (updated == 0) {
            executeUpdate(dbManager,
                    "INSERT INTO confMailText (realmId, language, textKey, textValue) VALUES (?, ?, ?, ?)",
                    "Error saving a mail text", realmId, language, key, value);
        }
    }

    void removeText(String realmId, String language, String key) {
        executeUpdate(dbManager, "DELETE FROM confMailText WHERE realmId = ? AND language = ? AND textKey = ?",
                "Error restoring a mail text", realmId, language, key);
    }
}
