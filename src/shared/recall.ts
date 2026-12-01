// Recall, the forgetting tool (forgetting/CONTRACT.md). Cards, decks and reviews, as the
// /cards skill writes them and the web page and the Android app send them. The Leitner rules
// live here too, so the web page and the Worker schedule a card the same way. (The Android
// app has its own copy in Kotlin, with tests against the same table.)

import { z } from "zod";

const Id = z.string().regex(/^[a-z0-9-]+$/).min(1).max(80);
const Day = z.string().regex(/^\d{4}-\d{2}-\d{2}$/);

export const Deck = z.strictObject({
  id: Id,
  title: z.string().min(1).max(100),
  work: z.boolean().default(false),
});

const Text = z.string().min(1).max(4000);
const base = { id: Id, deck: Id, prompt: Text, why: Text.optional(), source: z.string().max(300).default("") };

export const Card = z.discriminatedUnion("type", [
  z.strictObject({ ...base, type: z.literal("self"), answer: Text }),
  z.strictObject({ ...base, type: z.literal("number"), answer: z.number(), tolerance: z.number().min(0).default(0) }),
  z
    .strictObject({ ...base, type: z.literal("choice"), options: z.array(z.string().min(1).max(500)).min(2).max(6), correct: z.number().int().min(0) })
    .refine((c) => c.correct < c.options.length, "correct is past the last option"),
  z.strictObject({ ...base, type: z.literal("info") }),
]);

export const CardUpload = z.strictObject({
  decks: z.array(Deck).max(50).default([]),
  cards: z.array(Card).min(1).max(500),
});

export const GRADES = ["again", "hard", "good", "right", "wrong", "seen", "later", "flag"] as const;

export const Review = z.strictObject({
  id: z.string().min(8).max(64),
  card: Id,
  grade: z.enum(GRADES),
  practice: z.boolean(),
  day: Day, // the device's local date when the card was answered
  at: z.iso.datetime(),
  device: z.string().min(1).max(64),
  note: z.string().max(1000).optional(),
});

export const ReviewBatch = z.strictObject({ reviews: z.array(Review).min(1).max(200) });

export type Deck = z.infer<typeof Deck>;
export type Card = z.infer<typeof Card>;
export type Grade = (typeof GRADES)[number];
export type Review = z.infer<typeof Review>;
export interface CardState {
  box: number;
  due: string;
  flagged: boolean;
}
export type ScheduledCard = Card & CardState & { lastSeen?: string };

// The daily goal (forgetting/GRILL.md, Dec 1 2026): after this many answers in a day the clients say
// "done for today" and offer to keep going. Due cards past the goal just wait; nothing is marked wrong.
// The Android app has the same number in Leitner.kt.
export const DAILY_GOAL = 20;

// Box n waits INTERVALS[n - 1] days.
export const INTERVALS = [1, 2, 4, 8, 16];

export function addDays(day: string, n: number): string {
  const d = new Date(`${day}T00:00:00Z`);
  d.setUTCDate(d.getUTCDate() + n);
  return d.toISOString().slice(0, 10);
}

// The Leitner step. Practice never moves a card; a flag only hides it.
export function schedule(state: CardState, grade: Grade, day: string, practice: boolean): CardState {
  if (grade === "flag") return { ...state, flagged: true };
  if (practice) return state;
  if (grade === "again" || grade === "wrong") return { ...state, box: 1, due: addDays(day, INTERVALS[0]) };
  // "later" is an info card not acted on yet (a reading not done): same box, back tomorrow.
  if (grade === "later") return { ...state, due: addDays(day, 1) };
  if (grade === "hard") return { ...state, due: addDays(day, INTERVALS[state.box - 1]) };
  const box = Math.min(state.box + 1, INTERVALS.length);
  return { ...state, box, due: addDays(day, INTERVALS[box - 1]) };
}

// Today on this device, as YYYY-MM-DD in local time.
export function localDay(now = new Date()): string {
  const pad = (n: number) => String(n).padStart(2, "0");
  return `${now.getFullYear()}-${pad(now.getMonth() + 1)}-${pad(now.getDate())}`;
}

// What to show next. Due cards first (oldest due first, decks taking turns, starting with the
// deck after `lastDeck`, the one just shown), then, when nothing is due, practice: cards not
// due, least recently seen first.
export function nextQueue(cards: ScheduledCard[], today: string, lastDeck?: string): { due: ScheduledCard[]; practice: ScheduledCard[] } {
  const live = cards.filter((c) => !c.flagged);
  const dueCards = live.filter((c) => c.due <= today).sort((a, b) => a.due.localeCompare(b.due) || a.id.localeCompare(b.id));
  const byDeck = new Map<string, ScheduledCard[]>();
  for (const c of dueCards) byDeck.set(c.deck, [...(byDeck.get(c.deck) ?? []), c]);
  const due: ScheduledCard[] = [];
  const decks = [...byDeck.keys()].sort();
  const start = lastDeck === undefined ? 0 : decks.filter((d) => d <= lastDeck).length % Math.max(decks.length, 1);
  const lists = [...decks.slice(start), ...decks.slice(0, start)].map((d) => byDeck.get(d)!);
  for (let i = 0; due.length < dueCards.length; i++) for (const list of lists) if (list[i]) due.push(list[i]);
  const practice = live
    .filter((c) => c.due > today)
    .sort((a, b) => (a.lastSeen ?? "").localeCompare(b.lastSeen ?? "") || a.due.localeCompare(b.due));
  return { due, practice };
}

// Is a typed number right?
export function numberRight(card: { answer: number; tolerance?: number }, given: number): boolean {
  return Math.abs(given - card.answer) <= (card.tolerance ?? 0) + 1e-9;
}

// A deck session (forgetting/CONTRACT.md > Deck sessions): every unflagged card in one deck,
// weakest first.
export function sessionQueue(cards: ScheduledCard[], deck: string): ScheduledCard[] {
  return cards
    .filter((c) => c.deck === deck && !c.flagged)
    .sort((a, b) => a.box - b.box || a.due.localeCompare(b.due) || a.id.localeCompare(b.id));
}

export interface DeckStats {
  cards: number;
  seen: number;
  known: number;
  boxes: number[];
  answers14: number;
  recalled14: number;
  hard14: number;
  lastReviewed: string | null;
}
