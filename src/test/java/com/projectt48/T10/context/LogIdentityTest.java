package com.projectt48.T10.context;

import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.regex.Pattern;
import java.util.stream.Stream;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;

/**
 * T10 shares its process with the application that hosts it. LogAPI.setIdApp is one setting for the whole
 * process: called by T10, it sent the host's logs to T10's folder. The forms without an identifier depend on
 * that setting. T10 therefore only uses the "For" forms, which name it on each line.
 */
class LogIdentityTest {

    private static final Pattern SHARED_IDENTITY =
            Pattern.compile("LogAPI\\s*(\\.|::)\\s*(setIdApp|info|warn|error|config)\\b(?!For)");

    @Test
    void everyLineNamesT10() throws IOException {
        try (Stream<Path> files = Files.walk(Path.of("src/main/java"))) {
            List<Path> sources = files.filter(file -> file.toString().endsWith(".java")).toList();
            assertFalse(sources.isEmpty());

            List<String> found = sources.stream().flatMap(LogIdentityTest::sharedIdentityUses).toList();

            assertEquals(List.of(), found);
        }
    }

    private static Stream<String> sharedIdentityUses(Path file) {
        try {
            // Comments may name the forbidden call: they explain why it is forbidden.
            String code = Files.readString(file).replaceAll("(?m)^\\s*(//|\\*|/\\*).*$", "");
            return SHARED_IDENTITY.matcher(code).results().map(use -> file + ": " + use.group());
        } catch (IOException e) {
            throw new java.io.UncheckedIOException(e);
        }
    }
}
