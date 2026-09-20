-- What a request has to show its owner, and what it has to be able to clean up after itself.
--
-- usernameRequested / browserContext are read by the screen that lists the requests filed on an
-- address (see view.part.AccountRequestTable): the identifier is what lets somebody recognise their own
-- registration at a glance, the context ("Firefox · Windows · fr-FR") what lets them doubt it.
-- Both are copies of what the document already holds or of what the registration request carried:
-- kept as columns so listing a page of requests reads rows, instead of unsealing a document per row.
--
-- passwordHashRef / secretVaultRef are the vault entries the document named. Once the document is
-- consumed — validated, or read into a session by "plus d'information" — nothing in the table leads
-- to them any more, and an abandoned popup would leave them behind for good. The references stay
-- here so the sweep can finish the job (see AccountRequestPurge): they are cleared when the material
-- is either taken over by the account that was created, or deleted.
ALTER TABLE confAccountBlobVerif ADD COLUMN IF NOT EXISTS usernameRequested VARCHAR(255);
ALTER TABLE confAccountBlobVerif ADD COLUMN IF NOT EXISTS browserContext VARCHAR(255);
ALTER TABLE confAccountBlobVerif ADD COLUMN IF NOT EXISTS passwordHashRef VARCHAR(100);
ALTER TABLE confAccountBlobVerif ADD COLUMN IF NOT EXISTS secretVaultRef VARCHAR(180);
