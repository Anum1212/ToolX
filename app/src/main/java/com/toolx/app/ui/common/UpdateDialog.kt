package com.toolx.app.ui.common

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import com.toolx.app.core.update.UpdateState
import com.toolx.app.core.update.Updater

/** The update prompt: what's new, then download progress, then install. */
@Composable
fun UpdateDialog() {
    if (!Updater.promptOpen) return
    when (val s = Updater.state) {
        is UpdateState.Available -> AlertDialog(
            onDismissRequest = Updater::later,
            title = { Text("ToolX ${s.release.version} is out") },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                    val size = if (s.release.apkSize > 0) " The download is ${s.release.apkSize / 1_000_000} MB." else ""
                    Text("You have ${Updater.currentVersion}.$size")
                    s.error?.let { Note(it, error = true) }
                    if (s.release.notes.isNotBlank()) Text(
                        s.release.notes,
                        style = MaterialTheme.typography.bodySmall,
                        modifier = Modifier.heightIn(max = 260.dp).verticalScroll(rememberScrollState()),
                    )
                }
            },
            confirmButton = { Button(onClick = { Updater.download(s.release) }) { Text("Update") } },
            dismissButton = {
                Row {
                    TextButton(onClick = { Updater.skip(s.release) }) { Text("Skip") }
                    TextButton(onClick = Updater::later) { Text("Later") }
                }
            },
        )
        is UpdateState.Downloading -> AlertDialog(
            onDismissRequest = Updater::hidePrompt,
            title = { Text("Downloading ${s.release.version}") },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                    val p = s.progress
                    if (p == null) LinearProgressIndicator(Modifier.fillMaxWidth())
                    else LinearProgressIndicator(progress = { p }, modifier = Modifier.fillMaxWidth())
                    Text(
                        when {
                            s.waiting -> "Waiting for a connection…"
                            p == null -> "Starting…"
                            else -> "${(p * 100).toInt()}% of ${s.release.apkSize / 1_000_000} MB"
                        },
                    )
                    Note("You can keep using ToolX. It will ask again when the download is done.")
                }
            },
            confirmButton = { TextButton(onClick = Updater::hidePrompt) { Text("Hide") } },
            dismissButton = { TextButton(onClick = Updater::cancelDownload) { Text("Cancel download") } },
        )
        is UpdateState.Ready, is UpdateState.Installing -> {
            val release = (s as? UpdateState.Ready)?.release ?: (s as UpdateState.Installing).release
            val busy = s is UpdateState.Installing
            AlertDialog(
                onDismissRequest = { if (!busy) Updater.later() },
                title = { Text("ToolX ${release.version} is ready") },
                text = {
                    Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                        Text("Android will ask you to confirm. ToolX closes while it updates; open it again afterwards. Your settings are kept.")
                        Note("The first time, Android may also ask you to allow ToolX to install apps.")
                        (s as? UpdateState.Ready)?.error?.let { Note(it, error = true) }
                        if (busy) LinearProgressIndicator(Modifier.fillMaxWidth())
                    }
                },
                confirmButton = { Button(onClick = { Updater.install(release) }, enabled = !busy) { Text(if (busy) "Preparing…" else "Install") } },
                dismissButton = { TextButton(onClick = Updater::later, enabled = !busy) { Text("Later") } },
            )
        }
        else -> Unit
    }
}
