package com.projectt48.T10.db;

import com.projectt48.T10.enums.CommonDir;
import com.projectt48.T10.projectfiles.ProjectFilesException;
import com.projectt48.T10.projectfiles.StoredFile;
import com.projectt48.logFacility.LogAPI;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;

import static com.projectt48.T10.functions.T10Instance.getPath;

/**
 * Whether T10 repairs the rows naming a secret the vault lost (LostSecrets): off until the
 * developer says otherwise. The application's code gives it once (RealmRegister#repairLostSecrets),
 * then the choice recorded prevails and only the DevCenter changes it.
 *
 * <p>Kept in T10's data folder, beside the structure: an import replaces the databases, never this
 * choice.
 */
public final class LostSecretRepair {

    private static final String FILE = "lost-secret-repair.txt";
    private static final String ON = "on";
    private static final String OFF = "off";

    private LostSecretRepair() {
        // utility class
    }

    /** Where the choice is kept — package-private for the tests that clear it. */
    static Path file() {
        return Path.of(getPath(CommonDir.dbConf, null)).resolve(FILE);
    }

    /** Whether the repair is on — off when nothing was chosen, or the file does not read. */
    public static synchronized boolean enabled() {
        Path file = file();
        if (!Files.isRegularFile(file)) {
            return false;
        }
        try {
            return ON.equals(Files.readString(file, StandardCharsets.UTF_8).strip());
        } catch (IOException e) {
            LogAPI.warnFor("T10", "LostSecretRepair", "[T10] Lost secret repair setting unreadable in " + file + " ("
                    + e.getMessage() + "): repair off.");
            return false;
        }
    }

    /** Whether a choice was recorded — the application's code no longer gives one then. */
    public static synchronized boolean chosen() {
        return Files.isRegularFile(file());
    }

    /**
     * What the application's code gives: recorded only if nothing was yet.
     *
     * @return whether it was recorded
     */
    public static synchronized boolean seed(boolean enabled) {
        if (chosen()) {
            return false;
        }
        set(enabled);
        return true;
    }

    /**
     * Turns the repair on or off — from the next pass on.
     *
     * @throws IllegalStateException if it cannot be written
     */
    public static synchronized void set(boolean enabled) {
        try {
            StoredFile.at(file()).write(enabled ? ON : OFF);
        } catch (ProjectFilesException e) {
            throw new IllegalStateException("[T10] Lost secret repair setting not saved: " + e.getMessage(), e);
        }
        LogAPI.infoFor("T10", "LostSecretRepair", "[T10] Lost secret repair " + (enabled ? "on" : "off") + ".");
    }
}
