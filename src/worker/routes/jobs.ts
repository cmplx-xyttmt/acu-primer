// The job agent's routes (Hacksgiving, Nov 2026).
//
//   /api/agent/*  the agent on the Sprite, through the Sprites gateway (auth.ts > agentGate)
//   /api/jobs/*   the owner's app, signed in with Google (auth.ts > userGate)
//
// Both reach handlers with `owner` already decided, so every query is scoped to one person.

import { CourseUpload, DeviceRegistration, DiveTurn, GapCards, NotifyRequest, ScanUpload, StatusChange, type Posting } from "../../shared/jobs.ts";
import { sendPush, type ServiceAccount } from "../fcm.ts";
import { Lesson } from "../../shared/lesson.ts";
import { lessonProblems } from "../../shared/lessonChecks.ts";
import { putCards } from "./recall.ts";
import { json } from "../http.ts";
import type { Ctx } from "../index.ts";

export type OwnerCtx = Ctx; // the gate in index.ts has already set ctx.owner

const now = () => new Date().toISOString();

function badRequest(what: string, issues: { path: PropertyKey[]; message: string }[]): Response {
  return json({ error: `Bad ${what}: ${issues.slice(0, 3).map((i) => `${i.path.join(".")} ${i.message}`).join("; ")}` }, 400);
}

// PUT /api/agent/scan: save one scan. Postings are upserted; the agent's data replaces what
// was there, but the status stays, because the owner sets it from the app.
export async function putScan({ env, request, owner }: OwnerCtx): Promise<Response> {
  const parsed = ScanUpload.safeParse(await request.json().catch(() => null));
  if (!parsed.success) return badRequest("scan", parsed.error.issues);
  const { run, postings, proposals } = parsed.data;
  const at = now();
  const stmts = [
    env.DB.prepare(
      `INSERT INTO job_runs (owner, date, data, created_at) VALUES (?, ?, ?, ?)
       ON CONFLICT (owner, date) DO UPDATE SET data = excluded.data, created_at = excluded.created_at`,
    ).bind(owner, run.date, JSON.stringify(run), at),
    ...postings.map((p) =>
      env.DB.prepare(
        `INSERT INTO job_postings (owner, id, data, readiness, dive, found, created_at, updated_at)
         VALUES (?, ?, ?, ?, ?, ?, ?, ?)
         ON CONFLICT (owner, id) DO UPDATE SET data = excluded.data, readiness = excluded.readiness,
           dive = excluded.dive, updated_at = excluded.updated_at`,
      ).bind(owner, p.id, JSON.stringify(p), Math.round(p.readiness.value), p.dive ? 1 : 0, p.found ?? run.date, at, at),
    ),
    ...proposals.map((c) =>
      env.DB.prepare(
        `INSERT INTO job_proposals (owner, ats, slug, data, created_at) VALUES (?, ?, ?, ?, ?)
         ON CONFLICT (owner, ats, slug) DO UPDATE SET data = excluded.data`,
      ).bind(owner, c.ats, c.slug, JSON.stringify(c), at),
    ),
  ];
  await env.DB.batch(stmts);
  return json({ saved: { run: run.date, postings: postings.length, proposals: proposals.length } });
}

interface PostingRow {
  id: string;
  data: string;
  status: string;
  updated_at: string;
}

const toPosting = (r: PostingRow) => ({ ...(JSON.parse(r.data) as Posting), status: r.status, updatedAt: r.updated_at });

// GET /api/agent/postings: what the agent has saved, with the owner's statuses, so it can skip
// postings the owner marked skipped or closed.
export async function getAgentPostings({ env, owner }: OwnerCtx): Promise<Response> {
  const { results } = await env.DB.prepare("SELECT id, data, status, updated_at FROM job_postings WHERE owner = ?")
    .bind(owner)
    .all<PostingRow>();
  return json({ postings: results.map(toPosting) });
}

// GET /api/jobs: the ranked list (deep-dive picks first, then by readiness), the latest run,
// and pending company proposals. Skipped and closed postings are left out unless ?all=1.
export async function getJobs({ env, url, owner }: OwnerCtx): Promise<Response> {
  const all = url.searchParams.get("all") === "1";
  const [postings, run, proposals] = await env.DB.batch<Record<string, unknown>>([
    env.DB.prepare(
      `SELECT id, data, status, updated_at FROM job_postings WHERE owner = ?
       ${all ? "" : "AND status NOT IN ('skipped', 'closed')"}
       ORDER BY dive DESC, readiness DESC`,
    ).bind(owner),
    env.DB.prepare("SELECT date, data FROM job_runs WHERE owner = ? ORDER BY date DESC LIMIT 1").bind(owner),
    env.DB.prepare("SELECT data FROM job_proposals WHERE owner = ? AND status = 'pending'").bind(owner),
  ]);
  const last = run.results[0] as { data: string } | undefined;
  return json({
    postings: (postings.results as unknown as PostingRow[]).map(toPosting),
    lastRun: last ? JSON.parse(last.data) : null,
    proposals: proposals.results.map((r) => JSON.parse(r.data as string)),
  });
}

