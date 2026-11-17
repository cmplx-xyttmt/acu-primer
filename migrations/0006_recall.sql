-- Recall, the forgetting tool (forgetting/CONTRACT.md, Nov 17 2026). Decks of cards on a Leitner
-- schedule, and a log of every answer, so a later scheduler (FSRS) can replay the history.

CREATE TABLE recall_decks (
  id TEXT PRIMARY KEY,
  title TEXT NOT NULL,
  work INTEGER NOT NULL DEFAULT 0          -- 1: shown only in the work mode (later)
);

CREATE TABLE recall_cards (
  id TEXT PRIMARY KEY,
  deck_id TEXT NOT NULL,
  body TEXT NOT NULL,                      -- the card as JSON (type, prompt, answer, ...)
  box INTEGER NOT NULL DEFAULT 1,          -- 1 to 5: 1, 2, 4, 8, 16 days
  due TEXT NOT NULL,                       -- YYYY-MM-DD, the reviewer's local date
  flagged_at TEXT,
  flag_note TEXT,
  created_at TEXT NOT NULL,
  updated_at TEXT NOT NULL
);

CREATE INDEX recall_cards_by_deck ON recall_cards (deck_id);

CREATE TABLE recall_reviews (
  id TEXT PRIMARY KEY,                     -- made on the device, so a resent batch saves once
  card_id TEXT NOT NULL,
  grade TEXT NOT NULL,
  practice INTEGER NOT NULL,
  day TEXT NOT NULL,
  at TEXT NOT NULL,
  device TEXT NOT NULL,
  note TEXT,
  received_at TEXT NOT NULL
);

CREATE INDEX recall_reviews_by_card ON recall_reviews (card_id, at);
CREATE INDEX recall_reviews_by_day ON recall_reviews (day);
