package xyz.cmplx.recall

import org.json.JSONArray
import org.json.JSONObject

// The job agent's data, as GET /api/jobs returns it (Hacksgiving). The agent on the Sprite owns the
// posting shape (agent/CLAUDE.md > Posting shape); this file reads only what the screens show, and
// tolerates missing fields, because the agent's JSON can grow.

/** One requirement of a posting, scored against the profile. */
data class Requirement(
    val skill: String,
    val must: Boolean,
    val quote: String,
    val level: Int,
    val score: Int,
    val why: String,
)

data class JobPosting(
    val id: String,
    val company: String,
    val title: String,
    val url: String,
    val target: String,
    val oneLine: String,
    val readiness: Int,
    val dive: Boolean,
    val diveWhy: String?,
    val locationRule: String?,
    val uganda: String?,
    val relocation: Boolean,
    val status: String,
    val requires: List<Requirement>,
)

data class RunInfo(val date: String, val summary: String, val finished: String?)

data class JobsReply(val jobs: List<JobPosting>, val lastRun: RunInfo?)

object JobsJson {
    fun parse(obj: JSONObject): JobsReply {
        val arr = obj.optJSONArray("postings") ?: JSONArray()
        val jobs = (0 until arr.length()).map { parseJob(arr.getJSONObject(it)) }
        val run = obj.optJSONObject("lastRun")?.let {
            RunInfo(it.optString("date"), it.optString("summary"), it.optString("finished").ifEmpty { null })
        }
        return JobsReply(jobs, run)
    }

    fun parseJob(o: JSONObject): JobPosting {
        val req = o.optJSONArray("requires") ?: JSONArray()
        return JobPosting(
            id = o.getString("id"),
            company = o.optString("company"),
            title = o.optString("title"),
            url = o.optString("url"),
            target = o.optString("target"),
            oneLine = o.optString("one_line"),
            readiness = o.optJSONObject("readiness")?.optDouble("value")?.toInt() ?: 0,
            dive = o.optBoolean("dive"),
            diveWhy = o.optString("dive_why").ifEmpty { null },
            locationRule = o.optString("location_rule").ifEmpty { null },
            uganda = o.optString("uganda").ifEmpty { null },
            relocation = o.optBoolean("relocation"),
            status = o.optString("status", "new"),
            requires = (0 until req.length()).map { i ->
                val r = req.getJSONObject(i)
                Requirement(
                    skill = r.optString("skill"),
                    must = r.optString("weight") == "must",
                    quote = r.optString("quote"),
                    level = r.optInt("level"),
                    score = r.optDouble("score").toInt(),
                    why = r.optString("why"),
                )
            },
        )
    }

    /** A skill id like `postgres-internals` as words: "Postgres internals". */
    fun skillName(id: String): String = id.replace('-', ' ').replaceFirstChar { it.uppercase() }
}

// --- Deep dives (piece 5) -------------------------------------------------------------------------

data class DiveMessage(val fromAgent: Boolean, val text: String)

data class PlanAction(val kind: String, val title: String, val url: String?, val detail: String)

/** A course the agent drafted for a big gap, in acu-primer's lesson player (piece 6). */
data class GapCourse(val url: String, val title: String, val lessons: Int)

data class PlanGap(val skill: String, val big: Boolean, val why: String, val actions: List<PlanAction>, val cards: Int, val course: GapCourse? = null)

data class Source(val title: String, val url: String)

data class DivePlan(
    val before: Int,
    val after: Int,
    val why: String,
    val summary: String,
    val strengths: List<String>,
    val interview: String?,
    val culture: String?,
    val sources: List<Source>,
    val gaps: List<PlanGap>,
    /** The Recall deck the agent filled from this plan's cards, once it has (piece 6). */
    val deckTitle: String? = null,
    val deckCards: Int = 0,
)

/** What the first turn found about the company: shown at the top of the dive, before the questions. */
data class Company(val interview: String?, val culture: String?, val sources: List<Source>)

/** What the dive changed in the profile on the Sprite, and the checkpoint taken before it (the undo point). */
data class ProfileChanges(val checkpoint: String?, val added: List<String>, val removed: List<String>)

data class Dive(
    val messages: List<DiveMessage>,
    val stage: String,
    val plan: DivePlan?,
    val company: Company? = null,
    val checkpoint: String? = null,
    val changes: ProfileChanges? = null,
) {
    val done: Boolean get() = stage == "done"
}

object DiveJson {
    private fun strings(a: JSONArray?) = (0 until (a?.length() ?: 0)).map { a!!.optString(it) }

    fun parse(o: JSONObject): Dive {
        val msgs = o.optJSONArray("messages") ?: JSONArray()
        return Dive(
            messages = (0 until msgs.length()).map {
                val m = msgs.getJSONObject(it)
                DiveMessage(m.optString("role") == "agent", m.optString("text"))
            },
            stage = o.optString("stage", "quiz"),
            plan = o.optJSONObject("plan")?.let { parsePlan(it, o.optJSONObject("company")) },
            checkpoint = o.optString("checkpoint").ifEmpty { null }.takeIf { it != "null" },
            changes = o.optJSONObject("profileChanges")?.let { c ->
                ProfileChanges(c.optString("checkpoint").ifEmpty { null }, strings(c.optJSONArray("added")), strings(c.optJSONArray("removed")))
            },
            company = o.optJSONObject("company")?.let { c ->
                val src = c.optJSONArray("sources") ?: JSONArray()
                Company(
                    interview = c.optString("interview").ifEmpty { null },
                    culture = c.optString("culture").ifEmpty { null },
                    sources = (0 until src.length()).map { Source(src.getJSONObject(it).optString("title"), src.getJSONObject(it).optString("url")) },
                )
            },
        )
    }

    private fun parsePlan(p: JSONObject, companyFallback: JSONObject?): DivePlan {
        val r = p.optJSONObject("readiness") ?: JSONObject()
        val company = p.optJSONObject("company") ?: companyFallback ?: JSONObject()
        val src = company.optJSONArray("sources") ?: JSONArray()
        val gaps = p.optJSONArray("gaps") ?: JSONArray()
        return DivePlan(
            before = r.optDouble("before").toInt(),
            after = r.optDouble("after").toInt(),
            why = r.optString("why"),
            summary = p.optString("summary"),
            strengths = strings(p.optJSONArray("strengths")),
            interview = company.optString("interview").ifEmpty { null },
            culture = company.optString("culture").ifEmpty { null },
            sources = (0 until src.length()).map { Source(src.getJSONObject(it).optString("title"), src.getJSONObject(it).optString("url")) },
            deckTitle = p.optJSONObject("deck")?.optString("title")?.ifEmpty { null },
            deckCards = p.optJSONObject("deck")?.optInt("cards") ?: 0,
            gaps = (0 until gaps.length()).map { i ->
                val g = gaps.getJSONObject(i)
                val acts = g.optJSONArray("actions") ?: JSONArray()
                PlanGap(
                    skill = g.optString("skill"),
                    big = g.optString("size") == "big",
                    why = g.optString("why"),
                    actions = (0 until acts.length()).map { j ->
                        val a = acts.getJSONObject(j)
                        PlanAction(a.optString("kind"), a.optString("title"), a.optString("url").ifEmpty { null }, a.optString("detail"))
                    },
                    cards = g.optJSONArray("cards")?.length() ?: 0,
                    course = g.optJSONObject("course")?.let { c -> GapCourse(c.optString("url"), c.optString("title"), c.optInt("lessons")) },
                )
            },
        )
    }
}
