package com.projectt48.T10.records;

/**
 * The account that was just created, handed to a step the realm declared (see
 * RegistrationStepsSupport).
 */
public record NewAccount(String realmId, String idUser, String email, String username) {
}
