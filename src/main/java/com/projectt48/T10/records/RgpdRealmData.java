package com.projectt48.T10.records;

import com.projectt48.T10.enums.RgpdCategory;
import com.projectt48.T10.enums.Role;
import com.projectt48.globalEncryptCore.enumClass.enumLevel;
import com.projectt48.globalEncryptCore.enumClass.enumTypeHash;

import java.io.Serializable;
import java.util.List;
import java.util.Set;

/**
 * One realm's worth of idUser's data, for GDPR export (see Rgpd#export) — one instance per realm
 * the user is linked to.
 */
public record RgpdRealmData(String idUser,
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
                   UserSettings settingRecord,
                   List<OidcLink> oidcLinks) implements Serializable {

    /** Starts an entry from the parts that are always present, whatever was selected. */
    public static Builder builder(String idUser, String idRealm,
                                  Set<RgpdCategory> includedCategories,
                                  Set<RgpdCategory> omittedCategories) {
        return new Builder(idUser, idRealm, includedCategories, omittedCategories);
    }

    /** Sets only what the export actually carries. */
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
        private UserSettings settingRecord;
        private List<OidcLink> oidcLinks;

        private Builder(String idUser, String idRealm,
                        Set<RgpdCategory> includedCategories, Set<RgpdCategory> omittedCategories) {
            this.idUser = idUser;
            this.idRealm = idRealm;
            this.includedCategories = includedCategories;
            this.omittedCategories = omittedCategories;
        }

        /** {@link RgpdCategory#IDENTITY}. */
        public Builder identity(String email, String username) {
            return identity(email, username, List.of());
        }

        /** Same, with the provider identities that sign in to the account. */
        public Builder identity(String email, String username, List<OidcLink> oidcLinks) {
            this.email = email;
            this.username = username;
            this.oidcLinks = List.copyOf(oidcLinks);
            return this;
        }

        /**
         * {@link RgpdCategory#AUTHENTICATION} — the shape of the credentials, never a credential.
         */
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
        public Builder preferences(UserSettings settingRecord) {
            this.settingRecord = settingRecord;
            return this;
        }

        public RgpdRealmData build() {
            return new RgpdRealmData(idUser, idRealm, includedCategories, omittedCategories,
                    email, levelPasswordCrypt, algoPasswordHashType, otp, username,
                    roles, numberOfKey, apiTokens, settingRecord, oidcLinks);
        }
    }
}
