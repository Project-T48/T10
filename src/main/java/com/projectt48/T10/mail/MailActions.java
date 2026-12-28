package com.projectt48.T10.mail;

import com.projectt48.T10.context.AppContext;
import com.projectt48.T10.enums.MailType;
import com.projectt48.T10.exceptions.SecretRequiredException;
import com.projectt48.T10.functions.AdminAuditLogger;
import com.projectt48.T10.functions.ConfigChanges;
import com.projectt48.T10.functions.ConfigHistory;
import com.projectt48.T10.functions.I18n;
import com.projectt48.T10.functions.MailAddress;
import com.projectt48.T10.records.AppConfig;
import com.projectt48.T10.records.MailResult;
import com.projectt48.T10.records.MailServerSettings;
import com.projectt48.T10.internal.MailServerView;
import jakarta.annotation.Nullable;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.security.SecureRandom;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Base64;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.TreeSet;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.TimeUnit;

/**
 * The outgoing mail servers and the words of the messages, as the DevCenter's « Mail » screen changes
 * them: from the default realm only, like everything that concerns the installation
 * (GlobalSettingRefusedException otherwise). Recorded here, in the audit trail and the configuration
 * history — never the password, whose change alone is said.
 */
public final class MailActions {

    /** How long settings that worked may still be recorded without another trial. */
    private static final long TRIED_MS = TimeUnit.MINUTES.toMillis(30);
    private static final Map<String, Long> TRIED = new ConcurrentHashMap<>();
    private static final byte[] SALT = new SecureRandom().generateSeed(16);

    private MailActions() {
        // utility class
    }

    private static MailService mail() {
        return AppContext.get().getMailService();
    }

    private static MailServerDataBase store() {
        return mail().store();
    }

    private static void require(String fromRealmId, String what) {
        AppContext.get().requireGlobalSettingsOwner(fromRealmId, what);
    }

    // ===== Servers =====

    /** Every server recorded, with the realms that carry it. */
    public static List<MailServerView> servers(String fromRealmId) {
        require(fromRealmId, "Looking at the mail servers");
        Map<String, MailServerDataBase.Carried> carried = store().carried();
        List<MailServerView> views = new ArrayList<>();
        for (MailServerDataBase.Stored server : store().servers()) {
            Set<String> realms = new TreeSet<>();
            carried.forEach((realmId, what) -> {
                if (what.serverId().equals(server.serverId())) {
                    realms.add(realmId);
                }
            });
            views.add(new MailServerView(server.serverId(), server.settings().withPassword(null), server.password(),
                    realms));
        }
        return views;
    }

    /** The realms a server may be given to: every one that has accounts. */
    public static List<AppConfig> realms(String fromRealmId) {
        require(fromRealmId, "Looking at the mail servers");
        return AppContext.get().getAllConfigs().values().stream().filter(config -> !config.isTechnicalRealm()).toList();
    }

    /**
     * Sends a trial message with these settings; nothing is recorded.
     *
     * @param serverId the server being changed, null for a new one
     * @param settings a null password stands for the one recorded
     * @throws IllegalArgumentException settings that cannot be used, said why
     */
    public static MailResult tryServer(String fromRealmId, @Nullable String serverId, MailServerSettings settings,
                                       String recipient, Locale language) {
        require(fromRealmId, "Trying a mail server");
        MailServerSettings complete = completed(serverId, settings);
        String subject = MailTexts.delivered(fromRealmId, "T10MailTrialSubject", language);
        String text = MailTexts.delivered(fromRealmId, "T10MailTrialBody", language);
        MailResult result = mail().tryOut(complete, new OutgoingMail(recipient == null ? null : recipient.strip(),
                subject, text, MailHtml.page(subject, language.getLanguage(), MailHtml.paragraphs(text))));
        if (result.isAccepted()) {
            long now = System.currentTimeMillis();
            TRIED.values().removeIf(at -> now - at > TRIED_MS);
            TRIED.put(fingerprint(complete), now);
        }
        return result;
    }

    /** Whether these settings were accepted by a trial lately: what {@link #save} asks for. */
    public static boolean isTried(String fromRealmId, @Nullable String serverId, MailServerSettings settings) {
        require(fromRealmId, "Trying a mail server");
        Long at = TRIED.get(fingerprint(completed(serverId, settings)));
        return at != null && System.currentTimeMillis() - at <= TRIED_MS;
    }

