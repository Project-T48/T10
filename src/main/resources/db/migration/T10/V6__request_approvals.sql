-- A registration request records each agreement it needs on its own column, instead of one status
-- for the whole request: who is still awaited, and who refused, can be read row by row.
-- Database: T10 account database.
--
-- requestApprovalUser  — the owner of the address (it already belonged to an identity when filed).
-- requestApprovalAdmin — an administrator of the realm (the realm validated its registrations).
-- Both hold a StatusAccountInVerify name. At filing, a column is 'verified' when that agreement is
-- not needed and 'noVerified' when it is; its party then moves it to 'verified' (agreed),
-- 'rejected' (refused) or 'reopened' (refusal taken back). The request's own state follows from the
-- two columns and from its document: waiting while it holds one, settled once it does not.

ALTER TABLE confAccountBlobVerif ADD COLUMN IF NOT EXISTS requestApprovalUser VARCHAR(50);
ALTER TABLE confAccountBlobVerif ADD COLUMN IF NOT EXISTS requestApprovalAdmin VARCHAR(50);

-- Rows filed before: each gets the columns the rule of that time amounts to. An account created
-- had every agreement. A request on an address that already had an identity was its owner's
-- to decide, and the owner's alone; any other one waited for, or was refused by, the realm.
UPDATE confAccountBlobVerif SET
    requestApprovalUser = CASE
        WHEN statusRequest = 'verified' THEN 'verified'
        WHEN statusRequest IN ('noVerified', 'rejected', 'reopened') THEN
            CASE WHEN EXISTS (SELECT 1 FROM confUser u WHERE u.email = confAccountBlobVerif.email)
                 THEN statusRequest ELSE 'verified' END
        ELSE 'rejected' END,
    requestApprovalAdmin = CASE
        WHEN statusRequest = 'verified' THEN 'verified'
        WHEN statusRequest IN ('noVerified', 'rejected', 'reopened') THEN
            CASE WHEN EXISTS (SELECT 1 FROM confUser u WHERE u.email = confAccountBlobVerif.email)
                 THEN 'verified' ELSE statusRequest END
        ELSE 'verified' END;

ALTER TABLE confAccountBlobVerif ALTER COLUMN requestApprovalUser SET NOT NULL;
ALTER TABLE confAccountBlobVerif ALTER COLUMN requestApprovalAdmin SET NOT NULL;
ALTER TABLE confAccountBlobVerif DROP COLUMN IF EXISTS statusRequest;
