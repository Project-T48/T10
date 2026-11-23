package com.projectt48.T10.records;

import com.projectt48.T10.enums.Role;

import java.util.Locale;
import java.util.Set;

/**
 * Stable public view of a T10 user, for host projects integrating via
 * {@link com.projectt48.T10.api.Accounts}.
 *
 * @param language the language T10 serves this account on its realm (I18n#getLocale(String, String)): its saved
 * preference when the realm renders it, otherwise the realm's default — never null.
 * @param registrationComplete whether this account has answered everything its realm asks of it or offers it
 * (RegistrationStepsSupport): an optional step answered or skipped counts, one still pending does not.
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
