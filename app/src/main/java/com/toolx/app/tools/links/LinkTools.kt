package com.toolx.app.tools.links

import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.LinkOff
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.unit.dp
import com.toolx.app.tools.Tool
import com.toolx.app.tools.ToolCategory
import com.toolx.app.tools.ToolModule
import com.toolx.app.tools.ToolScreenFn
import com.toolx.app.ui.common.ChipRow
import com.toolx.app.ui.common.Note
import com.toolx.app.ui.common.ToggleChip
import com.toolx.app.ui.common.ToolScaffold
import com.toolx.app.ui.common.copyToClipboard
import com.toolx.app.ui.common.shareText
import java.io.IOException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

const val LINK_CLEAN_ID = "link_clean"

/** Clean link: strips tracking parameters. Also the target of Android's share sheet ("Clean link"). */
object LinkTools : ToolModule {
    override val tools = listOf(
        Tool(LINK_CLEAN_ID, "Clean link", "Remove trackers (igsh, si, utm…) before sharing", Icons.Rounded.LinkOff, ToolCategory.GENERAL, available = true,
            keywords = listOf("link", "url", "tracker", "tracking", "privacy", "share", "utm", "fbclid", "igsh", "clean", "strip", "remove")),
    )

    override val screens: Map<String, ToolScreenFn> = mapOf(
        LINK_CLEAN_ID to { tool, back -> LinkCleanScreen(tool, back) },
    )
}

/**
 * Text shared into ToolX (ACTION_SEND text/plain). MainActivity sets it and opens
 * Clean link; the screen takes it once.
 */
object SharedLink {
    var pending: String? = null

    /** The shared text of a share intent, or null for any other intent. */
    fun textOf(intent: Intent?): String? =
        intent?.takeIf { it.action == Intent.ACTION_SEND && it.type?.startsWith("text/") == true }
            ?.getCharSequenceExtra(Intent.EXTRA_TEXT)?.toString()?.takeIf { it.isNotBlank() }
}

private fun clipboardText(context: Context): String? {
    val cm = context.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
    return cm.primaryClip?.takeIf { it.itemCount > 0 }?.getItemAt(0)?.coerceToText(context)?.toString()
}

/** Where a short link's expansion stands. */
private sealed interface Expansion {
    data object Busy : Expansion
    data class Done(val full: String) : Expansion
    data class Failed(val reason: String) : Expansion
}

@Composable
private fun LinkCleanScreen(tool: Tool, onBack: () -> Unit) {
    val context = LocalContext.current
    var input by rememberSaveable { mutableStateOf(SharedLink.pending.also { SharedLink.pending = null } ?: "") }
    var removeAll by rememberSaveable { mutableStateOf(false) }
    // Short link (as typed) → its expansion. Kept across edits so retyping doesn't refetch.
    val expansions = remember { mutableStateMapOf<String, Expansion>() }
    var retry by remember { mutableIntStateOf(0) }

    // Expand short links online, after typing pauses. Several links expand in parallel.
    LaunchedEffect(input, retry) {
        delay(400)
        LinkCleaner.cleanText(input).links.filter { it.shortLink }.map { it.original }.distinct()
            .filter { expansions[it] !is Expansion.Done && expansions[it] !is Expansion.Busy }
            .forEach { short ->
                expansions[short] = Expansion.Busy
                launch {
                    expansions[short] = try {
                        Expansion.Done(withContext(Dispatchers.IO) { ShortLinkExpander.expand(short) })
                    } catch (e: IOException) {
                        Expansion.Failed(e.message?.takeIf { "answered" in it } ?: "No connection to ${ShortLinkExpander.hostOf(ShortLinkExpander.httpsOf(short))}")
                    }
                }
            }
    }

    // Swap each expanded short link for its full address, then clean everything.
    var expandedText = input
    val expandedFrom = mutableMapOf<String, String>()
    expansions.forEach { (short, e) ->
        if (e is Expansion.Done && short in expandedText) {
            expandedText = expandedText.replace(short, e.full)
            expandedFrom[e.full] = ShortLinkExpander.hostOf(ShortLinkExpander.httpsOf(short))
        }
    }
    val result = LinkCleaner.cleanText(expandedText, removeAll)
    val busy = result.links.any { it.shortLink && expansions[it.original] is Expansion.Busy }

    ToolScaffold(title = tool.title, onBack = onBack) {
        Column {
            OutlinedTextField(
                value = input,
                onValueChange = { input = it },
                label = { Text("Link, or text with links") },
                minLines = 3,
                maxLines = 8,
                modifier = Modifier.fillMaxWidth(),
            )
            Row {
                TextButton(onClick = { clipboardText(context)?.let { input = it } }) { Text("Paste") }
                TextButton(onClick = { input = "" }, enabled = input.isNotEmpty()) { Text("Clear") }
            }
        }
        ChipRow { ToggleChip("Remove all parameters", removeAll) { removeAll = it } }

        when {
            input.isBlank() -> Note("Tip: in Instagram, YouTube, TikTok or any app, tap Share and pick ToolX \"Clean link\". The cleaned link opens here, ready to share on.")
            result.links.isEmpty() -> Note("No link found. Links start with http://, https:// or www.", error = true)
            else -> {
                Card(
                    modifier = Modifier.fillMaxWidth(),
                    colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.secondaryContainer),
                ) {
                    Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        Text("Clean link", style = MaterialTheme.typography.titleSmall)
                        SelectionContainer { Text(result.text.trim(), style = MaterialTheme.typography.bodyMedium, fontFamily = FontFamily.Monospace) }
                        if (busy) Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            CircularProgressIndicator(Modifier.size(16.dp), strokeWidth = 2.dp)
                            Note("Expanding short link…")
                        }
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            Button(onClick = { shareText(context, result.text.trim()) }, enabled = !busy) { Text("Share") }
                            OutlinedButton(onClick = { copyToClipboard(context, result.text.trim()) }, enabled = !busy) { Text("Copy") }
                        }
                    }
                }
                result.links.forEach { link ->
                    LinkReport(
                        link,
                        showUrl = result.links.size > 1,
                        expandedFrom = expandedFrom[link.original],
                        expansion = expansions[link.original],
                        onRetry = { expansions.remove(link.original); retry++ },
                    )
                }
                if (!removeAll) Note("Only known trackers are removed, so links keep working. \"Remove all parameters\" also drops the rest; check the link still opens the right page.")
            }
        }
    }
}

@Composable
private fun LinkReport(link: LinkCleaner.Link, showUrl: Boolean, expandedFrom: String?, expansion: Expansion?, onRetry: () -> Unit) {
    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
        if (showUrl) Text(link.cleaned, style = MaterialTheme.typography.labelMedium, maxLines = 1)
        expandedFrom?.let { Note("Expanded a short link from $it.") }
        link.unwrappedFrom?.let { Note("Unwrapped a redirect through $it.") }
        Note(
            when {
                link.removed.isNotEmpty() -> "Removed: " + link.removed.joinToString(", ")
                link.shortLink -> "No tracking parameters to remove."
                link.unwrappedFrom == null && expandedFrom == null -> "No trackers found. This link is already clean."
                else -> "No trackers in the real address."
            },
        )
        if (link.shortLink && expansion is Expansion.Failed) {
            Note("Couldn't expand this short link (${expansion.reason}). Its code can be tied to your share.", error = true)
            TextButton(onClick = onRetry) { Text("Try again") }
        }
    }
}
