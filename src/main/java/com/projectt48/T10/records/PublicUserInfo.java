package com.projectt48.T10.records;

import com.projectt48.T10.enums.Role;

import java.util.Locale;
import java.util.Set;

/**
 * Stable public view of a T10 user, for host projects integrating via {@link com.projectt48.T10.api.Accounts}.
 * Deliberately decoupled from internal storage types (RecordUserConnect, UserDataBase, etc.) —
 * this record's shape is the public contract and must not change with internal T10 refactors.
 *
 * darkTheme/language are intentionally global (not realm-scoped): see SecurityContext /
 * PreferenceByContext — a given idUser shares these two settings across all its realms.
 */
public record PublicUserInfo(
        String idUser,
        String realmId,
        String username,
        Set<Role> roles,
        boolean darkTheme,
        Locale language
) {
}
