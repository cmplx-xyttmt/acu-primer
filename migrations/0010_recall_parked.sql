-- Parked decks (forgetting/GRILL.md, Dec 1 2026): a deck set aside for now. The Worker leaves its
-- cards out of GET /api/author/cards and the stats, so no client shows them, and each card keeps its
-- box and due date for when the deck comes back (UPDATE recall_decks SET parked = 0 WHERE id = ...).
-- Squares is parked until Isaac has been more hands-on with that contest.

ALTER TABLE recall_decks ADD COLUMN parked INTEGER NOT NULL DEFAULT 0;
UPDATE recall_decks SET parked = 1 WHERE id = 'squares';
