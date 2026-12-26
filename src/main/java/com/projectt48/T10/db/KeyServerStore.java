package com.projectt48.T10.db;

import com.projectt48.T10.enums.CommonDir;
import com.projectt48.T10.functions.T10Instance;
import com.projectt48.T10.policy.SecretCipher;
import com.projectt48.T10.projectfiles.ProjectFiles;
import com.projectt48.T10.projectfiles.ProjectFilesException;
import com.projectt48.T10.records.KeyServerChoice;
import com.projectt48.T10.records.KeyServerSettings;

import java.util.Optional;

/**
 * How T10 reaches its key server, kept in the instance's folder beside the structure: an import
 * replaces the databases, never this. The secret is sealed by the local master key.
 */
public final class KeyServerStore {

    static final String NAME = "key-server";

    private KeyServerStore() {
        // utility class
    }

    private static ProjectFiles files() {
        return T10Instance.files().secrets();
    }

    /**
     * What is recorded, its secret in clear — empty when nothing is, or an operator removed it.
     *
     * @throws IllegalStateException if it is there and cannot be read
     */
    public static Optional<KeyServerSettings> read() {
        return choice().map(KeyServerChoice::settings)
                .map(settings -> settings.withSecret(SecretCipher.unseal(settings.secret())));
    }

    private static Optional<KeyServerChoice> choice() {
        try {
            return Optional.ofNullable(files().read(CommonDir.configurationT10, NAME, KeyServerChoice.class));
        } catch (ProjectFilesException e) {
            throw new IllegalStateException("[T10] Key server settings unreadable: " + e.getMessage(), e);
        }
    }

    /** What the application's code gives: recorded only if nothing ever was. */
    static boolean seed(KeyServerSettings settings) {
        if (choice().isPresent()) {
            return false;
        }
        write(settings);
        return true;
    }

    static void write(KeyServerSettings settings) {
        save(new KeyServerChoice(settings.withSecret(SecretCipher.seal(settings.secret()))));
    }

    /** Forgets the server — and remembers it was removed, so that the code does not bring it back. */
    static void remove() {
        save(new KeyServerChoice(null));
    }

    private static void save(KeyServerChoice choice) {
        try {
            files().write(CommonDir.configurationT10, NAME, choice);
        } catch (ProjectFilesException e) {
            throw new IllegalStateException("[T10] Key server settings not saved: " + e.getMessage(), e);
        }
    }
}
