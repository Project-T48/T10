package com.projectt48.T10.records;

import com.projectt48.T10.enums.DatabaseType;
import com.projectt48.modelUnify.api.ModelUnify;
import com.projectt48.modelUnify.enums.ExportFormat;
import com.projectt48.modelUnify.models.ParameterExport;
import com.projectt48.modelUnify.models.ParameterImport;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Connection parameters on the database description: what a target stored before they existed reads
 * back as, what the withers must not lose, and the one kind of key refused outright.
 */
class AccountDbConfigTest {

    private static final AccountDbConfig POSTGRES = AccountDbConfig.update(DatabaseType.POSTGRESQL_REMOTE,
            "db.interne", 5432, "t10", "secret", 2, 10, 30_000L);

    /** Same serialization as the admin-saved target on disk (utilSave, via DbTargetConfigStore). */
    private static String toXml(AccountDbConfig config) {
        return ModelUnify.exportModel(ParameterExport.builder(config)
                .format(ExportFormat.XML)
                .includeXmlDeclaration(true)
                .build());
    }

    private static AccountDbConfig fromXml(String xml) {
        return (AccountDbConfig) ModelUnify.importData(ParameterImport.builder(xml, AccountDbConfig.class).build());
    }

    @Test
    @DisplayName("A target stored before parameters existed reads back with none, not null")
    void storedTargetWithoutParametersReadsBackEmpty() {
        // A file written by an earlier T10 has no parameters element, and a null map would only fail
        // later, at the first connection.
        // modelUnify writes each component as <entry key="…">; POSTGRES has no parameters, so the
        // element is the self-closing form.
        String withoutParameters = toXml(POSTGRES).replaceAll("\\s*<entry key=\"parameters\"\\s*/>", "");
        assertFalse(withoutParameters.contains("parameters"),
                "Le fichier simulé porte encore des paramètres : " + withoutParameters);

        AccountDbConfig read = fromXml(withoutParameters);

        assertEquals(Map.of(), read.parameters());
        assertEquals("db.interne", read.host(), "Le reste de la cible doit être relu normalement");
    }

    @Test
    @DisplayName("Parameters survive being stored and read back")
    void parametersSurviveTheStore() {
        AccountDbConfig withTls = POSTGRES.withParameter("sslmode", "verify-full").withParameter("connectTimeout", "10");

        assertEquals(withTls.parameters(), fromXml(toXml(withTls)).parameters());
    }

    @Test
    @DisplayName("Every wither keeps the parameters it is not about")
    void withersKeepParameters() {
        // A wither rebuilding the record without them would drop the TLS requirement silently —
        // and withPassword is what startup applies to every stored target (decryptDbConfigPassword).
        AccountDbConfig withTls = POSTGRES.withParameter("sslmode", "verify-full");
        Map<String, String> expected = Map.of("sslmode", "verify-full");

        assertEquals(expected, withTls.withPassword("autre").parameters());
        assertEquals(expected, withTls.withPool(1, 5, 10_000L).parameters());
        assertEquals(expected, withTls.withH2Path("/tmp").parameters());
    }

    @Test
    @DisplayName("A parameter carrying a password is refused, whatever its case")
    void passwordParametersAreRefused() {
        for (String key : new String[]{"password", "sslpassword", "SSLPassword"}) {
            IllegalArgumentException refused = assertThrows(IllegalArgumentException.class,
                    () -> POSTGRES.withParameter(key, "x"), key);
            assertTrue(refused.getMessage().contains(key), refused.getMessage());
        }
    }

    @Test
    @DisplayName("No parameters means an empty map that cannot be changed behind the record's back")
    void absentParametersAreEmptyAndSealed() {
        assertEquals(Map.of(), POSTGRES.parameters());
        assertEquals(Map.of(), POSTGRES.withParameters(null).parameters());
        assertThrows(UnsupportedOperationException.class,
                () -> POSTGRES.withParameter("sslmode", "verify-full").parameters().put("sslmode", "disable"));
    }

    @Test
    @DisplayName("Printing a configuration never shows its password")
    void toStringMasksThePassword() {
        // A record prints every component: a configuration reaching a log line took the password with it.
        String printed = POSTGRES.toString();

        assertFalse(printed.contains("secret"), printed);
        assertTrue(printed.contains("db.interne"), "Le reste de la configuration reste lisible : " + printed);
    }
}
