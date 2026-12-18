-- Private pages (Dec 18 2026): a page only the signed-in owner can read, shown in the Android app.
-- The first is "note-to-self", a personal note the app opens from a Friday 19:00 push. The page's
-- source stays on Isaac's Mac and is loaded with `npm run note:remote`; it never goes in git.

CREATE TABLE private_pages (
  slug TEXT PRIMARY KEY,
  html TEXT NOT NULL,
  updated_at TEXT NOT NULL
);
