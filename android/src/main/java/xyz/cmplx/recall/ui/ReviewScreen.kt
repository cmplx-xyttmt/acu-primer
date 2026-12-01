package xyz.cmplx.recall.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.key
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.foundation.layout.Arrangement
import xyz.cmplx.recall.DAILY_GOAL
import xyz.cmplx.recall.Grade
import xyz.cmplx.recall.UiState

@Composable
fun ReviewScreen(
    state: UiState,
    onAnswer: (Grade, String?) -> Unit,
    onKeepGoing: () -> Unit,
    onSync: () -> Unit,
    onSettings: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val n = Notes.current
    val pick = state.pick
    Column(
        modifier
            .fillMaxSize()
            .background(n.page),
    ) {
        TopBar(state, onSync, onSettings)
        Hairline()
        state.message?.let {
            Text(
                it, color = n.accent, fontFamily = FontFamily.SansSerif, fontSize = 14.sp,
                modifier = Modifier.padding(horizontal = 16.dp, vertical = 8.dp),
            )
        }
        val doneForToday = state.reviewedToday >= DAILY_GOAL && state.keepGoingDay != java.time.LocalDate.now()
        if (doneForToday) {
            Column(
                Modifier.weight(1f).fillMaxWidth().padding(24.dp),
                verticalArrangement = Arrangement.Center,
                horizontalAlignment = Alignment.CenterHorizontally,
            ) {
                Label("Done for today")
                Text(
                    "${state.reviewedToday} answered. " +
                        if (state.dueCount > 0) "${state.dueCount} more are due; they can wait until tomorrow." else "Nothing else is due.",
                    color = n.text, fontFamily = FontFamily.Serif, fontSize = 17.sp, textAlign = TextAlign.Center,
                    modifier = Modifier.padding(top = 10.dp, bottom = 16.dp),
                )
                TextButton(onClick = onKeepGoing) {
                    Text("Keep going", fontFamily = FontFamily.SansSerif, color = n.ink)
                }
            }
        } else if (pick == null) {
            Box(Modifier.weight(1f).fillMaxWidth().padding(24.dp), contentAlignment = Alignment.Center) {
                Text(
                    when {
                        !state.loaded -> "Loading saved cards."
                        state.syncing -> "Syncing."
                        else -> "No cards to review. Cards are added with the /cards skill; tap Sync to fetch them."
                    },
                    color = n.muted, fontFamily = FontFamily.Serif, fontSize = 17.sp, textAlign = TextAlign.Center,
                )
            }
        } else {
            // key() tells Compose that a new turn is a new card: everything remembered inside
            // (revealed, typed text, chosen option) starts fresh instead of carrying over.
            key(state.turn) {
                CardFace(
                    pick.card, onAnswer, Modifier.weight(1f),
                    header = if (pick.practice) "Nothing due. Practice: doesn't change the schedule" else null,
                )
            }
        }
        Hairline()
        Text(
            "Today: ${state.reviewedToday} of $DAILY_GOAL · ${state.waiting} waiting to sync",
            color = n.muted, fontFamily = FontFamily.Monospace, fontSize = 12.sp,
            modifier = Modifier.padding(horizontal = 16.dp, vertical = 10.dp),
        )
    }
}

@Composable
private fun TopBar(state: UiState, onSync: () -> Unit, onSettings: () -> Unit) {
    val n = Notes.current
    val pick = state.pick
    Row(
        Modifier.fillMaxWidth().padding(start = 16.dp, end = 4.dp, top = 6.dp, bottom = 6.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(Modifier.weight(1f)) {
            Text(
                pick?.let { state.decks[it.card.deck]?.title ?: it.card.deck } ?: "Recall",
                color = n.ink, fontFamily = FontFamily.SansSerif, fontSize = 18.sp, fontWeight = FontWeight.SemiBold,
                maxLines = 1,
            )
            Label(
                when {
                    pick == null -> "${state.dueCount} due"
                    pick.practice -> "Practice"
                    else -> "${state.dueCount} due"
                },
            )
        }
        TextButton(onClick = onSync, enabled = !state.syncing) {
            Text(if (state.syncing) "Syncing" else "Sync", fontFamily = FontFamily.SansSerif, color = if (state.syncing) n.muted else n.ink)
        }
        TextButton(onClick = onSettings) {
            Text("Settings", fontFamily = FontFamily.SansSerif, color = n.ink)
        }
    }
}

