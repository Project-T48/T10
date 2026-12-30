package com.projectt48.T10.mail;

import com.projectt48.T10.context.AppContext;
import com.projectt48.T10.enums.MailType;
import com.projectt48.T10.functions.Definitions;
import com.projectt48.T10.interfaces.MailSupport;
import com.projectt48.T10.records.AppConfig;
import com.projectt48.T10.records.MailRequest;
import com.projectt48.T10.records.MailVersion;
import com.projectt48.logFacility.LogAPI;
import jakarta.annotation.Nullable;

import java.net.URI;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import java.time.format.FormatStyle;
import java.util.HashMap;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;

/**
 * Writes a message: T10's words, in the realm's own version when its class gives one (MailSupport) and
 * that version can be sent — otherwise in T10's, so that no template error ever keeps a code from
 * whoever waits for it.
 */
final class MailComposer {

    private final MailTexts texts;

    MailComposer(MailTexts texts) {
        this.texts = texts;
    }

    /**
     * @param ownRefused why the realm's version was set aside, null when it was used or gave none — for
     * the preview to say it
     */
    record Composed(OutgoingMail mail, @Nullable String ownRefused) {
    }

    /** What the realm's class says of its mail, if anything. */
    static Optional<MailSupport> supportOf(String realmId) {
        AppConfig config = AppContext.get().getConfig(realmId);
        return config.getRealmClass() != null && Definitions.of(config.getRealmClass()) instanceof MailSupport support
                ? Optional.of(support) : Optional.empty();
    }

    /** One of T10's messages. */
    Composed compose(String realmId, MailType type, String to, Locale language, MailData data) {
        String realmName = nameOf(realmId);
        Map<String, String> values = new HashMap<>();
        values.put("realm", realmName);
        values.put("name", oneLine(data.name()));
        values.put("minutes", String.valueOf(data.codeMinutes()));
        values.put("date", DateTimeFormatter.ofLocalizedDateTime(FormatStyle.LONG, FormatStyle.SHORT)
                .withLocale(language).withZone(ZoneId.systemDefault()).format(data.at()));
        values.put("device", data.device() == null ? "—" : oneLine(data.device()));
        values.put("count", String.valueOf(data.failures()));
        Map<String, String> changed = texts.changed(realmId, language);

        String subject = oneLine(MailTexts.fill(realmId, MailTexts.subjectKey(type), language, changed, values));
        String said = data.name() == null ? "" : MailTexts.fill(realmId, MailTexts.GREETING, language, changed, values) + "\n\n";
        said += MailTexts.fill(realmId, MailTexts.bodyKey(type), language, changed, values);
        String link = data.code() == null ? null : codePage(realmId);
        String after;
        if (data.code() != null) {
            after = MailTexts.fill(realmId, MailTexts.CODE_VALIDITY, language, changed, values)
                    + "\n\n" + MailTexts.fill(realmId, MailTexts.CODE_IGNORE, language, changed, values);
        } else {
            said += "\n\n" + MailTexts.fill(realmId, MailTexts.ALERT_DETAIL, language, changed, values);
            after = MailTexts.fill(realmId, MailTexts.ALERT_NOT_YOU, language, changed, values);
        }
        String linkLabel = link == null ? null : MailTexts.fill(realmId, MailTexts.CODE_PAGE, language, changed, values);
        String footer = MailTexts.fill(realmId, MailTexts.FOOTER, language, changed, values);

        String text = said + "\n\n" + (data.code() == null ? "" : data.code() + "\n\n")
                + (link == null ? "" : linkLabel + " " + link + "\n\n") + after + "\n\n" + footer + "\n";
        String content = MailHtml.paragraphs(said) + (data.code() == null ? "" : MailHtml.code(data.code()))
                + (link == null ? "" : MailHtml.link(link, linkLabel)) + MailHtml.paragraphs(after)
                + MailHtml.small(footer);
        OutgoingMail own = new OutgoingMail(to, subject, text,
                MailHtml.page(subject, language.getLanguage(), content));

        Optional<MailSupport> support = supportOf(realmId);
        if (support.isEmpty()) {
            return new Composed(own, null);
        }
        MailRequest request = new MailRequest(type, realmId, realmName, language, escaped(data.name()), data.name(),
                data.code(), data.codeMinutes(), link, data.at(), escaped(data.device()), data.device(),
                data.failures(), subject, said + "\n\n" + after, data.sample());
        try {
            MailVersion version = support.get().mail(request);
            if (version == null) {
                return new Composed(own, null);
            }
            return new Composed(inVersion(version, own, content, data.code()), null);
        } catch (RuntimeException | LinkageError failure) {
            // Not the exception's own text in the log: a template's error may quote the code.
            String why = failure instanceof RefusedVersion ? failure.getMessage() : failure.getClass().getName();
            LogAPI.warnFor("T10", "MailComposer", "[T10] The realm " + realmId + "'s own version of the message " + type
                    + " cannot be sent (" + why + "): T10's is used.");
            return new Composed(own, why);
        }
    }

