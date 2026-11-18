package xyz.cmplx.recall.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.setValue
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import xyz.cmplx.recall.Card
import xyz.cmplx.recall.Check
import xyz.cmplx.recall.Grade

// One card on screen, with its answer controls. Review, deck sessions and games all use it.

/** One card: the scrolling content on top, the answer buttons pinned at the bottom for the thumb. */
@Composable
fun CardFace(
    card: Card,
    onAnswerOnce: (Grade, String?) -> Unit,
    modifier: Modifier = Modifier,
    /** A short line above the card, e.g. that this is practice. */
    header: String? = null,
    /** Deck sessions: the source as a full-width mono line above the prompt, instead of the footer after answering. */
    sourceOnTop: Boolean = false,
    allowFlag: Boolean = true,
    /** Sprint: choice and number cards are graded on the tap, with no Next step. The result screen shows misses. */
    quick: Boolean = false,
) {
    val n = Notes.current
    // UI-only state for this card. rememberSaveable survives rotation; key(turn) above resets it per card.
    var revealed by rememberSaveable { mutableStateOf(false) } // self: answer shown; number: checked
    var typed by rememberSaveable { mutableStateOf("") }
    var chosen by rememberSaveable { mutableIntStateOf(-1) }
    var flagging by remember { mutableStateOf(false) }
    // Each card sends one answer. Without this, a quick double tap on Good would also answer the
    // next card, which arrives before the second tap is handled.
    var sent by remember { mutableStateOf(false) }
    val onAnswer = { grade: Grade, note: String? ->
        if (!sent) {
            sent = true
            onAnswerOnce(grade, note)
        }
    }

    val numberRight = card.type == "number" && revealed && Check.number(card, typed)
    val choiceRight = card.type == "choice" && chosen >= 0 && Check.choice(card, chosen)
    val done = when (card.type) {
        "choice" -> chosen >= 0
        "info" -> true
        else -> revealed
    }

    Column(modifier) {
        Column(
            Modifier
                .weight(1f)
                .fillMaxWidth()
                .verticalScroll(rememberScrollState())
                .padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            header?.let { Text(it, color = n.muted, fontFamily = FontFamily.SansSerif, fontSize = 13.sp) }
            if (sourceOnTop) card.source?.let { SourceLine(it) }
            Column(
                Modifier
                    .fillMaxWidth()
                    .background(n.panel, PanelShape)
                    .border(1.dp, n.line, PanelShape)
                    .padding(start = 18.dp, end = 6.dp, top = 6.dp, bottom = 18.dp),
                verticalArrangement = Arrangement.spacedBy(14.dp),
            ) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Box(Modifier.weight(1f)) { Label(typeLabel(card.type)) }
                    if (allowFlag) {
                        TextButton(onClick = { flagging = true }) {
                            Text("Flag", color = n.muted, fontFamily = FontFamily.Monospace, fontSize = 12.sp)
                        }
                    } else {
                        // Keeps the row the same height as with the Flag button.
                        Spacer(Modifier.height(48.dp))
                    }
                }
                Column(Modifier.padding(end = 12.dp), verticalArrangement = Arrangement.spacedBy(14.dp)) {
                    CardText(card.prompt)
                    when (card.type) {
                        "choice" -> Options(card, chosen) {
                            if (quick) onAnswer(if (Check.choice(card, it)) Grade.RIGHT else Grade.WRONG, null)
                            else if (chosen < 0) chosen = it
                        }
                        "number" -> if (revealed) Verdict(numberRight, "Answer: ${card.answer}")
                        "self" -> if (revealed) {
                            Hairline()
                            CardText(card.answer, color = n.ink)
                        }
                    }
                    if (card.type == "choice" && chosen >= 0) {
                        Verdict(choiceRight, if (choiceRight) null else "Answer: ${card.options.getOrNull(card.correct) ?: "?"}")
                    }
                    if (done && card.type != "info") card.why?.let { CardText(it, size = 16, color = n.muted) }
                    if (done && !sourceOnTop) card.source?.let {
                        Text(it, color = n.muted, fontFamily = FontFamily.Monospace, fontSize = 12.sp)
                    }
                }
            }
        }

        // The bottom area: answer controls, always in the same place.
        Column(
            Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 12.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            when (card.type) {
                "self" -> if (!revealed) {
                    MainButton("Show answer", { revealed = true }, Modifier.fillMaxWidth())
                } else {
                    Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                        PlainButton("Again", { onAnswer(Grade.AGAIN, null) }, Modifier.weight(1f))
                        PlainButton("Hard", { onAnswer(Grade.HARD, null) }, Modifier.weight(1f))
                        MainButton("Good", { onAnswer(Grade.GOOD, null) }, Modifier.weight(1f))
                    }
                }
                "number" -> if (!revealed) {
                    val check = {
                        if (quick) onAnswer(if (Check.number(card, typed)) Grade.RIGHT else Grade.WRONG, null) else revealed = true
                    }
                    NumberField(typed, { typed = it }, onDone = { if (Check.parseNumber(typed) != null) check() })
                    MainButton("Check", check, Modifier.fillMaxWidth(), enabled = Check.parseNumber(typed) != null)
                } else {
                    MainButton("Next", { onAnswer(if (numberRight) Grade.RIGHT else Grade.WRONG, null) }, Modifier.fillMaxWidth())
                }
                "choice" -> if (chosen >= 0) {
                    MainButton("Next", { onAnswer(if (choiceRight) Grade.RIGHT else Grade.WRONG, null) }, Modifier.fillMaxWidth())
                } else {
                    Text("Tap an option.", color = n.muted, fontFamily = FontFamily.SansSerif, fontSize = 14.sp)
                }
                else -> Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    PlainButton("Later", { onAnswer(Grade.LATER, null) }, Modifier.weight(1f))
                    MainButton("Seen", { onAnswer(Grade.SEEN, null) }, Modifier.weight(1f))
                }
            }
        }
    }

    if (flagging) FlagDialog(onDismiss = { flagging = false }, onFlag = { note -> flagging = false; onAnswer(Grade.FLAG, note) })
}

