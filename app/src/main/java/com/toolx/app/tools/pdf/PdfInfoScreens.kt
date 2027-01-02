package com.toolx.app.tools.pdf

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.fromHtml
import androidx.compose.ui.unit.dp
import androidx.lifecycle.viewmodel.compose.viewModel
import com.toolx.app.core.ProcessingViewModel
import com.toolx.app.tools.Tool
import com.toolx.app.tools.text.TextOps
import com.toolx.app.ui.common.BigResult
import com.toolx.app.ui.common.ExportButton
import com.toolx.app.ui.common.Note
import com.toolx.app.ui.common.OptionChips
import com.toolx.app.ui.common.ProcessingStatus
import com.toolx.app.ui.common.ResultCard
import com.toolx.app.ui.common.TextInput
import com.toolx.app.ui.common.ToggleChip
import com.toolx.app.ui.common.copyToClipboard
import com.toolx.app.ui.common.rememberDisplayName
import kotlinx.coroutines.CancellationException

/** Loads something from the PDF once: null while loading, then the value or a message. */
@Composable
private fun <T> loadOnce(key: Any, load: suspend () -> T): Result<T>? {
    var result by remember(key) { mutableStateOf<Result<T>?>(null) }
    LaunchedEffect(key) {
        result = try { Result.success(load()) }
        catch (e: CancellationException) { throw e }
        catch (e: Throwable) { Result.failure(e) }
    }
    return result
}

@Composable
private fun Problem(e: Throwable) = Note(e.message ?: "Couldn't read this PDF", error = true)

private const val RESTRICTED = "This PDF has restrictions, so a changed copy can't be saved. Remove them first with Unlock PDF, then come back."

@Composable
fun PdfMetadataScreen(tool: Tool, onBack: () -> Unit) {
    val vm: ProcessingViewModel = viewModel()
    val state by vm.state.collectAsState()
    val context = LocalContext.current
    PdfToolFrame(tool, onBack, onNewFile = { vm.reset() }) { uri, pdf ->
        val ready = pdf as PdfState.Ready
        val loaded = loadOnce(ready.file) { PdfInfoEngine.read(context, ready.file) }
        if (loaded == null) { Busy("Reading details…"); return@PdfToolFrame }
        loaded.exceptionOrNull()?.let { Problem(it); return@PdfToolFrame }
        val facts = loaded.getOrThrow()
        val f = facts.fields
        val key = uri.toString()
        var title by rememberSaveable(key) { mutableStateOf(f.title) }
        var author by rememberSaveable(key) { mutableStateOf(f.author) }
        var subject by rememberSaveable(key) { mutableStateOf(f.subject) }
        var keywords by rememberSaveable(key) { mutableStateOf(f.keywords) }
        var creator by rememberSaveable(key) { mutableStateOf(f.creator) }
        TextInput(title, { title = it; vm.reset() }, "Title")
        TextInput(author, { author = it; vm.reset() }, "Author")
        TextInput(subject, { subject = it; vm.reset() }, "Subject")
        TextInput(keywords, { keywords = it; vm.reset() }, "Keywords")
        TextInput(creator, { creator = it; vm.reset() }, "Created in (app)")
        val edited = PdfFields(title, author, subject, keywords, creator)
        if (facts.restricted) Note(RESTRICTED, error = true)
        ExportButton("Save a copy with these details", state, enabled = edited != f && !facts.restricted) {
            vm.run { ctx, _ -> PdfInfoEngine.saveFields(ctx, ready.file, edited) }
        }
        ProcessingStatus(state, onCancel = vm::cancel)
        ResultCard(facts.facts, title = "About this file")
        Note("Tap a row to copy it. Leave a field empty to remove it.")
    }
}

