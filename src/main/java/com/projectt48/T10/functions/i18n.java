package com.projectt48.T10.functions;

import com.projectt48.T10.context.AppContext;
import com.projectt48.T10.context.SecurityContext;
import com.projectt48.T10.enums.CommonDir;
import com.projectt48.T10.interfaces.LocaleSupport;
import com.projectt48.T10.records.AppConfig;
import com.projectt48.T10.records.UserSettingRecord;
import com.projectt48.logFacility.LogAPI;
import com.vaadin.flow.component.UI;
import jakarta.annotation.Nullable;
import jakarta.servlet.http.HttpSession;
import org.jspecify.annotations.NonNull;

import java.io.File;
import java.net.MalformedURLException;
import java.net.URI;
import java.net.URL;
import java.net.URLClassLoader;
import java.nio.file.Path;
import java.util.*;
import java.util.concurrent.ConcurrentHashMap;

public class i18n {

    /**
     * Last-resort locale, used only when a realm declares nothing usable at all. Language-only,
     * like every locale this class handles — see {@link #normalize}.
     */
    public static final Locale DEFAULT_LOCALE = Locale.FRENCH;

    /**
     * ResourceBundle's default lookup tries {@code base_<requested>}, then
     * {@code base_<Locale.getDefault()>}, then the no-suffix base. That middle step is the
     * problem: it makes the language a visitor sees when nothing matches depend on the SERVER's
     * JVM locale. A French-configured server answered German and Spanish visitors in French, and
     * moving the same build to an English-configured machine would silently change that — a
     * behaviour no deployment declared and none could see.
     * <p>
     * Returning null from getFallbackLocale removes that step: a miss falls straight through to
     * the no-suffix bundle, and every "which language do we show" decision is taken explicitly in
     * {@link #getLocale} instead, against what the realm actually declares.
     */
    private static final ResourceBundle.Control NO_JVM_FALLBACK = new ResourceBundle.Control() {
        @Override
        public Locale getFallbackLocale(String baseName, Locale locale) {
            return null;
        }
    };

    private static final i18n INSTANCE = new i18n();

    private static final Map<String, ResourceBundle> BUNDLE_CACHE = new ConcurrentHashMap<>();

    private static final Map<Class<?>, java.util.Optional<LocaleSupport>> LOCALE_SUPPORT_CACHE = new ConcurrentHashMap<>();

    private i18n() {
    }

    public static i18n getInstance() {
        return INSTANCE;
    }

