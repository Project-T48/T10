package com.projectt48.T10.functions;

import com.google.gson.Gson;
import com.google.gson.GsonBuilder;
import com.projectt48.T10.enums.CommonDir;
import com.projectt48.T10.enums.Length;
import com.projectt48.T10.records.DbConfig;
import com.projectt48.T10.records.DbCredentials;
import com.projectt48.globalModel.api.GlobalModel;
import com.projectt48.globalModel.enums.ExportFormat;
import com.projectt48.globalModel.models.ParameterExport;
import com.projectt48.globalModel.models.ParameterImport;
import com.projectt48.logFacility.LogAPI;
import jakarta.annotation.Nullable;

import java.io.BufferedReader;
import java.io.BufferedWriter;
import java.io.IOException;
import java.io.Serializable;
import java.lang.reflect.Type;
import java.nio.charset.StandardCharsets;
import java.nio.file.*;
import java.util.concurrent.locks.Lock;
import java.util.concurrent.locks.ReentrantReadWriteLock;

import static com.projectt48.T10.functions.I18n.getPath;

public class LocalFiles {

   private static final int LOCK_STRIPES = 64;
    private static final ReentrantReadWriteLock[] fileLocks = new ReentrantReadWriteLock[LOCK_STRIPES];

    static {
        for (int i = 0; i < LOCK_STRIPES; i++) {
            fileLocks[i] = new ReentrantReadWriteLock(true);
        }
    }

    private static Path getFilePathXML(CommonDir key, String name) {
        return Paths.get(getPath(key, name + ".xml")).toAbsolutePath().normalize();
    }

    private static Path getFilePathLog(CommonDir key, String name) {
        return Paths.get(getPath(key, name + ".log")).toAbsolutePath().normalize();
    }

    /** Returns the striped lock for this path. */
    private static ReentrantReadWriteLock getFileLock(Path path) {
        int index = Math.floorMod(path.hashCode(), LOCK_STRIPES);
        return fileLocks[index];
    }
    public static String writeObjectFormatXML(CommonDir key, String name, Serializable object) {
        Path filePath = getFilePathXML(key, name);
        try {
            writeXml(filePath, object);
        } catch (IOException e) {
            LogAPI.error("LocalFiles", "[T10] Atomic write of the XML file failed: " + filePath, e);
        }
        return filePath.normalize().toString();
    }

    /**
     * Writes a small text file whole or not at all, readable by the owner only: a temporary file
     * restricted before anything is written in it, then moved over the file — removed if that fails.
     */
    public static void writeTextAtomically(Path file, String content) throws IOException {
        Path temp = file.resolveSibling(file.getFileName() + ".tmp");
        try {
            Files.createDirectories(file.getParent());
            FilePermissions.restrictToOwner(file.getParent());
            Files.deleteIfExists(temp);
            Files.createFile(temp);
            FilePermissions.restrictToOwner(temp);
            Files.writeString(temp, content, StandardCharsets.UTF_8);
            Files.move(temp, file, StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.ATOMIC_MOVE);
        } catch (IOException e) {
            Files.deleteIfExists(temp);
            throw e;
        }
    }

    /**
     * The atomic XML write itself, its failure thrown — for a file whose loss must stop the caller
     * rather than be logged past (see generatePasswordBase).
     */
    private static void writeXml(Path filePath, Serializable object) throws IOException {
        Path tempFilePath = filePath.resolveSibling(filePath.getFileName().toString() + ".tmp");

        Lock writeLock = getFileLock(filePath).writeLock();

        writeLock.lock();
        try {
            Files.createDirectories(filePath.getParent());
            FilePermissions.restrictToOwner(filePath.getParent());
            // See writeObjectFormatJSON: restricted before the write, carried over by the move.
            if (!Files.exists(tempFilePath)) {
                Files.createFile(tempFilePath);
            }
            FilePermissions.restrictToOwner(tempFilePath);

            String xml = GlobalModel.exportModel(ParameterExport.builder(object)
                    .format(ExportFormat.XML)
                    .includeXmlDeclaration(true)
                    .build());
            try (BufferedWriter writer = Files.newBufferedWriter(tempFilePath,
                    StandardOpenOption.CREATE, StandardOpenOption.TRUNCATE_EXISTING)) {
                writer.write(xml);
            }

            Files.move(tempFilePath, filePath,
                    StandardCopyOption.REPLACE_EXISTING,
                    StandardCopyOption.ATOMIC_MOVE);

        } catch (IOException e) {
            try {
                Files.deleteIfExists(tempFilePath);
            } catch (IOException ignored) {
            }
            throw e;
        } finally {
            writeLock.unlock();
        }
    }