    /** A message of the application: wrapped when the realm wraps its mail, sent as it is otherwise. */
    OutgoingMail application(String realmId, String to, String subject, @Nullable String text, @Nullable String html,
                             Locale language) {
        String words = text != null ? text : MailHtml.toText(html);
        OutgoingMail plain = new OutgoingMail(to, subject, words, html);
        Optional<MailSupport> support = supportOf(realmId);
        if (support.isEmpty()) {
            return plain;
        }
        try {
            MailVersion version = support.get().mail(new MailRequest(MailType.APPLICATION, realmId, nameOf(realmId),
                    language, null, null, null, 0, null, java.time.Instant.now(), null, null, 0, subject, words, false));
            if (version == null || !version.isWrapping()) {
                return plain;
            }
            return new OutgoingMail(to, subject, words, version.before()
                    + (html != null ? html : MailHtml.paragraphs(words)) + version.after());
        } catch (RuntimeException | LinkageError failure) {
            LogAPI.warnFor("T10", "MailComposer", "[T10] The realm " + realmId + "'s wrapping failed ("
                    + failure.getClass().getName() + "): the message goes as it was given.");
            return plain;
        }
    }

    private static OutgoingMail inVersion(MailVersion version, OutgoingMail own, String content, @Nullable String code) {
        if (version.isWrapping()) {
            return new OutgoingMail(own.to(), own.subject(), own.text(), version.before() + content + version.after());
        }
        String html = version.html() == null || version.html().isBlank() ? null : version.html();
        String text = version.text() == null || version.text().isBlank() ? null : version.text();
        if (html == null && text == null) {
            throw new RefusedVersion("empty");
        }
        if (version.subject() == null || version.subject().isBlank()) {
            throw new RefusedVersion("no subject");
        }
        if (version.subject().chars().anyMatch(Character::isISOControl)) {
            throw new RefusedVersion("line break in the subject");
        }
        if (text == null) {
            text = MailHtml.toText(html);
        }
        if (code != null && (!text.contains(code) || html != null && !MailHtml.toText(html).contains(code))) {
            throw new RefusedVersion("the code is not in it");
        }
        return new OutgoingMail(own.to(), version.subject().strip(), text, html);
    }

    /** Said in T10's own words: safe to log. */
    private static final class RefusedVersion extends RuntimeException {
        RefusedVersion(String why) {
            super(why);
        }
    }

    /** The page declared, when it can be linked to: https, or http on this machine. */
    private static @Nullable String codePage(String realmId) {
        String page;
        try {
            page = supportOf(realmId).map(MailSupport::codePage).orElse(null);
        } catch (RuntimeException failure) {
            page = null;
        }
        if (page == null || page.isBlank()) {
            return null;
        }
        try {
            URI address = URI.create(page.strip());
            boolean local = "localhost".equals(address.getHost()) || "127.0.0.1".equals(address.getHost());
            if (address.getHost() != null && ("https".equalsIgnoreCase(address.getScheme())
                    || local && "http".equalsIgnoreCase(address.getScheme()))) {
                return address.toString();
            }
        } catch (IllegalArgumentException unreadable) {
            // Said below.
        }
        LogAPI.warnFor("T10", "MailComposer", "[T10] codePage() of the realm " + realmId + " is not a full https address: the "
                + "message goes without a link.");
        return null;
    }

    private static String nameOf(String realmId) {
        String name = AppContext.get().getConfig(realmId).getAppName();
        return oneLine(name == null || name.isBlank() ? realmId : name);
    }

    private static @Nullable String escaped(@Nullable String value) {
        return value == null ? null : MailHtml.escape(value);
    }

    private static String oneLine(@Nullable String value) {
        return value == null ? "" : value.replaceAll("\\p{Cntrl}+", " ").strip();
    }
}