    /**
     * Reduces a locale to its language alone: {@code fr_FR}, {@code fr_CA} and {@code fr} all
     * become {@code fr}.
     * <p>
     * The bundles are named by language ({@code account_fr.properties}) because the translations
     * are not country-specific — there is nothing French-of-France about them. Country-bearing
     * locales come from three directions that cannot be made to agree otherwise: a browser sends
     * {@code de-AT}, a realm may declare {@code Locale.GERMANY}, and preferences saved before this
     * change are stored as {@code de-DE}. Normalizing at every entry point is what lets all three
     * land on the one bundle that exists.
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
     * <p>
     * {@link ResourceBundle#getLocale()} is what makes this reliable inside a packaged jar, where
     * listing files is not an option. It equals {@link Locale#ROOT} when only the no-suffix
     * bundle was found, which is precisely the case that must not count as a match.
     */
    private static boolean bundleHasLanguage(String baseName, Locale locale) {
        Locale language = normalize(locale);
        if (language == null) {
            return false;
        }
        try {
            ResourceBundle bundle = ResourceBundle.getBundle(baseName, language,
                    i18n.class.getClassLoader(), NO_JVM_FALLBACK);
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

        ResourceBundle newBundle = loadFromExternalSource(urlOrFile, baseName, locale);

        if (newBundle == null) {
            try {
                newBundle = ResourceBundle.getBundle(baseName, locale, i18n.class.getClassLoader(), NO_JVM_FALLBACK);
            } catch (MissingResourceException ignored) {
                // Neither external file nor embedded resource found; newBundle stays null (handled below).
            }
        }

        if (newBundle == null) {
            throw new MissingResourceException(
                    "Aucun fichier de traduction trouvé (ni externe, ni embarqué dans T10) pour : " + baseName,
                    baseName, "");
        }

        BUNDLE_CACHE.putIfAbsent(cacheKey, newBundle);

        return newBundle;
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
     * Attempts to load the bundle from the external source (local file or URL) configured by
     * the host app via urlOrFileI18N. Returns null instead of throwing when nothing is found, so
     * internaliseByProp can fall back to embedded translations.
     */
    private static ResourceBundle loadFromExternalSource(String urlOrFile, String baseName, Locale locale) throws MalformedURLException {
        URL sourceUrl;
        String directoryPath;

        int lastSlash = Math.max(urlOrFile.lastIndexOf('/'), urlOrFile.lastIndexOf('\\'));
        directoryPath = (lastSlash != -1) ? urlOrFile.substring(0, lastSlash + 1) : "./";

        try {
            sourceUrl = URI.create(directoryPath).toURL();
        } catch (IllegalArgumentException | MalformedURLException e) {
            File f = new File(directoryPath);
            if (!f.exists()) {
                f.mkdirs();
            }
            sourceUrl = f.toURI().toURL();
        }

        URL[] urls = {sourceUrl};
        URLClassLoader loader = new URLClassLoader(urls);
        try {
            return ResourceBundle.getBundle(baseName, locale, loader, NO_JVM_FALLBACK);
        } catch (MissingResourceException e) {
            return null;
        } finally {
            try {
                loader.close();
            } catch (java.io.IOException e) {
                LogAPI.warn("i18n", "[T10] Impossible de fermer le class loader de ressources pour " + baseName + " : " + e.getMessage());
            }
        }
    }

    /**
     * Cached by urlOrFile (same principle as BUNDLE_CACHE): without it, every call re-scanned
     * disk (File#listFiles), and getAvailableLocalesForRealm triggers several of these per
     * resumeAccount render — a hot path in production. Trade-off: a translation file added after
     * the first scan is only picked up on process restart.
     */
    private static final Map<String, List<Locale>> LOCALE_DISCOVERY_CACHE = new ConcurrentHashMap<>();

    public static List<Locale> discoverAvailableLocales(String urlOrFile) {
        if (urlOrFile == null || urlOrFile.isBlank()) {
            return List.of(DEFAULT_LOCALE);
        }
        return LOCALE_DISCOVERY_CACHE.computeIfAbsent(urlOrFile, i18n::scanAvailableLocales);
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

    /**
     * Intersection of two previously independent sources that could silently diverge:
     * 1. LocaleSupport#getAvailableLocales() — locales the realm declares as allowed;
     * 2. locales actually backed by real content — T10's internal "account" bundle plus each
     *    realm translation file (AppConfig#getTranslationFiles()).
     * A locale is only offered (e.g. in resumeAccount's selector) if BOTH declared AND backed by
     * a file — otherwise the selector could offer an untranslated language, or hide a translated
     * but undeclared one.
     */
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

        // Normalized before filtering, and de-duplicated after: a realm declaring both
        // Locale.FRANCE and Locale.CANADA_FRENCH is declaring French once, not twice, and both
        // used to be rejected outright for not matching a country-suffixed file name.
        List<Locale> accepted = declared.stream()
                .map(i18n::normalize)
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

    private static String getAppRoot() {
        String envPath = System.getenv("T10_DATA_DIR");
        if (envPath != null) return envPath;

        String os = System.getProperty("os.name").toLowerCase();
        if (os.contains("win")) {
            return System.getenv("ProgramData") + File.separator + "T10";
        } else {
            return "/var/lib/t10";
        }
    }

    public static String getPath(CommonDir pathEnum, @Nullable String nameFile) {
        if (nameFile == null) nameFile = "";
        return Path.of(getAppRoot(), pathEnum.getValue(), nameFile).toAbsolutePath().normalize().toString();
    }

    /**
     * Resolves (and caches) the {@link LocaleSupport} instance for a realm class. Returns
     * {@link java.util.Optional#empty()} if the class doesn't support LocaleSupport or
     * instantiation fails (a warning is logged once).
     */
    public static java.util.Optional<LocaleSupport> getLocaleSupport(Class<?> realmClass) {
        if (realmClass == null || !LocaleSupport.class.isAssignableFrom(realmClass)) {
            return java.util.Optional.empty();
        }
        return LOCALE_SUPPORT_CACHE.computeIfAbsent(realmClass, cls -> {
            try {
                // Note: if config can store the realm instance directly instead of
                // re-instantiating, prefer config.getRealmInstance()
                return java.util.Optional.of((LocaleSupport) cls.getDeclaredConstructor().newInstance());
            } catch (Exception e) {
                LogAPI.warn("i18n", "[T10] Impossible d'instancier la classe du realm [" + cls.getName() + "] pour LocaleSupport : " + e.getMessage());
                return java.util.Optional.empty();
            }
        });
    }

    public static Locale getLocale(@NonNull HttpSession session) {

        SecurityContext secContext = SecurityContext.getSecContext(session);
        String idUser = secContext.getUserId();
        if (idUser == null) {
            idUser = SecurityContext.getSharedUserId(session);
        }

        AppConfig config = AppContext.get().getConfig(secContext.getRealmId());
        if (config == null) {
            return DEFAULT_LOCALE;
        }

        // The SAME list the language picker offers (see getAvailableLocalesForRealm), not the
        // realm's raw declaration. Validating a saved preference against the raw list let a user
        // keep a language the picker had already rejected for having no translation behind it —
        // every label then rendered as its own key.
        List<Locale> available = getAvailableLocalesForRealm(config);

        // Direct service access (not Prefs.getPreferences) is deliberate: locale resolution
        // runs on every navigation — same rationale as PreferenceByContext.isDarkTheme.
        UserSettingRecord userSetting = AppContext.get().getUserSettingService().getUserSetting(idUser);
        if (userSetting != null) {
            // Normalized on read: preferences saved before bundles moved to language-only names
            // are stored as "fr-FR"/"en-US" and must keep working without a data migration.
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
     * <p>
     * A realm may perfectly well declare a default it has no translation for — nothing forces
     * {@code getDefaultLocale()} to appear in {@code getAvailableLocales()}, and nothing forces a
     * file to exist for it. Falling through to the first available language rather than honouring
     * that declaration keeps the page readable, which matters more than obeying a declaration
     * that cannot be met.
     */
    private static Locale realmDefaultLocale(AppConfig config, List<Locale> available) {
        Locale declaredDefault = getLocaleSupport(config.getRealmClass())
                .map(LocaleSupport::getDefaultLocale)
                .map(i18n::normalize)
                .orElse(null);

        if (declaredDefault != null && available.contains(declaredDefault)) {
            return declaredDefault;
        }
        return available.isEmpty() ? DEFAULT_LOCALE : available.get(0);
    }

    /**
     * Legacy shortcut: resolves the locale via UI.getCurrent() (implicit Vaadin context). Kept
     * as-is for compatibility with existing T10 view calls.
     */
    public String get(String nameFile, String key) {
        Locale currentLocale = DEFAULT_LOCALE;
        if (UI.getCurrent() != null && UI.getCurrent().getLocale() != null) {
            currentLocale = UI.getCurrent().getLocale();
        }
        return get(nameFile, key, currentLocale);
    }

    /**
     * Explicit-locale variant, for callers without an implicit Vaadin context (e.g.
     * Prefs.translate(), which resolves the locale via getLocale(HttpSession) rather than
     * UI.getCurrent()).
     */
    public String get(String nameFile, String key, Locale locale) {
        if (key == null || key.trim().isEmpty() || nameFile == null || nameFile.isBlank()) {
            return "";
        }

        // Normalized here too, not only in getLocale: this method is also reached from the
        // legacy UI.getCurrent() shortcut, where Vaadin hands over whatever the browser sent
        // (de-AT, fr-CA…) rather than a locale T10 resolved.
        Locale resolvedLocale = normalize(locale);
        if (resolvedLocale == null) {
            resolvedLocale = DEFAULT_LOCALE;
        }

        try {
            ResourceBundle resourceBundle = internaliseByProp(nameFile, resolvedLocale);
            return resourceBundle.getString(key);
        } catch (MissingResourceException e) {
            LogAPI.warn("i18n", String.format("Clé manquante: '%s' dans le fichier '%s_%s.properties'",
                    key, nameFile, resolvedLocale));
            return String.format("[%s: %s]", nameFile, key);
        } catch (Exception e) {
            LogAPI.error("i18n", "Erreur critique sur " + nameFile + " -> " + key);
            return "[Error]";
        }
    }
}
