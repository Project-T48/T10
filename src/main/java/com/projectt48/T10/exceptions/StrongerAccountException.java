package com.projectt48.T10.exceptions;

/** An administrator acted on an account that holds more of T10's permissions than they do. */
public class StrongerAccountException extends IllegalArgumentException {

    public StrongerAccountException(String message) {
        super(message);
    }
}
