// Recall routes (forgetting/CONTRACT.md). All under /api/author/, so the author passphrase
// guards them: the cards are Isaac's own, and grading writes.

import { CardUpload, ReviewBatch, addDays, localDay, schedule, type Card, type CardState } from "../../shared/recall.ts";
import { json } from "../http.ts";
import type { Ctx } from "../index.ts";

/** SQL for "card c is in a deck that isn't parked". */
export const ACTIVE = "c.deck_id NOT IN (SELECT id FROM recall_decks WHERE parked = 1)";

interface CardRow {
  id: string;
  deck_id: string;
  body: string;
  box: number;
  due: string;
  flagged_at: string | null;
  last_seen: string | null;
}

// GET /api/author/cards?day=YYYY-MM-DD: every deck and card, with its schedule, and how many
// answers were given on that day (the device's today), flags not counted. Parked decks and their
// cards are left out, so every client skips them without knowing about parking.
export async function getCards({ env, url }: Ctx): Promise<Response> {
  const day = url.searchParams.get("day") ?? localDay();
  const [decks, cards, today] = await env.DB.batch<Record<string, unknown>>([
    env.DB.prepare("SELECT id, title, work FROM recall_decks WHERE parked = 0 ORDER BY title"),
    env.DB.prepare(
      `SELECT c.id, c.deck_id, c.body, c.box, c.due, c.flagged_at,
              (SELECT MAX(r.at) FROM recall_reviews r WHERE r.card_id = c.id) AS last_seen
       FROM recall_cards c WHERE ${ACTIVE} ORDER BY c.id`,
    ),
    env.DB.prepare("SELECT COUNT(*) AS n FROM recall_reviews WHERE day = ? AND grade != 'flag'").bind(day),
  ]);
  return json({
    reviewedToday: (today.results[0]?.n as number) ?? 0,
    decks: decks.results.map((d) => ({ id: d.id, title: d.title, work: d.work === 1 })),
    cards: (cards.results as unknown as CardRow[]).map((r) => ({
      ...(JSON.parse(r.body) as Card),
      id: r.id,
      deck: r.deck_id,
      box: r.box,
      due: r.due,
      flagged: r.flagged_at !== null,
      ...(r.last_seen ? { lastSeen: r.last_seen } : {}),
    })),
  });
}

// PUT /api/author/cards: add or replace cards and decks. A replaced card keeps its schedule.
export async function putCards({ env, request }: Ctx): Promise<Response> {
  const parsed = CardUpload.safeParse(await request.json().catch(() => null));
  if (!parsed.success) return json({ error: `Bad cards: ${parsed.error.issues.slice(0, 3).map((i) => `${i.path.join(".")} ${i.message}`).join("; ")}` }, 400);
  const { decks, cards } = parsed.data;
  const now = new Date().toISOString();
  const today = localDay();
  const statements = [
    ...decks.map((d) =>
      env.DB.prepare(
        `INSERT INTO recall_decks (id, title, work) VALUES (?, ?, ?)
         ON CONFLICT (id) DO UPDATE SET title = excluded.title, work = excluded.work`,
      ).bind(d.id, d.title, d.work ? 1 : 0),
    ),
    ...cards.map((c) => {
      const { id, deck, ...body } = c;
      return env.DB.prepare(
        `INSERT INTO recall_cards (id, deck_id, body, box, due, created_at, updated_at) VALUES (?, ?, ?, 1, ?, ?, ?)
         ON CONFLICT (id) DO UPDATE SET deck_id = excluded.deck_id, body = excluded.body, updated_at = excluded.updated_at`,
      ).bind(id, deck, JSON.stringify(body), today, now, now);
    }),
  ];
  await env.DB.batch(statements);
  return json({ saved: cards.length });
}

