# CMU 11-768 readings and slides as acu-primer lessons

Isaac, Wed Dec 2 2026, during lecture 1: "there are readings on https://www.cmu-agents.com/#/schedule, I'll skim them,
but it would be great to add them to acu-primer (perhaps with the slides as well), so I can read them interactively."
He asked for a recommendation for the full build instead of a grill, and agreed to it the same evening.

## Decisions (Wed Dec 2 2026)

1. **One subject, one chapter per lecture.** Subject `cmu-11-768-ai-agents`, "CMU 11-768 AI Agents (Fall 2026)", with
   all 23 real lectures as chapters (the schedule has 30 slots; 7 are breaks, holidays, project hours or posters). Every
   chapter carries its date, module, lecturer, and links to the slides, recording and readings in its overview.
2. **Inside a chapter: lesson 1 is the slides, then one lesson per reading.** Only the schedule's "readings" lists,
   not the longer "references" lists. A slides lesson follows the lecture's argument with checks; a paper lesson covers
   what it claims, how the method works, and a check on the part that's easy to misread. A reading that repeats an
   earlier lecture's (Toolformer in lecture 2) isn't written twice; the chapter overview points back.
3. **Lessons are original text, written by Claude in its own words, with links.** The app is public (subjects and
   chapters are readable without signing in), many arXiv papers can't be redistributed, and the slides' licence is
   unknown. So no slide images, figures or passages, only a few short quoted phrases and the results' numbers, and no
   PDFs in the repo. This also means no private-subject feature is needed. Licence: `content/cmu-agents/LICENSE.md`.
4. **Written two lectures ahead, not all at once.** About 80 readings in all, every lesson needs Isaac's sign-off, and
   at one lecture a week the last chapter is months away. A chapter gets its lessons the week before its Monday lecture.
5. **Claude writes the content JSON in a Claude Code session** and loads it with `npm run import:remote -- content/cmu-agents`,
   the way `erickson` and `book-of-proof-logic` were made. No in-app drafting budget is spent.
6. **Recall stays separate.** `/cards` for an `agents` deck runs at the end of each Monday CMU session (the
   agentic-engineering track's rule). Lessons are for understanding, cards for keeping it.

## First slice (built Wed Dec 2 2026, 17:47 to about 18:10)

- Chapter 1, lecture 1: slides, Toolformer, ReAct, mini-swe-agent (4 lessons).
- Chapter 2, lecture 2 Tool Use: slides, What Are Tools Anyway?, CodeAct, XGrammar (4 lessons).
- Chapters 3-23: shells with title, date and links, no lessons yet.
- Chapters 1 and 2 show unreviewed lessons (with the "Not yet reviewed" mark) so they're playable before sign-off.

**Done:** Isaac goes through chapter 2 in the app before Mon Dec 7's lecture.
**Kill:** he skips the lessons for the PDFs twice in a row.

## Risks and compromises

- **The slides lessons are the weakest part.** They're written from the slide PDF without the talk, so they may miss what
  the lecturer stresses out loud. Recordings exist only for lectures 1-14; for later chapters the slides are all there is.
- The student side lists a chapter only once it has a visible lesson, so the 21 empty chapters show on the author side
  (/author) and not yet on the subject page.
- Lesson text has no clickable links (the reading renderer supports paragraphs, math, bold and italic only), so URLs
  appear as plain text in the lesson's source line and the chapter overview. Code is shown in backticks as plain text.

## Next

- Chapter 3 (Context Management for Long-Context Agents: no listed readings, 42 references) and chapter 4 (Skills and
  Memory, 6 readings) before Mon Dec 14's lecture, if the Monday cadence holds (two-a-week is decided Mon Dec 7).
- Source of the schedule: the site's JS bundle (`/assets/index-*.js`, an array of `{code, date, title, module, slides,
  recording, readings, references, lecturer}`), parsed as data, never run.