    /**
     * Records a server once a trial went through, and has these realms carry it — taken from the one they
     * carried, if any; a realm no longer named carries none.
     *
     * @param serverId the server being changed, null for a new one
     * @return its identifier
     * @throws IllegalStateException no trial of these settings went through
     */
    public static String save(String fromRealmId, @Nullable String serverId, MailServerSettings settings,
                              Set<String> realms) {
        require(fromRealmId, "Changing the mail servers");
        MailServerSettings complete = completed(serverId, settings);
        Optional<MailServerDataBase.Stored> before = serverId == null ? Optional.empty() : store().server(serverId);
        boolean sameAsRecorded = before.isPresent() && before.get().passwordReads()
                && before.get().settings().equals(complete);
        if (!sameAsRecorded && !isTried(fromRealmId, serverId, settings)) {
            throw new IllegalStateException("[T10] Mail server not recorded: no trial message went through with these "
                    + "settings.");
        }
        Set<String> checked = checkedRealms(realms);
        String id = serverId != null ? serverId : UUID.randomUUID().toString();
        if (before.isEmpty()) {
            store().add(id, fromRealmId, complete);
        } else if (!sameAsRecorded) {
            store().update(id, complete);
        }
        mail().forgetDown(id);
        boolean passwordChanged = before.isPresent()
                && !java.util.Objects.equals(before.get().settings().password(), complete.password());
        String described = describe(complete);
        ConfigHistory.recordInstallation(ConfigChanges.of()
                .field("mailServer", before.map(stored -> describe(stored.settings())).orElse(""), described));
        AdminAuditLogger.record(fromRealmId, "mail.server.set", "server=" + id + ", " + described
                + (passwordChanged ? ", password changed" : ""));
        assign(fromRealmId, id, checked);
        return id;
    }

    private static Set<String> checkedRealms(Set<String> realms) {
        for (String realmId : realms) {
            if (!AppContext.get().isRealmRegistered(realmId) || AppContext.get().getConfig(realmId).isTechnicalRealm()) {
                throw new IllegalArgumentException("[T10] Realm unknown, or without accounts: " + realmId + ".");
            }
        }
        return new TreeSet<>(realms);
    }

    private static void assign(String fromRealmId, String serverId, Set<String> realms) {
        Map<String, MailServerDataBase.Carried> before = store().carried();
        for (String realmId : realms) {
            MailServerDataBase.Carried carried = before.get(realmId);
            if (carried == null || !carried.serverId().equals(serverId)) {
                store().carry(realmId, serverId);
                recordRealm(fromRealmId, realmId, hostOf(carried), hostOf(serverId));
            }
        }
        before.forEach((realmId, carried) -> {
            // A realm this start does not know keeps what it has: it was not on the screen.
            if (carried.serverId().equals(serverId) && !realms.contains(realmId)
                    && AppContext.get().isRealmRegistered(realmId)) {
                store().release(realmId);
                recordRealm(fromRealmId, realmId, hostOf(carried), "");
            }
        });
    }

    private static void recordRealm(String fromRealmId, String realmId, String before, String after) {
        ConfigHistory.record(realmId, ConfigChanges.of().field("mail", before, after));
        AdminAuditLogger.record(fromRealmId, after.isEmpty() ? "mail.realm.release" : "mail.realm.set",
                "realm=" + realmId + (after.isEmpty() ? "" : ", server=" + after));
    }

    private static String hostOf(@Nullable MailServerDataBase.Carried carried) {
        return carried == null ? "" : hostOf(carried.serverId());
    }

    private static String hostOf(String serverId) {
        return store().server(serverId).map(server -> describe(server.settings())).orElse(serverId);
    }

    /**
     * Forgets a server: the realms that carried it send no mail any more and go back to how they were
     * without — their rule about confirmed addresses included.
     */
    public static void remove(String fromRealmId, String serverId) {
        require(fromRealmId, "Removing a mail server");
        Optional<MailServerDataBase.Stored> before = store().server(serverId);
        if (before.isEmpty()) {
            return;
        }
        String described = describe(before.get().settings());
        assign(fromRealmId, serverId, Set.of());
        store().remove(serverId);
        mail().forgetDown(serverId);
        ConfigHistory.recordInstallation(ConfigChanges.of().field("mailServer", described, ""));
        AdminAuditLogger.record(fromRealmId, "mail.server.remove", "server=" + serverId + ", " + described);
    }

