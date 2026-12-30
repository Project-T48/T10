package com.projectt48.T10.db;

import com.projectt48.T10.db.VaultKeyDataBase.Entry;
import com.projectt48.T10.db.VaultKeyDataBase.Row;
import com.projectt48.T10.db.VaultKeyDataBase.State;
import com.projectt48.T10.enums.KeyServerProblem;
import com.projectt48.T10.exceptions.KeyServerException;
import com.projectt48.T10.exceptions.SecretUnavailableException;
import com.projectt48.T10.functions.PeriodicTask;
import com.projectt48.T10.records.KeyServerSettings;
import com.projectt48.T10.internal.VaultProtectionState;
import com.projectt48.logFacility.LogAPI;
import jakarta.annotation.Nullable;

import javax.crypto.Cipher;
import javax.crypto.spec.GCMParameterSpec;
import javax.crypto.spec.SecretKeySpec;
import java.nio.charset.StandardCharsets;
import java.security.GeneralSecurityException;
import java.security.MessageDigest;
import java.security.SecureRandom;
import java.util.Arrays;
import java.util.Base64;
import java.util.HexFormat;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.locks.ReentrantReadWriteLock;
import java.util.function.Consumer;
import java.util.function.Supplier;

/**
 * Seals the vault's encryption keys with a key of the installation's, itself sealed by the key server
 * (docs/PLAN-PRISM.md). The server opens it once, at the start; it then stays in memory, so that no
 * sign-in depends on the network and T10 keeps working while the server is down.
 *
 * <ul>
 *     <li><b>An outage is never a loss.</b> A key not open yet makes a secret unavailable
 *     (SecretUnavailableException), and writes nothing.</li>
 *     <li><b>T10 never waits for the server</b>: its screens may stand behind T10's own login.</li>
 *     <li>The server is asked to seal the key again every hour, from memory: its own rotations are
 *     followed without ever opening what an older key of its sealed.</li>
 *     <li>What is stored converges to the form wanted, entry by entry: an interruption at any point
 *     leaves entries that all read.</li>
 * </ul>
 */
public final class VaultProtection {

    /** What marks a sealed entry; no key in clear holds a colon (base64). */
    private static final String PREFIX = "t10k1:";
    private static final String TRANSFORMATION = "AES/GCM/NoPadding";
    private static final int IV_BYTES = 12;
    private static final int TAG_BITS = 128;
    private static final int KEY_BYTES = 32;

    /** 200 bits: no guess finds it, so no slow hash is needed. Letters and digits that do not look alike. */
    private static final String CODE_ALPHABET = "ABCDEFGHJKLMNPQRSTUVWXYZ23456789";
    private static final int CODE_LENGTH = 40;
    private static final int CODE_GROUP = 5;

    private static final long TICK_SECONDS = 10;
    private static final long FIRST_RETRY_MILLIS = TimeUnit.SECONDS.toMillis(10);
    private static final long LONGEST_RETRY_MILLIS = TimeUnit.MINUTES.toMillis(1);
    /** After a refusal somebody has to act: asked again now and then, not hammered. */
    private static final long REFUSED_RETRY_MILLIS = TimeUnit.MINUTES.toMillis(10);
    private static final long INTERVAL_MILLIS = TimeUnit.HOURS.toMillis(1);
    /** A retired key nothing names is kept this long: another application of the instance may still write with it. */
    static final long RETIRED_KEPT_MILLIS = TimeUnit.HOURS.toMillis(2);
    /** How long a code shown and not confirmed stays valid. */
    private static final long PREPARED_MILLIS = TimeUnit.MINUTES.toMillis(30);

    private static final SecureRandom RANDOM = new SecureRandom();

    /** A key made and not in use yet, with the code to note. */
    public record Prepared(String id, String recoveryCode) {
        @Override
        public String toString() {
            return "Prepared[" + id + "]";
        }
    }

    private record Pending(String keyId, byte[] key, String sealedByServer, String sealedByCode, long at) {
    }

    private final VaultKeyDataBase rows;
    /** The keys open, by id. */
    private final Map<String, byte[]> open = new ConcurrentHashMap<>();
    /** Writing an entry under read, changing which key is active under write: no entry escapes the change. */
    private final ReentrantReadWriteLock keyChange = new ReentrantReadWriteLock();

