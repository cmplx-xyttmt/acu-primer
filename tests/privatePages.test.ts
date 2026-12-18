import { beforeAll, beforeEach, describe, expect, it, vi } from "vitest";
import { readFileSync } from "node:fs";

// No network: FCM is replaced, and a throwaway RSA key stands in for Google's.
vi.mock("../src/worker/fcm.ts", () => ({
  sendPush: vi.fn(async (_sa: unknown, tokens: string[]) =>
    tokens.map((token) => (token === "gone-phone" ? { token, ok: false, gone: true, error: "HTTP 404" } : { token, ok: true }))),
}));

import worker, { gate, type Ctx } from "../src/worker/index.ts";
import { getPrivatePage } from "../src/worker/routes/pages.ts";
import { NOTE_CRON, cronWork } from "../src/worker/schedule.ts";
import { sendPush } from "../src/worker/fcm.ts";
import { clearGoogleKeyCache, type FetchKeys } from "../src/worker/google.ts";

const PAGE = "<!doctype html><html><body><p>dummy page</p></body></html>";
const AUD = "web-client.apps.googleusercontent.com";

// A D1 stand-in with just the calls these routes make. `pages` and `devices` are the tables' rows.
function fakeDb(pages: Record<string, string>, devices: string[], log: string[] = []) {
  const stmt = (sql: string, args: unknown[] = []) => ({
    bind: (...a: unknown[]) => stmt(sql, a),
    async first() {
      log.push(sql);
      if (sql.includes("FROM private_pages")) {
        const html = pages[String(args[0])];
        if (html === undefined) return null;
        return sql.includes("SELECT 1") ? { ok: 1 } : { html, updated_at: "2026-12-18T10:00:00Z" };
      }
      throw new Error(`unexpected first(): ${sql}`);
    },
    async all() {
      log.push(sql);
      if (sql.includes("FROM devices")) return { results: devices.map((token) => ({ token, owner: "isaac@example.com" })) };
      throw new Error(`unexpected all(): ${sql}`);
    },
    async run() {
      log.push(sql);
      if (sql.startsWith("DELETE FROM devices")) devices.splice(devices.indexOf(String(args[0])), 1);
      return {};
    },
  });
  return {
    prepare: (sql: string) => stmt(sql),
    batch: async (ss: { run: () => Promise<unknown> }[]) => Promise.all(ss.map((s) => s.run())),
  };
}

/** A DB that fails the test if anything reads it: for requests that must stop at the gate. */
const untouchable = { prepare: () => { throw new Error("the DB was read before the gate said yes"); } };