    /** Whether this realm asks for confirmed addresses. */
    public static boolean isAddressRequired(String fromRealmId, String realmId) {
        require(fromRealmId, "Looking at the mail servers");
        return Optional.ofNullable(store().carried().get(realmId)).map(MailServerDataBase.Carried::addressRequired)
                .orElse(false);
    }

    /**
     * Has this realm ask for confirmed addresses, or no longer.
     *
     * @return false when the realm carries no server: nothing could confirm them
     */
    public static boolean requireAddress(String fromRealmId, String realmId, boolean required) {
        require(fromRealmId, "Changing the rule about confirmed addresses");
        boolean before = isAddressRequired(fromRealmId, realmId);
        if (before == required) {
            return true;
        }
        if (!store().requireAddress(realmId, required)) {
            return false;
        }
        ConfigHistory.record(realmId, ConfigChanges.of().field("mail.addressRequired", before, required));
        AdminAuditLogger.record(fromRealmId, "mail.address.required", "realm=" + realmId + ", required=" + required);
        return true;
    }

    // ===== Words =====

    /** The languages this realm's messages are written in. */
    public static List<Locale> languages(String realmId) {
        return I18n.getAvailableLocalesForRealm(AppContext.get().getConfig(realmId));
    }

    /** Every text in force for this realm and language, by key: the one changed here, or the one delivered. */
    public static Map<String, String> texts(String fromRealmId, String realmId, Locale language) {
        require(fromRealmId, "Looking at the mail texts");
        Map<String, String> changed = store().texts(realmId, language.getLanguage());
        Map<String, String> texts = new LinkedHashMap<>();
        MailTexts.keys().forEach(key -> texts.put(key,
                Optional.ofNullable(changed.get(key)).orElseGet(() -> MailTexts.delivered(realmId, key, language))));
        return texts;
    }

    /** The keys of the texts changed here. */
    public static Set<String> changedTexts(String fromRealmId, String realmId, Locale language) {
        require(fromRealmId, "Looking at the mail texts");
        return new TreeSet<>(store().texts(realmId, language.getLanguage()).keySet());
    }

    /**
     * Records these texts — all of them, or none: every one is looked at before any is written. A text back
     * to the one delivered is no longer a change of its own.
     *
     * @return why each refused text is, by key — empty when they were recorded
     */
    public static Map<String, MailTexts.Problem> saveTexts(String fromRealmId, String realmId, Locale language,
                                                           Map<String, String> texts) {
        require(fromRealmId, "Changing the mail texts");
        Map<String, String> before = texts(fromRealmId, realmId, language);
        Map<String, MailTexts.Problem> problems = new LinkedHashMap<>();
        texts.forEach((key, value) -> {
            if (!MailTexts.keys().contains(key)) {
                throw new IllegalArgumentException("[T10] Unknown mail text: " + key + ".");
            }
            if (value != null && (value.equals(before.get(key)) || value.equals(MailTexts.delivered(realmId, key, language)))) {
                // Left as it was, or as the application delivers it: nothing to judge.
                return;
            }
            MailTexts.problem(key, value).ifPresent(problem -> problems.put(key, problem));
        });
        if (!problems.isEmpty()) {
            return problems;
        }
        Set<String> written = new TreeSet<>();
        texts.forEach((key, value) -> {
            String clean = value.strip().replace("\r\n", "\n");
            if (clean.equals(before.get(key))) {
                return;
            }
            if (clean.equals(MailTexts.delivered(realmId, key, language))) {
                store().removeText(realmId, language.getLanguage(), key);
            } else {
                store().saveText(realmId, language.getLanguage(), key, clean);
            }
            written.add(key);
        });
        if (!written.isEmpty()) {
            AdminAuditLogger.record(fromRealmId, "mail.texts.set", "realm=" + realmId + ", language="
                    + language.getLanguage() + ", texts=" + written);
        }
        return Map.of();
    }

