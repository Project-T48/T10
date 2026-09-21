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
 *
 * @param registrationComplete whether this account has answered everything its realm asks of it
 *                             (RegistrationStepsSupport). <b>An account may exist and not be
 *                             usable</b>: T10's own filters already refuse it every private page
 *                             and every servlet, but a host reading this record would otherwise
 *                             see an ordinary account and have no way to know. It travels with the
 *                             record rather than sitting behind a method nobody thinks to call —
 *                             what can be misread has to be said where it is read
 */
public record PublicUserInfo(
        String idUser,
        String realmId,
        String username,
        Set<Role> roles,
        boolean darkTheme,
        Locale language,
        boolean registrationComplete
) {
}
