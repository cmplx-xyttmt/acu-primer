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
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import xyz.cmplx.recall.Company
import xyz.cmplx.recall.DivePlan
import xyz.cmplx.recall.JobPosting
import xyz.cmplx.recall.JobsJson
import xyz.cmplx.recall.UiState

// The deep dive (Hacksgiving piece 5): a chat with the job agent, which runs each turn as Claude Code
// on the Sprite. It researches the company, asks five or six questions one at a time, grades each
// answer, and ends with a gap plan shown under the chat.

private const val SPRITE = "hacksgiving"

@Composable
fun DiveScreen(
    job: JobPosting?,
    state: UiState,
    onBack: () -> Unit,
    onSend: (String?) -> Unit,
    modifier: Modifier,
) {
    val n = Notes.current
    val dive = state.dive
    var draft by rememberSaveable { mutableStateOf("") }
    val scroll = rememberScrollState()
    // Keep the newest message (or the plan) in view.
    LaunchedEffect(dive?.messages?.size, state.diveBusy, dive?.done) { scroll.animateScrollTo(scroll.maxValue) }

    Column(modifier.fillMaxSize()) {
        Row(Modifier.fillMaxWidth().padding(start = 4.dp, end = 12.dp, top = 6.dp, bottom = 6.dp), verticalAlignment = Alignment.CenterVertically) {
            TextButton(onClick = onBack) { Text("← Job", fontFamily = FontFamily.SansSerif, color = n.ink) }
            Column(Modifier.weight(1f)) {
                Text("Deep dive", color = n.ink, fontFamily = FontFamily.SansSerif, fontSize = 16.sp, fontWeight = FontWeight.SemiBold, maxLines = 1)
                job?.let { Label("${it.company} · ${it.title}", color = n.muted, marker = false) }
            }
        }
        Hairline()
        Column(
            Modifier.weight(1f).fillMaxWidth().verticalScroll(scroll).padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            if (dive == null && state.diveBusy) {
                BodyText("The agent is reading the posting and researching the company on Sprite $SPRITE. This takes about half a minute.", n.muted)
                Steps(state.diveSteps)
            }
            // What the agent found about the company, first: so you know what you're in for.
            dive?.company?.let { CompanyPanel(it, job?.company) }
            dive?.messages?.forEach { Bubble(it.text, it.fromAgent) }
            if (state.diveBusy && dive != null) {
                Label("Thinking on Sprite $SPRITE…", color = n.muted)
                Steps(state.diveSteps)
            }
            state.diveError?.let { BodyText(it, n.accent, size = 14) }
            dive?.plan?.let { PlanView(it) }
            dive?.changes?.let { ChangesView(it) }
            if (dive?.done == true) PlainButton("Start the dive again", { onSend(null) }, Modifier.fillMaxWidth())
        }
        if (dive?.done != true) {
            Hairline()
            // Finishing early is a button, not a magic word: after the first answer, ask for the plan now.
            if (dive != null && dive.messages.count { !it.fromAgent } >= 1) {
                TextButton(
                    onClick = { onSend("plan") },
                    enabled = !state.diveBusy,
                    modifier = Modifier.padding(start = 8.dp),
                ) { Text("Finish now and show my plan", fontFamily = FontFamily.SansSerif, color = if (state.diveBusy) n.muted else n.accent) }
            }
            Row(Modifier.fillMaxWidth().padding(12.dp), verticalAlignment = Alignment.Bottom, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedTextField(
                    value = draft,
                    onValueChange = { draft = it },
                    placeholder = { Text("Your answer") },
                    maxLines = 6,
                    shape = ButtonShape,
                    colors = OutlinedTextFieldDefaults.colors(
                        focusedBorderColor = n.accent, unfocusedBorderColor = n.border,
                        focusedContainerColor = n.panel, unfocusedContainerColor = n.panel, cursorColor = n.accent,
                    ),
                    modifier = Modifier.weight(1f),
                )
                MainButton("Send", { onSend(draft); draft = "" }, enabled = draft.isNotBlank() && !state.diveBusy && dive != null)
            }
        }
    }
}

/**
 * What the dive changed in the profile the agent keeps on the Sprite. Before each dive the Sprite takes a
 * checkpoint of its whole disk (about a tenth of a second), so a dive that went wrong can be undone.
 */
@Composable
private fun ChangesView(c: xyz.cmplx.recall.ProfileChanges) {
    val n = Notes.current
    Panel {
        Label("What this dive changed in your profile")
        if (c.added.isEmpty() && c.removed.isEmpty()) BodyText("Nothing: no answers, so no new evidence.", n.muted, size = 14)
        c.removed.forEach { Text("− $it", color = n.accent, fontFamily = FontFamily.Monospace, fontSize = 12.sp, lineHeight = 17.sp) }
        c.added.forEach { Text("+ $it", color = n.right, fontFamily = FontFamily.Monospace, fontSize = 12.sp, lineHeight = 17.sp) }
        c.checkpoint?.let {
            Text(
                "Undo point: Sprite checkpoint $it, taken before the dive. sprite checkpoint restore $it puts the whole agent back.",
                color = n.muted, fontFamily = FontFamily.SansSerif, fontSize = 13.sp,
            )
        }
    }
}