// GET /api/jobs/:id
export async function getJob({ env, owner }: OwnerCtx, id: string): Promise<Response> {
  const row = await env.DB.prepare("SELECT id, data, status, updated_at FROM job_postings WHERE owner = ? AND id = ?")
    .bind(owner, id)
    .first<PostingRow>();
  return row ? json(toPosting(row)) : json({ error: "No such job." }, 404);
}

// PATCH /api/jobs/:id  {status}
export async function patchJob({ env, request, owner }: OwnerCtx, id: string): Promise<Response> {
  const parsed = StatusChange.safeParse(await request.json().catch(() => null));
  if (!parsed.success) return badRequest("status", parsed.error.issues);
  const res = await env.DB.prepare("UPDATE job_postings SET status = ?, updated_at = ? WHERE owner = ? AND id = ?")
    .bind(parsed.data.status, now(), owner, id)
    .run();
  return res.meta.changes ? json({ id, status: parsed.data.status }) : json({ error: "No such job." }, 404);
}

// GET /api/me: who the token belongs to (the app shows it, and it's a cheap sign-in check).
export async function getMe({ owner }: OwnerCtx): Promise<Response> {
  return json({ email: owner });
}

// POST /api/devices  {token}: the phone's push token, after sign-in and whenever Firebase renews it.
export async function postDevice({ env, request, owner }: OwnerCtx): Promise<Response> {
  const parsed = DeviceRegistration.safeParse(await request.json().catch(() => null));
  if (!parsed.success) return badRequest("device", parsed.error.issues);
  const at = now();
  await env.DB.prepare(
    `INSERT INTO devices (token, owner, platform, created_at, updated_at) VALUES (?, ?, ?, ?, ?)
     ON CONFLICT (token) DO UPDATE SET owner = excluded.owner, updated_at = excluded.updated_at`,
  ).bind(parsed.data.token, owner, parsed.data.platform, at, at).run();
  return json({ registered: true });
}

// POST /api/agent/notify  {title, body, open}: the agent on the Sprite tells the owner's phones that
// a scan finished. Tokens Firebase reports as gone are deleted.
export async function postNotify({ env, request, owner }: OwnerCtx): Promise<Response> {
  const parsed = NotifyRequest.safeParse(await request.json().catch(() => null));
  if (!parsed.success) return badRequest("notification", parsed.error.issues);
  if (!env.FCM_SERVICE_ACCOUNT) return json({ error: "Push isn't set up on this server yet (FCM_SERVICE_ACCOUNT)." }, 503);
  const { results } = await env.DB.prepare("SELECT token FROM devices WHERE owner = ?").bind(owner).all<{ token: string }>();
  if (!results.length) return json({ sent: 0, devices: 0, note: "No phone has registered for notifications yet." });
  const { title, body, open } = parsed.data;
  const sent = await sendPush(JSON.parse(env.FCM_SERVICE_ACCOUNT) as ServiceAccount, results.map((r) => r.token), {
    title, body, data: { open },
  });
  const gone = sent.filter((s) => !s.ok && s.gone).map((s) => s.token);
  if (gone.length) await env.DB.batch(gone.map((t) => env.DB.prepare("DELETE FROM devices WHERE token = ?").bind(t)));
  const failed = sent.filter((s) => !s.ok && !s.gone);
  return json({
    sent: sent.filter((s) => s.ok).length,
    devices: results.length,
    removed: gone.length,
    ...(failed.length ? { errors: failed.map((f) => (f.ok ? "" : f.error)) } : {}),
  });
}

// -- Deep dives (piece 5) -------------------------------------------------------------------------
//
// The phone sends a turn here; the Worker forwards it to the dive server on the Sprite
// (DIVE_URL, with the DIVE_KEY only the Worker and the Sprite hold), stores the transcript, and
// returns the whole dive. A turn takes 20 to 60 seconds: Claude Code runs on the Sprite.

interface DiveData {
  messages: { role: "agent" | "you"; text: string; at: string }[];
  stage: string;
  questions: unknown[];
  company: unknown;
  plan: unknown;
  checkpoint?: string | null; // the Sprite checkpoint taken before the dive: the undo point
  profileChanges?: unknown; // at the end: what the dive changed in the profile, from the Sprite
}

