package com.projectt48.T10.functions;

import com.projectt48.logFacility.LogAPI;

import java.io.IOException;
import java.io.InputStream;
import java.util.Properties;

/**
 * The build's own identity, read from {@code app.properties} — which Maven fills in at package
 * time via resource filtering ({@code app.version=${project.version}}), so it always matches the
 * jar it is inside rather than a constant somebody has to remember to bump.
 * <p>
 * This exists so an operator can answer one question: <i>which T10 is actually running here?</i>
 * Without it, a published advisory ("0.0.38 mishandles X") is unanswerable on a live installation
 * — you cannot decide whether you are affected, and therefore cannot decide whether to engage
 * {@link com.projectt48.T10.security.KillSwitch}. The version is logged at startup, shown on the
 * admin dashboard, and readable via T10Version#version().
 */
public final class T10Version {

    private static final String UNKNOWN = "inconnue";

    private static final Properties BUILD_PROPERTIES = load();

    private T10Version() {
        // utility class
    }

    private static Properties load() {
        Properties properties = new Properties();
        try (InputStream in = T10Version.class.getClassLoader().getResourceAsStream("app.properties")) {
            if (in != null) {
                properties.load(in);
            }
        } catch (IOException e) {
            // Not fatal: an unknown version degrades diagnostics, it does not break authentication.
            LogAPI.warn("T10Version", "[T10] Version du build illisible : " + e.getMessage());
        }
        return properties;
    }

    /** Maven version of this build, e.g. {@code 0.0.40}; "inconnue" if the resource is missing. */
    public static String version() {
        return read("app.version");
    }

    /** Maven artifact name of this build. */
    public static String name() {
        return read("app.name");
    }

    private static String read(String key) {
        String value = BUILD_PROPERTIES.getProperty(key);
        // An unfiltered resource still carries the literal "${project.version}" — reporting that
        // as the version would be worse than admitting it is unknown.
        if (value == null || value.isBlank() || value.startsWith("${")) {
            return UNKNOWN;
        }
        return value;
    }
}
