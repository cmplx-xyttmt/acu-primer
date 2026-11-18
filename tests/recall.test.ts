import { describe, expect, it } from "vitest";
import { Card, CardUpload, ReviewBatch, addDays, nextQueue, numberRight, schedule, sessionQueue, type ScheduledCard } from "../src/shared/recall.ts";

const state = (box: number, due = "2026-11-17") => ({ box, due, flagged: false });

describe("Leitner schedule", () => {
  it("again and wrong go back to box 1, due tomorrow", () => {
    expect(schedule(state(4), "again", "2026-11-17", false)).toEqual(state(1, "2026-11-18"));
    expect(schedule(state(3), "wrong", "2026-11-17", false)).toEqual(state(1, "2026-11-18"));
  });

  it("later keeps the box and comes back tomorrow", () => {
    expect(schedule(state(3), "later", "2026-11-17", false)).toEqual(state(3, "2026-11-18"));
  });

  it("hard stays in its box and waits that box's interval", () => {
    expect(schedule(state(3), "hard", "2026-11-17", false)).toEqual(state(3, "2026-11-21"));
  });

  it("good, right and seen move up one box", () => {
    expect(schedule(state(1), "good", "2026-11-17", false)).toEqual(state(2, "2026-11-19"));
    expect(schedule(state(2), "right", "2026-11-17", false)).toEqual(state(3, "2026-11-21"));
    expect(schedule(state(3), "seen", "2026-11-17", false)).toEqual(state(4, "2026-11-25"));
  });

  it("box 5 is the ceiling: 16 days, again and again", () => {
    expect(schedule(state(5), "good", "2026-11-17", false)).toEqual(state(5, "2026-12-03"));
  });

  it("practice changes nothing, but a flag still hides the card", () => {
    expect(schedule(state(2), "again", "2026-11-17", true)).toEqual(state(2));
    expect(schedule(state(2), "flag", "2026-11-17", true)).toEqual({ ...state(2), flagged: true });
  });

  it("adds days across a month end", () => {
    expect(addDays("2026-11-30", 2)).toBe("2026-12-02");
  });
});

describe("queue", () => {
  const card = (id: string, deck: string, due: string, extra: Partial<ScheduledCard> = {}): ScheduledCard =>
    ({ id, deck, type: "info", prompt: "p", source: "", box: 1, due, flagged: false, ...extra }) as ScheduledCard;

  it("puts due cards first, oldest first, decks taking turns, and hides flagged ones", () => {
    const q = nextQueue(
      [card("a1", "a", "2026-11-15"), card("a2", "a", "2026-11-16"), card("b1", "b", "2026-11-17"), card("x", "a", "2026-11-10", { flagged: true }), card("later", "b", "2026-11-20")],
      "2026-11-17",
    );
    expect(q.due.map((c) => c.id)).toEqual(["a1", "b1", "a2"]);
    expect(q.practice.map((c) => c.id)).toEqual(["later"]);
  });

  it("starts with the deck after the one just shown", () => {
    const cs = [card("a1", "a", "2026-11-15"), card("a2", "a", "2026-11-16"), card("b1", "b", "2026-11-17"), card("c1", "c", "2026-11-17")];
    expect(nextQueue(cs, "2026-11-17", "a").due.map((c) => c.id)).toEqual(["b1", "c1", "a1", "a2"]);
    expect(nextQueue(cs, "2026-11-17", "c").due.map((c) => c.id)).toEqual(["a1", "b1", "c1", "a2"]);
    expect(nextQueue(cs, "2026-11-17", "zz").due.map((c) => c.id)).toEqual(["a1", "b1", "c1", "a2"]);
  });

  it("puts a deck session's weakest cards first and leaves out other decks and flags", () => {
    const cs = [card("x3", "a", "2026-11-20", { box: 3 }), card("x1b", "a", "2026-11-18"), card("x1a", "a", "2026-11-17"), card("f", "a", "2026-11-01", { flagged: true }), card("o", "b", "2026-11-01")];
    expect(sessionQueue(cs, "a").map((c) => c.id)).toEqual(["x1a", "x1b", "x3"]);
  });

  it("orders practice by least recently seen", () => {
    const q = nextQueue([card("seen", "a", "2026-12-01", { lastSeen: "2026-11-17T10:00:00Z" }), card("never", "a", "2026-12-02")], "2026-11-17");
    expect(q.practice.map((c) => c.id)).toEqual(["never", "seen"]);
  });
});

describe("card and review shapes", () => {
  it("accepts the four types and rejects a choice whose answer isn't an option", () => {
    const ok = [
      { id: "a", deck: "d", type: "self", prompt: "p", answer: "a" },
      { id: "b", deck: "d", type: "number", prompt: "p", answer: -6 },
      { id: "c", deck: "d", type: "choice", prompt: "p", options: ["x", "y"], correct: 1, why: "w" },
      { id: "e", deck: "d", type: "info", prompt: "p", source: "s" },
    ];
    expect(CardUpload.safeParse({ cards: ok }).success).toBe(true);
    expect(Card.safeParse({ id: "c", deck: "d", type: "choice", prompt: "p", options: ["x", "y"], correct: 2 }).success).toBe(false);
  });

  it("checks numbers with a tolerance", () => {
    expect(numberRight({ answer: 22.13, tolerance: 0.01 }, 22.135)).toBe(true);
    expect(numberRight({ answer: -6 }, 6)).toBe(false);
  });

  it("accepts a review batch and rejects an unknown grade", () => {
    const r = { id: "0f8fad5b-d9cb", card: "a", grade: "good", practice: false, day: "2026-11-17", at: "2026-11-17T18:00:00.000Z", device: "web" };
    expect(ReviewBatch.safeParse({ reviews: [r] }).success).toBe(true);
    expect(ReviewBatch.safeParse({ reviews: [{ ...r, grade: "easy" }] }).success).toBe(false);
  });
});
