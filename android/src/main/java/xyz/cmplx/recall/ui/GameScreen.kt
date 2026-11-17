package xyz.cmplx.recall.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.setValue
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.delay
import xyz.cmplx.recall.Card
import xyz.cmplx.recall.Deck
import xyz.cmplx.recall.GameKind
import xyz.cmplx.recall.GamePlay
import xyz.cmplx.recall.Games
import xyz.cmplx.recall.Grade

/** Hand, Patience and Sprint: the round in progress, then a short result with Play again and Done. */
@Composable
fun GameScreen(
    play: GamePlay,
    decks: Map<String, Deck>,
    onPick: (String) -> Unit,
    onAnswer: (Grade) -> Unit,
    onStop: () -> Unit,
    onAgain: () -> Unit,
    onDone: () -> Unit,
    modifier: Modifier,
) {
    val n = Notes.current
    Column(modifier.fillMaxSize().background(n.page)) {
        if (play.done) {
            TitleBar(play.kind.title, sub = "Result")
            GameResult(play, decks, Modifier.weight(1f))
            Row(Modifier.padding(horizontal = 16.dp, vertical = 12.dp), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                // Patience doesn't make Play again the default button (the research page's rule for low days).
                if (play.kind == GameKind.PATIENCE) {
                    PlainButton("Play again", onAgain, Modifier.weight(1f))
                    MainButton("Done", onDone, Modifier.weight(1f))
                } else {
                    PlainButton("Done", onDone, Modifier.weight(1f))
                    MainButton("Play again", onAgain, Modifier.weight(1f))
                }
            }
            return@Column
        }
        when (play.kind) {
            GameKind.HAND -> TitleBar("Hand", sub = "Trick ${(play.tricks.size + 1).coerceAtMost(play.dealt.size)} of ${play.dealt.size}", action = "Stop", onAction = onStop)
            GameKind.PATIENCE -> TitleBar("Patience", sub = "Card ${play.position} of ${play.dealt.size}", action = "Stop", onAction = onStop)
            GameKind.SPRINT -> SprintBar(play, onStop)
        }
        val card = play.current
        // The fallback line shows on the first card only; after that, whether the card counts.
        val header = play.note?.takeIf { play.answers.isEmpty() } ?: countsLine(play)
        when {
            play.kind == GameKind.HAND && card == null -> HandTable(play, decks, onPick, Modifier.weight(1f))
            card == null -> Box(Modifier.weight(1f))
            play.kind == GameKind.HAND -> {
                HandScore(play)
                key(play.turn) {
                    FlipIn(play.turn, Modifier.weight(1f)) {
                        CardFace(card, { g, _ -> onAnswer(g) }, header = countsLine(play), allowFlag = false)
                    }
                }
            }
            play.kind == GameKind.PATIENCE -> {
                PatienceProgress(play, decks)
                key(play.turn) { FaceDown(play.turn, card, decks, Modifier.weight(1f)) { CardFace(card, { g, _ -> onAnswer(g) }, header = header, allowFlag = false) } }
            }
            else -> key(play.turn) {
                CardFace(card, { g, _ -> onAnswer(g) }, Modifier.weight(1f), header = header, allowFlag = false, quick = true)
            }
        }
    }
}

/** Whether the card on screen moves the schedule, in the words the card header shows. */
private fun countsLine(play: GamePlay) =
    if (play.currentPractice) "Practice: doesn't change the schedule" else "Due: counts toward the schedule"

private fun deckName(decks: Map<String, Deck>, id: String) = decks[id]?.title ?: id

// --- Hand -----------------------------------------------------------------------------------------

/** The score so far, with a short pulse after each trick. */
@Composable
private fun HandScore(play: GamePlay) {
    val n = Notes.current
    val s = Games.score(play.tricks)
    Pulse(play.tricks.size, play.lastRight, Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 8.dp)) {
        Row(Modifier.fillMaxWidth().padding(horizontal = 10.dp, vertical = 8.dp)) {
            Text("You ${s.you}", color = n.ink, fontFamily = FontFamily.Monospace, fontSize = 16.sp, modifier = Modifier.weight(1f))
            Text("Bot ${s.bot}", color = n.ink, fontFamily = FontFamily.Monospace, fontSize = 16.sp)
        }
    }
}

