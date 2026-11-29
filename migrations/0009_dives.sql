-- Deep dives (Hacksgiving piece 5): the conversation between Isaac and the job agent about one
-- posting, and the gap plan it ends with. The agent runs each turn on the Sprite; the Worker keeps
-- the transcript here so the phone can reopen a dive.

CREATE TABLE job_dives (
  owner TEXT NOT NULL,
  posting_id TEXT NOT NULL,
  data TEXT NOT NULL,            -- {messages: [{role: "agent"|"you", text, at}], stage, questions, company, plan}
  updated_at TEXT NOT NULL,
  PRIMARY KEY (owner, posting_id)
);
