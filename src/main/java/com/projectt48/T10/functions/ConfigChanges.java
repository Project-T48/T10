package com.projectt48.T10.functions;

import com.projectt48.T10.records.ConfigChange;
import jakarta.annotation.Nullable;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Objects;

/** The fields a change of configuration touched, built field by field: an unchanged field is left out. */
public final class ConfigChanges {

    private final List<ConfigChange> changes = new ArrayList<>();

    private ConfigChanges() {
    }

    public static ConfigChanges of() {
        return new ConfigChanges();
    }

    /** This field, when its value differs. */
    public ConfigChanges field(String field, @Nullable Object before, @Nullable Object after) {
        if (!Objects.equals(text(before), text(after))) {
            changes.add(ConfigChange.of(field, before, after));
        }
        return this;
    }

    /** This secret field, when it differs — without its values. */
    public ConfigChanges secret(String field, @Nullable Object before, @Nullable Object after) {
        if (!Objects.equals(text(before), text(after))) {
            changes.add(ConfigChange.secret(field));
        }
        return this;
    }

    /** The fields whose value differs from one set of values to the other, in the order of after. */
    public static ConfigChanges between(Map<String, ?> before, Map<String, ?> after) {
        ConfigChanges changes = of();
        after.forEach((field, value) -> changes.field(field, before.get(field), value));
        return changes;
    }

    public ConfigChanges addAll(ConfigChanges others) {
        changes.addAll(others.changes);
        return this;
    }

    public boolean isEmpty() {
        return changes.isEmpty();
    }

    public List<ConfigChange> list() {
        return List.copyOf(changes);
    }

    private static String text(@Nullable Object value) {
        return value == null ? null : String.valueOf(value);
    }
}
