package xyz.cmplx.recall.ui

import android.webkit.WebResourceRequest
import android.webkit.WebView
import android.webkit.WebViewClient
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import xyz.cmplx.recall.UiState

/**
 * The note to self: a private page from GET /api/private/pages/note-to-self, shown as it was written
 * (HTML and CSS, light and dark). Compose has no HTML view, so this wraps Android's WebView with
 * AndroidView. JavaScript stays off (the default): the page doesn't need it. The WebView follows the
 * app's light or dark theme through the page's prefers-color-scheme, since targetSdk is 33 or higher.
 */
@Composable
fun NoteScreen(state: UiState, onBack: () -> Unit, modifier: Modifier) {
    val n = Notes.current
    Column(modifier.fillMaxSize()) {
        Row(Modifier.fillMaxWidth().padding(start = 4.dp, end = 16.dp, top = 6.dp, bottom = 6.dp), verticalAlignment = Alignment.CenterVertically) {
            TextButton(onClick = onBack) { Text("← Back", fontFamily = FontFamily.SansSerif, color = n.ink) }
            Spacer(Modifier.weight(1f))
            if (state.noteLoading) Text("Loading", color = n.muted, fontFamily = FontFamily.SansSerif, fontSize = 13.sp)
        }
        Hairline()
        state.noteMessage?.let {
            Text(
                it, color = n.accent, fontFamily = FontFamily.SansSerif, fontSize = 14.sp,
                modifier = Modifier.padding(horizontal = 16.dp, vertical = 8.dp),
            )
        }
        val html = state.noteHtml
        if (html == null) {
            if (state.noteLoading) {
                Text("Loading the note.", color = n.muted, fontFamily = FontFamily.SansSerif, fontSize = 15.sp, modifier = Modifier.padding(16.dp))
            }
            return@Column
        }
        AndroidView(
            factory = { context ->
                WebView(context).apply {
                    settings.javaScriptEnabled = false
                    settings.allowFileAccess = false
                    settings.allowContentAccess = false
                    // Jump links inside the page (#rules) scroll in place; anything else stays put.
                    webViewClient = object : WebViewClient() {
                        override fun shouldOverrideUrlLoading(view: WebView, request: WebResourceRequest) = true
                    }
                    setBackgroundColor(android.graphics.Color.TRANSPARENT)
                }
            },
            update = { view ->
                // Reload only when the HTML changed, so recomposition doesn't reset the scroll position.
                if (view.tag != html) {
                    view.tag = html
                    view.loadDataWithBaseURL(null, html, "text/html", "utf-8", null)
                }
            },
            modifier = Modifier.weight(1f).fillMaxWidth(),
        )
    }
}
