// The Worker: everything under /api/. Static files (the Svelte app) are served before this
// runs, per the "assets" block in wrangler.jsonc.

import { agentGate, authorGate, userGate } from "./auth.ts";
import type { FetchKeys } from "./google.ts";
import { apiErrorMessage } from "./claude.ts";
import { json } from "./http.ts";
import { getChapter } from "./routes/chapters.ts";
import { getSubject, getSubjects } from "./routes/subjects.ts";
import { postEvents } from "./routes/events.ts";
import { getCards, getStats, putCards, postReviews } from "./routes/recall.ts";
import { cronWork, nudgeFor, sendNote, sendNudges } from "./schedule.ts";
import { getPrivatePage } from "./routes/pages.ts";
import { getAgentPostings, getDive, getDiveProgress, getJob, getJobs, getMe, patchJob, postDevice, postDive, postNotify, putCourse, putGapCards, putScan } from "./routes/jobs.ts";
import { getBudget, putChapter, postSource, postDraft, postRevise, postEdit, postSubject, putSubject, postChapter, postBook, postContents, deleteThing } from "./routes/drafting.ts";
import {
  listSubjects,
  getLesson,
  signOff,
    approve,
  unapprove,
  suggest,
  withdraw,
  students,
  studentLog,
} from "./routes/author.ts";

export interface Ctx {
  request: Request;
  env: Env;
  url: URL;
  waitUntil: (work: Promise<unknown>) => void; // keeps background work going after the response
  owner: string; // who the request is for: the Google email, or AGENT_OWNER; "" on open routes
}

type Handler = (ctx: Ctx, ...params: string[]) => Promise<Response>;

const id = "([a-z0-9-]+)";
const stepId = "([a-z0-9_-]+)"; // module ids, or "_outcomes"
const routes: [method: string, pattern: RegExp, handler: Handler][] = [
  ["GET", new RegExp(`^/api/chapters/${id}$`), getChapter],
  ["GET", /^\/api\/subjects$/, getSubjects],
  ["GET", new RegExp(`^/api/subjects/${id}$`), getSubject],
  ["POST", /^\/api\/events$/, postEvents],
  ["GET", /^\/api\/author\/cards$/, getCards],
  ["PUT", /^\/api\/author\/cards$/, putCards],
  ["GET", /^\/api\/author\/cards\/stats$/, getStats],
  ["POST", /^\/api\/author\/cards\/reviews$/, postReviews],
  ["GET", /^\/api\/author\/subjects$/, listSubjects],
  ["POST", /^\/api\/author\/subjects$/, postSubject],
  ["POST", /^\/api\/author\/books$/, postBook],
  ["POST", /^\/api\/author\/books\/contents$/, postContents],
  ["PUT", new RegExp(`^/api/author/subjects/${id}$`), putSubject],
  ["POST", new RegExp(`^/api/author/subjects/${id}/chapters$`), postChapter],
  ["GET", new RegExp(`^/api/author/lessons/${id}$`), getLesson],
  ["POST", new RegExp(`^/api/author/lessons/${id}/signoff$`), signOff],
  ["PUT", new RegExp(`^/api/author/chapters/${id}$`), putChapter],
  ["GET", /^\/api\/author\/budget$/, getBudget],
  ["POST", /^\/api\/author\/sources$/, postSource],
  ["POST", /^\/api\/author\/drafts$/, postDraft],
  ["POST", new RegExp(`^/api/author/lessons/${id}/steps/${stepId}/revise$`), postRevise],
  ["POST", new RegExp(`^/api/author/lessons/${id}/edits$`), postEdit],
  ["POST", new RegExp(`^/api/author/lessons/${id}/steps/${stepId}/approval$`), approve],
  ["DELETE", new RegExp(`^/api/author/lessons/${id}/steps/${stepId}/approval$`), unapprove],
  ["DELETE", new RegExp(`^/api/author/subjects/${id}$`), deleteThing("subject")],
  ["DELETE", new RegExp(`^/api/author/chapters/${id}$`), deleteThing("chapter")],
  ["DELETE", new RegExp(`^/api/author/lessons/${id}$`), deleteThing("lesson")],
  ["POST", new RegExp(`^/api/author/lessons/${id}/suggestions$`), suggest],
  ["POST", new RegExp(`^/api/author/suggestions/${id}/withdraw$`), withdraw],
  ["GET", new RegExp(`^/api/author/chapters/${id}/students$`), students],
  ["GET", new RegExp(`^/api/author/chapters/${id}/student-events$`), studentLog],
  // The job agent (routes/jobs.ts): the Sprite through the gateway, and the signed-in app.
  ["PUT", /^\/api\/agent\/scan$/, putScan],
  ["GET", /^\/api\/agent\/postings$/, getAgentPostings],
  ["POST", /^\/api\/agent\/notify$/, postNotify],
  ["PUT", /^\/api\/agent\/course$/, putCourse],
  ["PUT", /^\/api\/agent\/cards$/, putGapCards],
  // On demand, for testing and the demo: the agent asks for today's learning nudge now.
  ["POST", /^\/api\/agent\/nudge$/, async ({ env, owner }) => {
    const nudge = await nudgeFor(env, owner);
    if (!nudge) return json({ sent: 0, note: "Nothing to nudge about right now." });
    const lines = await sendNudges(env);
    return json({ nudge, lines });
  }],
  // On demand, for testing: the Friday "Note to self" push, now.
  ["POST", /^\/api\/agent\/note$/, async ({ env }) => json({ lines: await sendNote(env) })],
  // Private pages (routes/pages.ts): Google sign-in only, never the passphrase.
  ["GET", new RegExp(`^/api/private/pages/${id}$`), getPrivatePage],
  ["POST", /^\/api\/devices$/, postDevice],
  ["GET", /^\/api\/me$/, getMe],
  ["GET", /^\/api\/jobs$/, getJobs],
  ["GET", new RegExp(`^/api/jobs/${id}$`), getJob],
  ["PATCH", new RegExp(`^/api/jobs/${id}$`), patchJob],
  ["POST", new RegExp(`^/api/jobs/${id}/status$`), patchJob],
  ["GET", new RegExp(`^/api/jobs/${id}/dive$`), getDive],
  ["POST", new RegExp(`^/api/jobs/${id}/dive$`), postDive],
  ["GET", new RegExp(`^/api/jobs/${id}/dive/progress$`), getDiveProgress], // the phone: HttpURLConnection can't send PATCH
];

