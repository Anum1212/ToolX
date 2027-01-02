package com.toolx.app.tools.dev

import android.net.Uri
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.UploadFile
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.unit.dp
import com.toolx.app.core.MediaSaver
import com.toolx.app.tools.Tool
import com.toolx.app.ui.common.Note
import com.toolx.app.ui.common.OptionChips
import com.toolx.app.ui.common.PickPrompt
import com.toolx.app.ui.common.PickType
import com.toolx.app.ui.common.SelectedInfo
import com.toolx.app.ui.common.TextInput
import com.toolx.app.ui.common.ToggleChip
import com.toolx.app.ui.common.ToolScaffold
import com.toolx.app.ui.common.copyToClipboard
import com.toolx.app.ui.common.rememberDisplayName
import com.toolx.app.ui.common.rememberMediaPicker
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext

@Composable
fun HashScreen(tool: Tool, onBack: () -> Unit) {
    val context = LocalContext.current
    var ofFile by rememberSaveable { mutableStateOf(false) }
    var text by rememberSaveable { mutableStateOf("") }
    var uri by rememberSaveable { mutableStateOf<Uri?>(null) }
    var hmac by rememberSaveable { mutableStateOf(false) }
    var key by remember { mutableStateOf("") } // may be a secret, so it isn't saved
    var expected by rememberSaveable { mutableStateOf("") }
    var hashes by remember { mutableStateOf<Map<Hashes.Algorithm, String>?>(null) }
    var progress by remember { mutableFloatStateOf(0f) }
    var error by remember { mutableStateOf<String?>(null) }
    val pick = rememberMediaPicker(PickType.ANY) { uri = it }
    val needsKey = hmac && key.isEmpty()

    LaunchedEffect(ofFile, text, uri, hmac, key) {
        hashes = null; error = null; progress = 0f
        val file = uri
        if (needsKey || (ofFile && file == null)) return@LaunchedEffect
        if (ofFile) delay(250) // typing a key shouldn't re-read a big file for every letter
        val k = if (hmac) key else null
        try {
            hashes = withContext(Dispatchers.IO) {
                if (!ofFile) Hashes.ofText(text, k) else {
                    val size = MediaSaver.sizeOf(context, file!!) ?: 0L
                    (context.contentResolver.openInputStream(file) ?: error("Couldn't open the file")).use { input ->
                        Hashes.all(input, k?.toByteArray()) { n -> ensureActive(); if (size > 0) progress = (n.toFloat() / size).coerceAtMost(1f) }
                    }
                }
            }
        } catch (e: CancellationException) { throw e }
        catch (e: Throwable) { error = e.message ?: "Couldn't read the file" }
    }

    ToolScaffold(tool.title, onBack) {
        OptionChips(listOf(false, true), ofFile, label = { if (it) "File" else "Text" }) { ofFile = it }
        val u = uri
        when {
            !ofFile -> TextInput(text, { text = it }, "Text", singleLine = false)
            u == null -> PickPrompt("Choose any file", Icons.Rounded.UploadFile, onClick = pick)
            else -> { Text(rememberDisplayName(u) ?: "File", style = MaterialTheme.typography.titleSmall); SelectedInfo(u, null, onChange = pick) }
        }
        ToggleChip("HMAC (with a secret key)", hmac) { hmac = it }
        if (hmac) TextInput(key, { key = it }, "Secret key")
        error?.let { Note(it, error = true) }
        val h = hashes
        if (h == null) {
            if (needsKey) Note("Enter the key to get the HMACs.")
            else if (ofFile && u != null && error == null) LinearProgressIndicator({ progress }, Modifier.fillMaxWidth())
        } else {
            val match = if (expected.isBlank()) null else Hashes.match(expected, h)
            Card(Modifier.fillMaxWidth(), colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.secondaryContainer)) {
                Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                    h.forEach { (a, value) ->
                        Column(Modifier.fillMaxWidth().clickable { copyToClipboard(context, value) }) {
                            Text((if (hmac) "HMAC-" else "") + a.label + if (a == match) "  ✓ matches" else "", style = MaterialTheme.typography.titleSmall)
                            Text(value, style = MaterialTheme.typography.bodySmall, fontFamily = FontFamily.Monospace)
                        }
                    }
                }
            }
            Note("Tap a hash to copy it." + if (!ofFile && text.isEmpty()) " These are the hashes of empty text." else "")
            TextInput(expected, { expected = it }, "Compare with (paste a hash)")
            if (expected.isNotBlank()) {
                if (match != null) Text("Match: it's the ${match.label} hash.", color = MaterialTheme.colorScheme.primary)
                else Note("Doesn't match any of these.", error = true)
            }
        }
    }
}
