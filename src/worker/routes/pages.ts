// Private pages (migrations/0011_private_pages.sql). GET /api/private/pages/:slug returns the page's
// HTML to a signed-in Google account in ALLOWED_EMAILS; gate() in index.ts checks that before this
// runs, and fails closed (401, 403 or 503). The pages are loaded with scripts/push-page.ts.

import { json } from "../http.ts";
import type { Ctx } from "../index.ts";

/** The page the Friday push opens. */
export const NOTE_SLUG = "note-to-self";

export async function getPrivatePage({ env }: Ctx, slug: string): Promise<Response> {
  const row = await env.DB.prepare("SELECT html, updated_at FROM private_pages WHERE slug = ?").bind(slug).first<{ html: string; updated_at: string }>();
  if (!row) return json({ error: "No such page." }, 404);
  return new Response(row.html, {
    headers: {
      "content-type": "text/html; charset=utf-8",
      // Private and personal: no shared cache may keep it. The phone keeps its own copy.
      "cache-control": "private, no-store",
      "x-updated-at": row.updated_at,
    },
  });
}