    private @Nullable Pending pending;
    private volatile @Nullable KeyServerException lastProblem;
    private volatile long nextPass;
    private long retry = FIRST_RETRY_MILLIS;

    VaultProtection(DbManager vault) {
        this.rows = new VaultKeyDataBase(vault);
    }

    /**
     * Records what the application's code gives, if nothing ever was, and starts following the server —
     * once per JVM, once the databases are known (AppLifecycleObserver#databasesKnown). Never waits for it.
     */
    public static void start(Supplier<T10Databases> databases, @Nullable KeyServerSettings seed) {
        if (seed != null) {
            try {
                if (KeyServerStore.seed(seed.checked())) {
                    LogAPI.infoFor("T10", "VaultProtection", "[T10] Key server " + seed.endpoint() + " recorded, as the application's "
                            + "code gives it; from now on, T10's screen decides. The vault is protected once an operator "
                            + "turns it on.");
                }
            } catch (IllegalArgumentException | IllegalStateException refused) {
                // Never a reason not to start: the screen where it is corrected would not open.
                LogAPI.errorFor("T10", "VaultProtection", "[T10] Key server given by the application's code not recorded: "
                        + refused.getMessage(), refused);
            }
        }
        PeriodicTask.every("t10-vault-protection", 0, TICK_SECONDS, TimeUnit.SECONDS,
                () -> databases.get().vault().vaultProtection().tick(System.currentTimeMillis()));
    }

    // ===== What the vault's entries go through =====

    /**
     * The form to store an entry in.
     *
     * @param write receives it, while no other key can become the active one
     * @throws SecretUnavailableException if the vault is protected and its key not open: nothing is written
     */
    void storing(String idTransaction, String value, Consumer<String> write) {
        keyChange.readLock().lock();
        try {
            Optional<Row> active = active(rows.keys());
            write.accept(active.isEmpty() ? value : sealed(active.get().keyId(), key(active.get().keyId()), idTransaction, value));
        } finally {
            keyChange.readLock().unlock();
        }
    }

    /**
     * An entry as it was given.
     *
     * @return empty when it does not open with its own key: altered, or moved from another entry
     * @throws SecretUnavailableException if its key is not open
     */
    Optional<String> read(String idTransaction, String stored) {
        if (!stored.startsWith(PREFIX)) {
            return Optional.of(stored);
        }
        int end = stored.indexOf(':', PREFIX.length());
        if (end < 0) {
            return Optional.empty();
        }
        byte[] key = key(stored.substring(PREFIX.length(), end));
        try {
            return Optional.of(new String(decipher(key, idTransaction, Base64.getDecoder().decode(stored.substring(end + 1))),
                    StandardCharsets.UTF_8));
        } catch (GeneralSecurityException | IllegalArgumentException altered) {
            LogAPI.warnFor("T10", "VaultProtection", "[T10] Vault entry " + idTransaction + " does not open with the key that "
                    + "sealed it: altered, or moved from another entry.");
            return Optional.empty();
        }
    }

    private byte[] key(String keyId) {
        byte[] key = open.get(keyId);
        if (key == null) {
            // Perhaps activated by another application of the instance, or not opened yet.
            KeyServerException problem = lastProblem;
            if (problem == null) {
                nextPass = 0;
            }
            throw new SecretUnavailableException("[T10] The vault is protected and its key is not open yet"
                    + (problem == null ? "." : ": " + problem.getMessage()), problem);
        }
        return key;
    }

    private static String sealed(String keyId, byte[] key, String idTransaction, String value) {
        return PREFIX + keyId + ":" + Base64.getEncoder().encodeToString(
                encipher(key, idTransaction, value.getBytes(StandardCharsets.UTF_8)));
    }

    // ===== What an operator does =====

    /**
     * Tries these settings and records them. When the vault is protected, its key is sealed by the new
     * server at once.
     *
     * @throws KeyServerException if the server does not serve T10: nothing is recorded
     * @throws IllegalArgumentException if a setting is wrong
     */
    synchronized void changeServer(KeyServerSettings settings) {
        KeyServerSettings checked = settings.checked();
        try (KeyServer server = KeyServer.at(checked)) {
            server.probe();
            // The new server may be the one that sealed them, its address or secret changed.
            List<Row> keys = rows.keys();
            try {
                openWith(server, keys);
            } catch (KeyServerException notItsOwn) {
                throw new KeyServerException(KeyServerProblem.UNKNOWN_KEY, "[T10] This server serves, but does not open the "
                        + "key that protects the vault. Open the vault with the recovery code first, then change the "
                        + "server.", notItsOwn);
            }
            KeyServerStore.write(checked);
            sealAgain(server, keys, System.currentTimeMillis());
        }
        served();
    }

