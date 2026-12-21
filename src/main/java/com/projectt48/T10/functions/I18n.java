package com.projectt48.T10.functions;

import com.projectt48.T10.context.AppContext;
import com.projectt48.T10.context.SecurityContext;
import com.projectt48.T10.enums.CommonDir;
import com.projectt48.T10.interfaces.FullRealmDefinition;
import com.projectt48.T10.interfaces.LocaleSupport;
import com.projectt48.T10.records.AppConfig;
import com.projectt48.T10.records.UserSettings;
import com.projectt48.logFacility.LogAPI;
import jakarta.annotation.Nullable;
import jakarta.servlet.http.HttpSession;
import jakarta.annotation.Nonnull;

import java.io.File;
import java.net.MalformedURLException;
import java.net.URI;
import java.net.URL;
import java.net.URLClassLoader;
import java.util.*;
import java.util.concurrent.ConcurrentHashMap;

public class I18n {

    /** Last-resort locale, used only when a realm declares nothing usable at all. */
    public static final Locale DEFAULT_LOCALE = Locale.FRENCH;

    /**
     * ResourceBundle's default lookup tries {@code base_<requested>}, then
     * {@code base_<Locale.getDefault()>}, then the no-suffix base.
     */
    private static final ResourceBundle.Control NO_JVM_FALLBACK = new ResourceBundle.Control() {
        @Override
        public Locale getFallbackLocale(String baseName, Locale locale) {
            return null;
        }
    };

    private static final I18n INSTANCE = new I18n();

    private static final Map<String, ResourceBundle> BUNDLE_CACHE = new ConcurrentHashMap<>();

    private static final Map<Class<?>, java.util.Optional<LocaleSupport>> LOCALE_SUPPORT_CACHE = new ConcurrentHashMap<>();

    private I18n() {
    }

    public static I18n getInstance() {
        return INSTANCE;
    }

    /**
     * Reduces a locale to its language alone: {@code fr_FR}, {@code fr_CA} and {@code fr} all
     * become {@code fr}.
     *
     * @return the language-only locale, or null if there is no language to keep
     */
    public static Locale normalize(@Nullable Locale locale) {
        if (locale == null) {
            return null;
        }
        String language = locale.getLanguage();
        if (language == null || language.isBlank()) {
            return null;
        }
        return Locale.of(language);
    }

    /**
     * Whether {@code baseName} really has a file for this language — a genuine match, not the
     * no-suffix bundle answering for everything.
     */
    private static boolean bundleHasLanguage(String baseName, Locale locale) {
        Locale language = normalize(locale);
        if (language == null) {
            return false;
        }
        try {
            ResourceBundle bundle = ResourceBundle.getBundle(baseName, language,
                    I18n.class.getClassLoader(), NO_JVM_FALLBACK);
            return language.equals(bundle.getLocale());
        } catch (MissingResourceException e) {
            return false;
        }
    }

    private static ResourceBundle internaliseByProp(String urlOrFile, Locale locale) throws MalformedURLException {
        // Unique cache key, e.g. "https://.../T10_fr_FR"
        String cacheKey = urlOrFile + "_" + locale.toString();

        ResourceBundle cachedBundle = BUNDLE_CACHE.get(cacheKey);
        if (cachedBundle != null) {
            return cachedBundle;
        }

        String baseName = baseNameOf(urlOrFile);

        ResourceBundle external = loadFromExternalSource(urlOrFile, baseName, locale);
        ResourceBundle embedded = null;
        try {
            embedded = ResourceBundle.getBundle(baseName, locale, I18n.class.getClassLoader(), NO_JVM_FALLBACK);
        } catch (MissingResourceException ignored) {
            // Not embedded: only the declared source, if any
        }
        // The declared source wins whole — the host declared it — but never silently: a stale or
        // partial file hides every key the embedded one has, and a missing one falls back unseen.
        reportDivergence(urlOrFile, locale, external, embedded);
        ResourceBundle newBundle = external != null ? external : embedded;

        if (newBundle == null) {
            throw new MissingResourceException(
                    "No translation file found (neither external nor embedded in T10) for: " + baseName,
                    baseName, "");
        }

        BUNDLE_CACHE.putIfAbsent(cacheKey, newBundle);

        return newBundle;
    }

    /** What was already said, once per source and language. */
    private static final Set<String> DIVERGENCE_REPORTED = ConcurrentHashMap.newKeySet();