    /** XML counterpart of readObjectFromModel — see writeObjectFormatXML. */
    public static Object readObjectFromModelXML(CommonDir key, String name, Class<?> type) {
        Path filePath = getFilePathXML(key, name);
        Lock readLock = getFileLock(filePath).readLock();

        readLock.lock();
        try {
            if (Files.exists(filePath)) {
                String xml = Files.readString(filePath);
                return GlobalModel.importData(ParameterImport.builder(xml, type).build());
            }
        } catch (IOException e) {
            LogAPI.error("LocalFiles", "[T10] Reading the XML file failed: " + filePath, e);
        } finally {
            readLock.unlock();
        }
        return null;
    }

    /** Deletes a file previously written via writeObjectFormatXML, if present. */
    public static void deleteXML(CommonDir key, String name) {
        Path filePath = getFilePathXML(key, name);
        Lock writeLock = getFileLock(filePath).writeLock();
        writeLock.lock();
        try {
            Files.deleteIfExists(filePath);
        } catch (IOException e) {
            LogAPI.error("LocalFiles", "[T10] Deleting the XML file failed: " + filePath, e);
        } finally {
            writeLock.unlock();
        }
    }

    /**
     * Appends one line to an ever-growing local log file (create if absent) — used for the admin
     * audit trail (see AdminAuditLogger).
     */
    public static void appendLine(CommonDir key, String name, String line) {
        Path filePath = getFilePathLog(key, name);
        Lock writeLock = getFileLock(filePath).writeLock();
        writeLock.lock();
        try {
            Files.createDirectories(filePath.getParent());
            FilePermissions.restrictToOwner(filePath.getParent());
            boolean isNew = !Files.exists(filePath);
            Files.writeString(filePath, line + System.lineSeparator(),
                    StandardOpenOption.CREATE, StandardOpenOption.APPEND);
            if (isNew) {
                // Only on creation: re-applying an ACL for every audit line would be a syscall per
                // entry.
                FilePermissions.restrictToOwner(filePath);
            }
        } catch (IOException e) {
            LogAPI.error("LocalFiles", "[T10] Appending to the log file failed: " + filePath, e);
        } finally {
            writeLock.unlock();
        }
    }

    /**
     * Reads every line of a log file written via appendLine — empty list if the file doesn't exist
     * yet.
     */
    public static java.util.List<String> readLines(CommonDir key, String name) {
        Path filePath = getFilePathLog(key, name);
        Lock readLock = getFileLock(filePath).readLock();
        readLock.lock();
        try {
            if (Files.exists(filePath)) {
                return Files.readAllLines(filePath);
            }
        } catch (IOException e) {
            LogAPI.error("LocalFiles", "[T10] Reading the log file failed: " + filePath, e);
        } finally {
            readLock.unlock();
        }
        return java.util.Collections.emptyList();
    }

    public static DbCredentials generatePasswordBase(CommonDir key, String dbName, @Nullable DbConfig config) {
        String credentialName = "credential-" + dbName;
        Path credentialFile = getFilePathXML(key, credentialName);

        DbCredentials credentials = (DbCredentials) LocalFiles.readObjectFromModelXML(
                key,
                credentialName,
                DbCredentials.class
        );

        if (credentials == null && Files.exists(credentialFile)) {
            throw new IllegalStateException("[T10] Credentials file present but unreadable: " + credentialFile
                    + ". It is not regenerated: the encrypted database and the secrets that depend on it would be lost. "
                    + "Check that no other process is locking it, or restore it from a backup.");
        }
        if (credentials != null && (isBlank(credentials.filePasswordHex()) || isBlank(credentials.userPassword()))) {
            throw new IllegalStateException("[T10] Credentials file incomplete: " + credentialFile
                    + ". It is not regenerated, for the same reason as an unreadable file — restore it.");
        }

        if (credentials == null) {
            String filePasswordHex = java.util.UUID.randomUUID().toString().replace("-", "").toLowerCase()
                    + java.util.UUID.randomUUID().toString().replace("-", "").toLowerCase();
            String userPassword = RandomText.generate(Length.idLong);

            credentials = new DbCredentials(filePasswordHex, userPassword);
            try {
                writeXml(credentialFile, credentials);
            } catch (IOException e) {
                throw new IllegalStateException("[T10] Unable to save the generated credentials: "
                        + credentialFile + " — they are not used, since they could not be read back at the next startup.", e);
            }
        }
        if (config != null) {
            LocalFiles.writeObjectFormatXML(key, dbName, config);
        }

        return credentials;
    }

    private static boolean isBlank(String value) {
        return value == null || value.isBlank();
    }
}