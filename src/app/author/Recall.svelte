<script lang="ts">
  // Recall (forgetting/CONTRACT.md): the cards that are due, one at a time, then practice that
  // doesn't change the schedule. The Decks view shows how well each deck is known, and starts a
  // deck session: every card in one deck, weakest first, answers counting for real. Answers move the card here at once (the same Leitner rules
  // the Worker uses) and go to the Worker in the background; ones that fail wait in an outbox.
  import { authorApi, ApiError } from "../lib/api.ts";
  import { DAILY_GOAL, localDay, nextQueue, numberRight, schedule, sessionQueue, type Deck, type DeckStats, type Grade, type Review, type ScheduledCard } from "../../shared/recall.ts";
  import AuthorBar from "./AuthorBar.svelte";
  import CardText from "./CardText.svelte";

  let { onLocked }: { onLocked: () => void } = $props();

  const OUTBOX_KEY = "acu:recallOutbox";
  const loadOutbox = (): Review[] => {
    try {
      return JSON.parse(localStorage.getItem(OUTBOX_KEY) ?? "[]");
    } catch {
      return [];
    }
  };
  const saveOutbox = () => {
    try {
      localStorage.setItem(OUTBOX_KEY, JSON.stringify(outbox));
    } catch {}
  };

  let decks = $state<Deck[]>([]);
  let cards = $state<ScheduledCard[] | null>(null);
  let error = $state("");
  let outbox = $state<Review[]>(loadOutbox());
  let today = $state(localDay());
  let reviewedToday = $state(0);
  // Past the daily goal the page says "done for today"; this is set when Isaac chooses to keep going.
  let keepGoing = $state(false);

  // The card on screen, and how it's been answered so far.
  let current = $state<ScheduledCard | null>(null);
  let practice = $state(false);
  let revealed = $state(false);
  let picked = $state<number | null>(null);
  let typed = $state("");
  let result = $state<"right" | "wrong" | null>(null);
  let flagging = $state(false);
  let flagNote = $state("");

  // Which screen: the due queue, the deck list, a deck session, or a session's summary.
  let view = $state<"review" | "decks" | "session" | "summary">("review");
  let session = $state<{ deck: string; ids: string[]; done: { id: string; grade: Grade }[] } | null>(null);
  let stats = $state<{ decks: (DeckStats & { id: string; title: string })[]; total: DeckStats } | null>(null);

  async function loadStats() {
    try {
      await flush();
      stats = await authorApi.stats(localDay());
    } catch (err) {
      if (err instanceof ApiError && err.status === 401) onLocked();
      else error = (err as Error).message;
    }
  }

  function showDecks() {
    view = "decks";
    loadStats();
  }

  function startSession(deck: string) {
    session = { deck, ids: sessionQueue(cards ?? [], deck).map((c) => c.id), done: [] };
    view = "session";
    pickNext();
  }

  function stopSession() {
    view = "summary";
    current = null;
    loadStats();
  }

  const deckStats = (id: string) => stats?.decks.find((d) => d.id === id);
  const missed = $derived(
    session ? session.done.filter((d) => d.grade === "again" || d.grade === "wrong").map((d) => cards?.find((c) => c.id === d.id)!) : [],
  );
  const count = (...grades: Grade[]) => session?.done.filter((d) => grades.includes(d.grade)).length ?? 0;

  const deckTitle = (id: string) => decks.find((d) => d.id === id)?.title ?? id;
  const queue = $derived(cards ? nextQueue(cards, today) : { due: [], practice: [] });

  function pickNext() {
    today = localDay();
    if (view === "session" && session) {
      const answered = new Set(session.done.map((d) => d.id));
      const nextId = session.ids.find((id) => !answered.has(id) && !cards?.find((c) => c.id === id)?.flagged);
      practice = false;
      current = cards?.find((c) => c.id === nextId) ?? null;
      if (!current) return stopSession();
    } else {
      const q = nextQueue(cards ?? [], today, current?.deck);
      practice = q.due.length === 0;
      current = q.due[0] ?? q.practice[0] ?? null;
    }
    revealed = false;
    picked = null;
    typed = "";
    result = null;
    flagging = false;
    flagNote = "";
  }

  async function load() {
    try {
      const r = await authorApi.cards(localDay());
      decks = r.decks;
      // The Worker's count, plus answers still waiting in this browser's outbox.
      reviewedToday = r.reviewedToday + outbox.filter((o) => o.day === localDay() && o.grade !== "flag").length;
      cards = r.cards;
      pickNext();
      flush();
    } catch (err) {
      if (err instanceof ApiError && err.status === 401) onLocked();
      else error = (err as Error).message;
    }
  }

  let flushing = false;
  async function flush() {
    if (flushing || outbox.length === 0) return;
    flushing = true;
    try {
      const batch = outbox.slice(0, 200);
      const r = await authorApi.sendReviews(batch);
      const sent = new Set(batch.map((b) => b.id));
      outbox = outbox.filter((o) => !sent.has(o.id));
      saveOutbox();
      // The Worker's word wins, except for cards answered again since this batch left.
      const pending = new Set(outbox.map((o) => o.card));
      for (const s of r.cards) {
        const c = cards?.find((c) => c.id === s.id);
        if (c && !pending.has(c.id)) Object.assign(c, { box: s.box, due: s.due, flagged: s.flagged });
      }
    } catch (err) {
      if (err instanceof ApiError && err.status === 401) onLocked();
    } finally {
      flushing = false;
    }
  }

  function grade(g: Grade, note?: string) {
    if (!current) return;
    const at = new Date().toISOString();
    Object.assign(current, schedule(current, g, today, practice), { lastSeen: at });
    outbox.push({ id: crypto.randomUUID(), card: current.id, grade: g, practice, day: today, at, device: "web", ...(note ? { note } : {}) });
    saveOutbox();
    if (g !== "flag") reviewedToday++;
    if (view === "session" && session) session.done.push({ id: current.id, grade: g });
    flush();
    pickNext();
  }

  function check() {
    if (!current) return;
    if (current.type === "number") {
      const n = Number(typed.trim());
      if (typed.trim() === "" || Number.isNaN(n)) return;
      result = numberRight(current, n) ? "right" : "wrong";
    }
  }

  function choose(i: number) {
    if (!current || current.type !== "choice" || picked !== null) return;
    picked = i;
    result = i === current.correct ? "right" : "wrong";
  }

  // Keys on the laptop: space reveals, 1 / 2 / 3 grade, Enter moves on.
  function onKey(e: KeyboardEvent) {
    if (view === "decks" || view === "summary") return;
    if (!current || flagging || (e.target as HTMLElement).tagName === "INPUT") {
      if (e.key === "Enter" && current?.type === "number" && !result) check();
      else if (e.key === "Enter" && result) grade(result);
      return;
    }
    if (current.type === "self") {
      if (!revealed && (e.key === " " || e.key === "Enter")) (e.preventDefault(), (revealed = true));
      else if (revealed && e.key === "1") grade("again");
      else if (revealed && e.key === "2") grade("hard");
      else if (revealed && (e.key === "3" || e.key === "Enter")) grade("good");
    } else if (current.type === "choice" && picked === null && /^[1-6]$/.test(e.key)) choose(Number(e.key) - 1);
    else if (current.type === "info" && e.key === "Enter") grade("seen");
    else if (current.type === "info" && e.key === "l") grade("later");
    else if (result && e.key === "Enter") grade(result);
  }

  addEventListener("online", flush);
  load();
