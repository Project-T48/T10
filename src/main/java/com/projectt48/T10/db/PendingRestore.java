package com.projectt48.T10.db;

import com.projectt48.T10.enums.CommonDir;
import com.projectt48.T10.functions.FilePermissions;
import com.projectt48.T10.policy.SecretCipher;
import com.projectt48.globalEncryptVector.api.file.fileLock;
import com.projectt48.globalEncryptVector.api.file.fileLockException;
import com.projectt48.logFacility.LogAPI;
import jakarta.annotation.Nullable;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.OutputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.security.SecureRandom;
import java.util.Arrays;
import java.util.Base64;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.function.Function;
import java.util.stream.Stream;

import static com.projectt48.T10.functions.I18n.getPath;

/**
 * A restore of T10's three databases, deposited from the transfer screen and applied at the next
 * start (docs/PLAN-TROIS-BASES.md, step 6): each database is then <b>replaced</b> by its export.
 * <ul>
 *   <li>The three files go together — accounts without their coffre would lose every password,
 *   the configuration its captcha and OIDC secrets. An incomplete deposit waits.</li>
 *   <li>Each file is checked when deposited, and all three again before anything is written.</li>
 *   <li>The coffre arrives locked by a passphrase (fileLock). Its passphrase is checked, then
 *   replaced by a secret T10 generates and seals with its master key (SecretCipher): the
 *   passphrase is kept nowhere, and the file is never in clear on disk.</li>
 *   <li>Applied once the host has given its databases, before anything reads them — stored
 *   settings, purge, coffre sweep (AppLifecycleObserver#databasesKnown). A refused restore is set
 *   aside with its reason: it is never retried at every start, replacing the accounts again each
 *   time.</li>
 * </ul>
 */
public final class PendingRestore {

    /** Accounts and configuration name the coffre's entries: they go first, the coffre last. */
    static final List<DbStore> RESTORE_ORDER = List.of(T10Databases.COMPTES, T10Databases.CONFIGURATION,
            T10Databases.COFFRE);

    private static final String VAULT_FILE = T10Databases.COFFRE.name() + ".sql" + fileLock.FILE_EXTENSION;
    private static final String VAULT_SECRET = T10Databases.COFFRE.name() + ".secret";
    private static final String REFUSED_DIR = "refused";
    private static final String REFUSED_REASON = "raison.txt";
    private static final int SECRET_BYTES = 32;
    private static final SecureRandom RANDOM = new SecureRandom();

    private PendingRestore() {
        // utility class
    }

    private static Path dir() {
        return Path.of(getPath(CommonDir.dbRestorePending, null));
    }

    private static Path ensureDir() throws IOException {
        Path dir = dir();
        Files.createDirectories(dir);
        FilePermissions.restrictToOwner(dir);
        // A new deposit: the refusal of an older one no longer says anything about it.
        deleteTree(dir.resolve(REFUSED_DIR));
        return dir;
    }

    private static Path fileOf(Path dir, DbStore store) {
        return dir.resolve(store.equals(T10Databases.COFFRE) ? VAULT_FILE : store.name() + ".sql");
    }

    /**
     * Deposits the export of the accounts or the configuration, once checked as that database's.
     *
     * @throws IllegalStateException if it is not a T10 data export of that database
     * @throws IllegalArgumentException for the coffre, which arrives locked ({@link #depositVault})
     */
    public static synchronized void deposit(DatabaseTransferService transfer, Path file) {
        DbStore store = transfer.store();
        if (store.equals(T10Databases.COFFRE)) {
            throw new IllegalArgumentException("[T10] Le coffre se dépose verrouillé, avec sa phrase de passe.");
        }
        transfer.checkDataExport(DatabaseTransferService.readExport(file));
        try {
            Path target = fileOf(ensureDir(), store);
            Path temp = target.resolveSibling(target.getFileName() + ".tmp");
            Files.copy(file, temp, StandardCopyOption.REPLACE_EXISTING);
            FilePermissions.restrictToOwner(temp);
            Files.move(temp, target, StandardCopyOption.REPLACE_EXISTING);
        } catch (IOException e) {
            throw new IllegalStateException("[T10] Dépôt de la base « " + store.name() + " » impossible : " + e.getMessage(), e);
        }
        LogAPI.info("PendingRestore", "[T10] Restauration : base « " + store.name() + " » déposée.");
    }

