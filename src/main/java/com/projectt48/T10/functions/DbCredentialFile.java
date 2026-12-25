package com.projectt48.T10.functions;

import com.projectt48.T10.enums.CommonDir;
import com.projectt48.T10.enums.Length;
import com.projectt48.T10.projectfiles.ProjectFiles;
import com.projectt48.T10.records.DbConfig;
import com.projectt48.T10.records.DbCredentials;
import jakarta.annotation.Nullable;

import java.io.UncheckedIOException;
import java.util.UUID;

/** The credentials of T10's own databases, and its master key: made once, then read back. */
public final class DbCredentialFile {

    private DbCredentialFile() {
        // utility class
    }

    /**
     * The credentials kept under this name, made at the first call.
     *
     * @param config the target to keep beside them, if any
     * @throws IllegalStateException if they are there and cannot be read, or cannot be written: others would lose
     * the encrypted database and the secrets that depend on them
     */
    public static DbCredentials ensure(CommonDir key, String dbName, @Nullable DbConfig config) {
        final String name = "credential-" + dbName;
        final ProjectFiles files = T10Instance.files();

        DbCredentials credentials;
        try {
            credentials = files.read(key, name, DbCredentials.class);
        } catch (UncheckedIOException | IllegalStateException e) {
            throw new IllegalStateException("[T10] Credentials file present but unreadable: " + e.getMessage()
                    + ". It is not regenerated: the encrypted database and the secrets that depend on it would be lost. "
                    + "Check that no other process is locking it, or restore it from a backup.", e);
        }
        if (credentials != null && (isBlank(credentials.filePasswordHex()) || isBlank(credentials.userPassword()))) {
            throw new IllegalStateException("[T10] Credentials file incomplete: " + files.path(key, name)
                    + ". It is not regenerated, for the same reason as an unreadable file — restore it.");
        }

        if (credentials == null) {
            credentials = new DbCredentials((UUID.randomUUID().toString() + UUID.randomUUID()).replace("-", ""),
                    RandomText.generate(Length.idLong));
            try {
                files.write(key, name, credentials);
            } catch (UncheckedIOException | IllegalStateException e) {
                throw new IllegalStateException("[T10] Unable to save the generated credentials: "
                        + files.path(key, name) + " — they are not used, since they could not be read back at the next "
                        + "startup.", e);
            }
        }
        if (config != null) {
            files.write(key, dbName, config);
        }
        return credentials;
    }

    private static boolean isBlank(String value) {
        return value == null || value.isBlank();
    }
}
