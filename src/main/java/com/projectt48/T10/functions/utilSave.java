package com.projectt48.T10.functions;

import com.google.gson.Gson;
import com.google.gson.GsonBuilder;
import com.projectt48.T10.enums.CommonDir;
import com.projectt48.T10.enums.Length;
import com.projectt48.T10.records.AccountDbConfig;
import com.projectt48.T10.records.DbCredentials;
import com.projectt48.modelUnify.api.ModelUnify;
import com.projectt48.modelUnify.enums.ExportFormat;
import com.projectt48.modelUnify.models.ParameterExport;
import com.projectt48.modelUnify.models.ParameterImport;
import com.projectt48.logFacility.LogAPI;
import jakarta.annotation.Nullable;

import java.io.BufferedReader;
import java.io.BufferedWriter;
import java.io.IOException;
import java.io.Serializable;
import java.lang.reflect.Type;
import java.nio.file.*;
import java.util.concurrent.locks.Lock;
import java.util.concurrent.locks.ReentrantReadWriteLock;

import static com.projectt48.T10.functions.i18n.getPath;


public class utilSave {

   private static final int LOCK_STRIPES = 64;
    private static final ReentrantReadWriteLock[] fileLocks = new ReentrantReadWriteLock[LOCK_STRIPES];

    private static final Gson GSON = new GsonBuilder().disableHtmlEscaping().create();

    static {
        for (int i = 0; i < LOCK_STRIPES; i++) {
            fileLocks[i] = new ReentrantReadWriteLock(true);
        }
    }

    private static Path getFilePath(CommonDir key, String name) {
        return Paths.get(getPath(key, name + ".json")).toAbsolutePath().normalize();
    }

    private static Path getFilePathXML(CommonDir key, String name) {
        return Paths.get(getPath(key, name + ".xml")).toAbsolutePath().normalize();
    }

    private static Path getFilePathLog(CommonDir key, String name) {
        return Paths.get(getPath(key, name + ".log")).toAbsolutePath().normalize();
    }

    /**
     * Returns the striped lock for this path.
     */
    private static ReentrantReadWriteLock getFileLock(Path path) {
        int index = Math.floorMod(path.hashCode(), LOCK_STRIPES);
        return fileLocks[index];
    }
    public static String writeObjectFormatXML(CommonDir key, String name, Serializable object) {
        Path filePath = getFilePathXML(key, name);
        try {
            writeXml(filePath, object);
        } catch (IOException e) {
            LogAPI.error("utilSave", "[T10] Échec de l'écriture atomique du fichier XML : " + filePath, e);
        }
        return filePath.normalize().toString();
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

            String xml = ModelUnify.exportModel(ParameterExport.builder(object)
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

    /**
     * XML counterpart of readObjectFromModel — see writeObjectFormatXML.
     */
    public static Object readObjectFromModelXML(CommonDir key, String name, Class<?> type) {
        Path filePath = getFilePathXML(key, name);
        Lock readLock = getFileLock(filePath).readLock();

        readLock.lock();
        try {
            if (Files.exists(filePath)) {
                String xml = Files.readString(filePath);
                return ModelUnify.importData(ParameterImport.builder(xml, type).build());
            }
        } catch (IOException e) {
            LogAPI.error("utilSave", "[T10] Échec de la lecture du fichier XML : " + filePath, e);
        } finally {
            readLock.unlock();
        }
        return null;
    }

    /**
     * Deletes a file previously written via writeObjectFormatXML, if present.
     */
    public static void deleteXML(CommonDir key, String name) {
        Path filePath = getFilePathXML(key, name);
        Lock writeLock = getFileLock(filePath).writeLock();
        writeLock.lock();
        try {
            Files.deleteIfExists(filePath);
        } catch (IOException e) {
            LogAPI.error("utilSave", "[T10] Échec de la suppression du fichier XML : " + filePath, e);
        } finally {
            writeLock.unlock();
        }
    }

    /**
     * Appends one line to an ever-growing local log file (create if absent) — used for the admin
     * audit trail (see AdminAuditLogger). Deliberately not a DB table: an admin action that
     * itself breaks DB connectivity (e.g. a bad DB target save) must still be traceable
     * afterward, which storing the trail IN that same database couldn't guarantee.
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
                // Only on creation: re-applying an ACL for every audit line would be a syscall
                // per entry. A log file created before this hardening existed therefore keeps its
                // old permissions — harmless, because the directory above it is restricted on
                // every call and denies traversal to anyone but the owner. The atomic writers
                // don't have this asymmetry: they rebuild their file on each save.
                FilePermissions.restrictToOwner(filePath);
            }
        } catch (IOException e) {
            LogAPI.error("utilSave", "[T10] Échec de l'ajout au fichier journal : " + filePath, e);
        } finally {
            writeLock.unlock();
        }
    }

    /**
     * Reads every line of a log file written via appendLine — empty list if the file doesn't
     * exist yet.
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
            LogAPI.error("utilSave", "[T10] Échec de la lecture du fichier journal : " + filePath, e);
        } finally {
            readLock.unlock();
        }
        return java.util.Collections.emptyList();
    }

    public static DbCredentials generatePasswordBase(CommonDir key, String dbName, @Nullable AccountDbConfig config) {
        String credentialName = "credential-" + dbName;
        Path credentialFile = getFilePathXML(key, credentialName);

        DbCredentials credentials = (DbCredentials) utilSave.readObjectFromModelXML(
                key,
                credentialName,
                DbCredentials.class
        );

        if (credentials == null && Files.exists(credentialFile)) {
            throw new IllegalStateException("[T10] Fichier d'identifiants présent mais illisible : " + credentialFile
                    + ". Il n'est pas régénéré : la base chiffrée et les secrets qui en dépendent seraient perdus. "
                    + "Vérifiez qu'aucun autre processus ne le verrouille, ou restaurez-le depuis une sauvegarde.");
        }
        if (credentials != null && (isBlank(credentials.filePasswordHex()) || isBlank(credentials.userPassword()))) {
            throw new IllegalStateException("[T10] Fichier d'identifiants incomplet : " + credentialFile
                    + ". Il n'est pas régénéré, pour la même raison qu'un fichier illisible — restaurez-le.");
        }

        if (credentials == null) {
            String filePasswordHex = java.util.UUID.randomUUID().toString().replace("-", "").toLowerCase()
                    + java.util.UUID.randomUUID().toString().replace("-", "").toLowerCase();
            String userPassword = IdUtil.generate(Length.idLong);

            credentials = new DbCredentials(filePasswordHex, userPassword);
            try {
                writeXml(credentialFile, credentials);
            } catch (IOException e) {
                throw new IllegalStateException("[T10] Impossible d'enregistrer les identifiants générés : "
                        + credentialFile + " — ils ne sont pas utilisés, faute de pouvoir être relus au prochain démarrage.", e);
            }
        }
        if (config != null) {
            utilSave.writeObjectFormatXML(key, dbName, config);
        }

        return credentials;
    }

    private static boolean isBlank(String value) {
        return value == null || value.isBlank();
    }
}