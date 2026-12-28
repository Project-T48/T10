package com.projectt48.T10.internal;

import jakarta.annotation.Nullable;

import java.io.Serializable;

/** A passkey as a GDPR export says it: its name and its dates, never its key. */
public record RgpdPasskey(String label, long registeredAt, @Nullable Long revokedAt) implements Serializable {
}