@Composable
fun PdfRemoveMetadataScreen(tool: Tool, onBack: () -> Unit) {
    val vm: ProcessingViewModel = viewModel()
    val state by vm.state.collectAsState()
    val context = LocalContext.current
    PdfToolFrame(tool, onBack, onNewFile = { vm.reset() }) { _, pdf ->
        val ready = pdf as PdfState.Ready
        val loaded = loadOnce(ready.file) { PdfInfoEngine.read(context, ready.file) }
        if (loaded == null) { Busy("Looking inside…"); return@PdfToolFrame }
        loaded.exceptionOrNull()?.let { Problem(it); return@PdfToolFrame }
        val facts = loaded.getOrThrow()
        if (facts.hidden.isEmpty()) Note("No author, software or other hidden details found. You can still save a rewritten copy.")
        else ResultCard(facts.hidden, title = "Will be removed")
        if (facts.restricted) Note(RESTRICTED, error = true)
        ExportButton("Save clean copy", state, enabled = !facts.restricted) {
            vm.run { ctx, _ -> PdfInfoEngine.removeAll(ctx, ready.file) }
        }
        Note("Pages look the same and your original isn't changed. Names written on the pages, in comments or in digital signatures stay.")
        ProcessingStatus(state, onCancel = vm::cancel)
    }
}

@Composable
fun PdfWordCountScreen(tool: Tool, onBack: () -> Unit) {
    val context = LocalContext.current
    PdfToolFrame(tool, onBack) { _, pdf ->
        val ready = pdf as PdfState.Ready
        var progress by remember(ready) { mutableFloatStateOf(0f) }
        val loaded = loadOnce(ready.file) { PdfInfoEngine.countWords(context, ready.file) { progress = it } }
        if (loaded == null) { Text("Counting…"); LinearProgressIndicator({ progress }, Modifier.fillMaxWidth()); return@PdfToolFrame }
        loaded.exceptionOrNull()?.let { Problem(it); return@PdfToolFrame }
        val pages = loaded.getOrThrow()
        val words = pages.sumOf { it.words }
        if (words == 0) {
            Note("No text found. This PDF is probably scanned pages (images), which can't be counted.", error = true)
            return@PdfToolFrame
        }
        fun time(seconds: Int) = when {
            seconds < 60 -> "$seconds s"
            seconds < 3600 -> "${seconds / 60} min ${seconds % 60} s"
            else -> "${seconds / 3600} h ${seconds % 3600 / 60} min"
        }
        BigResult("%,d".format(words), "Words")
        ResultCard(
            listOf(
                "Characters" to "%,d".format(pages.sumOf { it.characters }),
                "Characters (no spaces)" to "%,d".format(pages.sumOf { it.charactersNoSpaces }),
                "Reading time" to time(TextOps.readingSeconds(words)),
                "Speaking time" to time(TextOps.speakingSeconds(words)),
                "Average per page" to "%,d words".format(words / pages.size),
            ),
        )
        var all by rememberSaveable { mutableStateOf(false) }
        val shown = if (all) pages else pages.take(FIRST_PAGES)
        ResultCard(shown.mapIndexed { i, s -> "Page ${i + 1}" to "%,d words · %,d characters".format(s.words, s.characters) }, title = "Per page")
        if (pages.size > FIRST_PAGES) TextButton(onClick = { all = !all }) { Text(if (all) "Show fewer" else "Show all ${pages.size} pages") }
        val empty = pages.count { it.words == 0 }
        if (empty > 0) Note("$empty page(s) have no text; they may be blank or scanned.")
        Note("Includes headers, footers and page numbers. Reading time assumes 238 words per minute; speaking, 140.")
    }
}

private const val FIRST_PAGES = 30

