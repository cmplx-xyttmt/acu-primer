# acu-primer

A lesson player and the tool that writes its lessons, plus a few things that grew around them.
An author turns a textbook section into short, interactive lessons that change course when a
student gets something wrong, and every lesson shows whether a person has checked it. The same
Worker now also runs Recall (spaced-repetition cards), and an Android app, Acu Recall, that
reviews those cards and shows the results of a job-search agent.

- Live: https://acu-primer.cmplxxyttmt.workers.dev
- Demo video (the lesson tool): https://youtu.be/1NpsG322lKY

## What's in it

**Lessons.** The Svelte app in `src/app/` has two sides. Students play lessons at `/s/...`, and
authors draft, review and sign them off at `/author`. Claude drafts a lesson from a few book
pages, and code checks the draft before anything is saved.

<img src="docs/media/lesson-wrong-answer.gif" width="720" alt="A student picks a wrong answer, gets a hint and a simpler question, then answers the original question right">

*A wrong answer on a statistics question. The hint explains that misconception, a simpler
question comes first, and then the student tries the original question again.*

**Recall.** Decks of cards scheduled with Leitner boxes: a right answer moves a card up a box and
further out in time, a wrong one sends it back to box 1. Cards are reviewed on the web at
`/recall` or on the phone. The Worker routes are under `/api/author/cards*` and the rules both
sides share are in `src/shared/recall.ts`.

**Acu Recall, the Android app** (`android/`, Kotlin and Compose). It has five tabs: Review,
Jobs, Decks, Games and Stats. Reviews wait in an outbox when the phone is offline. You sign in
with Google, and push notifications come through Firebase. Building, installing and the code
layout are in [`android/README.md`](android/README.md).

**The job agent's side.** This part was built in November 2026 for Fly.io's Hacksgiving. An agent
on a Fly.io Sprite scans job boards, scores each posting against a profile, and sends the results
to this Worker. The phone shows the ranked list and can start a deep dive on a job, a chat that
quizzes you on the posting's skills. The agent's code and screenshots are in
[job-agent](https://github.com/cmplx-xyttmt/job-agent).

## How a lesson fits together

A **subject** (usually a book) has **chapters**, a chapter has **lessons** (usually one per
section), and a lesson has **modules**: one screen each, with a short reading and at most one
check (pick an answer, type a number, or sort items into groups). Some modules have an
exploration first, where the student predicts what happens and then tries it.

Each wrong answer the lesson plans for has its own help: a re-explanation aimed at that
misconception, a simpler question, or both. After two levels of help, the student is pointed
back to the reading and can skip for now. Every answer goes to the author's log, so they can
follow one student's path through a chapter.

Here is one module on a phone, with a wrong answer and then the right one:

| The question | A wrong answer | The right answer |
|---|---|---|
| <img src="docs/media/phone-question.png" width="250" alt="A module: a short reading and a question with three options"> | <img src="docs/media/phone-wrong.png" width="250" alt="The parameter p picked: Not quite, an explanation, and a simpler question"> | <img src="docs/media/phone-right.png" width="250" alt="A point estimate picked: Right, and why"> |

An exploration in the Tower of Hanoi lesson. The student predicts where disks 1 and 2 will be
when the largest disk moves, steps through the moves, and sees what happened instead:

<img src="docs/media/lesson-explore.gif" width="720" alt="The student locks in a prediction, steps through 8 moves of a 3-disk tower, and gets a Not what happens note">

The author's log for that student. The wrong answer is marked with the misconception it showed:

<img src="docs/media/student-log.png" width="720" alt="The student log: a wrong sort with its misconception, a simpler question, then right">

Students need no account, only a name. Chapters they've opened keep working offline, and their
answers queue up until the connection is back.

## How Claude is used

Claude drafts; a person decides what students see.

- **Start from a book.** The author picks a PDF. The browser reads its bookmarks (pdf-lib) and
  proposes a chapter per book chapter and a lesson per section. When the bookmarks don't list
  sections, Claude reads the table of contents from a few pages (low effort, about $0.20 to
  $0.50). The PDF stays in the browser.

  <img src="docs/media/author-book.gif" width="720" alt="Start from a book: an algorithms PDF is picked, and its bookmarks become 13 chapters with their sections">

- **Drafting a lesson.** The browser cuts the section's pages out of the PDF and uploads only
  those (Anthropic Files API). One call to `claude-opus-5-5` at high effort gets the pages, the
  subject's learner brief, and, for sampling distributions, a catalogue of known
  misconceptions (`catalogues/`). A draft takes 5 to 10 minutes and costs about $1 to $1.30.
- **A format Claude can fill in reliably.** The lesson schema is too big for structured outputs,
  so Claude writes a flatter wire format (`src/shared/wire.ts`), which is converted to the
  lesson schema (`src/shared/lesson.ts`) and then checked by code (`src/shared/lessonChecks.ts`:
  every wrong answer points at a real option and never at the right one, an exploration's
  formula gives a number for every setting, and so on). If anything fails, Claude sees its reply and the problems once and tries again. Nothing
  half-valid is saved.
- **Review by playing.** A draft is saved as unreviewed. The author plays each module down every
  path (the right answer, each planned wrong answer, any other answer), approves it or pins a
  suggestion to a part, and signs off. "Apply with Claude" revises one module from the open
  suggestions (medium effort), and the changed parts need approving again. Students only see
  signed-off lessons, unless the author turns on "show unreviewed" for a chapter.

  <img src="docs/media/author-review.gif" width="720" alt="Review mode: the author plays a planned wrong answer and then the right one, and the Paths seen panel counts each path">

- **Spend.** Every call's tokens and cost go to a `spend` table, the author screens show the
  month's total, and calls stop once it reaches `MONTHLY_BUDGET_USD` (15 by default, in
  `wrangler.jsonc`).