    /** Tries these settings, and records nothing. */
    static void tryServer(KeyServerSettings settings) {
        try (KeyServer server = KeyServer.at(settings)) {
            server.probe();
        }
    }

    /** Forgets the server. */
    synchronized void removeServer() {
        if (!rows.keys().isEmpty()) {
            throw new IllegalStateException("[T10] The key server still protects the vault, or did until recently: turn "
                    + "the protection off, then remove the server once every entry is back in clear and T10 has let go "
                    + "of the key (" + TimeUnit.MILLISECONDS.toHours(RETIRED_KEPT_MILLIS) + " hours at most).");
        }
        KeyServerStore.remove();
        lastProblem = null;
    }

    /**
     * Makes a new key and its recovery code — to turn the protection on, or to renew the key of a vault
     * already protected. Nothing changes before {@link #confirm}.
     */
    synchronized Prepared prepare() {
        KeyServerSettings settings = KeyServerStore.read().orElseThrow(() ->
                new IllegalStateException("[T10] No key server: record one first."));
        requireAllOpen();
        byte[] key = new byte[KEY_BYTES];
        RANDOM.nextBytes(key);
        String keyId = HexFormat.of().formatHex(randomBytes(8));
        String code = newCode();
        String byServer;
        try (KeyServer server = KeyServer.at(settings)) {
            byServer = Base64.getEncoder().encodeToString(server.sealChecked(key));
        }
        String byCode = Base64.getEncoder().encodeToString(encipher(codeKey(keyId, code), keyId, key));
        pending = new Pending(keyId, key, byServer, byCode, System.currentTimeMillis());
        return new Prepared(keyId, code);
    }

    /**
     * The code was noted: the key made by {@link #prepare} becomes the one that seals the vault, and every
     * entry is sealed with it.
     *
     * @throws IllegalStateException if it was not the last one prepared, or was too long ago
     */
    synchronized void confirm(String id) {
        Pending ready = pending;
        long now = System.currentTimeMillis();
        if (ready == null || !ready.keyId().equals(id) || now - ready.at() > PREPARED_MILLIS) {
            pending = null;
            throw new IllegalStateException("[T10] This recovery code is no longer the one waiting: start again. "
                    + "Nothing was changed.");
        }
        requireAllOpen();
        keyChange.writeLock().lock();
        try {
            open.put(ready.keyId(), ready.key());
            rows.activate(ready.keyId(), ready.sealedByServer(), ready.sealedByCode(), now);
        } catch (RuntimeException notActivated) {
            open.remove(ready.keyId());
            throw notActivated;
        } finally {
            keyChange.writeLock().unlock();
        }
        pending = null;
        converge(now);
    }

    /** Forgets a key prepared and not confirmed. */
    synchronized void abandon() {
        pending = null;
    }

    /**
     * Puts every entry back in clear and lets go of the key.
     *
     * @throws SecretUnavailableException if the key is not open: nothing is changed
     */
    synchronized void turnOff() {
        requireAllOpen();
        long now = System.currentTimeMillis();
        keyChange.writeLock().lock();
        try {
            rows.retireActive(now);
        } finally {
            keyChange.writeLock().unlock();
        }
        converge(now);
    }

    /**
     * Opens the vault with the recovery code, the key server being lost or refusing. The server is asked to
     * seal the key again as soon as it serves.
     *
     * @return whether the code opened a key
     */
    synchronized boolean recover(String code) {
        boolean opened = false;
        for (Row row : rows.keys()) {
            try {
                open.put(row.keyId(), decipher(codeKey(row.keyId(), code), row.keyId(),
                        Base64.getDecoder().decode(row.sealedByCode())));
                opened = true;
            } catch (GeneralSecurityException | IllegalArgumentException notThisKey) {
                // A key renewed has a code of its own.
            }
        }
        if (opened) {
            nextPass = 0;
        }
        return opened;
    }