/** The running turn's steps, as the agent on the Sprite does them. The newest is in the accent. */
@Composable
private fun Steps(steps: List<String>) {
    val n = Notes.current
    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
        steps.takeLast(5).forEachIndexed { i, s ->
            val last = i == steps.takeLast(5).lastIndex
            Text(
                (if (last) "▸ " else "✓ ") + s,
                color = if (last) n.accent else n.muted,
                fontFamily = FontFamily.Monospace, fontSize = 13.sp, lineHeight = 18.sp,
            )
        }
    }
}

@Composable
private fun Bubble(text: String, fromAgent: Boolean) {
    val n = Notes.current
    val shape = RoundedCornerShape(10.dp)
    Box(Modifier.fillMaxWidth(), contentAlignment = if (fromAgent) Alignment.CenterStart else Alignment.CenterEnd) {
        Column(
            Modifier
                .widthIn(max = 520.dp)
                .background(if (fromAgent) n.panel else n.code, shape)
                .border(1.dp, n.line, shape)
                .padding(12.dp),
        ) {
            Label(if (fromAgent) "Agent" else "You", color = if (fromAgent) n.accent else n.muted, marker = fromAgent)
            CardText(text, size = 16)
        }
    }
}

@Composable
private fun CompanyPanel(c: Company, name: String?) {
    val n = Notes.current
    val context = LocalContext.current
    var open by rememberSaveable { mutableStateOf(true) }
    Panel(Modifier.clickable { open = !open }) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Box(Modifier.weight(1f)) { Label("What you're in for${name?.let { " at $it" } ?: ""}") }
            Text(if (open) "Hide" else "Show", color = n.muted, fontFamily = FontFamily.SansSerif, fontSize = 13.sp)
        }
        if (open) {
            c.interview?.let { Label("Interview", color = n.muted, marker = false); BodyText(it, size = 15) }
            c.culture?.let { Label("Culture", color = n.muted, marker = false); BodyText(it, size = 15) }
            c.sources.forEach { s ->
                Text(s.title, color = n.accent, fontFamily = FontFamily.SansSerif, fontSize = 13.sp, textDecoration = TextDecoration.Underline,
                    modifier = Modifier.clickable { runCatching { context.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(s.url))) } })
            }
        }
    }
}

@Composable
fun PlanView(p: DivePlan) {
    val n = Notes.current
    val context = LocalContext.current
    fun open(url: String) = runCatching { context.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(url))) }
    Panel {
        Label("Readiness after the dive")
        Text("${p.before} → ${p.after}", color = n.ink, fontFamily = FontFamily.Monospace, fontSize = 22.sp)
        ScoreBar(p.after)
        BodyText(p.why, size = 15)
    }
    Panel {
        Label("Where you stand")
        BodyText(p.summary, size = 15)
        p.strengths.forEach { BodyText("+ $it", n.right, size = 15) }
    }
    if (p.deckTitle != null) {
        Panel {
            Label("In Recall")
            BodyText("${p.deckCards} cards from this plan are in the deck \"${p.deckTitle}\". They come up in Review with your other cards.", size = 15)
        }
    } else if (p.gaps.isNotEmpty()) {
        BodyText("The agent is turning this plan into cards and a course on the Sprite. You'll get a notification when they're ready.", n.muted, size = 14)
    }
    if (p.gaps.isNotEmpty()) Label("The plan, gap by gap")
    p.gaps.forEach { g ->
        Panel {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(JobsJson.skillName(g.skill), color = n.ink, fontFamily = FontFamily.SansSerif, fontSize = 16.sp, fontWeight = FontWeight.Medium, modifier = Modifier.weight(1f))
                Text(if (g.big) "BIG GAP" else "SMALL GAP", color = if (g.big) n.accent else n.muted, fontFamily = FontFamily.Monospace, fontSize = 11.sp)
            }
            BodyText(g.why, size = 15)
            g.actions.forEach { a ->
                Column {
                    Text(
                        "${a.kind.uppercase()} · ${a.title}",
                        color = if (a.url != null) n.accent else n.ink,
                        fontFamily = FontFamily.SansSerif, fontSize = 14.sp, fontWeight = FontWeight.Medium,
                        textDecoration = if (a.url != null) TextDecoration.Underline else null,
                        modifier = if (a.url != null) Modifier.clickable { open(a.url) } else Modifier,
                    )
                    if (a.detail.isNotBlank()) BodyText(a.detail, n.muted, size = 14)
                }
            }
            g.course?.let { c -> MainButton("Open the course: ${c.lessons} lesson${if (c.lessons == 1) "" else "s"}", { open(c.url) }, Modifier.fillMaxWidth()) }
            if (g.cards > 0) Text("${g.cards} recall cards for this gap", color = n.muted, fontFamily = FontFamily.Monospace, fontSize = 12.sp)
        }
    }
}
