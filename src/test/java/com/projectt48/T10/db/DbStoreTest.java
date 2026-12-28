package com.projectt48.T10.db;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;

/** What files, schemas and histories already in place are named by: never to change. */
class DbStoreTest {

    @Test
    @DisplayName("Each database keeps the names its files, its history and its migrations have")
    void namesOnDisk() {
        assertEquals(List.of("accounts", "vault", "configuration"),
                T10Databases.STORES.stream().map(DbStore::id).toList());
        assertEquals("t10_history_accounts", DbStore.ACCOUNTS.historyTable());
        assertEquals("classpath:db/migration/T10/vault", DbStore.VAULT.migrations());
        assertEquals("configuration", String.valueOf(DbStore.CONFIGURATION));
        assertEquals("confUser", DbStore.ACCOUNTS.markerTable());
        assertEquals("confEncryptKeyVault", DbStore.VAULT.markerTable());
        assertEquals("confCaptchaConfig", DbStore.CONFIGURATION.markerTable());
    }
}
