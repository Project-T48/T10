package com.projectt48.T10.enums;

/** Why the key server did not do what T10 asked. */
public enum KeyServerProblem {
    /** No answer: stopped, wrong address, or its port closed. Tried again soon. */
    UNREACHABLE(true),
    /**
     * The secure channel was refused: wrong secret or zone, application revoked, or a zone key that is
     * not the one given to T10 — the server being perhaps another one.
     */
    REFUSED(false),
    /** The zone has no key of this kind, or the key that sealed is no longer accepted. */
    UNKNOWN_KEY(false),
    /** The server does not offer what T10 needs. */
    UNSUPPORTED(false),
    /** The server answered that it could not, its store being perhaps out of reach. Tried again soon. */
    SERVER_ERROR(true),
    /**
     * The server is not in question: this application could not seal or open by itself, most often for a
     * library too old (BouncyCastle before 1.85). The log says which.
     */
    LOCAL(false);

    private final boolean passing;

    KeyServerProblem(boolean passing) {
        this.passing = passing;
    }

    /** Whether it may pass by itself: somebody has to act otherwise. */
    public boolean isPassing() {
        return passing;
    }
}
