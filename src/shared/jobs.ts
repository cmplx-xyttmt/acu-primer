// The job agent's wire format (Hacksgiving, Nov 2026). The agent on the Sprite owns the shape
// of a posting (its CLAUDE.md > Posting shape); the Worker checks only the fields it stores in
// columns or the app relies on, and keeps the rest as-is.

import { z } from "zod";

export const JOB_STATUSES = ["new", "shortlisted", "dived", "applied", "skipped", "closed"] as const;
export type JobStatus = (typeof JOB_STATUSES)[number];

export const Requirement = z
  .object({
    skill: z.string().min(1),
    weight: z.enum(["must", "nice"]),
    quote: z.string().min(1),
    level: z.number().int().min(0).max(3),
    score: z.number().min(0).max(100),
    why: z.string(),
  })
  .passthrough();

export const Posting = z
  .object({
    id: z.string().regex(/^[a-z0-9-]+$/).max(120),
    company: z.string().min(1),
    title: z.string().min(1),
    url: z.string().min(1),
    target: z.enum(["edu", "systems"]),
    requires: z.array(Requirement),
    readiness: z.object({ value: z.number().min(0).max(100) }).passthrough(),
    one_line: z.string(),
    dive: z.boolean().optional(),
    found: z.string().optional(),
  })
  .passthrough();
export type Posting = z.infer<typeof Posting>;

export const Proposal = z
  .object({ company: z.string().min(1), ats: z.string().min(1), slug: z.string().min(1) })
  .passthrough();

export const Run = z
  .object({ date: z.string().regex(/^\d{4}-\d{2}-\d{2}$/), ok: z.boolean(), summary: z.string() })
  .passthrough();

// PUT /api/agent/scan: one scan's results in one request.
export const ScanUpload = z.object({
  run: Run,
  postings: z.array(Posting).max(500),
  proposals: z.array(Proposal).max(100).default([]),
});

export const StatusChange = z.object({ status: z.enum(JOB_STATUSES) });

// POST /api/devices: the phone registers its push token (piece 4).
export const DeviceRegistration = z.object({ token: z.string().min(20).max(4096), platform: z.enum(["android"]).default("android") });

// POST /api/agent/notify: the agent asks for a push to the owner's phones.
export const NotifyRequest = z.object({
  title: z.string().min(1).max(120),
  body: z.string().min(1).max(500),
  open: z.enum(["jobs"]).default("jobs"), // which screen a tap opens
});

// POST /api/jobs/:id/dive: one turn. No message starts (or restarts) the dive.
export const DiveTurn = z.object({ message: z.string().min(1).max(4000).nullable().default(null) });

// PUT /api/agent/course: a short course the agent drafted for one big gap in a deep dive's plan.
// Lessons are checked with the same schema and checks as any other lesson (the Worker does it).
export const CourseUpload = z.object({
  posting_id: z.string().regex(/^[a-z0-9-]+$/),
  skill: z.string().min(1),
  chapter: z.object({ slug: z.string().regex(/^[a-z0-9-]+$/).max(120), title: z.string().min(1), overview: z.string().optional() }),
  lessons: z.array(z.unknown()).min(1).max(5),
});

// PUT /api/agent/cards: recall cards for a dive's gaps, linked back to the dive's plan.
export const GapCards = z.object({ posting_id: z.string().regex(/^[a-z0-9-]+$/), deck: z.string().min(1), upload: z.unknown() });