let privateKey: Parameters<typeof crypto.subtle.sign>[1];
let fetchKeys: FetchKeys;
const b64url = (bytes: Uint8Array) => btoa(String.fromCharCode(...bytes)).replace(/\+/g, "-").replace(/\//g, "_").replace(/=+$/, "");
const enc = (o: object) => b64url(new TextEncoder().encode(JSON.stringify(o)));
async function token(email: string) {
  const now = Math.floor(Date.now() / 1000);
  const body = `${enc({ alg: "RS256", kid: "k1" })}.${enc({ iss: "https://accounts.google.com", aud: AUD, exp: now + 600, iat: now, sub: "1", email, email_verified: true })}`;
  const sig = new Uint8Array(await crypto.subtle.sign("RSASSA-PKCS1-v1_5", privateKey, new TextEncoder().encode(body)));
  return `${body}.${b64url(sig)}`;
}

beforeAll(async () => {
  const pair = (await crypto.subtle.generateKey(
    { name: "RSASSA-PKCS1-v1_5", modulusLength: 2048, publicExponent: new Uint8Array([1, 0, 1]), hash: "SHA-256" },
    true,
    ["sign", "verify"],
  )) as { privateKey: typeof privateKey; publicKey: typeof privateKey };
  privateKey = pair.privateKey;
  const jwk = (await crypto.subtle.exportKey("jwk", pair.publicKey)) as { n?: string; e?: string };
  fetchKeys = async () => ({ keys: [{ kid: "k1", kty: "RSA", n: jwk.n!, e: jwk.e! }], maxAgeSeconds: 3600 });
});
beforeEach(() => {
  clearGoogleKeyCache();
  vi.mocked(sendPush).mockClear();
});

const URL_ = new URL("https://acu-primer.example.workers.dev/api/private/pages/note-to-self");
const signIn = { GOOGLE_CLIENT_IDS: AUD, ALLOWED_EMAILS: "isaac@example.com", AUTHOR_PASSPHRASE: "correct horse" };
const req = (headers: Record<string, string> = {}) => new Request(URL_, { headers });

describe("GET /api/private/pages/:slug, the gate", () => {
  it("lets the allowed Google account in", async () => {
    const g = await gate(URL_, req({ authorization: `Bearer ${await token("isaac@example.com")}` }), signIn as never, fetchKeys);
    expect(g).toMatchObject({ ok: true, owner: "isaac@example.com" });
  });

  it("refuses no token, a bad token, and another account", async () => {
    const statusOf = async (r: Request) => {
      const g = await gate(URL_, r, signIn as never, fetchKeys);
      return g.ok ? 200 : g.res.status;
    };
    expect(await statusOf(req())).toBe(401);
    expect(await statusOf(req({ authorization: "Bearer not.a-token" }))).toBe(401);
    expect(await statusOf(req({ authorization: `Bearer ${await token("someone@example.com")}` }))).toBe(403);
  });

  it("doesn't take the author passphrase", async () => {
    const g = await gate(URL_, req({ "x-author-passphrase": "correct horse" }), signIn as never, fetchKeys);
    expect(g.ok ? 200 : g.res.status).toBe(401);
  });

  it("fails closed when sign-in isn't configured", async () => {
    const g = await gate(URL_, req({ authorization: `Bearer ${await token("isaac@example.com")}` }), {} as never, fetchKeys);
    expect(g.ok ? 200 : g.res.status).toBe(503);
  });

  it("stops at the gate without reading the page", async () => {
    const env = { ...signIn, DB: untouchable } as never;
    const ctx = { waitUntil: () => {}, passThroughOnException: () => {} } as never;
    const res = await worker.fetch(req() as never, env, ctx);
    expect(res.status).toBe(401);
    expect(await res.text()).not.toContain("dummy page");
  });
});

describe("getPrivatePage", () => {
  const ctx = (pages: Record<string, string>) => ({ env: { DB: fakeDb(pages, []) } }) as unknown as Ctx;

  it("returns the page as HTML that no cache keeps", async () => {
    const res = await getPrivatePage(ctx({ "note-to-self": PAGE }), "note-to-self");
    expect(res.status).toBe(200);
    expect(res.headers.get("content-type")).toContain("text/html");
    expect(res.headers.get("cache-control")).toContain("no-store");
    expect(await res.text()).toBe(PAGE);
  });

  it("answers 404 for a page that isn't loaded", async () => {
    expect((await getPrivatePage(ctx({}), "note-to-self")).status).toBe(404);
  });
});

describe("the Friday note push", () => {
  const sa = JSON.stringify({ project_id: "p", client_email: "e", private_key: "k" });

  it("is in wrangler.jsonc's crons", () => {
    expect(readFileSync("wrangler.jsonc", "utf8")).toContain(`"${NOTE_CRON}"`);
  });

  it("sends one push to every phone, opening the note, and drops phones that are gone", async () => {
    const devices = ["phone-a", "gone-phone"];
    const env = { FCM_SERVICE_ACCOUNT: sa, DB: fakeDb({ "note-to-self": PAGE }, devices) } as never;
    expect(await cronWork(NOTE_CRON, env)).toEqual(["note: sent to 1 of 2"]);
    expect(sendPush).toHaveBeenCalledTimes(1);
    const [, tokens, msg] = vi.mocked(sendPush).mock.calls[0];
    expect(tokens).toEqual(["phone-a", "gone-phone"]);
    expect(msg).toMatchObject({ title: "Note to self", data: { open: "note" } });
    expect(JSON.stringify(msg)).not.toContain("dummy page");
    expect(devices).toEqual(["phone-a"]);
  });

  it("sends nothing when the page isn't loaded", async () => {
    const env = { FCM_SERVICE_ACCOUNT: sa, DB: fakeDb({}, ["phone-a"]) } as never;
    expect(await cronWork(NOTE_CRON, env)).toEqual(["note skipped: no note-to-self page loaded"]);
    expect(sendPush).not.toHaveBeenCalled();
  });

  it("sends nothing without push set up or a phone", async () => {
    expect(await cronWork(NOTE_CRON, { DB: untouchable } as never)).toEqual(["note skipped: FCM_SERVICE_ACCOUNT not set"]);
    const env = { FCM_SERVICE_ACCOUNT: sa, DB: fakeDb({ "note-to-self": PAGE }, []) } as never;
    expect(await cronWork(NOTE_CRON, env)).toEqual(["note skipped: no phone registered"]);
    expect(sendPush).not.toHaveBeenCalled();
  });
});
