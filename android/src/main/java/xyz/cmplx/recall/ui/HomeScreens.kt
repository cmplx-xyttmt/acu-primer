package xyz.cmplx.recall.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import xyz.cmplx.recall.DeckStats
import xyz.cmplx.recall.GameKind
import xyz.cmplx.recall.StatsText
import xyz.cmplx.recall.Tab
import xyz.cmplx.recall.UiState
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.time.format.DateTimeFormatter

// The Decks, Games and Stats tabs, the bottom bar, and the stats block they share.

/** The bottom bar: four text tabs, the selected one in the accent with its square marker. */
@Composable
fun BottomBar(selected: Tab?, onSelect: (Tab) -> Unit) {
    val n = Notes.current
    Column(Modifier.fillMaxWidth().background(n.page)) {
        Hairline()
        Row(Modifier.fillMaxWidth().height(56.dp)) {
            for (tab in Tab.entries) {
                val on = tab == selected
                Box(
                    Modifier.weight(1f).fillMaxHeight().clickable { onSelect(tab) },
                    contentAlignment = Alignment.Center,
                ) {
                    Label(tab.label, color = if (on) n.accent else n.muted, marker = on)
                }
            }
        }
    }
}

/** The bar at the top of the Decks, Games and Stats tabs: a title and an optional action on the right. */
@Composable
fun TitleBar(title: String, sub: String? = null, action: String? = null, actionEnabled: Boolean = true, onAction: () -> Unit = {}) {
    val n = Notes.current
    Row(
        Modifier.fillMaxWidth().padding(start = 16.dp, end = 4.dp, top = 6.dp, bottom = 6.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(Modifier.weight(1f)) {
            Text(title, color = n.ink, fontFamily = FontFamily.SansSerif, fontSize = 18.sp, fontWeight = FontWeight.SemiBold, maxLines = 1)
            sub?.let { Label(it) }
        }
        if (action != null) {
            TextButton(onClick = onAction, enabled = actionEnabled) {
                Text(action, fontFamily = FontFamily.SansSerif, color = if (actionEnabled) n.ink else n.muted)
            }
        }
    }
    Hairline()
}

@Composable
fun Panel(modifier: Modifier = Modifier, content: @Composable ColumnScope.() -> Unit) {
    val n = Notes.current
    Column(
        modifier
            .fillMaxWidth()
            .background(n.panel, PanelShape)
            .border(1.dp, n.line, PanelShape)
            .padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp),
        content = content,
    )
}

/** A screen body that scrolls, with the page padding. */
@Composable
fun ScrollBody(modifier: Modifier = Modifier, content: @Composable ColumnScope.() -> Unit) {
    Column(
        modifier.fillMaxWidth().verticalScroll(rememberScrollState()).padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(14.dp),
        content = content,
    )
}

@Composable
fun BodyText(text: String, color: androidx.compose.ui.graphics.Color = Notes.current.text, size: Int = 16) {
    Text(text, color = color, fontFamily = FontFamily.Serif, fontSize = size.sp, lineHeight = (size * 1.45).sp)
}

/**
 * One deck's (or all decks') stats: the two numbers Isaac reads, with their counts, the cards per box
 * as five flat bars, and when the deck was last reviewed.
 */
@Composable
fun StatsBlock(s: DeckStats) {
    val n = Notes.current
    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
        Text(StatsText.known(s), color = n.ink, fontFamily = FontFamily.SansSerif, fontSize = 17.sp, fontWeight = FontWeight.Medium)
        Text(StatsText.recall(s), color = n.ink, fontFamily = FontFamily.SansSerif, fontSize = 17.sp, fontWeight = FontWeight.Medium)
        if (s.hard14 > 0) {
            Text("Hard, last 14 days: ${s.hard14}", color = n.muted, fontFamily = FontFamily.SansSerif, fontSize = 14.sp)
        }
        Spacer(Modifier.height(4.dp))
        BoxBars(s.boxes)
        Text(
            StatsText.lastReviewed(s.lastReviewed, LocalDate.now(), ZoneId.systemDefault()),
            color = n.muted, fontFamily = FontFamily.Monospace, fontSize = 12.sp,
        )
    }
}

/** Five bars, one per Leitner box, height relative to the fullest box. The count sits above each bar. */
@Composable
private fun BoxBars(boxes: List<Int>) {
    val n = Notes.current
    val most = (boxes.maxOrNull() ?: 0).coerceAtLeast(1)
    val barHeight = 56.dp
    Row(horizontalArrangement = Arrangement.spacedBy(10.dp), verticalAlignment = Alignment.Bottom) {
        boxes.forEachIndexed { i, count ->
            Column(horizontalAlignment = Alignment.CenterHorizontally, modifier = Modifier.width(34.dp)) {
                Text("$count", color = n.ink, fontFamily = FontFamily.Monospace, fontSize = 12.sp)
                Box(Modifier.height(barHeight).width(34.dp), contentAlignment = Alignment.BottomCenter) {
                    // An empty box still gets a hairline, so all five positions show.
                    val h = if (count == 0) 1.dp else barHeight * (count.toFloat() / most)
                    Box(Modifier.fillMaxWidth().height(h).background(if (count == 0) n.line else n.accent))
                }
                Text("box ${i + 1}", color = n.muted, fontFamily = FontFamily.Monospace, fontSize = 10.sp)
            }
        }
    }
}

private val HHMM = DateTimeFormatter.ofPattern("HH:mm")

