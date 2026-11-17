package xyz.cmplx.recall.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.key
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import xyz.cmplx.recall.Grade
import xyz.cmplx.recall.SessionRun
import xyz.cmplx.recall.Tally

/** A deck session: one card at a time with its source on top, then the summary. */
@Composable
fun SessionScreen(
    run: SessionRun,
    onAnswer: (Grade, String?) -> Unit,
    onStop: () -> Unit,
    onClose: () -> Unit,
    modifier: Modifier,
) {
    val n = Notes.current
    Column(modifier.fillMaxSize().background(n.page)) {
        val card = run.card
        if (!run.done && card != null) {
            TitleBar(run.deck.title, sub = "Session · card ${run.index + 1} of ${run.order.size}", action = "Stop", onAction = onStop)
            key(run.turn) {
                CardFace(card, onAnswer, Modifier.weight(1f), sourceOnTop = true)
            }
        } else {
            TitleBar(run.deck.title, sub = "Session summary")
            SessionSummary(run, Modifier.weight(1f))
            Column(Modifier.padding(horizontal = 16.dp, vertical = 12.dp)) {
                MainButton("Done", onClose, Modifier.fillMaxWidth())
            }
        }
    }
}

@Composable
private fun SessionSummary(run: SessionRun, modifier: Modifier) {
    val n = Notes.current
    val t = Tally.of(run.answers)
    ScrollBody(modifier) {
        if (t.answered < run.order.size) {
            BodyText("Stopped after ${t.answered} of ${run.order.size} cards.", n.muted, size = 15)
        } else {
            BodyText("All ${run.order.size} cards answered.", n.muted, size = 15)
        }
        Counts(listOf("Answered" to t.answered, "Recalled" to t.recalled, "Hard" to t.hard, "Missed" to t.missed))
        if (t.missedCards.isNotEmpty()) {
            Label("Missed")
            for (c in t.missedCards) {
                Panel {
                    CardText(c.prompt, size = 16)
                    c.source?.let { SourceLine(it) }
                }
            }
        }
        Label("Deck stats")
        run.statsNote?.let { BodyText(it, n.muted, size = 14) }
        run.stats?.let { Panel { StatsBlock(it) } }
    }
}

/** A row of labelled counts, each in its own cell. */
@Composable
fun Counts(items: List<Pair<String, Int>>) {
    val n = Notes.current
    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        for ((label, value) in items) {
            Panel(Modifier.weight(1f)) {
                Text("$value", color = n.ink, fontFamily = FontFamily.Monospace, fontSize = 22.sp, fontWeight = FontWeight.Medium)
                Text(label, color = n.muted, fontFamily = FontFamily.SansSerif, fontSize = 12.sp, maxLines = 1)
            }
        }
    }
}
