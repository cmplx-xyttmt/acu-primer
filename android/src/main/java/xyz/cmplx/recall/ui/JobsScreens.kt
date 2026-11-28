package xyz.cmplx.recall.ui

import android.content.Intent
import android.net.Uri
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import xyz.cmplx.recall.JobPosting
import xyz.cmplx.recall.JobsJson
import xyz.cmplx.recall.Requirement
import xyz.cmplx.recall.UiState

// The job agent's screens (Hacksgiving): the ranked list, and one job with its skills.
// The agent runs on a Fly.io Sprite; these screens only read what it wrote to the Worker.

private const val SPRITE = "hacksgiving"

/** A flat bar for a 0-100 score, with the number beside it. */
@Composable
fun ScoreBar(value: Int, modifier: Modifier = Modifier, color: Color = Notes.current.accent) {
    val n = Notes.current
    Row(modifier, verticalAlignment = Alignment.CenterVertically) {
        Box(
            Modifier
                .weight(1f)
                .height(8.dp)
                .background(n.code, RoundedCornerShape(4.dp))
                .border(1.dp, n.line, RoundedCornerShape(4.dp)),
        ) {
            Box(Modifier.fillMaxHeight().fillMaxWidth(value.coerceIn(0, 100) / 100f).background(color, RoundedCornerShape(4.dp)))
        }
        Text(
            value.toString(), color = n.ink, fontFamily = FontFamily.Monospace, fontSize = 14.sp,
            modifier = Modifier.width(36.dp).padding(start = 8.dp),
        )
    }
}

/** Where the job can be done from, in a few words. */
private fun place(j: JobPosting): String = when {
    j.uganda == "yes" -> "Remote, open to Uganda"
    j.uganda == "likely" -> "Remote, likely open to Uganda"
    j.relocation -> "Needs a move"
    j.uganda == "no" -> "Not open to Uganda"
    else -> "Location unclear"
}

private fun statusLabel(s: String) = when (s) {
    "shortlisted" -> "Shortlisted"
    "skipped" -> "Skipped"
    "applied" -> "Applied"
    "dived" -> "Deep dive done"
    else -> null
}

@Composable
fun JobsScreen(state: UiState, onOpen: (String) -> Unit, onRefresh: () -> Unit, modifier: Modifier) {
    val n = Notes.current
    val run = state.lastRun
    Column(modifier.fillMaxSize()) {
        TitleBar(
            "Jobs",
            sub = run?.let { "Scanned ${it.date} on Sprite $SPRITE" },
            action = if (state.jobsLoading) "Loading" else "Refresh",
            actionEnabled = !state.jobsLoading,
            onAction = onRefresh,
        )
        ScrollBody(Modifier.weight(1f)) {
            state.jobsMessage?.let { BodyText(it, n.accent, size = 14) }
            if (run != null) {
                Panel {
                    Label("Last scan")
                    BodyText(run.summary)
                }
            }
            if (state.jobs.isEmpty() && !state.jobsLoading && state.jobsMessage == null) {
                BodyText("No jobs yet. The agent on the Sprite adds them after each scan.", n.muted)
            }
            val dives = state.jobs.filter { it.dive }
            val rest = state.jobs.filterNot { it.dive }
            if (dives.isNotEmpty()) {
                Label("Worth a deep dive")
                dives.forEach { JobRow(it, onOpen) }
            }
            if (rest.isNotEmpty()) {
                Label("Ranked by readiness", color = n.muted)
                rest.forEach { JobRow(it, onOpen) }
            }
        }
    }
}

@Composable
private fun JobRow(j: JobPosting, onOpen: (String) -> Unit) {
    val n = Notes.current
    Panel(Modifier.clickable { onOpen(j.id) }) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(j.company.uppercase(), color = n.muted, fontFamily = FontFamily.Monospace, fontSize = 11.sp, letterSpacing = 1.sp, modifier = Modifier.weight(1f))
            statusLabel(j.status)?.let { Text(it.uppercase(), color = n.accent, fontFamily = FontFamily.Monospace, fontSize = 11.sp, letterSpacing = 1.sp) }
        }
        Text(j.title, color = n.ink, fontFamily = FontFamily.SansSerif, fontSize = 17.sp, fontWeight = FontWeight.SemiBold)
        ScoreBar(j.readiness)
        Text(
            "${place(j)} · ${if (j.target == "edu") "AI for education" else "Systems / AI infra"}",
            color = n.muted, fontFamily = FontFamily.SansSerif, fontSize = 13.sp,
        )
    }
}

