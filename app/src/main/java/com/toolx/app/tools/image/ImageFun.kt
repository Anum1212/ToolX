package com.toolx.app.tools.image

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Rect
import android.graphics.Typeface
import android.net.Uri
import android.util.Size
import androidx.compose.foundation.Image
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.systemGestureExclusion
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Add
import androidx.compose.material.icons.rounded.AddPhotoAlternate
import androidx.compose.material3.Card
import androidx.compose.material3.Icon
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Slider
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.lifecycle.viewmodel.compose.viewModel
import coil.compose.AsyncImage
import com.toolx.app.core.ProcessingViewModel
import com.toolx.app.core.SavedMedia
import com.toolx.app.tools.Tool
import com.toolx.app.tools.pdf.ReorderControls
import com.toolx.app.tools.pdf.moved
import com.toolx.app.ui.common.ExportButton
import com.toolx.app.ui.common.Note
import com.toolx.app.ui.common.OptionChips
import com.toolx.app.ui.common.PickPrompt
import com.toolx.app.ui.common.PickType
import com.toolx.app.ui.common.ProcessingStatus
import com.toolx.app.ui.common.SectionLabel
import com.toolx.app.ui.common.TextInput
import com.toolx.app.ui.common.ToggleChip
import com.toolx.app.ui.common.ToolScaffold
import com.toolx.app.ui.common.UriListSaver
import com.toolx.app.ui.common.rememberMultiMediaPicker
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt
import kotlin.math.sqrt

private fun pixelsOf(b: Bitmap) = IntArray(b.width * b.height).also { b.getPixels(it, 0, b.width, 0, 0, b.width, b.height) }

// ---------- Pencil sketch ----------

private const val MAX_SKETCH_PIXELS = 12_000_000L

private fun sketchOf(src: Bitmap, thickness: Float, darkness: Float, color: Boolean): Bitmap {
    val w = src.width; val h = src.height
    val out = SketchOps.sketch(pixelsOf(src), w, h, SketchOps.radiusFor(thickness, max(w, h)), darkness, color)
    return Bitmap.createBitmap(out, w, h, Bitmap.Config.ARGB_8888)
}

@Composable
fun SketchScreen(tool: Tool, onBack: () -> Unit) {
    val vm: ProcessingViewModel = viewModel()
    val state by vm.state.collectAsState()
    var color by rememberSaveable { mutableStateOf(false) }
    var thickness by rememberSaveable { mutableFloatStateOf(0.35f) }
    var darkness by rememberSaveable { mutableFloatStateOf(0.35f) }
    PhotoFrame(tool, onBack, onNew = { vm.reset() }) { uri, working ->
        var shown by remember(working) { mutableStateOf<Bitmap?>(null) }
        LaunchedEffect(working, color, thickness, darkness) {
            if (shown != null) delay(120)
            shown = withContext(Dispatchers.Default) { sketchOf(working, thickness, darkness, color) }
        }
        shown?.let { Preview(it) } ?: LinearProgressIndicator(Modifier.fillMaxWidth())
        OptionChips(listOf(false, true), color, label = { if (it) "Coloured pencil" else "Pencil" }) { color = it; vm.reset() }
        SectionLabel("Line thickness: ${(thickness * 100).roundToInt()}%")
        Slider(thickness, { thickness = it; vm.reset() }, modifier = Modifier.fillMaxWidth().systemGestureExclusion())
        SectionLabel("Darkness: ${(darkness * 100).roundToInt()}%")
        Slider(darkness, { darkness = it; vm.reset() }, modifier = Modifier.fillMaxWidth().systemGestureExclusion())
        ExportButton("Save", state) {
            val t = thickness; val d = darkness; val c = color
            vm.run { ctx, _ ->
                withContext(Dispatchers.Default) {
                    val s = ImageEngine.readSize(ctx, uri)
                    val px = s?.let { it.width.toLong() * it.height } ?: 0
                    val target = if (s == null || px <= MAX_SKETCH_PIXELS) null
                    else sqrt(MAX_SKETCH_PIXELS.toDouble() / px).let { k -> Size((s.width * k).toInt(), (s.height * k).toInt()) }
                    val src = ImageEngine.decode(ctx, uri, target)
                    val out = sketchOf(src, t, d, c)
                    src.recycle()
                    ImageEngine.save(ctx, out, "sketch", OutputFormat.JPEG, 95)
                }
            }
        }
        ProcessingStatus(state, onCancel = vm::cancel)
    }
}

