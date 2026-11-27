// The author gate (spec.md > Components > Author gate), passphrase version: one owner,
// one secret, AUTHOR_PASSPHRASE. The author types it once; the browser sends it as the
// x-author-passphrase header on every /api/author/* request.
//
// If AUTHOR_PASSPHRASE isn't set, the author side is open only on localhost (so `npm run dev`
// works without a .dev.vars) and closed everywhere else: a deploy that forgot the secret
// fails closed, never open.

import { verifyGoogleIdToken, type FetchKeys } from "./google.ts";

export type Gate = { ok: true } | { ok: false; status: 401 | 503; error: string };

const LOCAL_HOSTS = new Set(["localhost", "127.0.0.1", "[::1]"]);

async function digest(text: string): Promise<Uint8Array> {
  return new Uint8Array(await crypto.subtle.digest("SHA-256", new TextEncoder().encode(text)));
}

// Compares hashes byte by byte without stopping early, so the time taken doesn't leak how
// much of a guess was right.
async function sameSecret(given: string, expected: string): Promise<boolean> {
  const [a, b] = await Promise.all([digest(given), digest(expected)]);
  let diff = 0;
  for (let i = 0; i < a.length; i++) diff |= a[i] ^ b[i];
  return diff === 0;
}

export async function authorGate(url: URL, given: string | null, expected: string | undefined): Promise<Gate> {
  if (!expected) {
    if (LOCAL_HOSTS.has(url.hostname)) return { ok: true };
    return { ok: false, status: 503, error: "The author side isn't set up on this server yet." };
  }
  if (given && (await sameSecret(given, expected))) return { ok: true };
  return { ok: false, status: 401, error: "Wrong or missing author passphrase." };
}

// -- Google sign-in, for the job agent's app routes (and the author side) -----------------
//
// The app sends `Authorization: Bearer <Google ID token>`. The token must be for one of
// GOOGLE_CLIENT_IDS (comma-separated OAuth client ids) and its email must be in
// ALLOWED_EMAILS (comma-separated). Both unset means nobody gets in: fail closed.

export type UserGate = { ok: true; email: string } | { ok: false; status: 401 | 403 | 503; error: string };

const list = (s: string | undefined) =>
  (s ?? "").split(",").map((x) => x.trim().toLowerCase()).filter(Boolean);

export function bearer(header: string | null): string | null {
  const m = /^Bearer\s+(\S+)$/i.exec(header ?? "");
  return m ? m[1] : null;
}

export async function userGate(
  authorization: string | null,
  env: { GOOGLE_CLIENT_IDS?: string; ALLOWED_EMAILS?: string },
  fetchKeys?: FetchKeys,
): Promise<UserGate> {
  // Client ids are case-sensitive in tokens, so only the emails are lowercased.
  const audiences = (env.GOOGLE_CLIENT_IDS ?? "").split(",").map((x) => x.trim()).filter(Boolean);
  const allowed = list(env.ALLOWED_EMAILS);
  if (!audiences.length || !allowed.length) {
    return { ok: false, status: 503, error: "Google sign-in isn't set up on this server yet." };
  }
  const token = bearer(authorization);
  if (!token) return { ok: false, status: 401, error: "Sign in with Google first." };
  const user = await verifyGoogleIdToken(token, audiences, fetchKeys);
  if (!user) return { ok: false, status: 401, error: "That sign-in has expired or isn't valid. Sign in again." };
  if (!allowed.includes(user.email)) return { ok: false, status: 403, error: `${user.email} doesn't have access.` };
  return { ok: true, email: user.email };
}

// -- The agent's key, for /api/agent/* ------------------------------------------------------
//
// Only the Sprites gateway holds AGENT_API_KEY: the Sprite calls the gateway, and the gateway
// adds `Authorization: Bearer <key>` on the way here. The key never sits on the Sprite.
// AGENT_OWNER is whose data the agent writes (the owner's Google email).

export async function agentGate(
  authorization: string | null,
  env: { AGENT_API_KEY?: string; AGENT_OWNER?: string },
): Promise<UserGate> {
  if (!env.AGENT_API_KEY || !env.AGENT_OWNER) {
    return { ok: false, status: 503, error: "The agent key isn't set up on this server yet." };
  }
  const given = bearer(authorization);
  if (!given || !(await sameSecret(given, env.AGENT_API_KEY))) {
    return { ok: false, status: 401, error: "Wrong or missing agent key." };
  }
  return { ok: true, email: env.AGENT_OWNER.toLowerCase() };
}