    private static void reportDivergence(String urlOrFile, Locale locale, @Nullable ResourceBundle external,
                                         @Nullable ResourceBundle embedded) {
        boolean declaredPath = urlOrFile.indexOf('/') >= 0 || urlOrFile.indexOf('\\') >= 0;
        if (external == null && embedded != null && declaredPath) {
            if (DIVERGENCE_REPORTED.add(urlOrFile + "_" + locale + "_missing")) {
                LogAPI.warn("I18n", "[T10] Translation file " + urlOrFile + " (" + locale + ") not found: the one "
                        + "embedded is used in its place.");
            }
            return;
        }
        Set<String> lacking = keysLacking(external, embedded);
        if (!lacking.isEmpty() && DIVERGENCE_REPORTED.add(urlOrFile + "_" + locale + "_keys")) {
            LogAPI.warn("I18n", "[T10] Translation file " + urlOrFile + " (" + locale + ") used in place of the one "
                    + "embedded, but it lacks " + lacking.size() + " of its keys — they show as [file: key]: "
                    + String.join(", ", lacking.stream().sorted().limit(10).toList())
                    + (lacking.size() > 10 ? "…" : "."));
        }
    }

    /** The keys the embedded bundle has and the declared one, which hides it, does not — none when either is absent. */
    static Set<String> keysLacking(@Nullable ResourceBundle external, @Nullable ResourceBundle embedded) {
        if (external == null || embedded == null || external == embedded) {
            return Set.of();
        }
        Set<String> lacking = new TreeSet<>(embedded.keySet());
        lacking.removeAll(external.keySet());
        return lacking;
    }

    private static String baseNameOf(String urlOrFile) {
        int lastSlash = Math.max(urlOrFile.lastIndexOf('/'), urlOrFile.lastIndexOf('\\'));
        String baseName = (lastSlash != -1) ? urlOrFile.substring(lastSlash + 1) : urlOrFile;
        if (baseName.endsWith(".properties")) {
            baseName = baseName.substring(0, baseName.length() - 11);
        }
        return baseName;
    }

    /**
     * Attempts to load the bundle from the external source (local file or URL) configured by the
     * host app via urlOrFileI18N.
     */
    private static ResourceBundle loadFromExternalSource(String urlOrFile, String baseName, Locale locale) throws MalformedURLException {
        URL sourceUrl;
        String directoryPath;

        int lastSlash = Math.max(urlOrFile.lastIndexOf('/'), urlOrFile.lastIndexOf('\\'));
        directoryPath = (lastSlash != -1) ? urlOrFile.substring(0, lastSlash + 1) : "./";

        try {
            sourceUrl = URI.create(directoryPath).toURL();
        } catch (IllegalArgumentException | MalformedURLException e) {
            // Read only: a translation source that does not exist is reported, never created.
            sourceUrl = new File(directoryPath).toURI().toURL();
        }

        URL[] urls = {sourceUrl};
        // No parent: the declared source alone. Delegating to the application class path would
        // find the embedded file under the declared name, and hide that the declared one is missing.
        URLClassLoader loader = new URLClassLoader(urls, null);
        try {
            return ResourceBundle.getBundle(baseName, locale, loader, NO_JVM_FALLBACK);
        } catch (MissingResourceException e) {
            return null;
        } finally {
            try {
                loader.close();
            } catch (java.io.IOException e) {
                LogAPI.warn("I18n", "[T10] Unable to close the resource class loader for " + baseName + ": " + e.getMessage());
            }
        }
    }

    /**
     * Cached by urlOrFile (same principle as BUNDLE_CACHE): without it, every call re-scanned disk
     * (File#listFiles), and getAvailableLocalesForRealm triggers several of these per
     * ResumeAccountView render — a hot path in production.
     */
    private static final Map<String, List<Locale>> LOCALE_DISCOVERY_CACHE = new ConcurrentHashMap<>();

    public static List<Locale> discoverAvailableLocales(String urlOrFile) {
        if (urlOrFile == null || urlOrFile.isBlank()) {
            return List.of(DEFAULT_LOCALE);
        }
        return LOCALE_DISCOVERY_CACHE.computeIfAbsent(urlOrFile, I18n::scanAvailableLocales);
    }

    private static List<Locale> scanAvailableLocales(String urlOrFile) {
        Set<Locale> found = new LinkedHashSet<>();
        found.add(DEFAULT_LOCALE);

        String baseName = baseNameOf(urlOrFile);
        int lastSlash = Math.max(urlOrFile.lastIndexOf('/'), urlOrFile.lastIndexOf('\\'));
        String directoryPath = (lastSlash != -1) ? urlOrFile.substring(0, lastSlash + 1) : "./";

        File dir = new File(directoryPath);
        File[] matches = dir.isDirectory()
                ? dir.listFiles((d, name) -> name.startsWith(baseName + "_") && name.endsWith(".properties"))
                : null;

        if (matches != null) {
            for (File file : matches) {
                Locale locale = normalize(parseLocaleFromFileName(file.getName(), baseName));
                if (locale != null) {
                    found.add(locale);
                }
            }
        }

        return List.copyOf(found);
    }