// ---------- Meme ----------

private enum class MemeColor(val label: String, val fill: Int, val edge: Int) {
    WHITE("White", Color.WHITE, Color.BLACK), YELLOW("Yellow", 0xFFFFEB3B.toInt(), Color.BLACK), BLACK("Black", Color.BLACK, Color.WHITE)
}

private data class MemeStyle(val top: String, val bottom: String, val size: Float, val color: MemeColor)

/** Draws the captions on a copy of [src]. Everything is relative to the image size. */
private fun memeOf(src: Bitmap, s: MemeStyle): Bitmap {
    val out = src.copy(Bitmap.Config.ARGB_8888, true)
    val canvas = Canvas(out)
    val w = out.width.toFloat()
    val h = out.height.toFloat()
    val margin = min(w, h) * 0.03f
    val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        typeface = Typeface.create(Typeface.create("sans-serif-condensed", Typeface.BOLD), 900, false)
        textAlign = Paint.Align.CENTER
        strokeJoin = Paint.Join.ROUND
    }
    fun widthAt1(t: String): Float { paint.textSize = 100f; return paint.measureText(t) / 100f }
    fun draw(text: String, top: Boolean) {
        val c = MemeOps.fit(text, w - 2 * margin, h * 0.45f, min(w, h) * s.size, ::widthAt1)
        if (c.lines.isEmpty()) return
        paint.textSize = c.size
        val line = c.size * MemeOps.LINE
        var y = (if (top) margin else h - margin - c.height) + c.size * 0.92f
        for (t in c.lines) {
            paint.style = Paint.Style.STROKE; paint.strokeWidth = c.size * 0.14f; paint.color = s.color.edge
            canvas.drawText(t, w / 2, y, paint)
            paint.style = Paint.Style.FILL; paint.color = s.color.fill
            canvas.drawText(t, w / 2, y, paint)
            y += line
        }
    }
    draw(s.top, top = true)
    draw(s.bottom, top = false)
    return out
}

@Composable
fun MemeScreen(tool: Tool, onBack: () -> Unit) {
    val vm: ProcessingViewModel = viewModel()
    val state by vm.state.collectAsState()
    var top by rememberSaveable { mutableStateOf("") }
    var bottom by rememberSaveable { mutableStateOf("") }
    var capitals by rememberSaveable { mutableStateOf(true) }
    var size by rememberSaveable { mutableFloatStateOf(0.13f) }
    var color by rememberSaveable { mutableStateOf(MemeColor.WHITE) }
    PhotoFrame(tool, onBack, onNew = { vm.reset() }) { uri, working ->
        fun cased(t: String) = if (capitals) t.uppercase() else t
        val style = MemeStyle(cased(top), cased(bottom), size, color)
        var shown by remember(working) { mutableStateOf<Bitmap?>(null) }
        LaunchedEffect(working, style) {
            if (shown != null) delay(80)
            shown = withContext(Dispatchers.Default) { memeOf(working, style) }
        }
        shown?.let { Preview(it) }
        TextInput(top, { top = it.take(200); vm.reset() }, "Top text", singleLine = false)
        TextInput(bottom, { bottom = it.take(200); vm.reset() }, "Bottom text", singleLine = false)
        ToggleChip("ALL CAPITALS", capitals) { capitals = it; vm.reset() }
        SectionLabel("Text size: ${(size * 100).roundToInt()}%")
        Slider(size, { size = it; vm.reset() }, valueRange = 0.05f..0.25f, modifier = Modifier.fillMaxWidth().systemGestureExclusion())
        SectionLabel("Text colour")
        OptionChips(MemeColor.entries, color, label = { it.label }) { color = it; vm.reset() }
        Note("Long text wraps, and shrinks if it would cover more than half the picture.")
        ExportButton("Save", state, enabled = top.isNotBlank() || bottom.isNotBlank()) {
            vm.run { ctx, _ -> saveFull(ctx, uri, "meme", OutputFormat.fromMime(ImageEngine.mimeOf(ctx, uri))) { memeOf(it, style) } }
        }
        ProcessingStatus(state, onCancel = vm::cancel)
    }
}