    /**
     * Deposits the coffre's export, locked by {@code passphrase}: checked as the coffre's, then
     * locked again by a secret T10 seals — the passphrase is not kept.
     *
     * @throws IllegalStateException if the passphrase is wrong, the file altered, or it is not the
     * coffre's export
     */
    public static synchronized void depositVault(DatabaseTransferService transfer, Path locked, char[] passphrase) {
        if (!transfer.store().equals(T10Databases.COFFRE)) {
            throw new IllegalArgumentException("[T10] Seul le coffre se dépose verrouillé.");
        }
        Path work = null;
        char[] secret = null;
        try {
            Path dir = ensureDir();
            // Under the name fileLock expects, beside where it will stay.
            work = dir.resolve("depot-" + VAULT_FILE);
            Files.copy(locked, work, StandardCopyOption.REPLACE_EXISTING);
            FilePermissions.restrictToOwner(work);
            transfer.checkDataExport(read(work, passphrase));

            secret = newSecret();
            fileLock.changePassword(work, passphrase, secret);
            Path secretTemp = dir.resolve(VAULT_SECRET + ".tmp");
            Files.writeString(secretTemp, SecretCipher.seal(new String(secret)), StandardCharsets.UTF_8);
            FilePermissions.restrictToOwner(secretTemp);
            Files.move(secretTemp, dir.resolve(VAULT_SECRET), StandardCopyOption.REPLACE_EXISTING);
            Files.move(work, dir.resolve(VAULT_FILE), StandardCopyOption.REPLACE_EXISTING);
        } catch (fileLockException e) {
            throw new IllegalStateException("[T10] Phrase de passe incorrecte, ou fichier du coffre altéré.", e);
        } catch (IOException e) {
            throw new IllegalStateException("[T10] Dépôt du coffre impossible : " + e.getMessage(), e);
        } finally {
            if (secret != null) {
                Arrays.fill(secret, '\0');
            }
            deleteQuietly(work);
        }
        LogAPI.info("PendingRestore", "[T10] Restauration : coffre déposé.");
    }

    /** The databases whose export waits for the next start. */
    public static synchronized Set<DbStore> deposited() {
        Path dir = dir();
        Set<DbStore> deposited = new LinkedHashSet<>();
        for (DbStore store : RESTORE_ORDER) {
            boolean there = Files.isRegularFile(fileOf(dir, store))
                    && (!store.equals(T10Databases.COFFRE) || Files.isRegularFile(dir.resolve(VAULT_SECRET)));
            if (there) {
                deposited.add(store);
            }
        }
        return deposited;
    }

    /** Why the last restore was refused, at the start that tried it — empty when none was. */
    public static synchronized Optional<String> lastRefusal() {
        Path reason = dir().resolve(REFUSED_DIR).resolve(REFUSED_REASON);
        try {
            return Files.isRegularFile(reason) ? Optional.of(Files.readString(reason, StandardCharsets.UTF_8)) : Optional.empty();
        } catch (IOException e) {
            return Optional.of(e.getMessage());
        }
    }

    /** Withdraws what waits, and forgets a refused restore. */
    public static synchronized void cancel() {
        deleteTree(dir());
        LogAPI.info("PendingRestore", "[T10] Restauration en attente annulée.");
    }

    /**
     * Applies a complete deposit: all three checked, then replaced in {@link #RESTORE_ORDER}.
     * Nothing to do without a deposit; an incomplete one waits. A refusal sets the deposit aside
     * with its reason — logged, shown on the transfer screen, never retried.
     *
     * @return whether a restore was applied
     */
    public static synchronized boolean applyIfComplete(Function<DbStore, DatabaseTransferService> transfers) {
        Set<DbStore> deposited = deposited();
        if (deposited.isEmpty()) {
            return false;
        }
        if (deposited.size() < RESTORE_ORDER.size()) {
            List<DbStore> missing = RESTORE_ORDER.stream().filter(store -> !deposited.contains(store)).toList();
            LogAPI.warn("PendingRestore", "[T10] Restauration incomplète, non appliquée : il manque "
                    + missing.stream().map(DbStore::name).toList() + ". Elle attend les trois bases.");
            return false;
        }
        Path dir = dir();
        DbStore current = null;
        try {
            // Everything read and checked before the first database is touched.
            Map<DbStore, String> contents = new LinkedHashMap<>();
            for (DbStore store : RESTORE_ORDER) {
                current = store;
                String content = store.equals(T10Databases.COFFRE)
                        ? readVault(dir)
                        : DatabaseTransferService.readExport(fileOf(dir, store));
                transfers.apply(store).checkDataExport(content);
                contents.put(store, content);
            }
            for (DbStore store : RESTORE_ORDER) {
                current = store;
                transfers.apply(store).replaceData(contents.get(store));
            }
        } catch (RuntimeException e) {
            String reason = "Base « " + current.name() + " » : " + e.getMessage();
            LogAPI.error("PendingRestore", "[T10] Restauration refusée — " + reason
                    + " Le dépôt est mis de côté, il ne sera pas réessayé.", e);
            setAside(dir, reason);
            return false;
        }
        deleteTree(dir);
        LogAPI.info("PendingRestore", "[T10] Restauration appliquée : comptes, configuration et coffre remplacés.");
        return true;
    }

