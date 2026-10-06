package com.projectt48.T10.db;

import com.projectt48.T10.functions.FilePermissions;
import com.projectt48.T10.functions.T10Version;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Instant;
import java.time.ZoneOffset;
import java.time.format.DateTimeFormatter;
import java.time.temporal.ChronoUnit;
import java.util.Comparator;
import java.util.EnumSet;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.function.Function;
import java.util.stream.Stream;

/**
 * The archive of T10's three databases (docs/PLAN-STRUCTURE-BASES.md): taken before every move, and
 * what a move imports from. A manifest, the data exports of the accounts and the configuration, and
 * the vault's locked by a passphrase — the only part encrypted: the vault beside the accounts would
 * open everything.
 *
 * @param t10Version the T10 that wrote it
 * @param created when (UTC)
 * @param installationId the installation the three databases belonged to
 * @param vaultLocked the vault's export, locked (fileLock)
 */
public record T10Archive(String t10Version, Instant created, String installationId, String accounts,
                         String configuration, byte[] vaultLocked) {

    static final String MANIFEST = "manifest.txt";
    static final String ACCOUNTS = "accounts.sql";
    static final String CONFIGURATION = "configuration.sql";
    static final String VAULT = "vault.sql.gevf";
    private static final Set<String> ENTRIES = Set.of(MANIFEST, ACCOUNTS, CONFIGURATION, VAULT);
    private static final String HEADER = "T10 archive";
    private static final int FORMAT = 1;
    private static final DateTimeFormatter FILE_DATE = DateTimeFormatter.ofPattern("yyyyMMdd-HHmmss")
            .withZone(ZoneOffset.UTC);

    public T10Archive {
        Objects.requireNonNull(t10Version, "t10Version");
        Objects.requireNonNull(created, "created");
        Objects.requireNonNull(installationId, "installationId");
        Objects.requireNonNull(accounts, "accounts");
        Objects.requireNonNull(configuration, "configuration");
        Objects.requireNonNull(vaultLocked, "vaultLocked");
    }

    /**
     * The archive of the three open databases, in {@code format}, its vault locked by
     * {@code passphrase}.
     *
     * @throws IllegalStateException if a database cannot be read — nothing is archived then
     */
    public static byte[] write(ArchiveFormat format, Function<DbStore, DatabaseTransferService> transfers,
                               String installationId, char[] passphrase) {
        Instant created = Instant.now().truncatedTo(ChronoUnit.SECONDS);
        Map<String, byte[]> entries = new LinkedHashMap<>();
        entries.put(MANIFEST, manifest(T10Version.version(), created, installationId).getBytes(StandardCharsets.UTF_8));
        entries.put(ACCOUNTS, export(transfers.apply(T10Databases.ACCOUNTS)));
        entries.put(CONFIGURATION, export(transfers.apply(T10Databases.CONFIGURATION)));
        entries.put(VAULT, LockedExport.of(transfers.apply(T10Databases.VAULT), passphrase));
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        try {
            format.write(entries, created, out);
        } catch (IOException e) {
            throw new IllegalStateException("[T10] Archive not written: " + e.getMessage(), e);
        }
        return out.toByteArray();
    }

    /**
     * An archive read back, whatever its format: its four entries and nothing else, its manifest
     * one T10 writes.
     *
     * @throws IllegalStateException with the reason, if it is not a T10 archive
     */
    public static T10Archive read(byte[] content) {
        ArchiveFormat format = ArchiveFormat.detect(content).orElseThrow(() -> new IllegalStateException(
                "[T10] File refused: it is not a T10 archive (neither zip nor tar.gz)."));
        Map<String, byte[]> entries;
        try {
            entries = format.read(new ByteArrayInputStream(content), ENTRIES);
        } catch (IOException e) {
            throw new IllegalStateException("[T10] File refused: " + e.getMessage() + ".", e);
        }
        for (String name : ENTRIES) {
            if (!entries.containsKey(name)) {
                throw new IllegalStateException("[T10] File refused: the archive has no " + name + ".");
            }
        }
        Map<String, String> manifest = parseManifest(new String(entries.get(MANIFEST), StandardCharsets.UTF_8));
        Instant created;
        try {
            created = Instant.parse(manifest.get("created"));
        } catch (RuntimeException e) {
            throw new IllegalStateException("[T10] File refused: the archive's date does not read.", e);
        }
        return new T10Archive(manifest.get("t10"), created, manifest.get("installation"),
                new String(entries.get(ACCOUNTS), StandardCharsets.UTF_8),
                new String(entries.get(CONFIGURATION), StandardCharsets.UTF_8),
                entries.get(VAULT));
    }

    /** What the downloaded archive is called: its date, in UTC. */
    public static String fileName(ArchiveFormat format, Instant created) {
        return "t10-archive-" + FILE_DATE.format(created) + format.extension();
    }

    /** The export of the accounts or the configuration. */
    public String export(DbStore store) {
        if (store.equals(T10Databases.ACCOUNTS)) {
            return accounts;
        }
        if (store.equals(T10Databases.CONFIGURATION)) {
            return configuration;
        }
        throw new IllegalArgumentException("[T10] The vault's export is locked: vaultLocked().");
    }

    private static String manifest(String version, Instant created, String installationId) {
        return HEADER + "\n"
                + "format=" + FORMAT + "\n"
                + "t10=" + version + "\n"
                + "created=" + created + "\n"
                + "installation=" + installationId + "\n"
                + "engines=" + DbEngine.names(EnumSet.allOf(DbEngine.class)) + "\n"
                + "databases=accounts,configuration,vault\n";
    }

    private static Map<String, String> parseManifest(String text) {
        String[] lines = text.replace("\r\n", "\n").split("\n");
        if (lines.length == 0 || !lines[0].strip().equals(HEADER)) {
            throw new IllegalStateException("[T10] File refused: its manifest is not a T10 archive's.");
        }
        Map<String, String> values = new LinkedHashMap<>();
        for (int i = 1; i < lines.length; i++) {
            int separator = lines[i].indexOf('=');
            if (separator > 0) {
                values.put(lines[i].substring(0, separator).strip(), lines[i].substring(separator + 1).strip());
            }
        }
        if (!String.valueOf(FORMAT).equals(values.get("format"))) {
            throw new IllegalStateException("[T10] File refused: archive format " + values.get("format")
                    + ", this T10 reads format " + FORMAT + " — it comes from a newer version.");
        }
        for (String key : new String[]{"t10", "created", "installation"}) {
            if (values.get(key) == null || values.get(key).isEmpty()) {
                throw new IllegalStateException("[T10] File refused: its manifest has no " + key + ".");
            }
        }
        return values;
    }

    /** One data export, written into a private temporary file and read back — the file then deleted. */
    private static byte[] export(DatabaseTransferService transfer) {
        Path folder = null;
        try {
            folder = Files.createTempDirectory("t10-archive");
            FilePermissions.restrictToOwner(folder);
            Path file = folder.resolve(transfer.store().name() + ".sql");
            transfer.exportPostgresData(file);
            return Files.readAllBytes(file);
        } catch (IOException e) {
            throw new IllegalStateException("[T10] Export of database '" + transfer.store().name() + "' failed: "
                    + e.getMessage(), e);
        } finally {
            deleteTree(folder);
        }
    }

    private static void deleteTree(Path root) {
        if (root == null || !Files.exists(root)) {
            return;
        }
        try (Stream<Path> paths = Files.walk(root)) {
            for (Path path : paths.sorted(Comparator.reverseOrder()).toList()) {
                Files.deleteIfExists(path);
            }
        } catch (IOException ignored) {
            // A private temporary folder: the system's own cleanup takes it.
        }
    }
}
