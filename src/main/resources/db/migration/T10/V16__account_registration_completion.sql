-- Which of its realm's registration steps an account has finished.
--
-- Registration has three stages, and this table records the third:
--
--   1. le compte minimaliste — an identity, credentials, a link to the realm. T10 builds it, and
--      nothing of the host's is in it.
--   2. la validation — whoever is entitled says yes. Until then there is no account at all, only a
--      sealed document (confAccountBlobVerif): stages 1 and 2 are told apart by WHERE the account
--      lives, and a row in confUserRealm already means the request was settled.
--   3. les champs supplémentaires — the steps a realm declares (RegistrationStepsSupport). Nothing
--      recorded them until now, which is why they could only ever be offered.
--
-- One row per step actually finished, rather than one flag per account: a realm's set of steps
-- changes over time, and a flag would either re-ask everything after a change or silently accept an
-- account that never saw the new step. Named by the step's view class, which is what the annotation
-- declares — renaming that class re-asks its step, and that is the honest answer, since nothing
-- else can say whether the old one and the new one are the same question.
--
-- Nothing is backfilled, deliberately. No realm could have declared a required step before this
-- version, so there is nothing that was ever finished. A host declaring one now is declaring that
-- its accounts need something they do not have, and they will be asked for it at their next visit
-- — the rule doing what it says.
--
-- T10 stores no answer here, only the fact that the step reported done: what the host collected is
-- the host's, in the host's own tables.
CREATE TABLE IF NOT EXISTS confUserRegistrationStep (
    id ${idColumnDefinition},
    realmId VARCHAR(255) NOT NULL,
    idUser VARCHAR(255) NOT NULL,
    stepView VARCHAR(500) NOT NULL,
    completedAt BIGINT NOT NULL,
    CONSTRAINT uk_registration_step UNIQUE (realmId, idUser, stepView)
);

CREATE INDEX IF NOT EXISTS idx_registration_step_account ON confUserRegistrationStep(realmId, idUser);