</script>

<svelte:window onkeydown={onKey} />

{#snippet statLine(s: DeckStats)}
  <p class="stat"><strong>Known</strong> {s.known} of {s.cards} <span class="muted">(box 3 or higher)</span></p>
  <p class="stat">
    <strong>Recall, last 14 days</strong>
    {#if s.answers14 > 0}{s.recalled14} of {s.answers14} right{#if s.hard14 > 0}, {s.hard14} hard{/if}{:else}<span class="muted">no answers yet</span>{/if}
  </p>
  <div class="boxes" aria-label="Cards per box">
    {#each s.boxes as n, i}
      <div class="box">
        <div class="track"><div class="bar" style:height="{s.cards ? Math.max((n / s.cards) * 100, n ? 4 : 0) : 0}%"></div></div>
        <span class="label quiet">{n}</span>
        <span class="label quiet">{[1, 2, 4, 8, 16][i]}d</span>
      </div>
    {/each}
  </div>
{/snippet}

<AuthorBar back={{ href: "/author", label: "Your subjects" }} />
<main class="page">
  <div class="top">
    <h1>Recall</h1>
    {#if cards && view === "review"}
      <span class="label">
        {#if queue.due.length > 0}{queue.due.length} due{:else}Practice{/if}
      </span>
    {:else if session && view === "session"}
      <span class="label">{deckTitle(session.deck)} session · {session.done.length + 1} of {session.ids.length}</span>
    {/if}
  </div>
  {#if view === "review" || view === "decks"}
    <nav class="tabs">
      <button class:on={view === "review"} onclick={() => ((view = "review"), pickNext())}>Review</button>
      <button class:on={view === "decks"} onclick={showDecks}>Decks</button>
    </nav>
  {/if}
  {#if error}<p class="error">{error}</p>{/if}
  {#if !cards}
    {#if !error}<p class="muted">Loading…</p>{/if}
  {:else if view === "decks"}
    {#if !stats}
      <p class="muted">Loading…</p>
    {:else}
      <section class="deck total">
        <div class="meta"><span class="label">All decks</span></div>
        {@render statLine(stats.total)}
      </section>
      {#each stats.decks as d (d.id)}
        <section class="deck">
          <div class="meta">
            <span class="label">{d.title}</span>
            {#if d.lastReviewed}<span class="label quiet">Last {new Date(d.lastReviewed).toLocaleDateString()}</span>{/if}
          </div>
          {@render statLine(d)}
          <button class="btn-secondary btn-sm" disabled={d.cards === 0} onclick={() => startSession(d.id)}>Start a session ({d.cards} cards)</button>
        </section>
      {/each}
      <p class="muted note">A session goes through every card in the deck, weakest first, and the answers count. Have the project open: each card names the file it came from.</p>
    {/if}
  {:else if view === "summary" && session}
    <section class="deck">
      <div class="meta"><span class="label">{deckTitle(session.deck)} session</span></div>
      <p class="stat">{session.done.length} of {session.ids.length} answered: {count("good", "right")} right, {count("hard")} hard, {count("again", "wrong")} missed, {count("seen")} read, {count("later")} later.</p>
      {#if deckStats(session.deck)}{@render statLine(deckStats(session.deck)!)}{/if}
    </section>
    {#if missed.length > 0}
      <h2>Missed</h2>
      {#each missed as c (c.id)}
        <article class="card small">
          <div class="prompt"><CardText text={c.prompt} /></div>
          {#if c.source}<p class="source">{c.source}</p>{/if}
        </article>
      {/each}
    {/if}
    <div class="actions">
      <button class="btn-secondary" onclick={() => startSession(session!.deck)}>Go through the deck again</button>
      <button class="btn" onclick={showDecks}>Back to decks</button>
    </div>
  {:else if view === "review" && reviewedToday >= DAILY_GOAL && !keepGoing}
    <section class="deck">
      <div class="meta"><span class="label">Done for today</span></div>
      <p class="stat">{reviewedToday} answered. {#if queue.due.length > 0}{queue.due.length} more are due; they can wait until tomorrow.{:else}Nothing else is due.{/if}</p>
    </section>
    <div class="actions">
      <button class="btn-secondary" onclick={() => (keepGoing = true)}>Keep going</button>
    </div>
  {:else if !current}
    <p>There are no cards yet. Run <code>/cards</code> in a Claude Code session to add some.</p>
  {:else}
    {#if view === "session"}
      {#if current.source}<p class="source-top">{current.source}</p>{/if}
    {:else if practice}
      <p class="muted note">Nothing is due. These are practice: answers here don't change the schedule.</p>
    {/if}
    {#key current.id + String(reviewedToday)}
      <article class="card">
        <div class="meta">
          <span class="label">{deckTitle(current.deck)}</span>
          <span class="label quiet">Box {current.box}</span>
        </div>
        <div class="prompt"><CardText text={current.prompt} /></div>

        {#if current.type === "self"}
          {#if revealed}
            <div class="answer"><CardText text={current.answer} /></div>
            {#if current.why}<div class="why"><CardText text={current.why} /></div>{/if}
          {/if}
        {:else if current.type === "number"}
          <form onsubmit={(e) => (e.preventDefault(), check())}>
            <input inputmode="decimal" bind:value={typed} disabled={result !== null} placeholder="Your answer" aria-label="Your answer" />
          </form>
          {#if result}
            <p class={result}>{result === "right" ? "Right." : "Not quite."} The answer is <strong>{current.answer}</strong>.</p>
            {#if current.why}<div class="why"><CardText text={current.why} /></div>{/if}
          {/if}
        {:else if current.type === "choice"}
          <ol class="options">
            {#each current.options as option, i}
              <li>
                <button
                  class="option"
                  class:right={picked !== null && i === current.correct}
                  class:wrong={picked === i && i !== current.correct}
                  disabled={picked !== null}
                  onclick={() => choose(i)}><CardText text={option} /></button>
              </li>
            {/each}
          </ol>
          {#if result && current.why}<div class="why"><CardText text={current.why} /></div>{/if}
        {/if}

        {#if current.source && view !== "session"}<p class="source">{current.source}</p>{/if}
      </article>

      <div class="actions">
        {#if current.type === "self"}
          {#if revealed}
            <button class="btn-secondary" onclick={() => grade("again")}>Again</button>
            <button class="btn-secondary" onclick={() => grade("hard")}>Hard</button>
            <button class="btn" onclick={() => grade("good")}>Good</button>
          {:else}
            <button class="btn wide" onclick={() => (revealed = true)}>Show answer</button>
          {/if}
        {:else if current.type === "info"}
          <button class="btn-secondary" onclick={() => grade("later")}>Later</button>
          <button class="btn" onclick={() => grade("seen")}>Seen</button>
        {:else if result}
          <button class="btn wide" onclick={() => result && grade(result)}>Next</button>
        {:else if current.type === "number"}
          <button class="btn wide" onclick={check}>Check</button>
        {/if}
      </div>

      <div class="flag">
        {#if view === "session"}<button class="btn-quiet btn-sm" onclick={stopSession}>Stop the session</button>{/if}
        {#if flagging}
          <form onsubmit={(e) => (e.preventDefault(), grade("flag", flagNote.trim() || undefined))}>
            <input bind:value={flagNote} placeholder="What's wrong with it? (optional)" aria-label="Why flag this card" />
            <button class="btn-secondary btn-sm">Flag card</button>
            <button type="button" class="btn-quiet btn-sm" onclick={() => (flagging = false)}>Cancel</button>
          </form>
        {:else}
          <button class="btn-quiet btn-sm" onclick={() => (flagging = true)}>Flag this card</button>
        {/if}
      </div>
    {/key}
  {/if}
  {#if cards}
    <p class="footer label quiet">
      Today: {reviewedToday} of {DAILY_GOAL}{#if outbox.length > 0} · {outbox.length} waiting to sync{/if}
    </p>
  {/if}
</main>

<style>
  .top {
    display: flex;
    align-items: baseline;
    justify-content: space-between;
  }
  .label {
    font-family: var(--font-num);
    font-size: 0.75rem;
    text-transform: uppercase;
    letter-spacing: 0.05em;
    color: var(--accent);
  }
  .quiet {
    color: var(--text-2);
  }
  .note {
    font-size: 0.9rem;
  }
  .card {
    background: var(--card);
    border: 1px solid var(--border);
    border-radius: var(--radius);
    padding: 1rem 1.1rem;
    margin: 0.5rem 0 1rem;
  }
  .meta {
    display: flex;
    justify-content: space-between;
    margin-bottom: 0.6rem;
  }
  .prompt {
    font-size: 1.1rem;
  }
  .answer {
    border-top: 1px solid var(--border);
    padding-top: 0.7rem;
    margin-top: 0.4rem;
  }
  .why {
    color: var(--text-2);
    font-size: 0.95rem;
  }
  .source {
    font-family: var(--font-num);
    font-size: 0.75rem;
    color: var(--text-2);
    margin: 0.6rem 0 0;
  }
  .options {
    list-style: none;
    padding: 0;
    margin: 0 0 0.6rem;
    display: grid;
    gap: 0.4rem;
  }
  .option {
    width: 100%;
    text-align: left;
    background: var(--surface);
    border: 1px solid var(--border);
    border-radius: var(--radius-sm);
    padding: 0.5rem 0.7rem 0;
    color: var(--text);
    font: inherit;
    cursor: pointer;
  }
  .option:disabled {
    cursor: default;
  }
  .option.right,
  p.right {
    border-color: var(--right);
    color: var(--right);
  }
  .option.right {
    background: var(--right-bg);
  }
  .option.wrong,
  p.wrong {
    border-color: var(--wrong);
    color: var(--wrong);
  }
  .option.wrong {
    background: var(--wrong-bg);
  }
  input {
    width: 100%;
    font: inherit;
    padding: 0.5rem 0.7rem;
    border: 1px solid var(--border-strong);
    border-radius: var(--radius-sm);
    background: var(--surface);
    color: var(--text);
    margin-bottom: 0.6rem;
  }
  .actions {
    display: flex;
    gap: 0.5rem;
  }
  .actions button {
    flex: 1;
  }
  .flag {
    margin-top: 1rem;
  }
  .flag form {
    display: flex;
    gap: 0.4rem;
    align-items: center;
  }
  .flag input {
    margin: 0;
  }
  .footer {
    margin-top: 2rem;
  }
  .error {
    color: var(--wrong);
  }
  .tabs {
    display: flex;
    gap: 0.25rem;
    border-bottom: 1px solid var(--border);
    margin-bottom: 1rem;
  }
  .tabs button {
    font: inherit;
    background: none;
    border: none;
    border-bottom: 2px solid transparent;
    padding: 0.4rem 0.7rem;
    color: var(--text-2);
    cursor: pointer;
  }
  .tabs button.on {
    color: var(--text);
    border-bottom-color: var(--accent);
  }
  .deck {
    border: 1px solid var(--border);
    border-radius: var(--radius);
    background: var(--card);
    padding: 0.8rem 1rem;
    margin-bottom: 0.8rem;
  }
  .stat {
    margin: 0.2rem 0;
  }
  .boxes {
    display: flex;
    gap: 0.5rem;
    margin: 0.6rem 0;
  }
  .box {
    flex: 1;
    display: flex;
    flex-direction: column;
    align-items: center;
  }
  .track {
    height: 3rem;
    width: 100%;
    display: flex;
    align-items: flex-end;
    border-bottom: 1px solid var(--border);
  }
  .bar {
    width: 100%;
    background: var(--accent);
    border-radius: 2px;
  }
  .source-top {
    font-family: var(--font-num);
    font-size: 0.8rem;
    color: var(--text-2);
    border: 1px solid var(--border);
    border-radius: var(--radius-sm);
    padding: 0.4rem 0.6rem;
    margin: 0.5rem 0 0;
    overflow-wrap: anywhere;
  }
  .card.small {
    padding: 0.6rem 0.9rem;
  }
  h2 {
    font-size: 1.05rem;
    margin: 1.2rem 0 0.5rem;
  }
</style>
