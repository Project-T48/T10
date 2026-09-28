package com.projectt48.T10.interfaces;

/**
 * Thrown when an account is created on an address that already belongs to an identity: joining it
 * is its owner's decision — a request they validate, or their own action while logged in — never
 * something decided from the address alone.
 */
public class AddressHasIdentityException extends IllegalArgumentException {
    public AddressHasIdentityException(String message) {
        super(message);
    }
}
