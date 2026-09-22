-- Orders an account has asked for, to be carried out at its next connection.
--
-- The first of them exists because of a hole: an account created by a first arrival through an
-- identity provider has no rescue keys, and no way to obtain any. Getting keys meant proving the
-- password, which such an account never chose — T10 generated one nobody has ever seen. Setting a
-- password meant spending a rescue key. Circular, and permanent.
--
-- What breaks the circle is that the proof was never the password: it is the AUTHENTICATION, in
-- whatever form the account has. A federated account cannot type a password and can perfectly well
-- go back to its provider. So an order is placed while connected, and collected on the next way in
-- — through the funnel every way in ends at (SecurityContext#login), so a password login, a
-- provider, a passkey and the session a registration opens all serve equally.
--
-- Placing an order grants nothing by itself: it is a request, and the reconnection is the proof.
-- Somebody holding a live session gains no more than they already had.
--
-- AN ORDER NAMES ITS REALM, ALWAYS, AND IS NOT TRANSITIVE: the realm it was placed on is the only
-- realm that may carry it out. Signing in somewhere else does nothing to it, however much the same
-- identity owns both.
--
-- That is a rule about proof, not about tidiness. Realms do not ask the same thing of the people
-- who sign in to them — one may demand a second factor, another may trust a provider, a third may
-- be an internal tool behind a network. An order collected at whichever realm was easiest to enter
-- would let the weakest of them pay for the strongest, and the person who asked would never see it
-- happen.
--
-- So even an erasure covering every account of an identity hangs on the realm it was asked from:
-- that realm is the referent, and its reconnection is the price. There is no realm-less order.
--
-- One row per (account, realm, order): asking twice for the same thing is the same order, and the
-- unique constraint says so rather than queueing two.
--
-- Whether a row expires depends on what it asks for, and PendingOrderType is where that is written.
-- A key order expires on the realm's own retention for a registration document: an unclaimed grant
-- should not sleep for ever. An erasure or an export does NOT expire — a right is not lost by not
-- coming back soon enough, and an obligation nobody can outwait is the point.
--
-- A row is deleted when the order is carried out, never marked done. What has happened is not a
-- state of the request, it is the absence of one — and an order kept "done" would be a second
-- source of truth about keys that already have theirs in userKey.
CREATE TABLE IF NOT EXISTS userPendingOrder (
    id ${idColumnDefinition},
    idUser VARCHAR(255) NOT NULL,
    realmId VARCHAR(255) NOT NULL,
    orderType VARCHAR(50) NOT NULL,
    createdAt BIGINT NOT NULL,
    CONSTRAINT uk_pending_order UNIQUE (idUser, realmId, orderType)
);

CREATE INDEX IF NOT EXISTS idx_pending_order_account ON userPendingOrder(idUser, realmId);
