package com.projectt48.T10.functions;

import com.projectt48.logFacility.LogAPI;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.attribute.AclEntry;
import java.nio.file.attribute.AclEntryPermission;
import java.nio.file.attribute.AclEntryType;
import java.nio.file.attribute.AclFileAttributeView;
import java.nio.file.attribute.PosixFileAttributeView;
import java.nio.file.attribute.PosixFilePermission;
import java.nio.file.attribute.UserPrincipal;
import java.util.EnumSet;
import java.util.List;
import java.util.Set;

/**
 * Restricts a file or directory to the account that owns it, so that nothing T10 writes under its
 * data directory is readable by other accounts on the machine.
 * <p>
 * T10 writes several things that are secrets in the plain: the bootstrap administrator's password
 * and rescue keys (see AdminAccountBootstrap), database credentials, and — briefly, during an
 * admin export — a full database dump. The default umask/ACL on both platforms makes those
 * world-readable, which is a filesystem question the operator was previously left to answer alone.
 * <p>
 * Best-effort by design: a filesystem that supports neither POSIX modes nor ACLs (a FAT volume, an
 * exotic network mount) makes this impossible, and refusing to write the file would be a worse
 * outcome than writing it with default permissions. Failures are logged once per path and the
 * write proceeds — this hardens the default, it does not replace the operator's own protection of
 * the data directory.
 */
public final class FilePermissions {

    private FilePermissions() {
        // utility class
    }

    /** Owner may read and write (and traverse, for a directory); nobody else has any access. */
    private static final Set<PosixFilePermission> OWNER_ONLY_FILE =
            EnumSet.of(PosixFilePermission.OWNER_READ, PosixFilePermission.OWNER_WRITE);

    private static final Set<PosixFilePermission> OWNER_ONLY_DIRECTORY =
            EnumSet.of(PosixFilePermission.OWNER_READ, PosixFilePermission.OWNER_WRITE,
                    PosixFilePermission.OWNER_EXECUTE);

    /**
     * Removes every non-owner permission from {@code path}. No-op when the path does not exist.
     *
     * @param path file or directory to restrict; null is ignored
     */
    public static void restrictToOwner(Path path) {
        if (path == null || !Files.exists(path)) {
            return;
        }
        try {
            if (applyPosix(path)) {
                return;
            }
            applyAcl(path);
        } catch (IOException | UnsupportedOperationException | SecurityException e) {
            // Never fatal: see the class javadoc. Losing the hardening is bad, losing the write
            // (the admin's own configuration, an audit line) would be worse.
            LogAPI.warn("FilePermissions", "[T10] Permissions restrictives non appliquées sur " + path
                    + " : " + e.getMessage() + ". Protégez le répertoire de données au niveau du système.");
        }
    }

    /** @return true if this filesystem speaks POSIX and the mode was applied */
    private static boolean applyPosix(Path path) throws IOException {
        PosixFileAttributeView posix = Files.getFileAttributeView(path, PosixFileAttributeView.class);
        if (posix == null) {
            return false;
        }
        posix.setPermissions(Files.isDirectory(path) ? OWNER_ONLY_DIRECTORY : OWNER_ONLY_FILE);
        return true;
    }

    /**
     * Windows path: replaces the inherited ACL with a single entry granting the owner full
     * control. Replacing rather than editing is deliberate — the entries worth removing here
     * (BUILTIN\Users, and whatever the parent directory hands down) are precisely the inherited
     * ones, so filtering them out one by one would leave the next inherited group behind.
     */
    private static void applyAcl(Path path) throws IOException {
        AclFileAttributeView acl = Files.getFileAttributeView(path, AclFileAttributeView.class);
        if (acl == null) {
            throw new UnsupportedOperationException("ni POSIX ni ACL sur ce système de fichiers");
        }
        UserPrincipal owner = Files.getOwner(path);
        AclEntry ownerEntry = AclEntry.newBuilder()
                .setType(AclEntryType.ALLOW)
                .setPrincipal(owner)
                .setPermissions(EnumSet.allOf(AclEntryPermission.class))
                .build();
        acl.setAcl(List.of(ownerEntry));
    }
}
