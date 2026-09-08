package com.projectt48.T10.records;

/**
 * A freshly created API token: the secret in readable form, and the record describing it.
 * <p>
 * <b>{@code token} is returned once and never again.</b> Only its hash is stored, so nothing —
 * not T10, not an administrator, not the database — can produce it a second time. A caller that
 * fails to hand it to its owner right here has issued a token nobody can use, and the only repair
 * is to revoke it and create another.
 *
 * @param token the complete value to present as a credential, "t10_&lt;publicId&gt;_&lt;secret&gt;"
 * @param info  everything else about it, safe to store and display
 */
public record ApiTokenIssued(String token, ApiTokenInfo info) {
}
