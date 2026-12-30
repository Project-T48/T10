package com.projectt48.T10.functions;

import com.projectt48.T10.enums.CommonDir;
import com.projectt48.T10.projectfiles.ProjectFiles;
import com.projectt48.T10.projectfiles.ProjectRoot;
import com.projectt48.logFacility.LogAPI;
import jakarta.annotation.Nullable;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.regex.Pattern;

/**
 * Which T10 this is (docs/PLAN-STRUCTURE-BASES.md, decisions 41 to 46): its instance, named by the
 * realm the application declares as its default (RealmSettingsSupport#instance()). Its folder is
 * {@code <T10 root>/<instance>/}, its three databases carry it, and their names on a server begin
 * with it.
 *
 * <p>An identifier, not a guarantee of uniqueness: applications that give the same one are the same
 * instance, on purpose — they share its folder and its databases. T10 stores it nowhere; it is given
 * again at every start.
 */
public final class T10Instance {

    private static final Pattern ID = Pattern.compile("[a-z][a-z0-9]{0,15}");

    private static volatile @Nullable String given;

    private T10Instance() {
        // utility class
    }

    /**
     * Checks an instance's identifier.
     *
     * @return the identifier
     * @throws IllegalArgumentException if it is missing, or not one
     */
    public static String requireValid(@Nullable String id) {
        if (id == null || id.isBlank()) {
            throw new IllegalArgumentException("[T10] No instance given. The default realm names T10's instance: "
                    + "its class returns it from instance(), \"shop\" for example — lowercase letters and digits, a "
                    + "letter first, 16 characters at most.");
        }
        if (!isInstanceId(id)) {
            throw new IllegalArgumentException("[T10] Instance refused: [" + id + "]. Lowercase letters and digits, "
                    + "a letter first, 16 characters at most.");
        }
        for (CommonDir dir : CommonDir.values()) {
            // On a file system that ignores case, it would be that folder.
            if (dir.getValue().equalsIgnoreCase(id)) {
                throw new IllegalArgumentException("[T10] Instance refused: [" + id + "] is the name of one of "
                        + "T10's folders.");
            }
        }
        return id;
    }

    /** Whether this is an instance's identifier — not what a database carried before the instances. */
    public static boolean isInstanceId(@Nullable String id) {
        return id != null && ID.matcher(id).matches();
    }

    /**
     * The instance, given when the default realm registers — before anything of T10's is read or
     * written.
     *
     * @throws IllegalArgumentException if it is not an identifier
     * @throws IllegalStateException if this T10 is already another instance, or if T10's root still
     * holds the folders of before the instances and this one has none yet (decision 46)
     */
    public static synchronized void give(String id) {
        requireValid(id);
        String current = given;
        if (current != null) {
            if (!current.equals(id)) {
                throw new IllegalStateException("[T10] Instance " + id + " refused: this T10 is instance " + current
                        + ". One application, one default realm, one instance.");
            }
            return;
        }
        refuseFormerFolders(id);
        given = id;
        LogAPI.infoFor("T10", "T10Instance", "[T10] Instance " + id + ": " + folder(id) + ".");
    }

    /** Whether the default realm has given the instance yet. */
    public static boolean isGiven() {
        return given != null;
    }

    /**
     * The instance.
     *
     * @throws IllegalStateException before the default realm has given it
     */
    public static String id() {
        String id = given;
        if (id == null) {
            throw new IllegalStateException("[T10] No instance yet: T10 starts when its default realm registers, "
                    + "the one whose class returns it from instance().");
        }
        return id;
    }

    /** This instance's folder: everything of T10's lives in it. */
    public static Path folder() {
        return folder(id());
    }

    /**
     * What every name of this instance on a server begins with (decision 47): {@code <instance>_} —
     * the schema on PostgreSQL, the database on an H2 server. A server has no instance folder: the
     * name is what keeps two instances apart there.
     */
    public static String prefix() {
        return id() + "_";
    }

    /** Whether {@code name} begins with this instance's prefix, whatever its case (H2 folds names up). */
    public static boolean isPrefixed(@Nullable String name) {
        return name != null && name.toLowerCase(Locale.ROOT).startsWith(prefix());
    }

    /** {@code name}, this instance's prefix added when it does not begin with it. */
    public static String prefixed(String name) {
        return isPrefixed(name) ? name : prefix() + name;
    }

    /** This instance's files. */
    public static ProjectFiles files() {
        return ProjectFiles.at(folder());
    }

    /**
     * A file of this instance's, in its folder.
     *
     * @param nameFile the file, {@code null} for the folder of {@code pathEnum} itself
     * @throws IllegalStateException before the default realm has given the instance
     */
    public static String getPath(CommonDir pathEnum, @Nullable String nameFile) {
        return files().getPath(pathEnum, nameFile);
    }

    private static Path folder(String id) {
        return ProjectRoot.path().resolve(id).toAbsolutePath().normalize();
    }

    /**
     * T10's folders, left at the root by a T10 from before the instances, beside no folder of this
     * one: they belonged to every application of the machine, and T10 does not choose.
     */
    private static void refuseFormerFolders(String id) {
        if (Files.isDirectory(folder(id))) {
            return;
        }
        Path root = ProjectRoot.path().toAbsolutePath().normalize();
        List<String> former = new ArrayList<>();
        for (CommonDir dir : CommonDir.values()) {
            if (Files.isDirectory(root.resolve(dir.getValue()))) {
                former.add(dir.getValue());
            }
        }
        if (!former.isEmpty()) {
            throw new IllegalStateException("[T10] Start refused: " + root + " holds T10's folders from before the "
                    + "instances (" + String.join(", ", former) + ") and no folder for instance " + id + ". T10 does "
                    + "not know which application they belong to — every application of this machine shared them. "
                    + "Move them into " + folder(id) + " for the application they belong to, or delete them, then "
                    + "start again.");
        }
    }
}
