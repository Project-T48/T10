package com.projectt48.T10.exceptions;

/**
 * Thrown by OidcService when code exchange, JWKS retrieval, or ID token verification fails (bad
 * issuer/audience/nonce/expiration/signature, unsupported algorithm, network error).
 */
public class OidcVerificationException extends RuntimeException {
    public OidcVerificationException(String message) {
        super(message);
    }

    public OidcVerificationException(String message, Throwable cause) {
        super(message, cause);
    }
}
