package com.projectt48.T10.functions;

import com.projectt48.logFacility.LogAPI;

import java.io.IOException;
import java.io.InputStream;
import java.util.Properties;

/**
 * The build's own identity, read from {@code com/projectt48/T10/build.properties} — which Maven
 * fills in at package time via resource filtering ({@code app.version=${project.version}}), so it always matches the jar it
 * is inside rather than a constant somebody has to remember to bump.
 */
public final class T10Version {

    private static final String UNKNOWN = "unknown";

    private static final Properties BUILD_PROPERTIES = load();

    private T10Version() {
        // utility class
    }

    private static Properties load() {
        Properties properties = new Properties();
        try (InputStream in = T10Version.class.getResourceAsStream("/com/projectt48/T10/build.properties")) {
            if (in != null) {
                properties.load(in);
            }
        } catch (IOException e) {
            // Not fatal: an unknown version degrades diagnostics, it does not break authentication.
            LogAPI.warnFor("T10", "T10Version", "[T10] Build version unreadable: " + e.getMessage());
        }
        return properties;
    }

    public static String version() {
        return read("app.version");
    }

    /** Maven artifact name of this build. */
    public static String name() {
        return read("app.name");
    }

    private static String read(String key) {
        String value = BUILD_PROPERTIES.getProperty(key);
        // An unfiltered resource still carries the literal "${project.version}"
        if (value == null || value.isBlank() || value.startsWith("${")) {
            return UNKNOWN;
        }
        return value;
    }
}
