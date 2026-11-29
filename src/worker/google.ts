// Google sign-in: checks a Google ID token (a JWT) the way Google's docs say to, with WebCrypto
// and no library. The phone (and later the web app) signs in with Google and sends the token
// as `Authorization: Bearer <id token>`.
//
// A token passes when: it's RS256, signed by one of Google's current keys, issued by Google,
// meant for one of our OAuth client ids (`aud`), not expired, and its email is verified.
// Which emails may use the app is decided by the caller (auth.ts), not here.

export interface GoogleUser {
  email: string;
  name?: string;
  sub: string;
}

interface Jwk {
  kid: string;
  kty: string;
  n: string;
  e: string;
  alg?: string;
}

export type FetchKeys = () => Promise<{ keys: Jwk[]; maxAgeSeconds: number }>;

const CERTS_URL = "https://www.googleapis.com/oauth2/v3/certs";
const ISSUERS = new Set(["accounts.google.com", "https://accounts.google.com"]);
const SKEW_SECONDS = 60; // allow for a phone clock that's a little off

export const fetchGoogleKeys: FetchKeys = async () => {
  const res = await fetch(CERTS_URL);
  if (!res.ok) throw new Error(`Google keys: HTTP ${res.status}`);
  const maxAge = Number(/max-age=(\d+)/.exec(res.headers.get("cache-control") ?? "")?.[1] ?? 3600);
  return { keys: ((await res.json()) as { keys: Jwk[] }).keys, maxAgeSeconds: maxAge };
};

// Google rotates its keys every few days, and the response says how long to keep them.
// The cache lives as long as the Worker isolate, which is fine: a miss just fetches again.
let cache: { keys: Jwk[]; until: number } | null = null;

async function keyFor(kid: string, fetchKeys: FetchKeys, now: number): Promise<Jwk | undefined> {
  if (!cache || cache.until < now || !cache.keys.some((k) => k.kid === kid)) {
    const { keys, maxAgeSeconds } = await fetchKeys();
    cache = { keys, until: now + maxAgeSeconds };
  }
  return cache.keys.find((k) => k.kid === kid);
}

export function clearGoogleKeyCache(): void {
  cache = null;
}

function b64urlBytes(s: string): Uint8Array {
  const b64 = s.replace(/-/g, "+").replace(/_/g, "/") + "===".slice((s.length + 3) % 4);
  return Uint8Array.from(atob(b64), (c) => c.charCodeAt(0));
}

function b64urlJson(s: string): Record<string, unknown> {
  return JSON.parse(new TextDecoder().decode(b64urlBytes(s)));
}

export async function verifyGoogleIdToken(
  token: string,
  audiences: string[],
  fetchKeys: FetchKeys = fetchGoogleKeys,
  now: number = Math.floor(Date.now() / 1000),
): Promise<GoogleUser | null> {
  const parts = token.split(".");
  if (parts.length !== 3) return null;
  let header: Record<string, unknown>, claims: Record<string, unknown>;
  try {
    header = b64urlJson(parts[0]);
    claims = b64urlJson(parts[1]);
  } catch {
    return null;
  }
  if (header.alg !== "RS256" || typeof header.kid !== "string") return null;

  const jwk = await keyFor(header.kid, fetchKeys, now);
  if (!jwk) return null;
  const key = await crypto.subtle.importKey(
    "jwk",
    { kty: jwk.kty, n: jwk.n, e: jwk.e, alg: "RS256", ext: true },
    { name: "RSASSA-PKCS1-v1_5", hash: "SHA-256" },
    false,
    ["verify"],
  );
  const signed = new TextEncoder().encode(`${parts[0]}.${parts[1]}`);
  const ok = await crypto.subtle.verify("RSASSA-PKCS1-v1_5", key, b64urlBytes(parts[2]), signed);
  if (!ok) return null;

  if (!ISSUERS.has(String(claims.iss))) return null;
  if (!audiences.includes(String(claims.aud))) return null;
  if (typeof claims.exp !== "number" || claims.exp + SKEW_SECONDS < now) return null;
  if (typeof claims.iat === "number" && claims.iat - SKEW_SECONDS > now) return null;
  if (claims.email_verified !== true || typeof claims.email !== "string") return null;
  return {
    email: claims.email.toLowerCase(),
    sub: String(claims.sub),
    ...(typeof claims.name === "string" ? { name: claims.name } : {}),
  };
}
