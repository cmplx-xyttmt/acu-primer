import { beforeAll, beforeEach, describe, expect, it } from "vitest";
import { agentGate, userGate } from "../src/worker/auth.ts";
import { clearGoogleKeyCache, verifyGoogleIdToken, type FetchKeys } from "../src/worker/google.ts";

// A throwaway RSA key stands in for Google's, so these tests never touch the network.
let privateKey: Parameters<typeof crypto.subtle.sign>[1];
let fetchKeys: FetchKeys;
const AUD = "web-client.apps.googleusercontent.com";
const NOW = 1_800_000_000;

const b64url = (bytes: Uint8Array) => btoa(String.fromCharCode(...bytes)).replace(/\+/g, "-").replace(/\//g, "_").replace(/=+$/, "");
const enc = (o: object) => b64url(new TextEncoder().encode(JSON.stringify(o)));

async function token(claims: Record<string, unknown>, header: Record<string, unknown> = { alg: "RS256", kid: "k1" }) {
  const body = `${enc(header)}.${enc({ iss: "https://accounts.google.com", aud: AUD, exp: NOW + 600, iat: NOW, sub: "1", email: "isaac@example.com", email_verified: true, ...claims })}`;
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
beforeEach(() => clearGoogleKeyCache());

describe("verifyGoogleIdToken", () => {
  it("accepts a good token and returns the lowercased email", async () => {
    const user = await verifyGoogleIdToken(await token({ email: "Isaac@Example.com" }), [AUD], fetchKeys, NOW);
    expect(user).toMatchObject({ email: "isaac@example.com", sub: "1" });
  });

  it("refuses a token for another app, an expired one, an unverified email, or another issuer", async () => {
    expect(await verifyGoogleIdToken(await token({ aud: "someone-else" }), [AUD], fetchKeys, NOW)).toBeNull();
    expect(await verifyGoogleIdToken(await token({ exp: NOW - 120 }), [AUD], fetchKeys, NOW)).toBeNull();
    expect(await verifyGoogleIdToken(await token({ email_verified: false }), [AUD], fetchKeys, NOW)).toBeNull();
    expect(await verifyGoogleIdToken(await token({ iss: "https://evil.example" }), [AUD], fetchKeys, NOW)).toBeNull();
  });

  it("refuses a tampered payload, an unknown key, and alg none", async () => {
    const good = await token({});
    const [h, , s] = good.split(".");
    const forged = `${h}.${enc({ iss: "https://accounts.google.com", aud: AUD, exp: NOW + 600, email: "attacker@example.com", email_verified: true })}.${s}`;
    expect(await verifyGoogleIdToken(forged, [AUD], fetchKeys, NOW)).toBeNull();
    expect(await verifyGoogleIdToken(await token({}, { alg: "RS256", kid: "other" }), [AUD], fetchKeys, NOW)).toBeNull();
    expect(await verifyGoogleIdToken(`${enc({ alg: "none", kid: "k1" })}.${good.split(".")[1]}.`, [AUD], fetchKeys, NOW)).toBeNull();
    expect(await verifyGoogleIdToken("not.a-token", [AUD], fetchKeys, NOW)).toBeNull();
  });
});

describe("userGate", () => {
  const env = { GOOGLE_CLIENT_IDS: `android-client, ${AUD}`, ALLOWED_EMAILS: "isaac@example.com" };

  it("fails closed when sign-in isn't configured", async () => {
    expect(await userGate("Bearer x", {}, fetchKeys)).toMatchObject({ ok: false, status: 503 });
  });

  it("asks for a token, and turns away emails not on the list", async () => {
    expect(await userGate(null, env, fetchKeys)).toMatchObject({ ok: false, status: 401 });
    // userGate checks against the real clock, so these tokens are signed for now.
    const now = Math.floor(Date.now() / 1000);
    const stranger = await token({ email: "stranger@example.com", exp: now + 600, iat: now });
    expect(await userGate(`Bearer ${stranger}`, env, fetchKeys)).toMatchObject({ ok: false, status: 403 });
    const me = await token({ exp: now + 600, iat: now });
    expect(await userGate(`Bearer ${me}`, env, fetchKeys)).toEqual({ ok: true, email: "isaac@example.com" });
  });
});

describe("agentGate", () => {
  const env = { AGENT_API_KEY: "s3cret-key", AGENT_OWNER: "Isaac@Example.com" };

  it("lets the gateway's key in, as the owner", async () => {
    expect(await agentGate("Bearer s3cret-key", env)).toEqual({ ok: true, email: "isaac@example.com" });
  });

  it("refuses a wrong or missing key, and fails closed when unset", async () => {
    expect(await agentGate("Bearer s3cret-kez", env)).toMatchObject({ ok: false, status: 401 });
    expect(await agentGate(null, env)).toMatchObject({ ok: false, status: 401 });
    expect(await agentGate("Bearer s3cret-key", {})).toMatchObject({ ok: false, status: 503 });
  });
});
