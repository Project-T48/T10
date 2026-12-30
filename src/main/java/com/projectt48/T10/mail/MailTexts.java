package com.projectt48.T10.mail;

import com.projectt48.T10.context.AppContext;
import com.projectt48.T10.enums.I18nName;
import com.projectt48.T10.enums.MailType;
import com.projectt48.T10.exceptions.DatabaseAccessException;
import com.projectt48.T10.functions.I18n;
import com.projectt48.T10.records.AppConfig;
import com.projectt48.logFacility.LogAPI;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * The words of T10's messages: those delivered with it, in the realm's bundle, and over them those a
 * developer changed on screen — plain text, by realm and by language. The code is never in them: T10
 * adds it itself, so no text can forget it.
 */
public final class MailTexts {

    /** What a changed text may not be. */
    public enum Problem { EMPTY, TOO_LONG, MARKUP, CONTROL_CHARACTER, UNKNOWN_VARIABLE, MISSING_VARIABLE }

    /** The words every message with a code, or every alert, shares. */
    static final String GREETING = "T10MailGreeting";
    static final String CODE_VALIDITY = "T10MailCodeValidity";
    static final String CODE_PAGE = "T10MailCodePage";
    static final String CODE_IGNORE = "T10MailCodeIgnore";
    static final String ALERT_DETAIL = "T10MailAlertDetail";
    static final String ALERT_NOT_YOU = "T10MailAlertNotYou";
    static final String FOOTER = "T10MailFooter";

    private static final List<String> SHARED = List.of(GREETING, CODE_VALIDITY, CODE_PAGE, CODE_IGNORE, ALERT_DETAIL,
            ALERT_NOT_YOU, FOOTER);
    private static final int MAX_LENGTH = 1500;
    private static final int MAX_SUBJECT = 150;
    /** What T10 fills in, in braces. The list is T10's alone: nobody adds to it. */
    static final Set<String> VARIABLES = Set.of("realm", "name", "minutes", "date", "device", "count");
    private static final Pattern VARIABLE = Pattern.compile("\\{([^{}]*)}");

    private final MailServerDataBase store;

    MailTexts(MailServerDataBase store) {
        this.store = store;
    }

    public static String subjectKey(MailType type) {
        return keyOf(type) + "Subject";
    }

    public static String bodyKey(MailType type) {
        return keyOf(type) + "Body";
    }

    /** CONFIRM_ADDRESS is T10MailConfirmAddress. */
    private static String keyOf(MailType type) {
        StringBuilder key = new StringBuilder("T10Mail");
        for (String word : type.name().split("_")) {
            key.append(word.charAt(0)).append(word.substring(1).toLowerCase(Locale.ROOT));
        }
        return key.toString();
    }

    /** The shared words this message uses. */
    public static List<String> sharedKeys(MailType type) {
        return type.carriesCode() ? List.of(GREETING, CODE_VALIDITY, CODE_PAGE, CODE_IGNORE, FOOTER)
                : List.of(GREETING, ALERT_DETAIL, ALERT_NOT_YOU, FOOTER);
    }

    /** Every text a developer may change, message by message, the shared ones last. */
    public static List<String> keys() {
        List<String> keys = new ArrayList<>();
        MailType.ofT10().forEach(type -> {
            keys.add(subjectKey(type));
            keys.add(bodyKey(type));
        });
        keys.addAll(SHARED);
        return keys;
    }

    /** A variable a text may name; {@code required} when the text says nothing useful without it. */
    public record Variable(String name, boolean required) {
    }

    /** The variables that mean something in this text — elsewhere they would be empty, or a zero. */
    public static List<Variable> variables(String key) {
        Variable realm = new Variable("realm", false);
        return switch (key) {
            case GREETING -> List.of(new Variable("name", true), realm);
            case CODE_VALIDITY -> List.of(new Variable("minutes", true), realm);
            case ALERT_DETAIL -> List.of(new Variable("date", true), new Variable("device", true), realm);
            case ALERT_NOT_YOU -> List.of(realm, new Variable("name", false), new Variable("date", false),
                    new Variable("device", false));
            case CODE_PAGE, CODE_IGNORE, FOOTER -> List.of(realm);
            default -> ofMessage(key);
        };
    }