@Composable
private fun StatsStatus(state: UiState) {
    val n = Notes.current
    val text = when {
        state.statsMessage != null -> state.statsMessage
        state.statsLoading && state.stats == null -> "Loading stats."
        state.stats != null -> "Updated " + Instant.ofEpochMilli(state.stats.fetchedAt).atZone(ZoneId.systemDefault()).let {
            if (it.toLocalDate() == LocalDate.now()) it.format(HHMM) else it.toLocalDate().toString()
        }
        else -> null
    }
    text?.let {
        Text(
            it, color = if (state.statsMessage != null) n.accent else n.muted,
            fontFamily = FontFamily.Monospace, fontSize = 12.sp,
        )
    }
}

// --- Decks ----------------------------------------------------------------------------------------

@Composable
fun DecksScreen(state: UiState, onStart: (String) -> Unit, onRefresh: () -> Unit, modifier: Modifier) {
    val n = Notes.current
    Column(modifier.fillMaxSize()) {
        TitleBar("Decks", action = if (state.statsLoading) "Loading" else "Refresh", actionEnabled = !state.statsLoading, onAction = onRefresh)
        ScrollBody(Modifier.weight(1f)) {
            StatsStatus(state)
            if (state.deckRows.isEmpty()) {
                BodyText("No decks on this phone yet. Tap Sync on the Review tab to fetch them.", n.muted)
            }
            for (row in state.deckRows) {
                Panel {
                    Text(row.deck.title, color = n.ink, fontFamily = FontFamily.SansSerif, fontSize = 18.sp, fontWeight = FontWeight.SemiBold)
                    Label("${row.cards} cards · ${row.due} due", color = n.muted, marker = false)
                    state.stats?.decks?.firstOrNull { it.id == row.deck.id }?.let { StatsBlock(it) }
                    MainButton(
                        "Start session", { onStart(row.deck.id) }, Modifier.fillMaxWidth(),
                        enabled = row.cards > 0,
                    )
                }
            }
            BodyText(
                "A session goes through every card in the deck, weakest first, due or not. Each answer counts toward the schedule.",
                n.muted, size = 14,
            )
        }
    }
}

// --- Stats ----------------------------------------------------------------------------------------

@Composable
fun StatsScreen(state: UiState, onRefresh: () -> Unit, onNote: () -> Unit, modifier: Modifier) {
    val n = Notes.current
    Column(modifier.fillMaxSize()) {
        TitleBar("Stats", action = if (state.statsLoading) "Loading" else "Refresh", actionEnabled = !state.statsLoading, onAction = onRefresh)
        ScrollBody(Modifier.weight(1f)) {
            StatsStatus(state)
            val stats = state.stats
            if (stats == null) {
                if (!state.statsLoading && state.statsMessage == null) BodyText("No stats yet.", n.muted)
            } else {
                Panel {
                    Label("All decks")
                    Text("${stats.total.cards} cards, ${stats.total.seen} answered at least once", color = n.muted, fontFamily = FontFamily.SansSerif, fontSize = 14.sp)
                    StatsBlock(stats.total)
                }
                for (d in stats.decks) {
                    Panel {
                        Text(d.title ?: d.id ?: "", color = n.ink, fontFamily = FontFamily.SansSerif, fontSize = 18.sp, fontWeight = FontWeight.SemiBold)
                        Text("${d.cards} cards, ${d.seen} answered at least once", color = n.muted, fontFamily = FontFamily.SansSerif, fontSize = 14.sp)
                        StatsBlock(d)
                    }
                }
                BodyText(
                    "Known: cards in box 3 or higher. Recall: good or right answers out of all graded answers in the last 14 days, practice included.",
                    n.muted, size = 14,
                )
            }
            // The private note, also opened by the Friday push. Kept quiet on purpose.
            if (state.email != null) {
                TextButton(onClick = onNote) {
                    Text("Note to self", color = n.muted, fontFamily = FontFamily.SansSerif, fontSize = 14.sp)
                }
            }
        }
    }
}

// --- Games ----------------------------------------------------------------------------------------

private fun gameDescription(kind: GameKind) = when (kind) {
    GameKind.HAND ->
        "Five due cards, face down, showing only their deck and box. You pick the order and answer each one. " +
            "A bot answers alongside, right as often as you were on that deck over the last 14 days. Due cards count toward the schedule."
    GameKind.PATIENCE ->
        "Ten cards from boxes 4 and 5, so mostly ones you know. No timer and no score. Turn each one over and answer it. " +
            "Practice only: the schedule doesn't change."
    GameKind.SPRINT ->
        "60 seconds of choice and number cards from box 3 and up. Your count of right answers is shown next to your best on this phone. " +
            "Due cards count toward the schedule; the rest are practice."
}

@Composable
fun GamesScreen(onStart: (GameKind) -> Unit, modifier: Modifier) {
    val n = Notes.current
    Column(modifier.fillMaxSize()) {
        TitleBar("Games")
        ScrollBody(Modifier.weight(1f)) {
            for (kind in GameKind.entries) {
                Panel {
                    Text(kind.title, color = n.ink, fontFamily = FontFamily.SansSerif, fontSize = 18.sp, fontWeight = FontWeight.SemiBold)
                    BodyText(gameDescription(kind), size = 15)
                    PlainButton("Play ${kind.title}", { onStart(kind) }, Modifier.fillMaxWidth())
                }
            }
            Row(verticalAlignment = Alignment.CenterVertically) {
                Box(Modifier.size(7.dp).background(n.muted))
                Spacer(Modifier.size(8.dp))
                Text(
                    "Patience is the one for a tired or low day. Sprint is timed.",
                    color = n.muted, fontFamily = FontFamily.SansSerif, fontSize = 14.sp,
                )
            }
        }
    }
}
