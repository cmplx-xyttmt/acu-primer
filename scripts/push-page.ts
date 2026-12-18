// Load a private page into D1 (migrations/0011_private_pages.sql), for GET /api/private/pages/:slug.
//
//   npm run note:local                        # ~/Documents/private/note-to-self.html
//   npm run note:remote
//   npm run note:remote -- path/to/page.html  # another file, same slug
//   npm run note:remote -- page.html --slug=other
//
// Like push-cards.ts, it goes through wrangler, so no sign-in is needed. The page is private: the
// script prints only its size and a short hash, never its text, and deletes the SQL file it wrote.

import { readFileSync, writeFileSync, mkdtempSync, rmSync } from "node:fs";
import { join } from "node:path";
import { homedir, tmpdir } from "node:os";
import { createHash } from "node:crypto";
import { execFileSync } from "node:child_process";

const args = process.argv.slice(2);
const target = args.includes("--remote") ? "--remote" : "--local";
const slug = args.find((a) => a.startsWith("--slug="))?.slice(7) ?? "note-to-self";
const file = args.find((a) => !a.startsWith("--")) ?? join(homedir(), "Documents", "private", "note-to-self.html");

if (!/^[a-z0-9-]+$/.test(slug)) {
  console.error(`Bad slug "${slug}": lowercase letters, digits and hyphens only.`);
  process.exit(1);
}
const html = readFileSync(file, "utf8");
if (!/<html/i.test(html)) {
  console.error(`${file} doesn't look like an HTML page.`);
  process.exit(1);
}

const q = (v: string) => `'${v.replaceAll("'", "''")}'`;
const now = new Date().toISOString();
const sql = `INSERT INTO private_pages (slug, html, updated_at) VALUES (${q(slug)}, ${q(html)}, ${q(now)})
  ON CONFLICT (slug) DO UPDATE SET html = excluded.html, updated_at = excluded.updated_at;`;

const dir = mkdtempSync(join(tmpdir(), "page-"));
try {
  const out = join(dir, "page.sql");
  writeFileSync(out, sql, { mode: 0o600 });
  execFileSync("npx", ["wrangler", "d1", "execute", "acu-primer", target, "-c", "wrangler.jsonc", "--file", out, "-y"], { stdio: "inherit" });
} finally {
  rmSync(dir, { recursive: true, force: true });
}
const hash = createHash("sha256").update(html).digest("hex").slice(0, 12);
console.log(`Loaded ${slug}: ${Buffer.byteLength(html)} bytes, sha256 ${hash}… (${target.slice(2)}).`);
