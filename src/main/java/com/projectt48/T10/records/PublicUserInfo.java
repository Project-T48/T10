package com.projectt48.T10.records;

import com.projectt48.T10.enums.Role;

import java.util.Locale;
import java.util.Set;

/**
 * Stable public view of a T10 user, for host projects integrating via
 * {@link com.projectt48.T10.api.Accounts}.
 *
 * @param registrationComplete whether this account has answered everything its realm asks of it
 * (RegistrationStepsSupport).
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
