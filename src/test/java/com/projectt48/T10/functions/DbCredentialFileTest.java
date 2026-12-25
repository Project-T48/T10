package com.projectt48.T10.functions;

import com.projectt48.T10.enums.CommonDir;
import com.projectt48.T10.records.DbCredentials;
import com.projectt48.T10.testing.T10TestInstance;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

@Tag("platform")
class DbCredentialFileTest {

    private String name;

    @BeforeEach
    void setUp() {
        // Files persist in target/ between runs, so each test works on its own file.
        name = "test-" + UUID.randomUUID();
    }

    @Test
    @DisplayName("Database credentials are generated once, then read back unchanged")
    void credentialsAreGeneratedOnce() {
        DbCredentials first = DbCredentialFile.ensure(CommonDir.configurationT10, name, null);
        DbCredentials second = DbCredentialFile.ensure(CommonDir.configurationT10, name, null);

        assertEquals(first, second, "A database's credentials must never change from one startup to the next");
    }

    @Test
    @DisplayName("Credentials that are there but cannot be read are never generated over")
    void unreadableCredentialsAreNotGeneratedOver() throws IOException {
        for (String extension : new String[]{".xml", ".json"}) {
            String damaged = "this is not a credentials file";
            String one = name + extension.substring(1);
            Path file = Path.of(T10Instance.getPath(CommonDir.configurationT10, "credential-" + one + extension));
            Files.createDirectories(file.getParent());
            Files.writeString(file, damaged, StandardCharsets.UTF_8);

            assertThrows(IllegalStateException.class,
                    () -> DbCredentialFile.ensure(CommonDir.configurationT10, one, null));
            assertEquals(damaged, Files.readString(file, StandardCharsets.UTF_8),
                    "The existing file must not be replaced");
        }
    }
}
