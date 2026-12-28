package com.projectt48.T10.records;

import com.projectt48.globalEncryptCore.enumClass.enumLevel;
import com.projectt48.globalEncryptCore.enumClass.enumTypeHash;
import com.projectt48.globalEncryptCore.model.parameterHashAlgo;

import java.io.Serializable;

/**
 * Everything needed to reconstruct a hashOutput's verification EXCEPT the derived hashData itself —
 * hashData lives in a physically separate table (see HashVaultDataBase), so a leak of either one
 * alone is insufficient.
 *
 * <p>Internal, and in this package for good: globalModel writes its class name in what T10 stores, and refuses a
 * document naming another.
 */
public record HashParameters(String salt, parameterHashAlgo allParameterAlgorithm,
                              enumLevel level, enumTypeHash typeHash) implements Serializable {
}
