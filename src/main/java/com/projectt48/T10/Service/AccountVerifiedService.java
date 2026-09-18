package com.projectt48.T10.Service;

import com.projectt48.T10.db.AccountDbManager;
import com.projectt48.T10.db.AccountVerifiedDbManager;
import com.projectt48.T10.enums.Length;
import com.projectt48.T10.enums.StatusAccountInVerify;
import com.projectt48.T10.functions.IdUtil;
import com.projectt48.T10.records.AccountCheckVerif;

import java.util.List;
import java.util.Optional;

/**
 * Service pour gérer le processus de vérification des comptes (confAccountBlobVerif).
 * Encapsule l'accès aux données via {@link AccountVerifiedDbManager}.
 */
public class AccountVerifiedService {

    private final AccountVerifiedDbManager accountVerifiedRepository;

    public AccountVerifiedService(AccountDbManager dbManager) {
        this.accountVerifiedRepository = new AccountVerifiedDbManager(dbManager);
    }

    public String createVerificationRequest(String email, String blob) {
        if (email == null || email.isBlank()) throw new IllegalArgumentException("email null or blank");
        if (blob == null || blob.isBlank()) throw new IllegalArgumentException("blob null or blank");

        long epochMillis = System.currentTimeMillis();
        String idRequest = IdUtil.generate(Length.idMedium);
        StatusAccountInVerify statusAccountInVerify = StatusAccountInVerify.noVerified;

        AccountCheckVerif accountCheckVerif = new AccountCheckVerif(idRequest, email, blob, statusAccountInVerify, epochMillis, (long) -1);
        accountVerifiedRepository.insert(accountCheckVerif);
        return idRequest;
    }

    public Optional<StatusAccountInVerify> getStatus(String email, String idRequest) {
        return accountVerifiedRepository.findStatus(email, idRequest);
    }

    public Optional<AccountCheckVerif> getRecordNoBlob(String email, String idRequest) {
        return accountVerifiedRepository.findRecordNoBlob(email, idRequest);
    }

    public List<AccountCheckVerif> getAllRecordsNoBlobForEmail(String email) {
        return accountVerifiedRepository.findListRecordNoBlob(email);
    }

    public void updateLastModification(String idRequest, String email) {
        long epochMillis = System.currentTimeMillis();
        accountVerifiedRepository.updateLastModif(idRequest, email, epochMillis);
    }

    public void updateStatus(String idRequest, String email, StatusAccountInVerify statusAccountInVerify) {
        accountVerifiedRepository.updateStatut(idRequest, email, statusAccountInVerify);
    }

    public Optional<String> consumeBlob(String idRequest, String email) {
        return accountVerifiedRepository.selectAndDeleteBlob(idRequest, email);
    }

    public void deleteVerificationRequest(String idRequest, String email) {
        accountVerifiedRepository.deleteOneEntry(idRequest, email);
    }

    public void deleteAllVerificationRequestsForEmail(String email) {
        accountVerifiedRepository.deleteAllEntryForEmail(email);
    }
}