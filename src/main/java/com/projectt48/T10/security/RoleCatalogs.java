package com.projectt48.T10.security;

import com.projectt48.T10.context.AppContext;
import com.projectt48.T10.interfaces.AccountRealm;
import com.projectt48.T10.interfaces.RequiredPermission;
import com.projectt48.T10.enums.I18nName;
import com.projectt48.T10.functions.Definitions;
import com.projectt48.T10.functions.I18n;
import com.projectt48.T10.interfaces.FullRealmDefinition;
import com.projectt48.T10.interfaces.RolesSupport;
import com.projectt48.T10.records.AppConfig;
import com.projectt48.T10.records.PermissionDefinition;
import com.projectt48.T10.records.RoleDefinition;
import jakarta.annotation.Nullable;

import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;

/** The role catalog of each realm (RoleCatalog), built once per realm class. */
public final class RoleCatalogs {

    private static final RoleCatalog BASIC = RoleCatalog.basic();
    private static final Map<Class<?>, RoleCatalog> BY_CLASS = new ConcurrentHashMap<>();

    private RoleCatalogs() {
    }

    /** What this realm knows — the basic catalog for a realm not registered or in the basic mode. */
    public static RoleCatalog forRealm(@Nullable String realmId) {
        if (realmId == null || !AppContext.isInitialized() || !AppContext.get().isRealmRegistered(realmId)) {
            return BASIC;
        }
        return forConfig(AppContext.get().getConfig(realmId));
    }

    /**
     * What this realm knows.
     *
     * @throws IllegalStateException when its declaration is refused (RoleCatalog#problems)
     */
    public static RoleCatalog forConfig(AppConfig config) {
        RolesSupport declared = declaration(config);
        if (declared == null) {
            return BASIC;
        }
        return BY_CLASS.computeIfAbsent(config.getRealmClass(), cls -> RoleCatalog.of(config.getRealmId(), declared));
    }

    /** What is wrong with this realm's roles, one line each — empty in the basic mode or when nothing is. */
    public static List<String> problems(AppConfig config) {
        RolesSupport declared = declaration(config);
        return declared == null ? List.of() : RoleCatalog.problems(config.getRealmId(), declared);
    }

    /**
     * The labels of this realm's own permissions and roles missing from its files (RolesSupport#labelBundle,
     * then account), one line per key and language — empty in the basic mode. Only a warning: the id shows in their place.
     */
    public static List<String> missingLabels(AppConfig config) {
        RolesSupport declared = declaration(config);
        if (declared == null) {
            return List.of();
        }
        Set<String> keys = new LinkedHashSet<>();
        if (declared.permissions() != null) {
            declared.permissions().values().stream().filter(Objects::nonNull).map(PermissionDefinition::labelKey).forEach(keys::add);
        }
        if (declared.roles() != null) {
            declared.roles().values().stream().filter(Objects::nonNull).map(RoleDefinition::labelKey).forEach(keys::add);
        }
        keys.removeIf(key -> key == null || key.isBlank());
        List<String> bundles = labelBundles(config, true);
        List<String> missing = new ArrayList<>();
        for (Locale locale : I18n.getAvailableLocalesForRealm(config)) {
            for (String key : keys) {
                if (bundles.stream().noneMatch(bundle -> I18n.getInstance().hasKey(bundle, key, locale))) {
                    missing.add("[T10] Realm " + config.getRealmId() + ": key " + key + " missing from " + String.join(" and ", bundles)
                            + " for the language " + locale.getLanguage() + " — the id shows in its place.");
                }
            }
        }
        return missing;
    }

    /**
     * The name of a role or permission in this language, its id when no file has its label: the
     * realm's own are read from its RolesSupport#labelBundle first, T10's from {@code account} only.
     */
    public static String label(@Nullable AppConfig config, String id, String labelKey, Locale locale) {
        for (String bundle : labelBundles(config, !id.startsWith(T10Permissions.PREFIX))) {
            if (I18n.getInstance().hasKey(bundle, labelKey, locale)) {
                String label = I18n.getInstance().get(bundle, labelKey, locale);
                if (!label.isBlank()) {
                    return label;
                }
            }
        }
        return id;
    }

    /** The files a label is looked for in, in order. */
    private static List<String> labelBundles(@Nullable AppConfig config, boolean realmsOwn) {
        String account = I18n.bundleFor(config, I18nName.account.getValue());
        RolesSupport declared = realmsOwn ? declaration(config) : null;
        String file = declared == null ? null : declared.labelBundle();
        if (file == null || file.isBlank()) {
            return List.of(account);
        }
        String own = I18n.bundleFor(config, file);
        return own.equals(account) ? List.of(account) : List.of(own, account);
    }

    /** The realm's roles given to the installation's account (RolesSupport#initialRoles) — none in the basic mode. */
    public static Set<String> initialRoles(AppConfig config) {
        RolesSupport declared = declaration(config);
        return declared == null || declared.initialRoles() == null ? Set.of() : declared.initialRoles();
    }

    /** Whether this realm is in the expert mode (its class implements RolesSupport). */
    public static boolean isExpert(AppConfig config) {
        return declaration(config) != null;
    }

    /** The permission this view or servlet declares (RequiredPermission), or null. */
    public static @Nullable String declaredPermission(Class<?> target) {
        RequiredPermission required = target == null ? null : target.getAnnotation(RequiredPermission.class);
        return required == null ? null : required.value();
    }

    /**
     * The permission a private view or servlet asks on top of authentication: the one it declares,
     * being a member of its realm (t10.acces) otherwise.
     */
    public static String requiredPermission(Class<?> target) {
        String declared = declaredPermission(target);
        return declared == null ? T10Permissions.ACCESS : declared;
    }

    /**
     * Why this class's RequiredPermission is refused — null when it asks none, or one its realm
     * knows. A realm not registered yet is left to the checks that report it.
     */
    public static @Nullable String annotationProblem(Class<?> target) {
        String permission = declaredPermission(target);
        if (permission == null) {
            return null;
        }
        AccountRealm annotation = target.getAnnotation(AccountRealm.class);
        if (annotation == null) {
            return "has @RequiredPermission without @AccountRealm: the realm it asks the permission on is unknown.";
        }
        if (permission.isBlank()) {
            return "has an empty @RequiredPermission.";
        }
        AppConfig config;
        try {
            AppContext context = AppContext.get();
            config = context.getConfigByRealmClass(context.resolveAnnotationDefaultRealmClass(annotation.valueRealm()));
        } catch (RuntimeException notRegistered) {
            return null;
        }
        if (!forConfig(config).isKnownPermission(permission)) {
            return "asks the permission [" + permission + "], unknown on realm " + config.getRealmId() + (isExpert(config)
                    ? ": declare it in the realm's permissions()."
                    : ": in the basic mode only T10's permissions exist (T10Permissions); the realm's own need its "
                    + "class to implement RolesSupport.");
        }
        return null;
    }

    private static @Nullable RolesSupport declaration(@Nullable AppConfig config) {
        if (config == null || config.getRealmClass() == null || !RolesSupport.class.isAssignableFrom(config.getRealmClass())) {
            return null;
        }
        FullRealmDefinition definition = Definitions.of(config.getRealmClass());
        return definition instanceof RolesSupport roles ? roles : null;
    }
}
