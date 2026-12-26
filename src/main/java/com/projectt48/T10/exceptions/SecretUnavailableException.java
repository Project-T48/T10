package com.projectt48.T10.exceptions;

import jakarta.annotation.Nullable;

/**
 * A secret of the vault cannot be read or written for now: the key that seals it is not open, the key
 * server being out of reach or refusing (VaultProtection). An outage, answered as the database's own —
 * never a lost secret, and never one that is not configured.
 */
public class SecretUnavailableException extends DatabaseAccessException {

    public SecretUnavailableException(String message, @Nullable Throwable cause) {
        super(message, cause);
    }
}