/** The hand: unplayed cards face down (deck and box only), played ones turned up with who got them. */
@Composable
private fun HandTable(play: GamePlay, decks: Map<String, Deck>, onPick: (String) -> Unit, modifier: Modifier) {
    val n = Notes.current
    Column(modifier) {
        HandScore(play)
        ScrollBody(Modifier.weight(1f)) {
            play.note?.let { BodyText(it, n.muted, size = 14) }
            BodyText(if (play.tricks.isEmpty()) "Pick a card to play first." else "Pick the next card.", n.muted, size = 15)
            for (c in play.dealt) {
                val trick = play.tricks.firstOrNull { it.card.id == c.id }
                if (trick == null) {
                    Box(
                        Modifier
                            .fillMaxWidth()
                            .height(64.dp)
                            .background(n.code, PanelShape)
                            .border(1.dp, n.border, PanelShape)
                            .clickable { onPick(c.id) }
                            .padding(horizontal = 16.dp),
                        contentAlignment = Alignment.CenterStart,
                    ) {
                        Label("${deckName(decks, c.deck)} · box ${c.state.box}", color = n.ink)
                    }
                } else {
                    Column(
                        Modifier
                            .fillMaxWidth()
                            .background(n.panel, PanelShape)
                            .border(1.dp, n.line, PanelShape)
                            .padding(horizontal = 16.dp, vertical = 10.dp),
                        verticalArrangement = Arrangement.spacedBy(4.dp),
                    ) {
                        Text(
                            c.prompt, color = n.text, fontFamily = FontFamily.Serif, fontSize = 15.sp,
                            maxLines = 2, overflow = TextOverflow.Ellipsis,
                        )
                        Row {
                            Label(if (trick.you) "You: right" else "You: missed", color = if (trick.you) n.right else n.accent, marker = false)
                            Box(Modifier.size(16.dp))
                            Label(if (trick.bot) "Bot: right" else "Bot: missed", color = n.muted, marker = false)
                        }
                    }
                }
            }
        }
    }
}

// --- Patience -------------------------------------------------------------------------------------

/** Ten squares, filled as cards are played, and the count per deck pile. */
@Composable
private fun PatienceProgress(play: GamePlay, decks: Map<String, Deck>) {
    val n = Notes.current
    val played = play.answers.size
    Column(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 10.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            for (i in play.dealt.indices) {
                Box(
                    Modifier
                        .size(14.dp)
                        .background(if (i < played) n.accent else n.panel)
                        .border(1.dp, if (i < played) n.accent else n.border),
                )
            }
        }
        val piles = play.answers.groupingBy { it.card.deck }.eachCount()
        if (piles.isNotEmpty()) {
            Text(
                piles.entries.joinToString(" · ") { "${deckName(decks, it.key)} ${it.value}" },
                color = n.muted, fontFamily = FontFamily.Monospace, fontSize = 12.sp,
            )
        }
    }
}

/** A face-down card: tap to turn it over, then the card itself (with a flip). */
@Composable
private fun FaceDown(turn: Int, card: Card, decks: Map<String, Deck>, modifier: Modifier, content: @Composable () -> Unit) {
    val n = Notes.current
    var up by rememberSaveable(turn) { mutableStateOf(false) }
    if (up) {
        FlipIn(turn, modifier) { content() }
    } else {
        Box(modifier.fillMaxWidth().padding(16.dp)) {
            Box(
                Modifier
                    .fillMaxWidth()
                    .height(180.dp)
                    .background(n.code, PanelShape)
                    .border(1.dp, n.border, PanelShape)
                    .clickable { up = true },
                contentAlignment = Alignment.Center,
            ) {
                Column(horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Label(deckName(decks, card.deck), color = n.ink)
                    Text("Tap to turn over", color = n.muted, fontFamily = FontFamily.SansSerif, fontSize = 14.sp)
                }
            }
        }
    }
}

// --- Sprint ---------------------------------------------------------------------------------------

/** Seconds left and right answers so far. The seconds are read from the clock, so rotation doesn't reset them. */
@Composable
private fun SprintBar(play: GamePlay, onStop: () -> Unit) {
    val n = Notes.current
    var now by remember { mutableLongStateOf(System.currentTimeMillis()) }
    LaunchedEffect(play.endsAt) {
        while (true) {
            now = System.currentTimeMillis()
            delay(200)
        }
    }
    val left = (((play.endsAt ?: now) - now + 999) / 1000).coerceAtLeast(0)
    TitleBar("Sprint", sub = "${left}s left", action = "Stop", onAction = onStop)
    Pulse(play.answers.size, play.lastRight, Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 8.dp)) {
        Row(Modifier.fillMaxWidth().padding(horizontal = 10.dp, vertical = 8.dp)) {
            Text("Right ${Games.sprintRight(play.answers)}", color = n.ink, fontFamily = FontFamily.Monospace, fontSize = 16.sp, modifier = Modifier.weight(1f))
            Text("Answered ${play.answers.size}", color = n.muted, fontFamily = FontFamily.Monospace, fontSize = 16.sp)
        }
    }
}

