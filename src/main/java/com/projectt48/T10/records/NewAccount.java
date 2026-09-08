package com.projectt48.T10.records;

/**
 * The account that was just created, handed to the host's optional post-registration step (see
 * AccountCreationSupport).
 * <p>
 * Carries no password and no OTP secret: the step runs after registration succeeded, so it has
 * no reason to see either, and passing them would put credentials into host code that does not
 * need them. {@code idUser} is the durable global identity — the key to attach host-side profile
 * data to, not the username, which the account holder can change later.
 */
public record NewAccount(String realmId, String idUser, String email, String username) {
}
