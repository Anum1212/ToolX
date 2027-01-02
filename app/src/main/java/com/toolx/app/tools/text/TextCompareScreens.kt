package com.toolx.app.tools.text

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.dp
import com.toolx.app.tools.Tool
import com.toolx.app.ui.common.ChipRow
import com.toolx.app.ui.common.Note
import com.toolx.app.ui.common.OptionChips
import com.toolx.app.ui.common.ResultCard
import com.toolx.app.ui.common.SectionLabel
import com.toolx.app.ui.common.ToggleChip
import com.toolx.app.ui.common.ToolScaffold
import com.toolx.app.ui.common.copyToClipboard
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext
import java.util.Locale

// ---------- Text diff ----------

// Mid-tones, used see-through over the card, so they read on light and dark themes.
private val Green = Color(0xFF2E9E4F)
private val Red = Color(0xFFE0453A)
private const val MAX_ROWS = 400

@Composable
fun TextDiffScreen(tool: Tool, onBack: () -> Unit) {
    val context = LocalContext.current
    var old by rememberSaveable { mutableStateOf("") }
    var new by rememberSaveable { mutableStateOf("") }
    var ignoreCase by rememberSaveable { mutableStateOf(false) }
    var ignoreSpaces by rememberSaveable { mutableStateOf(false) }
    var onlyChanges by rememberSaveable { mutableStateOf(false) }
    var result by remember { mutableStateOf<TextDiff.Result?>(null) }
    LaunchedEffect(old, new, ignoreCase, ignoreSpaces) {
        if (result != null) delay(200)
        result = withContext(Dispatchers.Default) { TextDiff.compare(old, new, ignoreCase, ignoreSpaces) }
    }
    ToolScaffold(tool.title, onBack) {
        TextInputBox(old, "First version") { old = it }
        TextInputBox(new, "Second version") { new = it }
        ChipRow {
            ToggleChip("Ignore case", ignoreCase) { ignoreCase = it }
            ToggleChip("Ignore spacing", ignoreSpaces) { ignoreSpaces = it }
            ToggleChip("Only changes", onlyChanges) { onlyChanges = it }
        }
        if (old.isEmpty() && new.isEmpty()) return@ToolScaffold
        val r = result
        if (r == null) { LinearProgressIndicator(Modifier.fillMaxWidth()); return@ToolScaffold }
        if (r.added + r.removed == 0) { Note("No differences: the two versions are the same."); return@ToolScaffold }
        SectionLabel("${r.removed} removed · ${r.added} added · ${r.same} the same")
        val rows = if (onlyChanges) r.rows.filter { it.op != TextDiff.Op.SAME } else r.rows
        Card(Modifier.fillMaxWidth(), colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceVariant)) {
            SelectionContainer { Column(Modifier.padding(vertical = 8.dp)) { rows.take(MAX_ROWS).forEach { DiffRow(it) } } }
        }
        if (rows.size > MAX_ROWS) Note("Showing the first $MAX_ROWS of ${rows.size} lines; Copy includes all of them.")
        FilledTonalButton(onClick = { copyToClipboard(context, TextDiff.asText(r, onlyChanges)) }) { Text("Copy result") }
    }
}

@Composable
private fun DiffRow(row: TextDiff.Row) {
    val tint = when (row.op) { TextDiff.Op.SAME -> null; TextDiff.Op.REMOVED -> Red; TextDiff.Op.ADDED -> Green }
    Row(Modifier.fillMaxWidth().then(if (tint != null) Modifier.background(tint.copy(alpha = 0.16f)) else Modifier).padding(horizontal = 10.dp, vertical = 2.dp)) {
        Text(
            when (row.op) { TextDiff.Op.SAME -> " "; TextDiff.Op.REMOVED -> "−"; TextDiff.Op.ADDED -> "+" } + " ${row.newNumber ?: row.oldNumber}",
            Modifier.width(44.dp), style = MaterialTheme.typography.bodySmall, fontFamily = FontFamily.Monospace,
        )
        Text(
            buildAnnotatedString {
                append(row.text.ifEmpty { " " })
                if (tint != null) row.changed.forEach { addStyle(SpanStyle(background = tint.copy(alpha = 0.45f), fontWeight = FontWeight.Bold), it.first, it.last + 1) }
            },
            style = MaterialTheme.typography.bodyMedium,
        )
    }
}

// ---------- Duplicate word finder ----------

@Composable
fun RepeatedWordsScreen(tool: Tool, onBack: () -> Unit) {
    var input by rememberSaveable { mutableStateOf("") }
    var skipCommon by rememberSaveable { mutableStateOf(true) }
    var atLeast by rememberSaveable { mutableIntStateOf(3) }
    ToolScaffold(tool.title, onBack) {
        TextInputBox(input) { input = it }
        if (input.isBlank()) { Note("Finds accidental doubles like “the the”, and words you use a lot."); return@ToolScaffold }
        val doubles = remember(input) { RepeatedWords.doubles(input) }
        SectionLabel(if (doubles.isEmpty()) "No doubled words" else "Doubled words: ${doubles.size}")
        if (doubles.isNotEmpty()) {
            Card(Modifier.fillMaxWidth(), colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceVariant)) {
                Column(Modifier.padding(12.dp)) {
                    doubles.take(MAX_SHOWN).forEach { d ->
                        val from = (d.range.first - 24).coerceAtLeast(0)
                        val to = (d.range.last + 25).coerceAtMost(input.length)
                        Text(
                            buildAnnotatedString {
                                fun flat(s: String) = s.replace('\n', ' ')
                                append("Line ${d.line}: ")
                                if (from > 0) append("…")
                                append(flat(input.substring(from, d.range.first)))
                                withStyle(SpanStyle(fontWeight = FontWeight.Bold, background = Red.copy(alpha = 0.3f))) { append(flat(input.substring(d.range))) }
                                append(flat(input.substring(d.range.last + 1, to)))
                                if (to < input.length) append("…")
                                if (RepeatedWords.mayBeMeant(d)) append("  (may be correct)")
                            },
                            Modifier.padding(vertical = 4.dp), style = MaterialTheme.typography.bodyMedium,
                        )
                    }
                    if (doubles.size > MAX_SHOWN) Note("And ${doubles.size - MAX_SHOWN} more.")
                }
            }
            val fixed = remember(input) { RepeatedWords.fixDoubles(input) }
            if (fixed != input) OutlinedButton(onClick = { input = fixed }) { Text("Fix them in the text") }
            if (doubles.any(RepeatedWords::mayBeMeant)) Note("Doubles that are often correct, like “had had”, are left for you to decide.")
        }
        SectionLabel("Most used words")
        OptionChips(listOf(2, 3, 5, 10), atLeast, label = { "$it+ times" }) { atLeast = it }
        ToggleChip("Skip everyday words (the, and, is…)", skipCommon) { skipCommon = it }
        val used = remember(input, atLeast, skipCommon) { RepeatedWords.overused(input, atLeast, skipCommon) }
        if (used.isEmpty()) Note("No word is used $atLeast times or more.")
        else ResultCard(used.take(MAX_SHOWN).map { it.word to "${it.times}×  (${"%.1f".format(Locale.US, it.percent)}%)" })
        if (used.size > MAX_SHOWN) Note("Showing the top $MAX_SHOWN of ${used.size}.")
    }
}

private const val MAX_SHOWN = 40
