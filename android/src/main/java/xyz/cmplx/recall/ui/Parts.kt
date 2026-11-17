package xyz.cmplx.recall.ui

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import xyz.cmplx.recall.Block
import xyz.cmplx.recall.Markup

// Small building blocks shared by the screens. A @Composable function describes a piece of UI;
// Compose calls it again ("recomposes") whenever the state it reads changes.

val ButtonShape = RoundedCornerShape(8.dp)
val PanelShape = RoundedCornerShape(10.dp)

/** Card text in serif, with `inline` and ``` fenced code in monospace on the code background. */
@Composable
fun CardText(text: String, modifier: Modifier = Modifier, size: Int = 19, color: Color = Notes.current.text) {
    val n = Notes.current
    val style = TextStyle(fontFamily = FontFamily.Serif, fontSize = size.sp, lineHeight = (size * 1.45).sp, color = color)
    Column(modifier, verticalArrangement = Arrangement.spacedBy(10.dp)) {
        for (block in Markup.blocks(text)) when (block) {
            is Block.Text -> Text(
                // An AnnotatedString is text with styled ranges, like spans in an Android TextView.
                buildAnnotatedString {
                    for (span in block.spans) {
                        if (span.code) {
                            withStyle(SpanStyle(fontFamily = FontFamily.Monospace, fontSize = (size - 3).sp, background = n.code)) {
                                append(span.text)
                            }
                        } else append(span.text)
                    }
                },
                style = style,
            )
            is Block.Code -> Box(
                Modifier
                    .fillMaxWidth()
                    .background(n.code, RoundedCornerShape(8.dp))
                    .border(1.dp, n.line, RoundedCornerShape(8.dp))
                    // Long code lines scroll sideways instead of wrapping.
                    .horizontalScroll(rememberScrollState())
                    .padding(12.dp),
            ) {
                Text(block.code, fontFamily = FontFamily.Monospace, fontSize = 14.sp, lineHeight = 20.sp, color = n.ink, softWrap = false)
            }
        }
    }
}

/** A small mono uppercase label with the accent square marker, as on the blog. */
@Composable
fun Label(text: String, color: Color = Notes.current.accent, marker: Boolean = true) {
    Row(verticalAlignment = Alignment.CenterVertically) {
        if (marker) {
            Box(Modifier.size(7.dp).background(color))
            Spacer(Modifier.size(8.dp))
        }
        Text(text.uppercase(), fontFamily = FontFamily.Monospace, fontSize = 11.sp, letterSpacing = 1.sp, color = color)
    }
}

/** The filled accent button. Tall enough to hit with a thumb. */
@Composable
fun MainButton(text: String, onClick: () -> Unit, modifier: Modifier = Modifier, enabled: Boolean = true) {
    val n = Notes.current
    Button(
        onClick = onClick,
        enabled = enabled,
        modifier = modifier.height(56.dp),
        shape = ButtonShape,
        colors = ButtonDefaults.buttonColors(
            containerColor = n.accent, contentColor = n.onAccent,
            disabledContainerColor = n.code, disabledContentColor = n.muted,
        ),
        elevation = null, // flat: no shadow
    ) { Text(text, fontFamily = FontFamily.SansSerif, fontSize = 17.sp, fontWeight = FontWeight.Medium) }
}

/** The outlined button: hairline border on the panel colour. */
@Composable
fun PlainButton(text: String, onClick: () -> Unit, modifier: Modifier = Modifier, color: Color = Notes.current.ink) {
    val n = Notes.current
    OutlinedButton(
        onClick = onClick,
        modifier = modifier.height(56.dp),
        shape = ButtonShape,
        border = BorderStroke(1.dp, n.border),
        colors = ButtonDefaults.outlinedButtonColors(containerColor = n.panel, contentColor = color),
    ) { Text(text, fontFamily = FontFamily.SansSerif, fontSize = 17.sp, fontWeight = FontWeight.Medium) }
}

/** A thin horizontal rule. */
@Composable
fun Hairline(modifier: Modifier = Modifier) {
    Box(modifier.fillMaxWidth().height(1.dp).background(Notes.current.line))
}