// ---------- Stitch screenshots ----------

private object StitchEngine {
    /** Output limits: memory for one bitmap, and JPEG's 65,535 px side. */
    private const val MAX_PIXELS = 32_000_000.0
    private const val MAX_SIDE = 60_000.0
    private const val MAX_WIDTH = 1440

    class Plan(val width: Int, val pieces: List<StitchOps.Piece>, val joins: List<StitchOps.Join?>) {
        val height = pieces.sumOf { it.bottom - it.top }
        /** Scale for a bitmap of at most [pixels] and [side]. */
        fun scale(pixels: Double = MAX_PIXELS, side: Double = MAX_SIDE) = minOf(1.0, sqrt(pixels / (width.toDouble() * height)), side / height)
    }

    private fun decodeAt(context: Context, uri: Uri, width: Int): Bitmap {
        // Same width for all, so a wider screenshot doesn't stick out.
        return ImageEngine.decode(context, uri, sizeAt(context, uri, width))
    }

    private fun sizeAt(context: Context, uri: Uri, width: Int): Size {
        var size: Size? = null
        android.graphics.ImageDecoder.decodeBitmap(android.graphics.ImageDecoder.createSource(context.contentResolver, uri)) { d, info, _ ->
            size = info.size
            d.setTargetSampleSize(32)
        }
        val s = size!!
        return Size(width, max(1, (s.height.toDouble() * width / s.width).roundToInt()))
    }

    suspend fun plan(context: Context, uris: List<Uri>, removeOverlap: Boolean, cache: MutableMap<Pair<Uri, Int>, StitchOps.Rows>): Plan = withContext(Dispatchers.Default) {
        val width = min(MAX_WIDTH, ImageEngine.readSize(context, uris[0])?.width ?: error("Couldn't read the first picture"))
        val heights = uris.map { sizeAt(context, it, width).height }
        val joins: List<StitchOps.Join?> = if (!removeOverlap) List(uris.size - 1) { null } else {
            val rows = uris.map { u ->
                ensureActive()
                cache[u to width] ?: decodeAt(context, u, width).let { b -> StitchOps.rows(pixelsOf(b), b.width, b.height).also { b.recycle() } }.also { cache[u to width] = it }
            }
            rows.zipWithNext { a, b -> ensureActive(); StitchOps.join(a, b) }
        }
        Plan(width, StitchOps.plan(heights, joins), joins)
    }

    suspend fun render(context: Context, uris: List<Uri>, plan: Plan, scale: Double, onProgress: (Float) -> Unit = {}): Bitmap = withContext(Dispatchers.Default) {
        val w = max(1, (plan.width * scale).roundToInt())
        val out = Bitmap.createBitmap(w, max(1, (plan.height * scale).roundToInt()), Bitmap.Config.ARGB_8888)
        val canvas = Canvas(out)
        canvas.drawColor(Color.WHITE)
        val paint = Paint(Paint.FILTER_BITMAP_FLAG)
        var done = 0
        for (p in plan.pieces) {
            ensureActive()
            val b = decodeAt(context, uris[p.index], plan.width)
            val next = done + p.bottom - p.top
            // Edges are rounded from the running total, so no gaps open up when scaled.
            canvas.drawBitmap(b, Rect(0, p.top, b.width, min(p.bottom, b.height)), Rect(0, (done * scale).roundToInt(), w, (next * scale).roundToInt()), paint)
            b.recycle()
            done = next
            onProgress((p.index + 1f) / plan.pieces.size)
        }
        out
    }

    suspend fun export(context: Context, uris: List<Uri>, plan: Plan, format: OutputFormat, onProgress: (Float) -> Unit): SavedMedia {
        val bmp = render(context, uris, plan, plan.scale(), onProgress)
        return withContext(Dispatchers.IO) { ImageEngine.save(context, bmp, "stitched", format, 92) }
    }
}

