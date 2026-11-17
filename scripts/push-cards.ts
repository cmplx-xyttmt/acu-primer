// Check a cards file against the contract (forgetting/CONTRACT.md) and load it into D1.
//
//   npm run cards:local -- forgetting/cards/maths.json
//   npm run cards:remote -- forgetting/cards/maths.json forgetting/cards/squares.json
//
// A file is { "decks": [...], "cards": [...] }. Cards are matched by id: a new card starts in
// box 1, due today; an existing card gets the new text and keeps its schedule and its flag.
// The same rules as PUT /api/author/cards, through wrangler, so no passphrase is needed.

import { readFileSync, writeFileSync, mkdtempSync } from "node:fs";
import { join } from "node:path";
import { tmpdir } from "node:os";
import { execFileSync } from "node:child_process";
import { CardUpload, localDay } from "../src/shared/recall.ts";

const args = process.argv.slice(2);
const target = args.includes("--remote") ? "--remote" : "--local";
const files = args.filter((a) => !a.startsWith("--"));
if (files.length === 0) {
  console.error("Usage: tsx scripts/push-cards.ts --local|--remote <cards.json>...");
  process.exit(1);
}

const q = (v: string | number | null) => (v === null ? "NULL" : typeof v === "number" ? String(v) : `'${v.replaceAll("'", "''")}'`);
const now = new Date().toISOString();
const today = localDay();
const sql: string[] = [];
let total = 0;

for (const file of files) {
  const parsed = CardUpload.safeParse(JSON.parse(readFileSync(file, "utf8")));
  if (!parsed.success) {
    console.error(`${file}:`);
    for (const issue of parsed.error.issues.slice(0, 10)) console.error(`  ${issue.path.join(".")}: ${issue.message}`);
    process.exit(1);
  }
  const ids = parsed.data.cards.map((c) => c.id);
  const dupes = ids.filter((id, i) => ids.indexOf(id) !== i);
  if (dupes.length) {
    console.error(`${file}: duplicate ids ${[...new Set(dupes)].join(", ")}`);
    process.exit(1);
  }
  for (const d of parsed.data.decks)
    sql.push(
      `INSERT INTO recall_decks (id, title, work) VALUES (${q(d.id)}, ${q(d.title)}, ${d.work ? 1 : 0})
       ON CONFLICT (id) DO UPDATE SET title = excluded.title, work = excluded.work;`,
    );
  for (const c of parsed.data.cards) {
    const { id, deck, ...body } = c;
    sql.push(
      `INSERT INTO recall_cards (id, deck_id, body, box, due, created_at, updated_at)
       VALUES (${q(id)}, ${q(deck)}, ${q(JSON.stringify(body))}, 1, ${q(today)}, ${q(now)}, ${q(now)})
       ON CONFLICT (id) DO UPDATE SET deck_id = excluded.deck_id, body = excluded.body, updated_at = excluded.updated_at;`,
    );
  }
  total += parsed.data.cards.length;
  console.log(`${file}: ${parsed.data.cards.length} cards, ${parsed.data.decks.length} deck(s)`);
}

const out = join(mkdtempSync(join(tmpdir(), "cards-")), "cards.sql");
writeFileSync(out, sql.join("\n"));
execFileSync("npx", ["wrangler", "d1", "execute", "acu-primer", target, "-c", "wrangler.jsonc", "--file", out, "-y"], { stdio: "inherit" });
console.log(`Loaded ${total} cards (${target.slice(2)}).`);