// Which check a path needs. The author side takes the passphrase (the web app today) or a
// Google sign-in (the phone, from Hacksgiving on); the job routes and private pages take Google
// only. `fetchKeys` is for the tests, which sign tokens with their own key.
export async function gate(
  url: URL,
  request: Request,
  env: Env,
  fetchKeys?: FetchKeys,
): Promise<{ ok: true; owner: string } | { ok: false; res: Response }> {
  const p = url.pathname;
  const auth = request.headers.get("authorization");
  if (p.startsWith("/api/agent/")) {
    const g = await agentGate(auth, env);
    return g.ok ? { ok: true, owner: g.email } : { ok: false, res: json({ error: g.error }, g.status) };
  }
  if (p === "/api/me" || p === "/api/devices" || p === "/api/jobs" || p.startsWith("/api/jobs/") || p.startsWith("/api/private/")) {
    const g = await userGate(auth, env, fetchKeys);
    return g.ok ? { ok: true, owner: g.email } : { ok: false, res: json({ error: g.error }, g.status) };
  }
  if (p.startsWith("/api/author/")) {
    if (auth && !request.headers.has("x-author-passphrase")) {
      const g = await userGate(auth, env, fetchKeys);
      return g.ok ? { ok: true, owner: g.email } : { ok: false, res: json({ error: g.error }, g.status) };
    }
    const g = await authorGate(url, request.headers.get("x-author-passphrase"), env.AUTHOR_PASSPHRASE);
    return g.ok ? { ok: true, owner: "" } : { ok: false, res: json({ error: g.error }, g.status) };
  }
  return { ok: true, owner: "" };
}

export default {
  async fetch(request, env, ctx) {
    const url = new URL(request.url);
    for (const [method, pattern, handler] of routes) {
      const match = url.pathname.match(pattern);
      if (!match || request.method !== method) continue;
      try {
        const g = await gate(url, request, env);
        if (!g.ok) return g.res;
        return await handler({ request, env, url, owner: g.owner, waitUntil: (work) => ctx.waitUntil(work) }, ...match.slice(1));
      } catch (err) {
        console.error(err);
        const readable = apiErrorMessage(err); // e.g. the Files API upload failing
        if (readable) return json({ error: readable }, 502);
        return json({ error: "Something went wrong on the server." }, 500);
      }
    }
    return json({ error: "Not found." }, 404);
  },

  // The Worker's cron triggers (wrangler.jsonc > triggers): the twice-weekly scan, the daily nudge
  // and the Friday note.
  async scheduled(event, env, ctx) {
    const work = cronWork(event.cron, env);
    ctx.waitUntil(work.then((lines) => lines.forEach((l) => console.log(`[${event.cron}] ${l}`))));
  },
} satisfies ExportedHandler<Env>;