@Composable
fun StitchScreen(tool: Tool, onBack: () -> Unit) {
    val vm: ProcessingViewModel = viewModel()
    val state by vm.state.collectAsState()
    val context = LocalContext.current
    var uris by rememberSaveable(stateSaver = UriListSaver) { mutableStateOf<List<Uri>>(emptyList()) }
    var overlap by rememberSaveable { mutableStateOf(true) }
    var format by rememberSaveable { mutableStateOf(OutputFormat.PNG) }
    val cache = remember { mutableMapOf<Pair<Uri, Int>, StitchOps.Rows>() }
    val add = rememberMultiMediaPicker(PickType.IMAGE) { picked -> uris = uris + picked.filter { it !in uris }; vm.reset() }

    ToolScaffold(tool.title, onBack) {
        if (uris.isEmpty()) {
            PickPrompt("Choose screenshots", Icons.Rounded.AddPhotoAlternate, onClick = add)
            Note("Joins them top to bottom into one long picture. Choose them in order, or reorder them next.")
            return@ToolScaffold
        }
        var plan by remember { mutableStateOf<StitchEngine.Plan?>(null) }
        var preview by remember { mutableStateOf<Bitmap?>(null) }
        var error by remember { mutableStateOf<String?>(null) }
        LaunchedEffect(uris, overlap) {
            plan = null; error = null
            if (uris.size < 2) { preview = null; return@LaunchedEffect }
            try {
                val p = StitchEngine.plan(context, uris, overlap, cache)
                preview = StitchEngine.render(context, uris, p, min(p.scale(pixels = 4_000_000.0, side = 8000.0), 540.0 / p.width))
                plan = p
            } catch (e: CancellationException) { throw e }
            catch (e: Throwable) { error = e.message ?: "Couldn't join these pictures" }
        }
        val p = plan
        if (uris.size >= 2 && p == null && error == null) LinearProgressIndicator(Modifier.fillMaxWidth())
        preview?.let { b ->
            val img = remember(b) { b.asImageBitmap() }
            Box(Modifier.fillMaxWidth().heightIn(max = 420.dp).clip(RoundedCornerShape(12.dp)).verticalScroll(rememberScrollState()), contentAlignment = Alignment.TopCenter) {
                Image(img, "Joined preview", Modifier.fillMaxWidth(0.7f), contentScale = ContentScale.FillWidth)
            }
        }
        error?.let { Note(it, error = true) }
        ToggleChip("Remove repeated parts", overlap) { overlap = it; vm.reset() }
        Note("For shots of one scrolled page: finds where they overlap and drops the repeated part, including title and navigation bars in between.")
        SectionLabel("Order")
        uris.forEachIndexed { i, uri -> key(uri) {
            Card(Modifier.fillMaxWidth()) {
                Row(Modifier.padding(8.dp), verticalAlignment = Alignment.CenterVertically) {
                    AsyncImage(uri, null, contentScale = ContentScale.Crop, modifier = Modifier.size(48.dp).clip(RoundedCornerShape(6.dp)))
                    val join = p?.joins?.getOrNull(i - 1)
                    Text(
                        "${i + 1}" + when {
                            i == 0 || p == null || !overlap -> ""
                            join != null -> " · overlap found"
                            else -> " · no overlap, added below"
                        },
                        Modifier.weight(1f).padding(horizontal = 12.dp), style = MaterialTheme.typography.bodyMedium,
                    )
                    ReorderControls(i, uris.lastIndex, { d -> uris = uris.moved(i, d); vm.reset() }, { uris = uris - uri; vm.reset() })
                }
            }
        } }
        OutlinedButton(onClick = add, modifier = Modifier.fillMaxWidth()) { Icon(Icons.Rounded.Add, null); Text("Add more", Modifier.padding(start = 8.dp)) }
        SectionLabel("Save as")
        OptionChips(listOf(OutputFormat.PNG, OutputFormat.JPEG), format, label = { if (it == OutputFormat.PNG) "PNG · sharpest text" else "JPG · smaller" }) { format = it; vm.reset() }
        if (p != null) {
            val k = p.scale()
            Text(
                "Result: ${(p.width * k).roundToInt()} × ${(p.height * k).roundToInt()} px" + if (k < 1) " (scaled to ${(k * 100).roundToInt()}% to fit in memory)" else "",
                style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.primary,
            )
        }
        if (uris.size < 2) Note("Add at least two screenshots.")
        ExportButton("Save", state, enabled = p != null) {
            val list = uris; val f = format; val plan0 = p!!
            vm.run { ctx, progress -> StitchEngine.export(ctx, list, plan0, f, progress) }
        }
        ProcessingStatus(state, onCancel = vm::cancel)
    }
}