The code for the calls is in `src/worker/claude.ts` and `src/worker/routes/drafting.ts`.

## How the job agent talks to the Worker

The Sprite never holds the Worker's key. It calls the Sprites gateway, and the gateway adds the
key on the way to `/api/agent/*`. That's how a scan arrives (`PUT /api/agent/scan`) and how the
agent asks for a push (`POST /api/agent/notify`).

The phone uses `/api/jobs*`, `/api/me` and `/api/devices` with a Google ID token. For a deep
dive, the phone posts a turn to `/api/jobs/:id/dive`. The Worker forwards it to the dive server on
the Sprite, waits (a turn takes 20 to 60 seconds), stores the transcript and returns the whole
dive.

Two pieces are written with WebCrypto and no library, because a Worker can't use Google's Node
SDKs:

- `src/worker/google.ts` checks a Google ID token: the signature against Google's current keys,
  the issuer, the audience, the expiry, and that the email is verified.
- `src/worker/fcm.ts` sends pushes through FCM's HTTP v1 API. It signs a short JWT with the
  Firebase service account's key, trades it for an access token, and keeps that for its hour.

The rest is `src/worker/routes/jobs.ts`, the wire format in `src/shared/jobs.ts`, and the tables
in `migrations/0007_jobs.sql`, `0008_devices.sql` and `0009_dives.sql`.

## Who can call what

`src/worker/auth.ts` has the three checks, and `gate()` in `src/worker/index.ts` picks one by
path.

- `/api/author/*` (authoring and Recall): the author passphrase in an `x-author-passphrase`
  header (the web app), or a Google ID token (the phone).
- `/api/jobs*`, `/api/me`, `/api/devices`, `/api/private/*`: a Google ID token for one of
  `GOOGLE_CLIENT_IDS`, whose email is in `ALLOWED_EMAILS` (`userGate`). The passphrase doesn't
  open these.
- `/api/agent/*`: `AGENT_API_KEY`, which only the Sprites gateway sends (`agentGate`). The agent
  writes as `AGENT_OWNER`.
- Everything else (playing lessons, sending answers) is open.

Each check fails closed. If its secrets aren't set, it turns every request away (the author side
is the one exception: with no passphrase it's open on localhost only, so `npm run dev` works).

## A private page and the Friday push

`GET /api/private/pages/note-to-self` returns a personal note as HTML, only to a signed-in Google
account in `ALLOWED_EMAILS`. The phone shows it on its own screen and keeps a copy for offline.
The page lives in the `private_pages` table (`migrations/0011_private_pages.sql`). Its source is
a file on Isaac's Mac, never in this repo. To load it, or load it again after an edit:

```sh
npm run note:remote                        # reads ~/Documents/private/note-to-self.html
npm run note:remote -- other.html --slug=x # another file or slug
```

The script prints the page's size and a short hash, not its text.

The cron `0 16 * * FRI` (19:00 in Kampala) sends one push, "Note to self", to every registered
phone. Tapping it opens the note. It's skipped when the page isn't loaded. `POST /api/agent/note`
sends the same push now, for testing (it needs the agent key, so it goes through the Sprites
gateway).

## Run it locally

You need Node 20 or newer.

```sh
npm install
npm run db:migrate:local                             # create the local D1 tables
npm run import:local -- content/openintro-sampling   # the statistics chapter and its subject
npm run import:local -- content/erickson             # the algorithms subject (13 chapters, Tower of Hanoi)
npm run dev                                          # http://localhost:5173
```

To load Recall cards, use `npm run cards:local -- <cards.json>` (or `cards:remote`).
`scripts/push-cards.ts` describes the file format.

The home page at http://localhost:5173 lists subjects; the statistics chapter plays at
http://localhost:5173/s/openintro-statistics/openintro-sampling. The author side (drafting,
review, sign-off, the student log) is at http://localhost:5173/author. Locally it's open until
you set `AUTHOR_PASSPHRASE` in `.dev.vars`; after that it asks for it.