@Composable
fun JobDetailScreen(job: JobPosting?, onBack: () -> Unit, onStatus: (String, String) -> Unit, onDive: (String) -> Unit, modifier: Modifier) {
    val n = Notes.current
    val context = LocalContext.current
    Column(modifier.fillMaxSize()) {
        Row(Modifier.fillMaxWidth().padding(start = 4.dp, end = 16.dp, top = 6.dp, bottom = 6.dp), verticalAlignment = Alignment.CenterVertically) {
            TextButton(onClick = onBack) { Text("← Jobs", fontFamily = FontFamily.SansSerif, color = n.ink) }
        }
        Hairline()
        if (job == null) {
            ScrollBody { BodyText("This job isn't in the list any more.", n.muted) }
            return@Column
        }
        ScrollBody(Modifier.weight(1f)) {
            Label(job.company)
            Text(job.title, color = n.ink, fontFamily = FontFamily.SansSerif, fontSize = 24.sp, fontWeight = FontWeight.SemiBold, lineHeight = 30.sp)
            BodyText(job.oneLine)
            Panel {
                Label("Readiness")
                ScoreBar(job.readiness)
                Text(place(job), color = n.muted, fontFamily = FontFamily.SansSerif, fontSize = 14.sp)
                job.locationRule?.let { Text("“$it”", color = n.muted, fontFamily = FontFamily.Serif, fontStyle = FontStyle.Italic, fontSize = 14.sp) }
            }
            MainButton(
                if (job.status == "dived") "See the deep dive and plan" else "Deep dive with the agent",
                { onDive(job.id) }, Modifier.fillMaxWidth(),
            )
            if (job.dive && job.diveWhy != null) {
                Panel {
                    Label("Why a deep dive")
                    BodyText(job.diveWhy)
                }
            }
            val musts = job.requires.filter { it.must }.sortedBy { it.score }
            val nices = job.requires.filterNot { it.must }.sortedBy { it.score }
            if (musts.isNotEmpty()) {
                Label("Must have, weakest first")
                musts.forEach { RequirementRow(it) }
            }
            if (nices.isNotEmpty()) {
                Label("Nice to have", color = n.muted)
                nices.forEach { RequirementRow(it) }
            }
            Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                if (job.status == "shortlisted") PlainButton("Unshortlist", { onStatus(job.id, "new") }, Modifier.weight(1f))
                else MainButton("Shortlist", { onStatus(job.id, "shortlisted") }, Modifier.weight(1f))
                if (job.status == "skipped") PlainButton("Unskip", { onStatus(job.id, "new") }, Modifier.weight(1f))
                else PlainButton("Skip", { onStatus(job.id, "skipped") }, Modifier.weight(1f))
            }
            PlainButton("Open the posting", {
                runCatching { context.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(job.url))) }
            }, Modifier.fillMaxWidth())
        }
    }
}

@Composable
private fun RequirementRow(r: Requirement) {
    val n = Notes.current
    Panel {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(JobsJson.skillName(r.skill), color = n.ink, fontFamily = FontFamily.SansSerif, fontSize = 16.sp, fontWeight = FontWeight.Medium, modifier = Modifier.weight(1f))
            Text(listOf("none", "exposure", "working", "strong").getOrElse(r.level) { "" }, color = n.muted, fontFamily = FontFamily.Monospace, fontSize = 12.sp)
        }
        ScoreBar(r.score, color = if (r.score >= 60) n.right else n.accent)
        BodyText(r.why, size = 15)
        Text("“${r.quote}”", color = n.muted, fontFamily = FontFamily.Serif, fontStyle = FontStyle.Italic, fontSize = 14.sp, lineHeight = 20.sp)
    }
}
