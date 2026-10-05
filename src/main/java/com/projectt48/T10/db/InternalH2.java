package com.projectt48.T10.db;

import com.projectt48.T10.enums.DatabaseType;
import com.projectt48.T10.records.DbConfig;
import com.projectt48.logFacility.LogAPI;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.sql.Connection;
import java.sql.SQLException;
import java.sql.Statement;
import java.util.List;
import java.util.function.Function;

import static com.projectt48.T10.enums.CommonDir.dbConf;
import static com.projectt48.T10.functions.I18n.getPath;

/**
 * T10's own H2 file of a database that has moved elsewhere: the target is saved as PostgreSQL or an
 * H2 server, the restart opens that one, and the local file stays on disk with the data it held. T10
 * never deletes it by itself — it is the only copy of what was there — and lets an administrator
 * export it or remove it (the transfer screen).
 */
public final class InternalH2 {

    /** What H2 leaves for one database: its file, its server's trace, its lock. */
    private static final List<String> SUFFIXES = List.of(".mv.db", ".trace.db", ".lock.db");

    private InternalH2() {
        // utility class
    }

    private static Path fileOf(DbStore store, String suffix) {
        return Path.of(getPath(dbConf, null)).resolve(store.name() + suffix);
    }

    /** Whether T10's local H2 file of this database is on disk. */
    public static boolean exists(DbStore store) {
        return Files.isRegularFile(fileOf(store, SUFFIXES.get(0)));
    }

    /**
     * Whether this database runs elsewhere than on T10's local file (a server, PostgreSQL, a
     * DataSource the application supplies) while that file is still on disk.
     */
    public static boolean isLeftOver(DbManager active) {
        boolean local = active.describedConfig().map(config -> config.type() == DatabaseType.H2_LOCAL).orElse(false);
        return !local && exists(active.store());
    }

    /** The size of the file, in bytes — 0 when it is gone. */
    public static long size(DbStore store) {
        try {
            return Files.size(fileOf(store, SUFFIXES.get(0)));
        } catch (IOException e) {
            return 0;
        }
    }

    /**
     * Reads the local file through a database of its own, closed again whatever happens: the export
     * of what the file holds (DatabaseTransferService#exportPostgresData) is the archive.
     *
     * @throws IllegalStateException if the file cannot be opened — another process holds it, or it
     * comes from a newer T10
     */
    public static <T> T read(DbStore store, Function<DatabaseTransferService, T> reader) {
        if (!exists(store)) {
            throw new IllegalStateException("[T10] No local H2 file for database '" + store.name() + "'.");
        }
        DbManager local = new DbManager(store, DbConfig.h2Local());
        try {
            return reader.apply(new DatabaseTransferService(local));
        } finally {
            release(local);
        }
    }

    /**
     * Deletes the file and what H2 keeps beside it.
     *
     * @throws IllegalStateException if a file cannot be deleted — another process holds it
     */
    public static void remove(DbStore store) {
        for (String suffix : SUFFIXES) {
            Path file = fileOf(store, suffix);
            try {
                Files.deleteIfExists(file);
            } catch (IOException e) {
                throw new IllegalStateException("[T10] Local H2 file of database '" + store.name()
                        + "' not deleted (" + file.getFileName() + "): " + e.getMessage()
                        + " — another process may still hold it.", e);
            }
        }
        LogAPI.info("InternalH2", "[T10] Local H2 file of database '" + store.name() + "' deleted.");
    }

    /**
     * Closes the pool, and the database with it: the URL keeps a database open for as long as the
     * JVM lives (DB_CLOSE_DELAY=-1), which would hold the file past the last connection.
     */
    static void release(DbManager local) {
        boolean shutDown = false;
        try (Connection connection = local.getConnection(); Statement statement = connection.createStatement()) {
            statement.execute("SHUTDOWN");
            shutDown = true;
        } catch (SQLException | RuntimeException e) {
            // Closing the connection SHUTDOWN has just closed fails, and says nothing.
            if (!shutDown) {
                LogAPI.warn("InternalH2", "[T10] Local H2 file of database '" + local.store().name()
                        + "' not shut down cleanly: " + e.getMessage());
            }
        } finally {
            local.close();
        }
    }
}
