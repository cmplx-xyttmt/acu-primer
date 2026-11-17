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
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

/** First launch, and later the Settings screen: the server URL and the author passphrase. */
@Composable
fun SetupScreen(
    initialUrl: String,
    initialPassphrase: String,
    canCancel: Boolean,
    onSave: (url: String, passphrase: String) -> Unit,
    onCancel: () -> Unit,
) {
    val n = Notes.current
    // rememberSaveable keeps what was typed across recomposition and also across rotation.
    // `by` delegates to the State object, so reading `url` subscribes this composable to changes.
    var url by rememberSaveable { mutableStateOf(initialUrl) }
    var passphrase by rememberSaveable { mutableStateOf(initialPassphrase) }

    Column(
        Modifier
            .fillMaxSize()
            .background(n.page)
            .safeDrawingPadding() // keep clear of the status bar, navigation bar and keyboard
            .verticalScroll(rememberScrollState())
            .padding(20.dp),
        verticalArrangement = Arrangement.spacedBy(16.dp),
    ) {
        Label(if (canCancel) "Settings" else "Set up")
        Text("AcuPrimer Recall", fontFamily = FontFamily.SansSerif, fontSize = 28.sp, fontWeight = FontWeight.SemiBold, color = n.ink)
        Text(
            "Cards and reviews sync with the acu-primer server. The passphrase is the author passphrase.",
            fontFamily = FontFamily.Serif, fontSize = 16.sp, color = n.text,
        )
        val colors = OutlinedTextFieldDefaults.colors(
            focusedBorderColor = n.accent, unfocusedBorderColor = n.border,
            focusedContainerColor = n.panel, unfocusedContainerColor = n.panel,
            focusedLabelColor = n.accent, unfocusedLabelColor = n.muted, cursorColor = n.accent,
        )
        OutlinedTextField(
            value = url,
            onValueChange = { url = it },
            label = { Text("Server URL") },
            singleLine = true,
            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Uri),
            shape = ButtonShape,
            colors = colors,
            modifier = Modifier.fillMaxWidth(),
        )
        OutlinedTextField(
            value = passphrase,
            onValueChange = { passphrase = it },
            label = { Text("Author passphrase") },
            singleLine = true,
            visualTransformation = PasswordVisualTransformation(),
            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password),
            shape = ButtonShape,
            colors = colors,
            modifier = Modifier.fillMaxWidth(),
        )
        Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            if (canCancel) PlainButton("Cancel", onCancel, Modifier.weight(1f))
            MainButton(
                "Save",
                onClick = { onSave(url, passphrase) },
                enabled = url.isNotBlank() && passphrase.isNotEmpty(),
                modifier = Modifier.weight(1f),
            )
        }
    }
}
