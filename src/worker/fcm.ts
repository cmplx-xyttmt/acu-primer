// Push notifications through Firebase Cloud Messaging's HTTP v1 API, with WebCrypto and no library.
//
// FCM wants an OAuth access token for a service account. We make one the way Google's docs describe
// for servers without an SDK: sign a short JWT with the service account's private key (RS256), trade
// it at Google's token endpoint for an access token, and keep that for its hour. The service account
// JSON (from Firebase console > Project settings > Service accounts) is the FCM_SERVICE_ACCOUNT secret.

export interface ServiceAccount {
  project_id: string;
  client_email: string;
  private_key: string; // PEM, PKCS#8
}

export interface PushMessage {
  title: string;
  body: string;
  data?: Record<string, string>; // e.g. {open: "jobs"}; the app reads it when the notification is tapped
}

const TOKEN_URL = "https://oauth2.googleapis.com/token";
const SCOPE = "https://www.googleapis.com/auth/firebase.messaging";

let cached: { email: string; token: string; until: number } | null = null;

const b64url = (bytes: Uint8Array) =>
  btoa(String.fromCharCode(...bytes)).replace(/\+/g, "-").replace(/\//g, "_").replace(/=+$/, "");
const b64urlText = (s: string) => b64url(new TextEncoder().encode(s));

function pemToDer(pem: string): Uint8Array {
  const body = pem.replace(/-----(BEGIN|END) PRIVATE KEY-----/g, "").replace(/\s+/g, "");
  return Uint8Array.from(atob(body), (c) => c.charCodeAt(0));
}

/** The signed JWT Google trades for an access token. Exported for the tests. */
export async function serviceAccountJwt(sa: ServiceAccount, now: number): Promise<string> {
  const header = b64urlText(JSON.stringify({ alg: "RS256", typ: "JWT" }));
  const claims = b64urlText(JSON.stringify({ iss: sa.client_email, scope: SCOPE, aud: TOKEN_URL, iat: now, exp: now + 3600 }));
  const key = await crypto.subtle.importKey(
    "pkcs8",
    pemToDer(sa.private_key),
    { name: "RSASSA-PKCS1-v1_5", hash: "SHA-256" },
    false,
    ["sign"],
  );
  const sig = new Uint8Array(await crypto.subtle.sign("RSASSA-PKCS1-v1_5", key, new TextEncoder().encode(`${header}.${claims}`)));
  return `${header}.${claims}.${b64url(sig)}`;
}

async function accessToken(sa: ServiceAccount): Promise<string> {
  const now = Math.floor(Date.now() / 1000);
  if (cached && cached.email === sa.client_email && cached.until > now + 60) return cached.token;
  const res = await fetch(TOKEN_URL, {
    method: "POST",
    headers: { "content-type": "application/x-www-form-urlencoded" },
    body: new URLSearchParams({
      grant_type: "urn:ietf:params:oauth:grant-type:jwt-bearer",
      assertion: await serviceAccountJwt(sa, now),
    }),
  });
  if (!res.ok) throw new Error(`Google token: HTTP ${res.status} ${(await res.text()).slice(0, 200)}`);
  const { access_token, expires_in } = (await res.json()) as { access_token: string; expires_in: number };
  cached = { email: sa.client_email, token: access_token, until: now + expires_in };
  return access_token;
}

export type SendResult = { token: string; ok: true } | { token: string; ok: false; gone: boolean; error: string };

/** Sends one message to each device token. `gone` marks tokens to delete (the app was uninstalled). */
export async function sendPush(sa: ServiceAccount, tokens: string[], msg: PushMessage): Promise<SendResult[]> {
  const auth = await accessToken(sa);
  const url = `https://fcm.googleapis.com/v1/projects/${sa.project_id}/messages:send`;
  return Promise.all(
    tokens.map(async (token): Promise<SendResult> => {
      const res = await fetch(url, {
        method: "POST",
        headers: { authorization: `Bearer ${auth}`, "content-type": "application/json" },
        body: JSON.stringify({
          message: {
            token,
            // A notification message: Android shows it itself when the app is in the background, and
            // a tap opens the app with `data` as intent extras. In the foreground the app shows it.
            notification: { title: msg.title, body: msg.body },
            data: msg.data ?? {},
            android: { priority: "HIGH", notification: { channel_id: "jobs" } },
          },
        }),
      });
      if (res.ok) return { token, ok: true };
      const text = await res.text();
      const gone = res.status === 404 || /UNREGISTERED|registration-token-not-registered/.test(text);
      return { token, ok: false, gone, error: `HTTP ${res.status} ${text.slice(0, 200)}` };
    }),
  );
}