@Composable
fun PdfToHtmlScreen(tool: Tool, onBack: () -> Unit) {
    val vm: ProcessingViewModel = viewModel()
    val state by vm.state.collectAsState()
    val context = LocalContext.current
    var code by rememberSaveable { mutableStateOf(false) }
    PdfToolFrame(tool, onBack, onNewFile = { vm.reset() }) { uri, pdf ->
        val ready = pdf as PdfState.Ready
        val title = rememberDisplayName(uri)?.removeSuffix(".pdf") ?: "PDF"
        val loaded = loadOnce(ready.file) { PdfInfoEngine.html(context, ready.file) }
        if (loaded == null) { Busy("Reading text…"); return@PdfToolFrame }
        loaded.exceptionOrNull()?.let { Problem(it); return@PdfToolFrame }
        val body = loaded.getOrThrow()
        if (body.isBlank()) {
            Note("No text found. This PDF is probably scanned pages (images), which need OCR.", error = true)
            return@PdfToolFrame
        }
        val page = remember(body, title) { PdfOps.htmlPage(title, body) }
        OptionChips(listOf(false, true), code, label = { if (it) "HTML code" else "Preview" }) { code = it }
        Card(Modifier.fillMaxWidth(), colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceVariant)) {
            SelectionContainer(Modifier.heightIn(max = 420.dp).verticalScroll(rememberScrollState())) {
                // Whole lines only, so the preview never ends inside a tag.
                val part = remember(body) { if (body.length <= PREVIEW) body else body.take(PREVIEW).substringBeforeLast('\n') }
                if (code) Text(part, Modifier.padding(12.dp), style = MaterialTheme.typography.bodySmall, fontFamily = FontFamily.Monospace)
                else Text(remember(part) { AnnotatedString.fromHtml(PdfOps.previewHtml(part)) }, Modifier.padding(12.dp), style = MaterialTheme.typography.bodyMedium)
            }
        }
        if (body.length > PREVIEW) Note("Showing the beginning; the saved file has everything.")
        Note("Text only: headings come from bigger fonts, plus lists and paragraphs. Pictures, tables and columns aren't rebuilt.")
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            OutlinedButton(onClick = { copyToClipboard(context, page) }, enabled = page.length <= MAX_COPY) { Text("Copy HTML") }
        }
        if (page.length > MAX_COPY) Note("Too long to copy; save the file instead.")
        ExportButton("Save as .html", state) { vm.run { ctx, _ -> PdfInfoEngine.saveHtml(ctx, page) } }
        ProcessingStatus(state, onCancel = vm::cancel)
    }
}

private const val PREVIEW = 20_000
/** Android's clipboard fails past roughly 1 MB of data. */
private const val MAX_COPY = 200_000

@Composable
fun PdfChangePasswordScreen(tool: Tool, onBack: () -> Unit) {
    val vm: ProcessingViewModel = viewModel()
    val state by vm.state.collectAsState()
    val context = LocalContext.current
    var current by remember { mutableStateOf("") }
    var new by remember { mutableStateOf("") }
    var repeat by remember { mutableStateOf("") }
    var allowPrint by rememberSaveable { mutableStateOf(true) }
    var allowCopy by rememberSaveable { mutableStateOf(false) }

    PdfToolFrame(tool, onBack, onNewFile = { current = ""; new = ""; repeat = ""; vm.reset() }, acceptLocked = true) { _, pdf ->
        val locked = pdf is PdfState.Locked
        val file = when (pdf) { is PdfState.Locked -> pdf.file; is PdfState.Ready -> pdf.file; else -> return@PdfToolFrame }
        if (!locked) {
            val encrypted = loadOnce(file) { PdfEngine.isEncrypted(context, file) }?.getOrNull()
            if (encrypted == null) { Busy("Checking…"); return@PdfToolFrame }
            if (!encrypted) { Note("This PDF has no password yet. Use Protect PDF to add one."); return@PdfToolFrame }
            Note("This PDF opens without a password but has restrictions. You can change them, and add a password if you like.")
        } else {
            PasswordField(current, { current = it; vm.reset() }, "Current password")
        }
        PasswordField(new, { new = it; vm.reset() }, "New password")
        PasswordField(repeat, { repeat = it; vm.reset() }, "Repeat new password")
        Note(if (locked) "Leave the new password empty to keep the current one and change only the permissions." else "Leave the password empty to change only the permissions.")
        if (repeat.isNotEmpty() && repeat != new) Note("The passwords don't match.", error = true)
        if (new.isNotEmpty() && new.length < 6) Note("Short passwords are easy to guess; 8+ characters is better.")
        ToggleChip("Allow printing", allowPrint) { allowPrint = it; vm.reset() }
        ToggleChip("Allow copying text", allowCopy) { allowCopy = it; vm.reset() }
        ExportButton("Save with new settings", state, enabled = new == repeat && (!locked || current.isNotEmpty())) {
            val c = current; val n = new; val pr = allowPrint; val cp = allowCopy
            vm.run { ctx, _ -> PdfInfoEngine.changePassword(ctx, file, c, n, pr, cp) }
        }
        Note("Encrypted with AES-256. A forgotten password can't be recovered. The original file keeps its old password.")
        ProcessingStatus(state, onCancel = vm::cancel)
    }
}
