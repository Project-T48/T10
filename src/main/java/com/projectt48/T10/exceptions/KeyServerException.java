package com.projectt48.T10.exceptions;

import com.projectt48.T10.enums.KeyServerProblem;
import jakarta.annotation.Nullable;

/** The key server did not do what T10 asked, and why. */
public class KeyServerException extends RuntimeException {

    private final KeyServerProblem problem;

    public KeyServerException(KeyServerProblem problem, String message, @Nullable Throwable cause) {
        super(message, cause);
        this.problem = problem;
    }

    public KeyServerProblem problem() {
        return problem;
    }
}
