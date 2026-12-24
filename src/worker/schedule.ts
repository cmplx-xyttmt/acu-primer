// The job agent's schedule (Hacksgiving piece 7), run by the Worker's cron triggers (wrangler.jsonc).
//
//   Mon and Thu 03:00 UTC (06:00 in Kampala): wake the Sprite and start a scan. The request to the
//     Sprite's URL is what wakes it; the scan then holds the Sprite up itself and, when it keeps new
//     jobs, sends the "scan finished" push through /api/agent/notify.
//   Every day 05:00 UTC (08:00 in Kampala): the learning nudge. One push, only when there's something
//     to do: a deep dive left half done, or jobs the agent picked for a dive that haven't had one.
//     Same time, a second push for Recall when cards are due (forgetting/GRILL.md, Dec 1 2026),
//     unless RECALL_PUSH is "off" in wrangler.jsonc.
//   Fridays 16:00 UTC (19:00 in Kampala): "Note to self". One push to every phone, which opens the
//     private note-to-self page in the app (routes/pages.ts). Sent only when the page is loaded.
//
// Scans are twice a week on purpose: the watched boards post a handful of jobs a week, so a daily scan
// is mostly empty days. The daily push is about learning, not about new jobs.

import { sendPush, type ServiceAccount } from "./fcm.ts";
import { DAILY_GOAL, localDay } from "../shared/recall.ts";
import { ACTIVE } from "./routes/recall.ts";
import { NOTE_SLUG } from "./routes/pages.ts";

export const SCAN_CRON = "0 3 * * MON,THU";
export const NUDGE_CRON = "0 5 * * *";
export const NOTE_CRON = "0 16 * * FRI";

/** What each cron trigger runs. Returns lines for the log. */
export function cronWork(cron: string, env: Env): Promise<string[]> {
  if (cron === SCAN_CRON) return startScan(env).then((l) => [l]);
  if (cron === NUDGE_CRON) return sendNudges(env);
  if (cron === NOTE_CRON) return sendNote(env);
  return Promise.resolve([`unknown cron ${cron}`]);
}

export async function startScan(env: Env): Promise<string> {
  if (!env.DIVE_URL || !env.DIVE_KEY) return "scan skipped: DIVE_URL or DIVE_KEY not set";
  const res = await fetch(`${env.DIVE_URL.replace(/\/$/, "")}/scan`, { method: "POST", headers: { "x-dive-key": env.DIVE_KEY } });
  return `scan: HTTP ${res.status} ${(await res.text()).slice(0, 200)}`;
}

/** The one nudge for this owner today, or null when there's nothing to do. */
export async function nudgeFor(env: Env, owner: string): Promise<{ title: string; body: string } | null> {
  const [dives, picks] = await env.DB.batch<Record<string, unknown>>([
    env.DB.prepare(
      `SELECT d.posting_id, d.data, p.data AS posting FROM job_dives d
       JOIN job_postings p ON p.owner = d.owner AND p.id = d.posting_id
       WHERE d.owner = ? ORDER BY d.updated_at DESC`,
    ).bind(owner),
    env.DB.prepare(
      `SELECT p.data FROM job_postings p
       WHERE p.owner = ? AND p.dive = 1 AND p.status IN ('new', 'shortlisted')
         AND NOT EXISTS (SELECT 1 FROM job_dives d WHERE d.owner = p.owner AND d.posting_id = p.id)
       ORDER BY p.readiness DESC`,
    ).bind(owner),
  ]);
  const open = dives.results.find((r) => JSON.parse(String(r.data)).stage !== "done");
  if (open) {
    const dive = JSON.parse(String(open.data)) as { questions?: unknown[] };
    const job = JSON.parse(String(open.posting)) as { company: string; title: string };
    const n = dive.questions?.length ?? 0;
    return {
      title: `Finish your ${job.company} deep dive`,
      body: `You've answered ${n} question${n === 1 ? "" : "s"} on ${job.title}. A few more and the agent writes your plan.`,
    };
  }
  if (picks.results.length) {
    const job = JSON.parse(String(picks.results[0].data)) as { company: string; title: string; dive_why?: string };
    const more = picks.results.length - 1;
    return {
      title: `Worth a deep dive: ${job.company}`,
      body: `${job.title}. ${job.dive_why ?? ""}${more ? ` (${more} more waiting.)` : ""}`.trim(),
    };
  }
  return null;
}