    private static String readVault(Path dir) {
        char[] secret = null;
        try {
            secret = SecretCipher.unseal(Files.readString(dir.resolve(VAULT_SECRET), StandardCharsets.UTF_8).strip())
                    .toCharArray();
            return read(dir.resolve(VAULT_FILE), secret);
        } catch (fileLockException e) {
            throw new IllegalStateException("[T10] Coffre déposé illisible : fichier altéré, ou clé maîtresse changée.", e);
        } catch (IOException e) {
            throw new IllegalStateException("[T10] Coffre déposé illisible : " + e.getMessage(), e);
        } finally {
            if (secret != null) {
                Arrays.fill(secret, '\0');
            }
        }
    }

    /** A locked export's content, in memory only — bounded like any import. */
    private static String read(Path locked, char[] password) throws IOException, fileLockException {
        ByteArrayOutputStream content = new ByteArrayOutputStream();
        fileLock.read(locked, password, new OutputStream() {
            private long written;

            @Override
            public void write(int b) throws IOException {
                write(new byte[]{(byte) b}, 0, 1);
            }

            @Override
            public void write(byte[] bytes, int offset, int length) throws IOException {
                written += length;
                if (written > DatabaseTransferService.MAX_IMPORT_BYTES) {
                    throw new IOException("fichier trop volumineux, au plus " + DatabaseTransferService.MAX_IMPORT_BYTES
                            + " octets");
                }
                content.write(bytes, offset, length);
            }
        });
        return content.toString(StandardCharsets.UTF_8);
    }

    private static char[] newSecret() {
        byte[] bytes = new byte[SECRET_BYTES];
        RANDOM.nextBytes(bytes);
        char[] secret = Base64.getUrlEncoder().withoutPadding().encodeToString(bytes).toCharArray();
        Arrays.fill(bytes, (byte) 0);
        return secret;
    }

    /** The deposit moved to {@code refused/}, beside the reason — replacing an older one. */
    private static void setAside(Path dir, String reason) {
        Path refused = dir.resolve(REFUSED_DIR);
        try {
            deleteTree(refused);
            Files.createDirectories(refused);
            FilePermissions.restrictToOwner(refused);
            try (Stream<Path> files = Files.list(dir)) {
                for (Path file : files.filter(Files::isRegularFile).toList()) {
                    Files.move(file, refused.resolve(file.getFileName()), StandardCopyOption.REPLACE_EXISTING);
                }
            }
            Files.writeString(refused.resolve(REFUSED_REASON), reason, StandardCharsets.UTF_8);
        } catch (IOException e) {
            // Not set aside: removed, rather than replayed at every start.
            LogAPI.error("PendingRestore", "[T10] Dépôt refusé non mis de côté, supprimé : " + e.getMessage(), e);
            deleteTree(dir);
        }
    }

    private static void deleteTree(Path root) {
        if (!Files.exists(root)) {
            return;
        }
        try (Stream<Path> paths = Files.walk(root)) {
            for (Path path : paths.sorted((a, b) -> b.getNameCount() - a.getNameCount()).toList()) {
                Files.deleteIfExists(path);
            }
        } catch (IOException e) {
            LogAPI.warn("PendingRestore", "[T10] Suppression incomplète de " + root + " : " + e.getMessage());
        }
    }

    private static void deleteQuietly(@Nullable Path path) {
        if (path == null) {
            return;
        }
        try {
            Files.deleteIfExists(path);
        } catch (IOException ignored) {
            // A leftover of a failed deposit, still locked: nothing readable is left behind.
        }
    }
}
