package com.projectt48.T10.db;

import java.util.List;

/**
 * T10's three databases: the id each is named by, the Flyway migrations that build it, and the tables they
 * create.
 */
public enum DbStore {

    /** Who exists, and where. */
    ACCOUNTS("accounts", List.of(
            "confUser",
            "confUserRealm",
            "confUserSetting",
            "confUserRole",
            "userKey",
            "userWebAuthnCredential",
            "userDeviceToken",
            "userBlock",
            "userApiToken",
            "userSessionRenewal",
            "confAccountBlobVerif",
            "confUserRegistrationStep",
            "userPendingOrder",
            "userOidcLink",
            "confInstallation")),
    /** What proves it: hashes and encryption keys, named by opaque ids only. */
    VAULT("vault", List.of(
            "confEncryptKeyVault",
            "confHashValueVault",
            "confHashParameterVault",
            "confVaultKey",
            "confInstallation")),
    /** How the installation behaves. */
    CONFIGURATION("configuration", List.of(
            "confCaptchaConfig",
            "confOidcProvider",
            "confRealmSetting",
            "confRealmIcon",
            "confConfigHistory",
            "confMailServer",
            "confMailRealm",
            "confMailText",
            "confInstallation"));

    private final String id;
    private final List<String> tables;

    DbStore(String id, List<String> tables) {
        this.id = id;
        this.tables = tables;
    }

    /** What its files, its schema, its history and its pool are named by: never {@link #name()}. */
    public String id() {
        return id;
    }

    /** The Flyway location of its migrations. */
    public String migrations() {
        return "classpath:db/migration/T10/" + id;
    }

    /** Its tables, those a row of another one may point at first. */
    public List<String> tables() {
        return tables;
    }

    /** The table Flyway keeps this database's history in. */
    public String historyTable() {
        return "t10_history_" + id;
    }

    /**
     * A table its migrations create: found without the history, it belongs to data this database
     * must not be opened over.
     */
    public String markerTable() {
        return tables.getFirst();
    }

    @Override
    public String toString() {
        return id;
    }
}
