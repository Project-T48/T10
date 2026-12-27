package com.projectt48.T10.records;

import com.projectt48.T10.enums.MailOutcome;
import com.projectt48.T10.enums.MailProblem;
import jakarta.annotation.Nullable;

import java.io.Serializable;

/**
 * What became of a message.
 *
 * @param problem why it was not accepted, null when it was
 */
public record MailResult(MailOutcome outcome, @Nullable MailProblem problem) implements Serializable {

    public static final MailResult ACCEPTED = new MailResult(MailOutcome.ACCEPTED, null);

    public static MailResult of(MailProblem problem) {
        return new MailResult(problem.outcome(), problem);
    }

    public boolean isAccepted() {
        return outcome == MailOutcome.ACCEPTED;
    }
}