/** The Recall push for today, or null when nothing is due. Recall has one user, so it goes to every phone. */
export async function recallNudge(env: Env, day: string): Promise<{ title: string; body: string } | null> {
  const row = await env.DB.prepare(
    `SELECT COUNT(*) AS n FROM recall_cards c WHERE c.flagged_at IS NULL AND c.due <= ? AND ${ACTIVE}`,
  ).bind(day).first<{ n: number }>();
  const due = row?.n ?? 0;
  if (due === 0) return null;
  const today = Math.min(due, DAILY_GOAL);
  return {
    title: `Recall: ${today} card${today === 1 ? "" : "s"} today`,
    body: `About ${Math.max(1, Math.round(today / 4))} minutes.${due > today ? ` ${due} due in all; the rest can wait.` : ""}`,
  };
}

/** Sends today's nudge to each owner with a registered phone. Returns one line per owner, for the log. */
export async function sendNudges(env: Env): Promise<string[]> {
  if (!env.FCM_SERVICE_ACCOUNT) return ["nudge skipped: FCM_SERVICE_ACCOUNT not set"];
  const sa = JSON.parse(env.FCM_SERVICE_ACCOUNT) as ServiceAccount;
  const { results } = await env.DB.prepare("SELECT owner, token FROM devices").all<{ owner: string; token: string }>();
  const byOwner = new Map<string, string[]>();
  for (const r of results) byOwner.set(r.owner, [...(byOwner.get(r.owner) ?? []), r.token]);
  const lines: string[] = [];
  for (const [owner, tokens] of byOwner) {
    const nudge = await nudgeFor(env, owner);
    if (!nudge) { lines.push(`${owner}: nothing to do`); continue; }
    const sent = await sendPush(sa, tokens, { ...nudge, data: { open: "jobs" } });
    const gone = sent.filter((s) => !s.ok && s.gone).map((s) => s.token);
    if (gone.length) await env.DB.batch(gone.map((t) => env.DB.prepare("DELETE FROM devices WHERE token = ?").bind(t)));
    lines.push(`${owner}: "${nudge.title}" to ${sent.filter((s) => s.ok).length} of ${tokens.length}`);
  }
  if (env.RECALL_PUSH === "off") return [...lines, "recall: push turned off (RECALL_PUSH)"];
  const recall = await recallNudge(env, localDay());
  const tokens = results.map((r) => r.token);
  if (!recall) lines.push("recall: nothing due");
  else if (tokens.length) {
    const sent = await sendPush(sa, tokens, { ...recall, data: { open: "recall" } });
    lines.push(`recall: "${recall.title}" to ${sent.filter((s) => s.ok).length} of ${tokens.length}`);
  }
  return lines;
}

/** The Friday evening push: "Note to self", to every registered phone, opening the note screen. */
export async function sendNote(env: Env): Promise<string[]> {
  if (!env.FCM_SERVICE_ACCOUNT) return ["note skipped: FCM_SERVICE_ACCOUNT not set"];
  const page = await env.DB.prepare("SELECT 1 AS ok FROM private_pages WHERE slug = ?").bind(NOTE_SLUG).first();
  if (!page) return ["note skipped: no note-to-self page loaded"];
  const { results } = await env.DB.prepare("SELECT token FROM devices").all<{ token: string }>();
  if (!results.length) return ["note skipped: no phone registered"];
  const tokens = results.map((r) => r.token);
  const sent = await sendPush(JSON.parse(env.FCM_SERVICE_ACCOUNT) as ServiceAccount, tokens, {
    title: "Note to self",
    body: "Your Friday read. Two minutes.",
    data: { open: "note" },
  });
  const gone = sent.filter((s) => !s.ok && s.gone).map((s) => s.token);
  if (gone.length) await env.DB.batch(gone.map((t) => env.DB.prepare("DELETE FROM devices WHERE token = ?").bind(t)));
  return [`note: sent to ${sent.filter((s) => s.ok).length} of ${tokens.length}`];
}
