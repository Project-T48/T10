package com.projectt48.T10.functions;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Tag;

import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Properties;
import java.util.Set;
import java.util.TreeSet;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.stream.Stream;

import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.junit.jupiter.api.Assertions.fail;

/**
 * Automates the translation-drift check: adding a UI string means touching five .properties files,
 * and missing one only shows up at runtime as a "[account: someKey]" placeholder in whichever
 * locale was forgotten.
 */
@Tag("platform")
class TranslationConsistencyTest {

    private static final String BASE = "account.properties";
    private static final List<String> LOCALES = List.of(
            "account_en.properties",
            "account_fr.properties",
            "account_de.properties",
            "account_it.properties");

    /** Prefs.translate(realmId, file, "someKey", session) — the 3rd argument. */
    private static final Pattern TRANSLATE_CALL = Pattern.compile(
            "translate\\s*\\([^,]+,[^,]+,\\s*\"([A-Za-z0-9_]+)\"");

    private static Properties load(String fileName) throws IOException {
        Properties properties = new Properties();
        try (InputStream in = TranslationConsistencyTest.class.getClassLoader().getResourceAsStream(fileName)) {
            if (in == null) {
                fail("Translation file not found on the classpath: " + fileName);
            }
            // Properties.load(Reader) so the accented French/German/Italian values read correctly.
            properties.load(new java.io.InputStreamReader(in, StandardCharsets.UTF_8));
        }
        return properties;
    }

    @Test
    @DisplayName("Every locale file declares exactly the same keys")
    void everyLocaleHasTheSameKeys() throws IOException {
        Set<String> reference = new TreeSet<>(load(BASE).stringPropertyNames());
        assertTrue(reference.size() > 100, "The reference file should be substantial");

        List<String> problems = new ArrayList<>();
        for (String locale : LOCALES) {
            Set<String> keys = new TreeSet<>(load(locale).stringPropertyNames());

            Set<String> missing = new TreeSet<>(reference);
            missing.removeAll(keys);
            Set<String> extra = new TreeSet<>(keys);
            extra.removeAll(reference);

            if (!missing.isEmpty()) {
                problems.add(locale + ": " + missing.size() + " key(s) missing → " + missing);
            }
            if (!extra.isEmpty()) {
                problems.add(locale + ": " + extra.size() + " extra key(s) → " + extra);
            }
        }

        if (!problems.isEmpty()) {
            fail("Drift between the translation files:\n  " + String.join("\n  ", problems));
        }
    }

    @Test
    @DisplayName("No locale leaves a key with an empty value")
    void noLocaleHasEmptyValues() throws IOException {
        List<String> problems = new ArrayList<>();
        for (String fileName : Stream.concat(Stream.of(BASE), LOCALES.stream()).toList()) {
            Properties properties = load(fileName);
            for (String key : new TreeSet<>(properties.stringPropertyNames())) {
                if (properties.getProperty(key).isBlank()) {
                    problems.add(fileName + " → " + key);
                }
            }
        }

        if (!problems.isEmpty()) {
            // An empty value renders as a blank label
            fail("Key(s) without a value:\n  " + String.join("\n  ", problems));
        }
    }

    @Test
    @DisplayName("Every key referenced in Java exists in the translation files")
    void noOrphanKeysReferencedFromJava() throws IOException {
        Path sourceRoot = Path.of("src", "main", "java");
        assertTrue(Files.isDirectory(sourceRoot), "The sources must be readable from the module's directory");

        Set<String> declared = load(BASE).stringPropertyNames();
        Set<String> orphans = new LinkedHashSet<>();

        try (Stream<Path> files = Files.walk(sourceRoot)) {
            for (Path file : files.filter(p -> p.toString().endsWith(".java")).toList()) {
                Matcher matcher = TRANSLATE_CALL.matcher(Files.readString(file, StandardCharsets.UTF_8));
                while (matcher.find()) {
                    String key = matcher.group(1);
                    if (!declared.contains(key)) {
                        orphans.add(key + "  (" + file.getFileName() + ")");
                    }
                }
            }
        }

        if (!orphans.isEmpty()) {
            fail("Orphan key(s) — referenced in Java, absent from the .properties:\n  "
                    + String.join("\n  ", orphans));
        }
    }
}
