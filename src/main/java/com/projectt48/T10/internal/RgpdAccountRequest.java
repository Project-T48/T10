package com.projectt48.T10.internal;

import jakarta.annotation.Nullable;

import java.io.Serializable;

/** An account request kept for the address, as a GDPR export says it — never its document. */
public record RgpdAccountRequest(String idRequest, @Nullable String username, @Nullable String browser, String owner,
                                 String administrator, long filedAt) implements Serializable {
}
