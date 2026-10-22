package com.projectt48.T10.records;

import jakarta.annotation.Nullable;

/**
 * One field of a configuration that changed: its value before and after, as text. A secret field
 * keeps neither — only that it changed.
 */
public record ConfigChange(String field, @Nullable String before, @Nullable String after, boolean secret) {

    /** A field whose values may be read. */
    public static ConfigChange of(String field, @Nullable Object before, @Nullable Object after) {
        return new ConfigChange(field, before == null ? null : String.valueOf(before),
                after == null ? null : String.valueOf(after), false);
    }

    /** A secret field that changed: written without its values. */
    public static ConfigChange secret(String field) {
        return new ConfigChange(field, null, null, true);
    }
}
