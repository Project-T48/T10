package com.projectt48.T10.exceptions;

/**
 * The realm creates an account only once its address is confirmed, and this session did not confirm it
 * (AddressConfirmation#confirmForRegistration).
 */
public class AddressNotConfirmedException extends IllegalStateException {

    public AddressNotConfirmedException(String realmId) {
        super("[T10] The realm " + realmId + " creates an account once its address is confirmed by the code sent to it.");
    }
}