async function loadDive(env: Env, owner: string, id: string): Promise<DiveData | null> {
  const row = await env.DB.prepare("SELECT data FROM job_dives WHERE owner = ? AND posting_id = ?").bind(owner, id).first<{ data: string }>();
  return row ? (JSON.parse(row.data) as DiveData) : null;
}

// GET /api/jobs/:id/dive
export async function getDive({ env, owner }: OwnerCtx, id: string): Promise<Response> {
  const dive = await loadDive(env, owner, id);
  return dive ? json(dive) : json({ error: "No deep dive on this job yet." }, 404);
}

// POST /api/jobs/:id/dive  {message}
export async function postDive({ env, request, owner }: OwnerCtx, id: string): Promise<Response> {
  const parsed = DiveTurn.safeParse(await request.json().catch(() => null));
  if (!parsed.success) return badRequest("turn", parsed.error.issues);
  if (!env.DIVE_URL || !env.DIVE_KEY) return json({ error: "Deep dives aren't set up on this server yet." }, 503);
  const row = await env.DB.prepare("SELECT data FROM job_postings WHERE owner = ? AND id = ?").bind(owner, id).first<{ data: string }>();
  if (!row) return json({ error: "No such job." }, 404);

  const message = parsed.data.message;
  const res = await fetch(`${env.DIVE_URL.replace(/\/$/, "")}/dive/${id}`, {
    method: "POST",
    headers: { "content-type": "application/json", "x-dive-key": env.DIVE_KEY },
    body: JSON.stringify({ posting: JSON.parse(row.data), message }),
  });
  const out = (await res.json().catch(() => ({}))) as Record<string, unknown>;
  if (!res.ok) {
    const why = typeof out.error === "string" ? out.error : `HTTP ${res.status}`;
    return json({ error: `The agent on the Sprite couldn't answer: ${why}` }, res.status === 409 ? 409 : 502);
  }

  const at = now();
  const before = message === null ? null : await loadDive(env, owner, id);
  const dive: DiveData = {
    messages: [
      ...(before?.messages ?? []),
      ...(message !== null ? [{ role: "you" as const, text: message, at }] : []),
      { role: "agent", text: String(out.reply ?? ""), at },
    ],
    stage: String(out.stage ?? "quiz"),
    questions: (out.questions as unknown[]) ?? [],
    company: out.company ?? before?.company ?? null,
    plan: out.plan ?? null,
    checkpoint: (out.checkpoint as string | null) ?? before?.checkpoint ?? null,
    profileChanges: out.profile_changes ?? null,
  };
  const stmts = [
    env.DB.prepare(
      `INSERT INTO job_dives (owner, posting_id, data, updated_at) VALUES (?, ?, ?, ?)
       ON CONFLICT (owner, posting_id) DO UPDATE SET data = excluded.data, updated_at = excluded.updated_at`,
    ).bind(owner, id, JSON.stringify(dive), at),
  ];
  if (out.done) {
    stmts.push(env.DB.prepare("UPDATE job_postings SET status = 'dived', updated_at = ? WHERE owner = ? AND id = ?").bind(at, owner, id));
  }
  await env.DB.batch(stmts);
  return json(dive);
}

// GET /api/jobs/:id/dive/progress: what the turn running on the Sprite has done so far
// (e.g. "Searching the web: ..."), for the phone to show while it waits.
export async function getDiveProgress({ env }: OwnerCtx, id: string): Promise<Response> {
  if (!env.DIVE_URL || !env.DIVE_KEY) return json({ running: false, steps: [] });
  const res = await fetch(`${env.DIVE_URL.replace(/\/$/, "")}/dive/${id}/progress`, { headers: { "x-dive-key": env.DIVE_KEY } });
  if (!res.ok) return json({ running: false, steps: [] });
  return json(await res.json());
}

// -- Closing the gaps (piece 6) ---------------------------------------------------------------------
//
// After a deep dive's plan, the agent on the Sprite drafts a short course for each big gap and recall
// cards for every gap. Both land in acu-primer's own tables, so they play in the existing lesson
// player and the Recall app, and both are linked from the dive's plan so the phone can open them.

const GAPS_SUBJECT = { slug: "job-gaps", title: "Gaps from job deep dives", overview: "Short courses the job agent drafts for the gaps a deep dive finds." };

