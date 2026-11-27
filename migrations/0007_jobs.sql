-- The job agent (Hacksgiving, Nov 2026). An agent on a Fly.io Sprite scans job boards, scores
-- each posting against the owner's profile, and writes the results here; the Acu Recall app
-- reads them. Rows keep the agent's JSON as-is in `data`, plus the few columns the app sorts
-- and filters on. `owner` is the signed-in Google email, so a second person can come later.

CREATE TABLE job_postings (
  owner TEXT NOT NULL,
  id TEXT NOT NULL,                        -- the agent's id, e.g. supabase-ai-tooling
  data TEXT NOT NULL,                      -- the posting as JSON (agent/CLAUDE.md > Posting shape)
  readiness INTEGER,                       -- 0-100, copied out of data for sorting
  dive INTEGER NOT NULL DEFAULT 0,         -- 1: the agent suggests a deep dive
  status TEXT NOT NULL DEFAULT 'new',      -- new|shortlisted|dived|applied|skipped|closed; the app owns it
  found TEXT,                              -- YYYY-MM-DD
  created_at TEXT NOT NULL,
  updated_at TEXT NOT NULL,
  PRIMARY KEY (owner, id)
);

CREATE INDEX job_postings_by_rank ON job_postings (owner, dive DESC, readiness DESC);

CREATE TABLE job_runs (
  owner TEXT NOT NULL,
  date TEXT NOT NULL,                      -- YYYY-MM-DD, one record per scan day (a rerun replaces it)
  data TEXT NOT NULL,                      -- the run record as JSON (summary, top, triage, errors)
  created_at TEXT NOT NULL,
  PRIMARY KEY (owner, date)
);

CREATE TABLE job_proposals (
  owner TEXT NOT NULL,
  ats TEXT NOT NULL,
  slug TEXT NOT NULL,
  data TEXT NOT NULL,                      -- {company, ats, slug, target, note, why}
  status TEXT NOT NULL DEFAULT 'pending',  -- pending|approved|declined; the app owns it
  created_at TEXT NOT NULL,
  PRIMARY KEY (owner, ats, slug)
);