    /** Gives this realm and language the delivered texts back — these ones. */
    public static void restoreTexts(String fromRealmId, String realmId, Locale language, Set<String> keys) {
        require(fromRealmId, "Restoring the mail texts");
        keys.forEach(key -> store().removeText(realmId, language.getLanguage(), key));
        AdminAuditLogger.record(fromRealmId, "mail.texts.restore", "realm=" + realmId + ", language="
                + language.getLanguage() + ", texts=" + new TreeSet<>(keys));
    }

    /**
     * A message as it would go, with made-up values.
     *
     * @param ownRefused why the version of the realm's class was set aside for T10's, null when it was not
     */
    public record Preview(String subject, String text, String html, @Nullable String ownRefused) {
    }

    public static Preview preview(String fromRealmId, String realmId, MailType type, Locale language) {
        require(fromRealmId, "Looking at a message");
        MailComposer.Composed composed = sample(realmId, type, "sample@example.com", language);
        return new Preview(composed.mail().subject(), composed.mail().text(), composed.mail().html(),
                composed.ownRefused());
    }

    /** Sends the same to an address of one's choice, by the server the realm carries. */
    public static MailResult sendPreview(String fromRealmId, String realmId, MailType type, Locale language,
                                         String recipient) {
        require(fromRealmId, "Trying a message");
        if (!MailAddress.isValid(recipient == null ? null : recipient.strip())) {
            return MailResult.of(com.projectt48.T10.enums.MailProblem.INVALID);
        }
        if (!mail().isAvailable(realmId)) {
            return MailResult.of(com.projectt48.T10.enums.MailProblem.NO_SERVER);
        }
        return mail().send(realmId, sample(realmId, type, recipient.strip(), language).mail());
    }

    private static MailComposer.Composed sample(String realmId, MailType type, String recipient, Locale language) {
        return mail().composer().compose(realmId, type, recipient, language, new MailData("Camille",
                type.carriesCode() ? "12345678" : null, MailCodes.MINUTES, Instant.now(), "Firefox · Linux", 5, true));
    }

    // ===== Seed =====

    /** Records a server given by a realm's class, or finds the one already recorded for the same — see MailSeed. */
    static String seed(String realmId, MailServerSettings given) {
        MailServerSettings settings = given.checked();
        requirePassword(settings);
        for (MailServerDataBase.Stored stored : store().servers()) {
            if (stored.settings().withPassword(null).equals(settings.withPassword(null))) {
                return stored.serverId();
            }
        }
        String serverId = UUID.randomUUID().toString();
        store().add(serverId, realmId, settings);
        return serverId;
    }

    // ===== Plumbing =====

    /** Checked, the recorded password in place of a null one. */
    private static MailServerSettings completed(@Nullable String serverId, MailServerSettings settings) {
        MailServerSettings checked = settings.checked();
        if (checked.username() != null && checked.password() == null && serverId != null) {
            MailServerSettings recorded = store().server(serverId).map(MailServerDataBase.Stored::settings).orElse(null);
            if (recorded != null && recorded.password() != null && !sameDestination(recorded, checked)) {
                throw new SecretRequiredException("[T10] The mail server's address changed: its password is asked again.");
            }
            checked = checked.withPassword(recorded == null ? null : recorded.password());
        }
        requirePassword(checked);
        return checked;
    }

    /** Whether a password recorded for one goes to the same place, as well protected, with the other. */
    private static boolean sameDestination(MailServerSettings recorded, MailServerSettings asked) {
        return recorded.host().equalsIgnoreCase(asked.host()) && recorded.port() == asked.port()
                && recorded.encryption() == asked.encryption();
    }

    private static void requirePassword(MailServerSettings settings) {
        if (settings.username() != null && settings.password() == null) {
            throw new IllegalArgumentException("[T10] Mail server password missing.");
        }
    }

    private static String describe(MailServerSettings settings) {
        return settings.host() + ":" + settings.port() + " " + settings.encryption() + ", from="
                + settings.senderAddress() + (settings.username() == null ? "" : ", user=" + settings.username());
    }

    private static String fingerprint(MailServerSettings settings) {
        try {
            MessageDigest sha = MessageDigest.getInstance("SHA-256");
            sha.update(SALT);
            sha.update((settings + "\n" + settings.senderName() + "\n" + settings.password())
                    .getBytes(StandardCharsets.UTF_8));
            return Base64.getEncoder().encodeToString(sha.digest());
        } catch (NoSuchAlgorithmException impossible) {
            throw new IllegalStateException(impossible);
        }
    }
}
