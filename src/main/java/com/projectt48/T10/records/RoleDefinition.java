package com.projectt48.T10.records;

import java.util.LinkedHashSet;
import java.util.List;
import java.util.Objects;
import java.util.Set;

/**
 * One role: the translation key that names it, the permissions it gives, and the roles it includes
 * (whose permissions it gives too).
 *
 * <pre>{@code
 * RoleDefinition.of("HiFRoleModeration", "hif.message.supprimer", "hif.compte.avertir").includes("t10.membre")
 * }</pre>
 *
 * @param labelKey its translation key, {@code <Project><Something>}, in the five languages
 */
public record RoleDefinition(String labelKey, Set<String> permissions, Set<String> includes) {

    public RoleDefinition {
        Objects.requireNonNull(labelKey, "labelKey");
        permissions = Set.copyOf(new LinkedHashSet<>(permissions));
        includes = Set.copyOf(new LinkedHashSet<>(includes));
    }

    /** A role giving these permissions, including no other role yet. */
    public static RoleDefinition of(String labelKey, String... permissions) {
        return new RoleDefinition(labelKey, Set.of(permissions), Set.of());
    }

    /** The same role, also including these roles. */
    public RoleDefinition includes(String... roleIds) {
        Set<String> all = new LinkedHashSet<>(includes);
        all.addAll(List.of(roleIds));
        return new RoleDefinition(labelKey, permissions, all);
    }
}