async function linkIntoPlan(env: Env, owner: string, postingId: string, skill: string | null, patch: Record<string, unknown>) {
  const row = await env.DB.prepare("SELECT data FROM job_dives WHERE owner = ? AND posting_id = ?").bind(owner, postingId).first<{ data: string }>();
  if (!row) return;
  const dive = JSON.parse(row.data) as { plan?: { gaps?: { skill: string }[]; [k: string]: unknown } | null };
  if (!dive.plan) return;
  if (skill === null) Object.assign(dive.plan, patch);
  else for (const g of dive.plan.gaps ?? []) if (g.skill === skill) Object.assign(g, patch);
  await env.DB.prepare("UPDATE job_dives SET data = ?, updated_at = ? WHERE owner = ? AND posting_id = ?")
    .bind(JSON.stringify(dive), now(), owner, postingId).run();
}

// PUT /api/agent/course  {posting_id, skill, chapter: {slug, title, overview}, lessons: [Lesson]}
export async function putCourse({ env, request, url, owner }: OwnerCtx): Promise<Response> {
  const parsed = CourseUpload.safeParse(await request.json().catch(() => null));
  if (!parsed.success) return badRequest("course", parsed.error.issues);
  const { posting_id, skill, chapter } = parsed.data;
  const lessons: Lesson[] = [];
  const problems: string[] = [];
  parsed.data.lessons.forEach((raw, i) => {
    const l = Lesson.safeParse(raw);
    if (!l.success) {
      problems.push(...l.error.issues.slice(0, 8).map((x) => `lesson ${i + 1}: ${x.path.join(".")} ${x.message}`));
      return;
    }
    const more = lessonProblems(l.data);
    if (more.length) problems.push(...more.map((p) => `lesson ${i + 1}: ${p}`));
    else lessons.push(l.data);
  });
  // Problems go back to the agent, which fixes the lessons and sends them again.
  if (problems.length) return json({ error: "Some lessons don't pass the checks.", problems }, 422);

  const at = now();
  const stmts = [
    env.DB.prepare(
      `INSERT INTO subjects (id, slug, title, overview, position, created_at)
       VALUES (?, ?, ?, ?, (SELECT COALESCE(MAX(position), 0) + 1 FROM subjects), ?)
       ON CONFLICT (id) DO NOTHING`,
    ).bind(GAPS_SUBJECT.slug, GAPS_SUBJECT.slug, GAPS_SUBJECT.title, GAPS_SUBJECT.overview, at),
    // The owner sees a drafted course straight away, marked "not yet reviewed" by the player.
    env.DB.prepare(
      `INSERT INTO chapters (id, slug, title, overview, subject_id, position, show_unreviewed)
       VALUES (?, ?, ?, ?, ?, (SELECT COALESCE(MAX(position), 0) + 1 FROM chapters WHERE subject_id = ?), 1)
       ON CONFLICT (id) DO UPDATE SET title = excluded.title, overview = COALESCE(excluded.overview, chapters.overview)`,
    ).bind(chapter.slug, chapter.slug, chapter.title, chapter.overview ?? null, GAPS_SUBJECT.slug, GAPS_SUBJECT.slug),
    ...lessons.map((l, i) =>
      env.DB.prepare(
        `INSERT INTO lessons (id, chapter_id, source_id, position, title, status, content, updated_at, signed_off_at)
         VALUES (?, ?, NULL, ?, ?, 'unreviewed', ?, ?, NULL)
         ON CONFLICT (id) DO UPDATE SET position = excluded.position, title = excluded.title, content = excluded.content,
           status = 'unreviewed', signed_off_at = NULL, updated_at = excluded.updated_at`,
      ).bind(l.id, chapter.slug, i + 1, l.title, JSON.stringify(l), at),
    ),
  ];
  await env.DB.batch(stmts);
  const courseUrl = `${url.origin}/s/${GAPS_SUBJECT.slug}/${chapter.slug}`;
  await linkIntoPlan(env, owner, posting_id, skill, { course: { url: courseUrl, title: chapter.title, lessons: lessons.length } });
  return json({ url: courseUrl, lessons: lessons.length });
}

// PUT /api/agent/cards  {posting_id, deck, upload: {decks, cards}}: through Recall's own card route,
// so cards get the same checks and schedule as any others.
export async function putGapCards(ctx: OwnerCtx): Promise<Response> {
  const parsed = GapCards.safeParse(await ctx.request.json().catch(() => null));
  if (!parsed.success) return badRequest("cards", parsed.error.issues);
  const inner = new Request(ctx.request.url, { method: "PUT", body: JSON.stringify(parsed.data.upload), headers: { "content-type": "application/json" } });
  const res = await putCards({ ...ctx, request: inner });
  if (res.ok) {
    const n = ((parsed.data.upload as { cards?: unknown[] }).cards ?? []).length;
    await linkIntoPlan(ctx.env, ctx.owner, parsed.data.posting_id, null, { deck: { title: parsed.data.deck, cards: n } });
  }
  return res;
}
