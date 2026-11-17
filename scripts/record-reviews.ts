// Record answers from a recall session run in Claude Code (the /recall-session skill), where
// Isaac types his answers and Claude grades them against the card and the code.
//
//   npm run reviews:remote -- forgetting/sessions/cryptopals-2026-11-20.json
//
// The file is { "reviews": [{ "card": "crypto-ecb-detect", "grade": "good", "note"?: "..." }] },
// in the order the cards were answered. Each review counts for real (practice: false) and moves
// its card by the Leitner rules, like an answer in the apps.

import { readFileSync, writeFileSync, mkdtempSync } from "node:fs";
import { join } from "node:path";
import { tmpdir } from "node:os";
import { execFileSync } from "node:child_process";
import { randomUUID } from "node:crypto";
import { z } from "zod";
import { GRADES, localDay, schedule, type CardState } from "../src/shared/recall.ts";

const args = process.argv.slice(2);
const target = args.includes("--remote") ? "--remote" : "--local";
const file = args.find((a) => !a.startsWith("--"));
if (!file) {
  console.error("Usage: tsx scripts/record-reviews.ts --local|--remote <reviews.json>");
  process.exit(1);
}

const Input = z.strictObject({
  reviews: z.array(z.strictObject({ card: z.string(), grade: z.enum(GRADES), note: z.string().max(1000).optional() })).min(1),
});
const parsed = Input.safeParse(JSON.parse(readFileSync(file, "utf8")));
if (!parsed.success) {
  console.error(parsed.error.issues.slice(0, 5).map((i) => `${i.path.join(".")}: ${i.message}`).join("\n"));
  process.exit(1);
}
const reviews = parsed.data.reviews;

const q = (v: string | number | null) => (v === null ? "NULL" : typeof v === "number" ? String(v) : `'${v.replaceAll("'", "''")}'`);
const d1 = (extra: string[]) =>
  execFileSync("npx", ["wrangler", "d1", "execute", "acu-primer", target, "-c", "wrangler.jsonc", ...extra], { encoding: "utf8" });

const ids = [...new Set(reviews.map((r) => r.card))];
const rows = JSON.parse(d1(["--json", "--command", `SELECT id, box, due, flagged_at FROM recall_cards WHERE id IN (${ids.map(q).join(",")})`]))[0]
  .results as { id: string; box: number; due: string; flagged_at: string | null }[];
const states = new Map<string, CardState>(rows.map((r) => [r.id, { box: r.box, due: r.due, flagged: r.flagged_at !== null }]));
const missing = ids.filter((id) => !states.has(id));
if (missing.length) {
  console.error(`Unknown cards: ${missing.join(", ")}`);
  process.exit(1);
}

const day = localDay();
const start = Date.now();
const sql: string[] = [];
reviews.forEach((r, i) => {
  const at = new Date(start + i).toISOString(); // keeps the answer order
  states.set(r.card, schedule(states.get(r.card)!, r.grade, day, false));
  sql.push(
    `INSERT INTO recall_reviews (id, card_id, grade, practice, day, at, device, note, received_at)
     VALUES (${q(randomUUID())}, ${q(r.card)}, ${q(r.grade)}, 0, ${q(day)}, ${q(at)}, 'claude-code', ${q(r.note ?? null)}, ${q(at)});`,
  );
  if (r.grade === "flag") sql.push(`UPDATE recall_cards SET flagged_at = COALESCE(flagged_at, ${q(at)}), flag_note = ${q(r.note ?? null)} WHERE id = ${q(r.card)};`);
});
for (const [id, s] of states) sql.push(`UPDATE recall_cards SET box = ${s.box}, due = ${q(s.due)} WHERE id = ${q(id)};`);

const out = join(mkdtempSync(join(tmpdir(), "reviews-")), "reviews.sql");
writeFileSync(out, sql.join("\n"));
d1(["--file", out, "-y"]);
const tally = (g: string[]) => reviews.filter((r) => g.includes(r.grade)).length;
console.log(
  `Recorded ${reviews.length} answers (${target.slice(2)}): ${tally(["good", "right"])} right, ${tally(["hard"])} hard, ${tally(["again", "wrong"])} missed.`,
);