    private static Locale parseLocaleFromFileName(String fileName, String baseName) {
        String withoutExt = fileName.substring(0, fileName.length() - ".properties".length());
        String tag = withoutExt.substring(baseName.length() + 1);
        if (tag.isBlank()) {
            return null;
        }
        return Locale.forLanguageTag(tag.replace('_', '-'));
    }

    /** Intersection of two previously independent sources that could silently diverge: 1. */
    public static List<Locale> getAvailableLocalesForRealm(AppConfig config) {
        if (config == null) {
            return List.of(DEFAULT_LOCALE);
        }

        List<Locale> declared = getLocaleSupport(config.getRealmClass())
                .map(LocaleSupport::getAvailableLocales)
                .orElse(null);

        if (declared == null || declared.isEmpty()) {
            return List.of(DEFAULT_LOCALE);
        }

        Map<String, String> translationFiles = config.getTranslationFiles();

        List<Locale> accepted = declared.stream()
                .map(I18n::normalize)
                .filter(Objects::nonNull)
                .distinct()
                .filter(locale -> localeHasRealContent(locale, translationFiles))
                .toList();

        return accepted.isEmpty() ? List.of(DEFAULT_LOCALE) : accepted;
    }

    private static boolean localeHasRealContent(Locale locale, Map<String, String> translationFiles) {
        if (accountBundleHasLocale(locale)) {
            return true;
        }
        if (translationFiles != null) {
            for (String bundlePath : translationFiles.values()) {
                if (discoverAvailableLocales(bundlePath).contains(locale)) {
                    return true;
                }
            }
        }
        return false;
    }

    // Cached per locale: avoids re-running ResourceBundle#getBundle (classpath I/O) on every call.
    private static final Map<Locale, Boolean> ACCOUNT_BUNDLE_LOCALE_CACHE = new ConcurrentHashMap<>();

    /** Whether T10's own "account" bundle has this language — see {@link #bundleHasLanguage}. */
    private static boolean accountBundleHasLocale(Locale locale) {
        Locale language = normalize(locale);
        if (language == null) {
            return false;
        }
        return ACCOUNT_BUNDLE_LOCALE_CACHE.computeIfAbsent(language, l -> bundleHasLanguage("account", l));
    }

    /** T10's root on this machine, common to every application: each instance has its folder in it. */
    static String getAppRoot() {
        String envPath = System.getenv("T10_DATA_DIR");
        if (envPath != null) return envPath;

        String os = System.getProperty("os.name").toLowerCase();
        if (os.contains("win")) {
            return System.getenv("ProgramData") + File.separator + "T10";
        } else {
            return "/var/lib/t10";
        }
    }

    /**
     * A file of this instance's, in its folder (T10Instance).
     *
     * @throws IllegalStateException before the default realm has given the instance
     */
    public static String getPath(CommonDir pathEnum, @Nullable String nameFile) {
        if (nameFile == null) nameFile = "";
        return T10Instance.folder().resolve(pathEnum.getValue()).resolve(nameFile).toAbsolutePath().normalize().toString();
    }

    /** Resolves (and caches) the {@link LocaleSupport} instance for a realm class. */
    public static java.util.Optional<LocaleSupport> getLocaleSupport(Class<?> realmClass) {
        if (realmClass == null || !LocaleSupport.class.isAssignableFrom(realmClass)) {
            return java.util.Optional.empty();
        }
        if (FullRealmDefinition.class.isAssignableFrom(realmClass)) {
            // A realm: its own instance (Definitions), never a second one of the host's class.
            try {
                return java.util.Optional.of(Definitions.of(realmClass.asSubclass(FullRealmDefinition.class)));
            } catch (RuntimeException e) {
                LogAPI.warn("I18n", "[T10] Unable to instantiate the realm class [" + realmClass.getName()
                        + "] for LocaleSupport: " + e.getMessage());
                return java.util.Optional.empty();
            }
        }
        return LOCALE_SUPPORT_CACHE.computeIfAbsent(realmClass, cls -> {
            try {
                return java.util.Optional.of((LocaleSupport) cls.getDeclaredConstructor().newInstance());
            } catch (Exception e) {
                LogAPI.warn("I18n", "[T10] Unable to instantiate the realm class [" + cls.getName() + "] for LocaleSupport: " + e.getMessage());
                return java.util.Optional.empty();
            }
        });
    }

