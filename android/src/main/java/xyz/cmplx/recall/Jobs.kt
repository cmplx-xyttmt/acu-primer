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
