package com.projectt48.T10.records;

import com.projectt48.T10.enums.RgpdCategory;
import com.projectt48.T10.enums.Role;
import com.projectt48.globalEncryptCore.enumClass.enumLevel;
import com.projectt48.globalEncryptCore.enumClass.enumTypeHash;

import java.io.Serializable;
import java.util.List;
import java.util.Set;

/**
 * One realm's worth of idUser's data, for GDPR export (see Rgpd#getDataRGPJ) — one instance per
 * realm the user is linked to.
 *
 * <h2>What it never contains</h2>
 * State what exists and in what shape, never the secret itself: the hash algorithm and level but
 * not the hash, {@code numberOfKey} but not the rescue keys, a token's label and dates but not the
 * token. {@code apiTokens} is the only entry carrying detail rather than a count, because unlike
 * rescue keys a token is named by its owner and records when it was last used — authored and
 * behavioural data a count could not represent.
 *
 * <h2>Why it says what it left out</h2>
 * An export can be narrowed to a subset of {@link RgpdCategory} — data minimisation matters when
 * the document is going to a third party. {@code includedCategories} and {@code omittedCategories}
 * are therefore part of the document itself, not metadata around it: <b>a partial export that does
 * not say it is partial reads exactly like a complete one</b>, and whoever receives it cannot tell.
 * <p>
 * Both lists are on every entry rather than in a single header, so a row stays self-describing if
 * the document is split, quoted or read one record at a time — and so the statement survives every
 * format ModelUnify emits, CSV included, which has nowhere to put a header.
 * <p>
 * A field belonging to an omitted category is null (or absent): not-exported, never
 * empty-because-there-is-nothing. The two lists are what separate those two meanings.
 *
 * <h2>Build it with {@link #builder}</h2>
 * The canonical constructor takes thirteen positional arguments and grows with every category
 * added. The builder exists so an omitted category is expressed by <b>not setting the field</b>,
 * which is what omission actually means — rather than by passing an explicit null, which is six
 * chances to null the wrong one. The four arguments the builder demands up front are the four that
 * are never omitted: without them the document could not be attributed, or could not state its own
 * completeness.
 */
public record RGPD(String idUser,
                   String idRealm,
                   Set<RgpdCategory> includedCategories,
                   Set<RgpdCategory> omittedCategories,
                   String email,
                   enumLevel levelPasswordCrypt,
                   enumTypeHash algoPasswordHashType,
                   Boolean otp,
                   String username,
                   Set<Role> roles,
                   Integer numberOfKey,
                   List<ApiTokenExport> apiTokens,
                   UserSettingRecord settingRecord) implements Serializable {

    /**
     * Starts an entry from the parts that are always present, whatever was selected.
     */
    public static Builder builder(String idUser, String idRealm,
                                  Set<RgpdCategory> includedCategories,
                                  Set<RgpdCategory> omittedCategories) {
        return new Builder(idUser, idRealm, includedCategories, omittedCategories);
    }

    /**
     * Sets only what the export actually carries. Anything never set stays null, which the entry's
     * {@code omittedCategories} is what explains.
     */
    public static final class Builder {

        private final String idUser;
        private final String idRealm;
        private final Set<RgpdCategory> includedCategories;
        private final Set<RgpdCategory> omittedCategories;

        private String email;
        private enumLevel levelPasswordCrypt;
        private enumTypeHash algoPasswordHashType;
        private Boolean otp;
        private String username;
        private Set<Role> roles;
        private Integer numberOfKey;
        private List<ApiTokenExport> apiTokens;
        private UserSettingRecord settingRecord;

        private Builder(String idUser, String idRealm,
                        Set<RgpdCategory> includedCategories, Set<RgpdCategory> omittedCategories) {
            this.idUser = idUser;
            this.idRealm = idRealm;
            this.includedCategories = includedCategories;
            this.omittedCategories = omittedCategories;
        }

        /** {@link RgpdCategory#IDENTITY}. */
        public Builder identity(String email, String username) {
            this.email = email;
            this.username = username;
            return this;
        }

        /** {@link RgpdCategory#AUTHENTICATION} — the shape of the credentials, never a credential. */
        public Builder authentication(enumLevel level, enumTypeHash algo, boolean otp) {
            this.levelPasswordCrypt = level;
            this.algoPasswordHashType = algo;
            this.otp = otp;
            return this;
        }

        /** {@link RgpdCategory#ROLES}. */
        public Builder roles(Set<Role> roles) {
            this.roles = roles;
            return this;
        }

        /** {@link RgpdCategory#RESCUE_KEYS} — how many remain, never which. */
        public Builder rescueKeyCount(int numberOfKey) {
            this.numberOfKey = numberOfKey;
            return this;
        }

        /** {@link RgpdCategory#API_TOKENS}. */
        public Builder apiTokens(List<ApiTokenExport> apiTokens) {
            this.apiTokens = apiTokens;
            return this;
        }

        /** {@link RgpdCategory#PREFERENCES}. */
        public Builder preferences(UserSettingRecord settingRecord) {
            this.settingRecord = settingRecord;
            return this;
        }

        public RGPD build() {
            return new RGPD(idUser, idRealm, includedCategories, omittedCategories,
                    email, levelPasswordCrypt, algoPasswordHashType, otp, username,
                    roles, numberOfKey, apiTokens, settingRecord);
        }
    }
}