    public static Locale getLocale(@Nonnull HttpSession session) {

        SecurityContext secContext = SecurityContext.getSecContext(session);
        String idUser = secContext.getUserId();
        if (idUser == null) {
            idUser = SecurityContext.getSharedUserId(session);
        }

        return getLocale(secContext.getRealmId(), idUser);
    }

    /**
     * The language T10 serves this account on this realm: its own saved preference when the realm can
     * render it, otherwise the realm's declared default. The same answer for the pages and for the API
     * (PublicUserInfo#language), so an account with nothing saved — created from another system, for
     * instance — gets the realm's language rather than nothing.
     */
    public static Locale getLocale(@Nullable String realmId, @Nullable String idUser) {
        AppConfig config = realmId == null ? null : AppContext.get().getConfig(realmId);
        if (config == null) {
            return DEFAULT_LOCALE;
        }

        // The SAME list the language picker offers (see getAvailableLocalesForRealm), not the
        // realm's raw declaration.
        List<Locale> available = getAvailableLocalesForRealm(config);

        // Direct service access (not Prefs.getPreferences) is deliberate: locale resolution runs on
        // every navigation
        UserSettings userSetting = idUser == null ? null : AppContext.get().getUserSettingService().getUserSetting(idUser);
        if (userSetting != null) {
            // Normalized on read: preferences saved before bundles moved to language-only names are
            // stored as "fr-FR"/"en-US" and must keep working without a data migration.
            Locale preferred = normalize(userSetting.language());
            if (preferred != null && available.contains(preferred)) {
                return preferred;
            }
        }

        return realmDefaultLocale(config, available);
    }

    /**
     * The language to serve when the visitor has expressed no usable preference: the realm's own
     * declared default, provided it is one this realm can actually render.
     */
    private static Locale realmDefaultLocale(AppConfig config, List<Locale> available) {
        Locale declaredDefault = getLocaleSupport(config.getRealmClass())
                .map(LocaleSupport::getDefaultLocale)
                .map(I18n::normalize)
                .orElse(null);

        if (declaredDefault != null && available.contains(declaredDefault)) {
            return declaredDefault;
        }
        return available.isEmpty() ? DEFAULT_LOCALE : available.get(0);
    }

    /** The text of a key in this locale — the caller resolves it (getLocale(HttpSession), a page's own). */
    /**
     * The bundle a realm reads {@code fileKey} from: the one it supplies (AppConfig#getTranslationFiles),
     * T10's own of that name otherwise.
     */
    public static String bundleFor(AppConfig config, String fileKey) {
        Map<String, String> translationFiles = config == null ? null : config.getTranslationFiles();
        String bundlePath = translationFiles != null ? translationFiles.get(fileKey) : null;
        return bundlePath != null ? bundlePath : fileKey;
    }

    /** Whether this key exists for this language — quietly, where {@link #get} logs what it misses. */
    public boolean hasKey(String nameFile, String key, Locale locale) {
        if (key == null || key.isBlank() || nameFile == null || nameFile.isBlank()) {
            return false;
        }
        Locale resolvedLocale = normalize(locale);
        try {
            return internaliseByProp(nameFile, resolvedLocale == null ? DEFAULT_LOCALE : resolvedLocale).containsKey(key);
        } catch (Exception e) {
            return false;
        }
    }

    public String get(String nameFile, String key, Locale locale) {
        if (key == null || key.trim().isEmpty() || nameFile == null || nameFile.isBlank()) {
            return "";
        }

        // Normalized here too, not only in getLocale: a page may hand over whatever the browser sent
        // (de-AT, fr-CA…) rather than a locale T10 resolved.
        Locale resolvedLocale = normalize(locale);
        if (resolvedLocale == null) {
            resolvedLocale = DEFAULT_LOCALE;
        }

        try {
            ResourceBundle resourceBundle = internaliseByProp(nameFile, resolvedLocale);
            return resourceBundle.getString(key);
        } catch (MissingResourceException e) {
            LogAPI.warn("I18n", String.format("[T10] Missing key: '%s' in file '%s_%s.properties'",
                    key, nameFile, resolvedLocale));
            return String.format("[%s: %s]", nameFile, key);
        } catch (Exception e) {
            LogAPI.error("I18n", "[T10] Critical error on " + nameFile + " -> " + key);
            return "[Error]";
        }
    }
}