// --- results --------------------------------------------------------------------------------------

@Composable
private fun GameResult(play: GamePlay, decks: Map<String, Deck>, modifier: Modifier) {
    val n = Notes.current
    ScrollBody(modifier) {
        if (play.dealt.isEmpty()) {
            BodyText(
                when (play.kind) {
                    GameKind.HAND -> "No cards to deal. Hand uses self, choice and number cards; there are none on this phone yet."
                    GameKind.PATIENCE -> "No cards for Patience yet. It needs cards in boxes 4 and 5, or cards answered well recently."
                    GameKind.SPRINT -> "No cards for Sprint yet. It needs choice or number cards in box 3 or higher, or ones answered well recently."
                },
                n.muted,
            )
            return@ScrollBody
        }
        when (play.kind) {
            GameKind.HAND -> {
                val s = Games.score(play.tricks)
                Text(
                    Games.handResult(s, play.tricks.size),
                    color = n.ink, fontFamily = FontFamily.SansSerif, fontSize = 18.sp, fontWeight = FontWeight.Medium,
                )
                if (play.tricks.size < play.dealt.size) BodyText("Stopped after ${play.tricks.size} of ${play.dealt.size} tricks.", n.muted, size = 15)
                for (t in play.tricks) {
                    Panel {
                        Text(t.card.prompt, color = n.text, fontFamily = FontFamily.Serif, fontSize = 15.sp, maxLines = 3, overflow = TextOverflow.Ellipsis)
                        Row {
                            Label(if (t.you) "You: right" else "You: missed", color = if (t.you) n.right else n.accent, marker = false)
                            Box(Modifier.size(16.dp))
                            Label(if (t.bot) "Bot: right" else "Bot: missed", color = n.muted, marker = false)
                        }
                    }
                }
                val real = play.answers.count { !it.practice }
                BodyText("$real of ${play.answers.size} answers counted toward the schedule; the rest were practice.", n.muted, size = 14)
            }
            GameKind.PATIENCE -> {
                // No count of mistakes here, on purpose (the research page's rule for Patience).
                val total = play.answers.size
                Text(
                    if (total == play.dealt.size) "Table cleared: $total cards." else "$total of ${play.dealt.size} cards turned over.",
                    color = n.ink, fontFamily = FontFamily.SansSerif, fontSize = 18.sp, fontWeight = FontWeight.Medium,
                )
                val piles = play.answers.groupingBy { it.card.deck }.eachCount()
                for ((deck, count) in piles) {
                    Text("${deckName(decks, deck)}: $count", color = n.text, fontFamily = FontFamily.Monospace, fontSize = 14.sp)
                }
                BodyText("Practice only. The schedule didn't change.", n.muted, size = 14)
            }
            GameKind.SPRINT -> {
                val right = Games.sprintRight(play.answers)
                Text(
                    "$right right in ${Games.SPRINT_SECONDS} seconds, out of ${play.answers.size} answered.",
                    color = n.ink, fontFamily = FontFamily.SansSerif, fontSize = 18.sp, fontWeight = FontWeight.Medium,
                )
                val prev = play.previousBest
                BodyText(
                    when {
                        prev == null && right > 0 -> "First sprint on this phone, so this is the best so far."
                        prev == null -> "No best on this phone yet."
                        right > prev -> "Previous best on this phone: $prev. This is the new best."
                        else -> "Best on this phone: $prev."
                    },
                    size = 15,
                )
                if (play.position >= play.dealt.size && play.answers.size == play.dealt.size) {
                    BodyText("All ${play.dealt.size} cards answered before the time ran out.", n.muted, size = 14)
                }
                val missed = play.answers.filter { !Games.won(it.grade) }.map { it.card }.distinctBy { it.id }
                if (missed.isNotEmpty()) {
                    Label("Missed")
                    for (c in missed) Panel { CardText(c.prompt, size = 15); BodyText("Answer: ${c.options.getOrNull(c.correct) ?: c.answer}", n.ink, size = 15) }
                }
                val real = play.answers.count { !it.practice }
                BodyText("$real of ${play.answers.size} answers counted toward the schedule; the rest were practice.", n.muted, size = 14)
            }
        }
    }
}