    /** Those of a message's own subject or body. */
    private static List<Variable> ofMessage(String key) {
        MailType type = MailType.ofT10().stream()
                .filter(one -> key.equals(subjectKey(one)) || key.equals(bodyKey(one))).findFirst()
                .orElseThrow(() -> new IllegalArgumentException("[T10] Unknown mail text: " + key + "."));
        List<Variable> variables = new ArrayList<>(List.of(new Variable("realm", false)));
        if (type != MailType.CONFIRM_ADDRESS) {
            // An address may be confirmed before there is an account, hence a name.
            variables.add(new Variable("name", false));
        }
        if (type.carriesCode()) {
            variables.add(new Variable("minutes", false));
        } else {
            variables.add(new Variable("date", false));
            variables.add(new Variable("device", false));
        }
        if (type == MailType.FAILED_LOGINS) {
            variables.add(new Variable("count", key.equals(bodyKey(type))));
        }
        return List.copyOf(variables);
    }

    public static boolean isSubject(String key) {
        return key.endsWith("Subject");
    }

    /** Why this text is refused, empty when it is good. */
    public static Optional<Problem> problem(String key, String value) {
        Optional<Problem> shape = shapeProblem(key, value);
        if (shape.isPresent()) {
            return shape;
        }
        List<String> named = namedIn(value);
        List<Variable> variables = variables(key);
        if (!variables.stream().map(Variable::name).toList().containsAll(named)) {
            return Optional.of(Problem.UNKNOWN_VARIABLE);
        }
        return variables.stream().allMatch(variable -> !variable.required() || named.contains(variable.name()))
                ? Optional.empty() : Optional.of(Problem.MISSING_VARIABLE);
    }

    private static Optional<Problem> shapeProblem(String key, String value) {
        if (value == null || value.isBlank()) {
            return Optional.of(Problem.EMPTY);
        }
        if (value.length() > (isSubject(key) ? MAX_SUBJECT : MAX_LENGTH)) {
            return Optional.of(Problem.TOO_LONG);
        }
        if (value.indexOf('<') >= 0 || value.indexOf('>') >= 0) {
            return Optional.of(Problem.MARKUP);
        }
        boolean lines = !isSubject(key);
        if (value.chars().anyMatch(c -> Character.isISOControl(c) && !(lines && (c == '\n' || c == '\r')))) {
            return Optional.of(Problem.CONTROL_CHARACTER);
        }
        return Optional.empty();
    }

    /** The names written between braces, in order. */
    private static List<String> namedIn(String value) {
        return VARIABLE.matcher(value).results().map(found -> found.group(1)).toList();
    }

    /**
     * Whether a recorded text can go out. Less strict than {@link #problem}: one recorded before each text
     * had its own variables stays the developer's.
     */
    private static boolean canBeSent(String key, String value) {
        return shapeProblem(key, value).isEmpty() && VARIABLES.containsAll(namedIn(value));
    }

    /** The text delivered: the realm's own bundle's when it has the key, T10's otherwise. */
    public static String delivered(String realmId, String key, Locale language) {
        AppConfig config = AppContext.get().getConfig(realmId);
        String own = I18n.bundleFor(config, I18nName.account.getValue());
        String bundle = I18n.getInstance().hasKey(own, key, language) ? own : I18nName.account.getValue();
        return I18n.getInstance().get(bundle, key, language);
    }

    /** The texts changed on screen — none, and said, when they cannot be read: the delivered ones serve. */
    Map<String, String> changed(String realmId, Locale language) {
        try {
            return store.texts(realmId, language.getLanguage());
        } catch (DatabaseAccessException unreadable) {
            LogAPI.warnFor("T10", "MailTexts", "[T10] Mail texts of the realm " + realmId + " unreadable: the delivered ones "
                    + "are used.");
            return Map.of();
        }
    }

    /** One text in force, its variables filled; a text recorded that is no longer good is left aside. */
    static String fill(String realmId, String key, Locale language, Map<String, String> changed,
                       Map<String, String> values) {
        String text = Optional.ofNullable(changed.get(key)).filter(own -> canBeSent(key, own))
                .orElseGet(() -> delivered(realmId, key, language));
        Matcher variables = VARIABLE.matcher(text);
        // One pass: a value holding braces is never read as a variable.
        return variables.replaceAll(found -> Matcher.quoteReplacement(
                values.getOrDefault(found.group(1), VARIABLES.contains(found.group(1)) ? "" : found.group())));
    }
}