    /** Where it stands now — never waiting for a pass that is asking the server. */
    VaultProtectionState state() {
        List<Row> keys = rows.keys();
        Optional<Row> active = active(keys);
        int sealed = 0;
        int waiting = 0;
        for (Entry entry : rows.entries()) {
            if (!isWanted(entry, active)) {
                waiting++;
            } else if (active.isPresent()) {
                sealed++;
            }
        }
        KeyServerException problem = lastProblem;
        return new VaultProtectionState(active.isPresent(), keys.stream().allMatch(row -> open.containsKey(row.keyId())),
                sealed, waiting, active.map(Row::sealedAt).orElse(0L), problem == null ? null : problem.problem(),
                problem == null ? null : problem.getMessage());
    }

    private void requireAllOpen() {
        for (Row row : rows.keys()) {
            key(row.keyId());
        }
    }

    // ===== Following the server =====

    /** Does what is due at {@code now}, if anything is. */
    void tick(long now) {
        if (now >= nextPass) {
            pass(now);
        }
    }

    /** Opens what is not, has the server seal the keys again, and brings the entries to the form wanted. */
    synchronized void pass(long now) {
        // Until the end is reached: a database out of reach is asked again soon, not in an hour.
        nextPass = now + LONGEST_RETRY_MILLIS;
        List<Row> keys = rows.keys();
        nextPass = now + INTERVAL_MILLIS;
        if (keys.isEmpty()) {
            return;
        }
        try {
            KeyServerSettings settings = KeyServerStore.read().orElseThrow(() -> new KeyServerException(
                    KeyServerProblem.REFUSED, "[T10] The vault is protected and no key server is recorded on this machine: "
                    + "record it, or give the recovery code.", null));
            try (KeyServer server = KeyServer.at(settings)) {
                openWith(server, keys);
                sealAgain(server, keys, now);
            }
            served();
        } catch (KeyServerException problem) {
            failed(problem, now);
        } catch (IllegalStateException | IllegalArgumentException unreadable) {
            failed(new KeyServerException(KeyServerProblem.REFUSED, unreadable.getMessage(), unreadable), now);
        }
        converge(now);
    }

    private void openWith(KeyServer server, List<Row> keys) {
        for (Row row : keys) {
            if (!open.containsKey(row.keyId())) {
                open.put(row.keyId(), server.open(Base64.getDecoder().decode(row.sealedByServer())));
                LogAPI.infoFor("T10", "VaultProtection", "[T10] Vault key " + row.keyId() + " opened by the key server.");
            }
        }
    }

    /** From memory, never from the former seal: a server rotated after a compromise refuses it at once. */
    private void sealAgain(KeyServer server, List<Row> keys, long now) {
        for (Row row : keys) {
            byte[] key = open.get(row.keyId());
            if (key != null) {
                rows.updateServerSeal(row.keyId(), Base64.getEncoder().encodeToString(server.sealChecked(key)), now);
            }
        }
    }

    private void served() {
        if (lastProblem != null) {
            LogAPI.infoFor("T10", "VaultProtection", "[T10] The key server serves again.");
        }
        lastProblem = null;
        retry = FIRST_RETRY_MILLIS;
    }

    private void failed(KeyServerException problem, long now) {
        KeyServerException before = lastProblem;
        // Once per problem: a server down for the night is not said every minute.
        if (before == null || before.problem() != problem.problem()) {
            LogAPI.warnFor("T10", "VaultProtection", problem.getMessage() + " " + (open.isEmpty()
                    ? "The secrets it protects (second factors, identity providers, captcha) are unavailable, not lost."
                    : "T10 goes on with the key in memory.") + " Asked again by itself.");
        }
        lastProblem = problem;
        if (problem.problem().isPassing()) {
            nextPass = now + retry;
            retry = Math.min(retry * 2, LONGEST_RETRY_MILLIS);
        } else {
            nextPass = now + REFUSED_RETRY_MILLIS;
        }
    }

    /**
     * Brings every entry that can be to the form wanted: sealed by the active key, in clear when there is
     * none. What another request changes meanwhile is left as that request wrote it.
     */
    private void converge(long now) {
        List<Row> keys = rows.keys();
        if (keys.isEmpty()) {
            return;
        }
        Optional<Row> active = active(keys);
        if (active.isPresent() && !open.containsKey(active.get().keyId())) {
            return;
        }
        int changed = 0;
        for (Entry entry : rows.entries()) {
            if (isWanted(entry, active)) {
                continue;
            }
            Optional<String> value;
            try {
                value = read(entry.idTransaction(), entry.stored());
            } catch (SecretUnavailableException notOpen) {
                continue;
            }
            if (value.isPresent() && rows.replace(entry, active
                    .map(row -> sealed(row.keyId(), open.get(row.keyId()), entry.idTransaction(), value.get()))
                    .orElse(value.get()))) {
                changed++;
            }
        }
        if (changed > 0) {
            LogAPI.infoFor("T10", "VaultProtection", "[T10] " + changed + " vault entries "
                    + (active.isPresent() ? "sealed." : "back in clear."));
        }
        forgetRetired(keys, now);
    }