Drafting needs a Claude API key in `.dev.vars` as `CLAUDE_API_KEY` (or `ANTHROPIC_API_KEY`; see
`.dev.vars.example`). To try the drafting screens without a key or any cost, run
`npm run dev:fake` instead of `npm run dev` (or `npm run dev:fake-failures`, where every second
draft fails). Each fake draft takes about 12 seconds and saves a copy of the sample lesson
titled "[Fake] …". Fake drafting only works on localhost.

## Moving a subject from the app into git

Lessons drafted in the app live in the database. To keep a subject in git, or load it on the
live site, export it: every chapter with its outline (the sections still to draft) and every
lesson.

```sh
npm run export:subject -- algorithms-by-jeff-erickson content/erickson   # from the local database
npm run import:remote -- content/erickson
```

Sign the lessons off first: each keeps the status it has locally. A signed-off lesson also has
a "Download the lesson file" link on its review screen.

## Try it offline

The service worker only runs in a build, not in `npm run dev`. Run `npm run preview` (or use the
deployed link), open a chapter once, then go offline (DevTools > Network > Offline, or turn the
wifi off) and reload: the chapter, fonts and formulas still work, and answers queue up until the
connection is back.

## Check it

```sh
npm test       # unit tests: lessons, grading, flow, review paths, book plans, events, Recall, auth, Google tokens, FCM, private pages
npm run check  # TypeScript and Svelte checks (plain `tsc` misses the Worker and .svelte files)
```

## Deploy

It runs on Cloudflare Workers with a D1 database. The order matters when the database already
exists: apply the migrations and deploy straight after, because the old Worker and the new
tables don't work together.

```sh
npx wrangler login
npx wrangler d1 create acu-primer          # once; put the database_id in wrangler.jsonc
npx wrangler d1 migrations list acu-primer --remote
npm run db:migrate:remote
npm run deploy
npm run import:remote -- content/openintro-sampling
npm run import:remote -- content/erickson
npx wrangler secret put CLAUDE_API_KEY
npx wrangler secret put AUTHOR_PASSPHRASE
```

The phone and the job agent need more secrets, all listed with a comment in
`src/worker/env.d.ts`:

- `GOOGLE_CLIENT_IDS` - the OAuth client ids a Google ID token may be for (comma-separated)
- `ALLOWED_EMAILS` - the Google accounts allowed to sign in (comma-separated)
- `AGENT_API_KEY` - the key the Sprites gateway sends on `/api/agent/*`
- `AGENT_OWNER` - whose job data the agent writes (a Google email)
- `DIVE_URL` and `DIVE_KEY` - where the deep-dive server on the Sprite runs, and the key the
  Worker and the Sprite share
- `FCM_SERVICE_ACCOUNT` - the Firebase service account JSON, for push

Without them the lessons still work. The job routes and Google sign-in answer 503 until they're
set.

The first load after a deploy can show the previous version (the service worker updates on
that load); reload once.

## Where things are

- `src/app/`: the Svelte app. `player/` is the student side, `author/` the author side and the
  web Recall page.
- `src/worker/`: the Worker. `routes/` has the API, `claude.ts` the Claude calls, `db.ts` the D1
  queries, `auth.ts` the three checks, `google.ts` and `fcm.ts` the Google token check and push.
- `src/shared/`: code both sides use: the lesson schema, grading, the fallback flow, the review
  rules, book plans, Recall's schedule, the job agent's wire format.
- `android/`: Acu Recall. Its `google-services.json` is git-ignored; to build with push, make a
  Firebase project, add an Android app with the package name `xyz.cmplx.recall`, and put the
  file it gives you in `android/`. Sign-in also needs your own OAuth Web client id in
  `android/src/main/java/xyz/cmplx/recall/Auth.kt` and in `GOOGLE_CLIENT_IDS`.
- `content/`: lessons kept in git, one folder per chapter. `migrations/`: the D1 tables.
- `scripts/`: importing and exporting subjects, loading cards, recording recall-session answers.
- `.claude/skills/`: `draft-lesson` and `revise-lesson`, the same drafting rules as a Claude Code
  session.

## How it started

acu-primer was first built in October 2026 for Devpost's Build With AI: Basics. It was planned
and built with the skill pack in `.agents/skills/` (start, scope, PRD, spec, build, ship). The
planning documents and the demo video's sources are in [`devpost/`](devpost/), starting from
`devpost/index.html`.

## Licenses

- The code is MIT (`LICENSE`). The skill pack in `.agents/skills/` is MIT too, with its
  own notice.
- `content/openintro-sampling/` is based on *OpenIntro Statistics*, 4th ed., by Diez,
  Çetinkaya-Rundel and Barr (https://www.openintro.org/book/os/), and is licensed CC BY-SA 3.0
  like its source. It isn't an OpenIntro product.
- `content/erickson/` is based on *Algorithms* by Jeff Erickson
  (https://jeffe.cs.illinois.edu/teaching/algorithms/), and is licensed CC BY 4.0 like its
  source.
