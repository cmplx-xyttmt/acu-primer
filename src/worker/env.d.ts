// Secrets aren't in wrangler.jsonc, so `wrangler types` can't see them. Locally they come
// from .dev.vars; in production from `npx wrangler secret put <NAME>`.
interface Secrets {
  AUTHOR_PASSPHRASE?: string;
  ANTHROPIC_API_KEY?: string;
  CLAUDE_API_KEY?: string; // the same key under the name Isaac uses in .env
  AGENT_API_KEY?: string; // the key the Sprites gateway sends for the job agent (auth.ts > agentGate)
  AGENT_OWNER?: string; // whose job data the agent writes: the owner's Google email
  GOOGLE_CLIENT_IDS?: string; // comma-separated OAuth client ids a Google ID token may be for
  ALLOWED_EMAILS?: string; // comma-separated Google emails allowed to sign in
  DIVE_URL?: string; // the Sprite's URL, where the deep-dive server runs
  DIVE_KEY?: string; // shared with the dive server on the Sprite (~/.config/job-agent/dive_key)
  FCM_SERVICE_ACCOUNT?: string; // the Firebase service account JSON, for push (fcm.ts)
  FAKE_DRAFTS?: string; // "1" or "some-fail": fake drafting, local addresses only (fakeDraft.ts)
}
interface Env extends Secrets {}
declare namespace Cloudflare {
  interface Env extends Secrets {}
}
