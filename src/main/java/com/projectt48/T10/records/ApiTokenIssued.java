package com.projectt48.T10.records;

/**
 * A freshly created API token: the secret in readable form, and the record describing it.
 *
 * @param token the complete value to present as a credential, "t10_&lt;publicId&gt;_&lt;secret&gt;"
 * @param info everything else about it, safe to store and display
 */
public record ApiTokenIssued(String token, ApiTokenInfo info) {
    /** Without its secrets: what is logged is read by others. */
    @Override
    public String toString() {
        return "ApiTokenIssued[token=" + (token == null ? "null" : "******") + ", info=" + info + "]";
    }
}