    private void forgetRetired(List<Row> keys, long now) {
        for (Row row : keys) {
            if (row.state() != State.RETIRED || now - row.stateAt() < RETIRED_KEPT_MILLIS) {
                continue;
            }
            if (rows.entries().stream().noneMatch(entry -> entry.stored().startsWith(PREFIX + row.keyId() + ":"))) {
                rows.delete(row.keyId());
                byte[] key = open.remove(row.keyId());
                if (key != null) {
                    Arrays.fill(key, (byte) 0);
                }
                LogAPI.infoFor("T10", "VaultProtection", "[T10] Retired vault key " + row.keyId() + " deleted: nothing is sealed "
                        + "with it any more.");
            }
        }
    }

    private static Optional<Row> active(List<Row> keys) {
        return keys.stream().filter(row -> row.state() == State.ACTIVE).findFirst();
    }

    private static boolean isWanted(Entry entry, Optional<Row> active) {
        return active.map(row -> entry.stored().startsWith(PREFIX + row.keyId() + ":"))
                .orElseGet(() -> !entry.stored().startsWith(PREFIX));
    }

    // ===== Primitives =====

    private static String newCode() {
        StringBuilder code = new StringBuilder();
        for (int i = 0; i < CODE_LENGTH; i++) {
            if (i > 0 && i % CODE_GROUP == 0) {
                code.append('-');
            }
            code.append(CODE_ALPHABET.charAt(RANDOM.nextInt(CODE_ALPHABET.length())));
        }
        return code.toString();
    }

    /** The key a code gives for this vault key: however it was typed, spaces, dashes and case aside. */
    private static byte[] codeKey(String keyId, String code) {
        String typed = code == null ? "" : code.replaceAll("[^A-Za-z0-9]", "").toUpperCase(Locale.ROOT);
        try {
            return MessageDigest.getInstance("SHA-256").digest(
                    ("T10 vault recovery|" + keyId + "|" + typed).getBytes(StandardCharsets.UTF_8));
        } catch (GeneralSecurityException e) {
            throw new IllegalStateException("[T10] SHA-256 missing from this JVM.", e);
        }
    }

    private static byte[] randomBytes(int count) {
        byte[] bytes = new byte[count];
        RANDOM.nextBytes(bytes);
        return bytes;
    }

    /** AES-GCM, tied to what it is sealed for: a value moved elsewhere does not open. */
    private static byte[] encipher(byte[] key, String context, byte[] value) {
        try {
            byte[] iv = randomBytes(IV_BYTES);
            Cipher cipher = Cipher.getInstance(TRANSFORMATION);
            cipher.init(Cipher.ENCRYPT_MODE, new SecretKeySpec(key, "AES"), new GCMParameterSpec(TAG_BITS, iv));
            cipher.updateAAD(context.getBytes(StandardCharsets.UTF_8));
            byte[] sealed = cipher.doFinal(value);
            byte[] all = Arrays.copyOf(iv, IV_BYTES + sealed.length);
            System.arraycopy(sealed, 0, all, IV_BYTES, sealed.length);
            return all;
        } catch (GeneralSecurityException e) {
            throw new IllegalStateException("[T10] Unable to seal for the vault.", e);
        }
    }

    private static byte[] decipher(byte[] key, String context, byte[] sealed) throws GeneralSecurityException {
        if (sealed.length <= IV_BYTES) {
            throw new GeneralSecurityException("Too short.");
        }
        Cipher cipher = Cipher.getInstance(TRANSFORMATION);
        cipher.init(Cipher.DECRYPT_MODE, new SecretKeySpec(key, "AES"), new GCMParameterSpec(TAG_BITS, sealed, 0, IV_BYTES));
        cipher.updateAAD(context.getBytes(StandardCharsets.UTF_8));
        return cipher.doFinal(sealed, IV_BYTES, sealed.length - IV_BYTES);
    }
}