/** The card's source (file and date) as one full-width mono line, easy to read off while opening the file. */
@Composable
fun SourceLine(source: String) {
    val n = Notes.current
    Text(
        source,
        color = n.ink, fontFamily = FontFamily.Monospace, fontSize = 13.sp, lineHeight = 18.sp,
        modifier = Modifier
            .fillMaxWidth()
            .background(n.code, ButtonShape)
            .border(1.dp, n.line, ButtonShape)
            .padding(horizontal = 12.dp, vertical = 10.dp),
    )
}

private fun typeLabel(type: String) = when (type) {
    "self" -> "Recall"
    "number" -> "Number"
    "choice" -> "Choose one"
    "info" -> "Read"
    else -> type
}

@Composable
private fun Options(card: Card, chosen: Int, onChoose: (Int) -> Unit) {
    val n = Notes.current
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        card.options.forEachIndexed { i, option ->
            // After a choice: the correct option goes green, a wrong pick goes vermilion.
            val edge: Color = when {
                chosen < 0 -> n.border
                i == card.correct -> n.right
                i == chosen -> n.accent
                else -> n.line
            }
            Box(
                Modifier
                    .fillMaxWidth()
                    .border(if (chosen >= 0 && (i == card.correct || i == chosen)) 2.dp else 1.dp, edge, ButtonShape)
                    .background(n.panel, ButtonShape)
                    .clickable(enabled = chosen < 0) { onChoose(i) }
                    .padding(horizontal = 14.dp, vertical = 14.dp),
            ) {
                CardText(option, size = 17)
            }
        }
    }
}

@Composable
private fun Verdict(right: Boolean, detail: String?) {
    val n = Notes.current
    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
        Label(if (right) "Right" else "Wrong", color = if (right) n.right else n.accent)
        detail?.let { CardText(it, color = n.ink) }
    }
}

@Composable
private fun NumberField(value: String, onChange: (String) -> Unit, onDone: () -> Unit) {
    val n = Notes.current
    val focus = remember { FocusRequester() }
    OutlinedTextField(
        value = value,
        onValueChange = onChange,
        singleLine = true,
        placeholder = { Text("Your answer", fontFamily = FontFamily.Monospace) },
        textStyle = TextStyle(fontFamily = FontFamily.Monospace, fontSize = 20.sp, color = n.ink),
        // Decimal shows the number pad with a decimal point; Done on the keyboard runs Check.
        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal, imeAction = ImeAction.Done),
        keyboardActions = KeyboardActions(onDone = { onDone() }),
        shape = ButtonShape,
        colors = OutlinedTextFieldDefaults.colors(
            focusedBorderColor = n.accent, unfocusedBorderColor = n.border,
            focusedContainerColor = n.panel, unfocusedContainerColor = n.panel, cursorColor = n.accent,
        ),
        modifier = Modifier.fillMaxWidth().focusRequester(focus),
    )
    // LaunchedEffect runs once when this field first appears: focus it so the keyboard opens.
    LaunchedEffect(Unit) { focus.requestFocus() }
}

@Composable
private fun FlagDialog(onDismiss: () -> Unit, onFlag: (String) -> Unit) {
    val n = Notes.current
    var note by remember { mutableStateOf("") }
    AlertDialog(
        onDismissRequest = onDismiss,
        containerColor = n.panel,
        shape = PanelShape,
        title = { Text("Flag this card", fontFamily = FontFamily.SansSerif, color = n.ink) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Text(
                    "It leaves the queue on every device. A short note helps when fixing it.",
                    fontFamily = FontFamily.Serif, color = n.text,
                )
                OutlinedTextField(
                    value = note,
                    onValueChange = { note = it.take(200) },
                    placeholder = { Text("Optional note") },
                    shape = ButtonShape,
                    colors = OutlinedTextFieldDefaults.colors(
                        focusedBorderColor = n.accent, unfocusedBorderColor = n.border, cursorColor = n.accent,
                    ),
                    modifier = Modifier.fillMaxWidth(),
                )
            }
        },
        confirmButton = {
            TextButton(onClick = { onFlag(note) }) { Text("Flag", color = n.accent, fontWeight = FontWeight.SemiBold) }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) { Text("Cancel", color = n.ink) }
        },
    )
}
