package xyz.cmplx.recall.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

/**
 * First launch, and later Settings: sign in with Google, and the server URL. Signing in replaced
 * the author passphrase in Nov 2026 (Hacksgiving); the Worker accepts the Google token everywhere.
 */
@Composable
fun SetupScreen(
    initialUrl: String,
    email: String?,
    error: String?,
    canCancel: Boolean,
    onGoogle: () -> Unit,
    onSaveUrl: (String) -> Unit,
    onSignOut: () -> Unit,
    onCancel: () -> Unit,
) {
    val n = Notes.current
    var url by rememberSaveable { mutableStateOf(initialUrl) }

    Column(
        Modifier
            .fillMaxSize()
            .background(n.page)
            .safeDrawingPadding()
            .verticalScroll(rememberScrollState())
            .padding(20.dp),
        verticalArrangement = Arrangement.spacedBy(16.dp),
    ) {
        Label(if (canCancel) "Settings" else "Set up")
        Text("Acu Recall", fontFamily = FontFamily.SansSerif, fontSize = 28.sp, fontWeight = FontWeight.SemiBold, color = n.ink)
        Text(
            "Your cards, reviews and the job agent's results sync with the acu-primer server. Sign in with the Google account the server knows.",
            fontFamily = FontFamily.Serif, fontSize = 16.sp, color = n.text,
        )
        if (error != null) Text(error, fontFamily = FontFamily.Serif, fontSize = 15.sp, color = n.accent)

        if (email != null && error == null) {
            Text("Signed in as $email", fontFamily = FontFamily.Monospace, fontSize = 14.sp, color = n.muted)
            PlainButton("Sign out", onSignOut, Modifier.fillMaxWidth())
        } else {
            MainButton("Sign in with Google", onGoogle, Modifier.fillMaxWidth())
        }

        Hairline()
        Label("Server", color = n.muted, marker = false)
        OutlinedTextField(
            value = url,
            onValueChange = { url = it },
            label = { Text("Server URL") },
            singleLine = true,
            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Uri),
            shape = ButtonShape,
            colors = OutlinedTextFieldDefaults.colors(
                focusedBorderColor = n.accent, unfocusedBorderColor = n.border,
                focusedContainerColor = n.panel, unfocusedContainerColor = n.panel,
                focusedLabelColor = n.accent, unfocusedLabelColor = n.muted, cursorColor = n.accent,
            ),
            modifier = Modifier.fillMaxWidth(),
        )
        Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            if (canCancel) PlainButton("Back", onCancel, Modifier.weight(1f))
            PlainButton("Save URL", { onSaveUrl(url) }, Modifier.weight(1f))
        }
    }
}