// POST /api/author/cards/reviews: answers from a device. Each new review moves its card by
// the Leitner rules; a review id seen before is skipped, so a resent batch changes nothing.
export async function postReviews({ env, request }: Ctx): Promise<Response> {
  const parsed = ReviewBatch.safeParse(await request.json().catch(() => null));
  if (!parsed.success) return json({ error: "Send { reviews: [...] } with 1 to 200 valid reviews." }, 400);
  const reviews = [...parsed.data.reviews].sort((a, b) => a.at.localeCompare(b.at));
  const ids = [...new Set(reviews.map((r) => r.card))];
  const marks = ids.map(() => "?").join(",");
  const [cardRows, seenRows] = await env.DB.batch<Record<string, unknown>>([
    env.DB.prepare(`SELECT id, box, due, flagged_at FROM recall_cards WHERE id IN (${marks})`).bind(...ids),
    env.DB.prepare(`SELECT id FROM recall_reviews WHERE id IN (${reviews.map(() => "?").join(",")})`).bind(...reviews.map((r) => r.id)),
  ]);
  const states = new Map<string, CardState>(
    cardRows.results.map((r) => [r.id as string, { box: r.box as number, due: r.due as string, flagged: r.flagged_at !== null }]),
  );
  const seen = new Set(seenRows.results.map((r) => r.id as string));
  const notes = new Map<string, string | null>();
  const now = new Date().toISOString();
  const statements: D1PreparedStatement[] = [];
  for (const r of reviews) {
    const state = states.get(r.card);
    if (!state || seen.has(r.id)) continue; // unknown card, or already applied
    seen.add(r.id);
    states.set(r.card, schedule(state, r.grade, r.day, r.practice));
    if (r.grade === "flag") notes.set(r.card, r.note ?? null);
    statements.push(
      env.DB.prepare(
        `INSERT OR IGNORE INTO recall_reviews (id, card_id, grade, practice, day, at, device, note, received_at)
         VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?)`,
      ).bind(r.id, r.card, r.grade, r.practice ? 1 : 0, r.day, r.at, r.device, r.note ?? null, now),
    );
  }
  for (const [id, s] of states) {
    statements.push(
      env.DB.prepare(
        `UPDATE recall_cards SET box = ?, due = ?,
           flagged_at = CASE WHEN ? THEN COALESCE(flagged_at, ?) ELSE flagged_at END,
           flag_note = CASE WHEN ? THEN ? ELSE flag_note END
         WHERE id = ?`,
      ).bind(s.box, s.due, s.flagged ? 1 : 0, now, notes.has(id) ? 1 : 0, notes.get(id) ?? null, id),
    );
  }
  if (statements.length > 0) await env.DB.batch(statements);
  return json({ cards: [...states].map(([id, s]) => ({ id, ...s })) });
}

// GET /api/author/cards/stats?day=YYYY-MM-DD: per deck, how much is known (box 3 or higher)
// and how often cards were recalled in the last 14 days (forgetting/CONTRACT.md > Stats).
export async function getStats({ env, url }: Ctx): Promise<Response> {
  const day = url.searchParams.get("day") ?? localDay();
  const since = addDays(day, -13); // today and the 13 days before it
  const [decks, cards, answers] = await env.DB.batch<Record<string, unknown>>([
    env.DB.prepare("SELECT id, title FROM recall_decks WHERE parked = 0 ORDER BY title"),
    env.DB.prepare(
      `SELECT c.deck_id, c.box,
              EXISTS (SELECT 1 FROM recall_reviews r WHERE r.card_id = c.id AND r.grade != 'flag') AS seen,
              (SELECT MAX(r.at) FROM recall_reviews r WHERE r.card_id = c.id AND r.grade != 'flag') AS last
       FROM recall_cards c WHERE c.flagged_at IS NULL AND ${ACTIVE}`,
    ),
    env.DB.prepare(
      `SELECT c.deck_id, r.grade, COUNT(*) AS n FROM recall_reviews r JOIN recall_cards c ON c.id = r.card_id
       WHERE ${ACTIVE} AND r.day >= ? AND r.day <= ? AND r.grade IN ('again', 'hard', 'good', 'right', 'wrong')
       GROUP BY c.deck_id, r.grade`,
    ).bind(since, day),
  ]);
  const blank = () => ({ cards: 0, seen: 0, known: 0, boxes: [0, 0, 0, 0, 0], answers14: 0, recalled14: 0, hard14: 0, lastReviewed: null as string | null });
  const total = blank();
  const byDeck = new Map(decks.results.map((d) => [d.id as string, { id: d.id as string, title: d.title as string, ...blank() }]));
  const add = (deck: string, f: (s: ReturnType<typeof blank>) => void) => {
    const s = byDeck.get(deck);
    if (s) f(s);
    f(total);
  };
  for (const c of cards.results) {
    add(c.deck_id as string, (s) => {
      s.cards++;
      if (c.seen) s.seen++;
      if ((c.box as number) >= 3) s.known++;
      s.boxes[(c.box as number) - 1]++;
      if (c.last && (!s.lastReviewed || (c.last as string) > s.lastReviewed)) s.lastReviewed = c.last as string;
    });
  }
  for (const a of answers.results) {
    const n = a.n as number;
    add(a.deck_id as string, (s) => {
      s.answers14 += n;
      if (a.grade === "good" || a.grade === "right") s.recalled14 += n;
      if (a.grade === "hard") s.hard14 += n;
    });
  }
  return json({ decks: [...byDeck.values()], total });
}
