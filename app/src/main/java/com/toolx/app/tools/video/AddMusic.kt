package com.toolx.app.tools.video

import android.content.Context
import android.net.Uri
import androidx.annotation.OptIn
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.systemGestureExclusion
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Add
import androidx.compose.material.icons.rounded.ContentCopy
import androidx.compose.material.icons.rounded.Delete
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedCard
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.Slider
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.saveable.listSaver
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.ui.draw.clip
import androidx.media3.common.C
import androidx.media3.common.MediaItem
import androidx.media3.common.MimeTypes
import androidx.media3.common.Player
import androidx.media3.common.audio.AudioProcessor
import androidx.media3.common.audio.SonicAudioProcessor
import androidx.media3.common.util.UnstableApi
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.transformer.Composition
import androidx.media3.transformer.EditedMediaItem
import androidx.media3.transformer.EditedMediaItemSequence
import androidx.media3.transformer.Effects
import androidx.media3.ui.PlayerView
import com.toolx.app.core.MediaExport
import com.toolx.app.core.MediaKind
import com.toolx.app.core.MediaSaver
import com.toolx.app.core.SavedMedia
import com.toolx.app.core.formatDuration
import com.toolx.app.tools.Tool
import com.toolx.app.tools.audio.AudioCodec
import com.toolx.app.tools.audio.AudioDsp
import com.toolx.app.tools.audio.Pcm
import com.toolx.app.ui.common.ClipRangePicker
import com.toolx.app.ui.common.ChipRow
import com.toolx.app.ui.common.Note
import com.toolx.app.ui.common.PickType
import com.toolx.app.ui.common.PlaybackTuning
import com.toolx.app.ui.common.SectionLabel
import com.toolx.app.ui.common.ToggleChip
import com.toolx.app.ui.common.readDurationMs
import com.toolx.app.ui.common.rememberDisplayName
import com.toolx.app.ui.common.rememberMediaPicker
import com.toolx.app.ui.common.rememberPreviewPlayer
import com.toolx.app.ui.common.speedLabel
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Deferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.job
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import java.io.RandomAccessFile
import java.nio.ByteBuffer
import java.nio.ByteOrder
import kotlin.coroutines.coroutineContext
import kotlin.math.abs
import kotlin.math.min
import kotlin.math.roundToInt
import kotlin.math.roundToLong

// ---------- engine ----------

/**
 * Add music's audio side. Each track's part is decoded once, made stereo at [RATE] and
 * speed-changed (Sonic keeps the pitch; otherwise plain resampling, like a tape), then kept
 * as raw PCM in the cache. Mixing those files is cheap, so volume, placement and fades
 * re-mix in a moment; the mix is a WAV that plays in the preview and goes into the export.
 */
@OptIn(UnstableApi::class)
internal class MusicMixEngine(private val context: Context) {

    class Prepared(val file: File, val frames: Int)

    // Decoding runs in its own scope, so a preview that restarts doesn't throw away a half-decoded song.
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    private val prepared = HashMap<String, Deferred<Prepared>>()

    suspend fun prepare(c: MusicClip): Prepared {
        val job = synchronized(prepared) {
            prepared[c.sourceKey]?.takeUnless { it.isCancelled }
                ?: scope.async { decodeTrack(c) }.also { prepared[c.sourceKey] = it }
        }
        return try {
            job.await()
        } catch (e: Throwable) {
            // A failed decode shouldn't stick: the next try starts again.
            if (job.isCompleted && !job.isCancelled) synchronized(prepared) { if (prepared[c.sourceKey] === job) prepared.remove(c.sourceKey) }
            throw e
        }
    }

    /** Drops decoded tracks no clip uses any more. */
    fun retain(clips: List<MusicClip>) {
        val keep = clips.map { it.sourceKey }.toSet()
        synchronized(prepared) {
            prepared.keys.filter { it !in keep }.forEach { k -> prepared.remove(k)?.let(::discard) }
        }
    }

    fun release() {
        scope.cancel()
        synchronized(prepared) { prepared.values.forEach(::discard); prepared.clear() }
    }

    private fun discard(d: Deferred<Prepared>) {
        d.cancel()
        d.invokeOnCompletion { if (d.isCompleted && !d.isCancelled) runCatching { d.getCompleted().file.delete() } }
    }

    private suspend fun decodeTrack(c: MusicClip): Prepared {
        val pcm = AudioCodec.decode(context, Uri.parse(c.uri), maxMs = c.toMs - c.fromMs, startMs = c.fromMs)
        coroutineContext.ensureActive()
        val stereo = AudioDsp.toStereo(pcm)
        val samples = when {
            c.speed == 1f -> AudioDsp.resample(stereo, RATE).samples
            !c.keepPitch -> AudioDsp.resample(Pcm((stereo.sampleRate * c.speed).roundToInt(), 2, stereo.samples), RATE).samples
            else -> stretch(stereo, c.speed)
        }
        coroutineContext.ensureActive()
        val file = File(context.cacheDir, "music_${System.nanoTime()}.pcm")
        withContext(Dispatchers.IO) {
            val bb = ByteBuffer.allocate(samples.size * 2).order(ByteOrder.LITTLE_ENDIAN)
            bb.asShortBuffer().put(samples)
            file.writeBytes(bb.array())
        }
        return Prepared(file, samples.size / 2)
    }

    /** Tempo change that keeps the pitch (Media3's Sonic), resampled to [RATE] on the way. */
    private suspend fun stretch(p: Pcm, speed: Float): ShortArray {
        val sonic = SonicAudioProcessor().apply {
            setSpeed(speed); setPitch(1f); setOutputSampleRateHz(RATE)
            configure(AudioProcessor.AudioFormat(p.sampleRate, 2, C.ENCODING_PCM_16BIT))
            flush()
        }
        var out = ShortArray((p.samples.size / speed * RATE / p.sampleRate).toInt() + 8192)
        var size = 0
        fun drain() {
            val o = sonic.output.order(ByteOrder.nativeOrder()).asShortBuffer()
            val n = o.remaining()
            if (size + n > out.size) out = out.copyOf(maxOf(out.size * 3 / 2, size + n))
            o.get(out, size, n); size += n
        }
        val chunk = 8192
        val input = ByteBuffer.allocateDirect(chunk * 2).order(ByteOrder.nativeOrder())
        var pos = 0
        while (pos < p.samples.size) {
            coroutineContext.ensureActive()
            val n = min(chunk, p.samples.size - pos)
            input.clear(); input.asShortBuffer().put(p.samples, pos, n); input.limit(n * 2)
            while (input.hasRemaining()) { sonic.queueInput(input); drain() }
            pos += n
        }
        sonic.queueEndOfStream()
        while (!sonic.isEnded) drain()
        sonic.reset()
        return out.copyOf(size - size % 2)
    }

    /** Mixes [clips] over a video of [videoMs] into a stereo WAV at [out]. */
    suspend fun renderMix(clips: List<MusicClip>, videoMs: Long, out: File, onProgress: (Float) -> Unit = {}) {
        val ready = clips.mapIndexed { i, c -> prepare(c).also { onProgress(0.8f * (i + 1) / clips.size) } }
        withContext(Dispatchers.IO) {
            val job = coroutineContext.job
            val files = ready.map { RandomAccessFile(it.file, "r") }
            try {
                val tracks = clips.mapIndexed { i, c ->
                    val heard = frames(c.heardMs)
                    val fade = min(frames(MusicTimeline.FADE_MS), heard / 2).toInt()
                    MusicMixer.Track(
                        fileSource(files[i]), ready[i].frames, frames(c.startMs), frames(c.endMs), c.volume, c.loop,
                        fadeIn = if (c.fadeIn) fade else 0, fadeOut = if (c.fadeOut) fade else 0,
                    )
                }
                val total = frames(videoMs)
                val bytes = ByteBuffer.allocate(RATE * 4).order(ByteOrder.LITTLE_ENDIAN)
                var done = 0L
                out.outputStream().buffered(1 shl 16).use { os ->
                    os.write(AudioDsp.wavHeader(RATE, 2, (total * 4).toInt()))
                    MusicMixer.mix(total, tracks, RATE, check = { job.ensureActive() }) { block, n ->
                        bytes.clear(); bytes.asShortBuffer().put(block, 0, n * 2)
                        os.write(bytes.array(), 0, n * 4)
                        done += n
                        onProgress(0.8f + 0.2f * done / total)
                    }
                }
            } finally {
                files.forEach { it.close() }
            }
        }
    }

    private fun fileSource(raf: RandomAccessFile): MusicMixer.Source {
        val buf = ByteArray(RATE * 4)
        return MusicMixer.Source { frame, count, dst, dstFrame ->
            raf.seek(frame * 4L)
            raf.readFully(buf, 0, count * 4)
            ByteBuffer.wrap(buf, 0, count * 4).order(ByteOrder.LITTLE_ENDIAN).asShortBuffer().get(dst, dstFrame * 2, count * 2)
        }
    }

    /** Puts the mix under the video; [originalGain] 0 removes the video's own sound. */
    suspend fun export(video: Uri, clips: List<MusicClip>, videoMs: Long, originalGain: Float, onProgress: (Float) -> Unit): SavedMedia {
        val wav = AudioCodec.tempFile(context, "wav")
        try {
            renderMix(clips, videoMs, wav) { onProgress(it * 0.4f) }
            val videoItem = EditedMediaItem.Builder(MediaItem.fromUri(video))
                .setRemoveAudio(originalGain <= 0f)
                .setEffects(Effects(if (originalGain > 0f && originalGain != 1f) listOf(MediaExport.gainProcessor(originalGain)) else listOf(), listOf()))
                .build()
            val mixItem = EditedMediaItem.Builder(MediaItem.fromUri(Uri.fromFile(wav))).build()
            val composition = Composition.Builder(
                EditedMediaItemSequence.Builder(listOf(videoItem)).build(),
                EditedMediaItemSequence.Builder(listOf(mixItem)).build(),
            ).build()
            val file = MediaExport.run(context, composition, "mp4") { onProgress(0.4f + it * 0.6f) }
            return MediaExport.saveAndCleanup(context, file, MediaSaver.fileName("music", "mp4"), MimeTypes.VIDEO_MP4, MediaKind.VIDEO)
        } finally {
            wav.delete()
        }
    }

    companion object {
        const val RATE = 44_100
        fun frames(ms: Long): Long = ms * RATE / 1000
    }
}

// ---------- screen ----------

private val ClipListSaver = listSaver<List<MusicClip>, String>(
    save = { list -> list.map(MusicTimeline::encode) },
    restore = { list -> list.mapNotNull(MusicTimeline::decode) },
)

/** Bar colours for the tracks, in order. */
private val TrackColors = listOf(
    Color(0xFFE57373), Color(0xFF64B5F6), Color(0xFF81C784), Color(0xFFFFB74D),
    Color(0xFFBA68C8), Color(0xFF4DD0E1), Color(0xFFF06292), Color(0xFFAED581),
)

private fun trackColor(index: Int) = TrackColors[index % TrackColors.size]

@Composable
fun VideoAddMusicScreen(tool: Tool, onBack: () -> Unit) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val engine = remember { MusicMixEngine(context.applicationContext) }
    DisposableEffect(engine) { onDispose { engine.release() } }

    var clips by rememberSaveable(stateSaver = ClipListSaver) { mutableStateOf(emptyList<MusicClip>()) }
    var selected by rememberSaveable { mutableIntStateOf(-1) }
    var originalVol by rememberSaveable { mutableFloatStateOf(1f) }
    var videoMs by remember { mutableLongStateOf(0L) }
    var position by remember { mutableLongStateOf(0L) }
    var seek by remember { mutableStateOf<Pair<Long, Int>?>(null) }
    var addError by remember { mutableStateOf<String?>(null) }

    var mixFile by remember { mutableStateOf<File?>(null) }
    var mixing by remember { mutableStateOf(false) }
    var mixError by remember { mutableStateOf<String?>(null) }
    DisposableEffect(Unit) { onDispose { mixFile?.delete() } }

    fun seekTo(ms: Long) { seek = ms to ((seek?.second ?: 0) + 1) }
    fun update(c: MusicClip) { clips = clips.map { if (it.id == c.id) c else it } }

    val pickAudio = rememberMediaPicker(PickType.AUDIO) { u ->
        addError = null
        scope.launch {
            val ms = withContext(Dispatchers.IO) { readDurationMs(context, u) }
            if (ms == null || ms <= 0) { addError = "Couldn't read that audio file."; return@launch }
            val id = (clips.maxOfOrNull { it.id } ?: 0) + 1
            val c = MusicTimeline.newClip(id, u.toString(), ms, position, videoMs.coerceAtLeast(MusicTimeline.MIN_MS))
            clips = clips + c.copy(toMs = min(ms, AudioCodec.MAX_MS)).let { MusicTimeline.fitToAudio(it, videoMs.coerceAtLeast(MusicTimeline.MIN_MS)) }
            selected = id
        }
    }

    VideoToolFrame(
        tool, onBack, exportLabel = "Add music",
        onNewVideo = { mixFile?.delete(); mixFile = null; position = 0 },
        canExport = { m -> (m?.durationMs ?: 0) > 0 && clips.isNotEmpty() && clips.all { it.toMs - it.fromMs >= MusicTimeline.MIN_MS } },
        preview = { uri, meta, busy ->
            val d = meta?.durationMs ?: 0L
            LaunchedEffect(d) {
                videoMs = d
                if (d > 0) clips = clips.map { MusicTimeline.clampTo(it, d) }
            }
            // Re-mix shortly after every change, so the preview plays what will be saved.
            LaunchedEffect(clips, d, busy) {
                engine.retain(clips)
                if (busy || d <= 0) return@LaunchedEffect
                if (clips.isEmpty()) { mixFile?.delete(); mixFile = null; return@LaunchedEffect }
                delay(350)
                mixing = true; mixError = null
                val f = AudioCodec.tempFile(context, "wav")
                try {
                    engine.renderMix(clips, d, f)
                    val old = mixFile
                    mixFile = f
                    old?.delete()
                } catch (e: CancellationException) {
                    f.delete(); throw e
                } catch (e: Throwable) {
                    f.delete(); mixError = e.message ?: "Couldn't read one of the audio files"
                } finally {
                    mixing = false
                }
            }
            MixPreview(uri, mixFile, originalVol, seek, onPosition = { position = it })
            if (mixing) LinearProgressIndicator(Modifier.fillMaxWidth())
        },
        options = { _, meta ->
            val d = meta?.durationMs ?: 0L
            if (d <= 0) return@VideoToolFrame
            SectionLabel("Timeline")
            MusicTimelineView(
                videoMs = d, clips = clips, selectedId = selected, positionMs = position,
                onSelect = { selected = it }, onSeek = ::seekTo,
                onMove = { id, start -> clips.firstOrNull { it.id == id }?.let { update(MusicTimeline.moveTo(it, start, d)) } },
            )
            Note(
                if (clips.isEmpty()) "Add songs or sounds. Each one goes where the playhead is; you choose which part plays where."
                else "Drag a bar to move that track, or drag elsewhere to scrub. Tracks can overlap.",
            )
            mixError?.let { Note(it, error = true) }

            clips.forEachIndexed { i, c ->
                ClipCard(
                    index = i, clip = c, videoMs = d, positionMs = position, expanded = c.id == selected,
                    onSelect = { selected = if (selected == c.id) -1 else c.id },
                    onChange = ::update,
                    onSeek = ::seekTo,
                    onRemove = { clips = clips - c; if (selected == c.id) selected = -1 },
                    onDuplicate = {
                        if (clips.size < MusicTimeline.MAX_CLIPS) {
                            val id = (clips.maxOfOrNull { it.id } ?: 0) + 1
                            clips = clips + MusicTimeline.moveTo(c.copy(id = id), c.endMs, d)
                            selected = id
                        }
                    },
                )
            }
            if (clips.size < MusicTimeline.MAX_CLIPS) {
                OutlinedButton(onClick = pickAudio, modifier = Modifier.fillMaxWidth()) {
                    Icon(Icons.Rounded.Add, contentDescription = null)
                    Text(if (clips.isEmpty()) "Add a song or sound" else "Add another track", Modifier.padding(start = 8.dp))
                }
            } else {
                Note("Up to ${MusicTimeline.MAX_CLIPS} tracks.")
            }
            addError?.let { Note(it, error = true) }

            SectionLabel("Video's own sound: " + if (originalVol <= 0.01f) "off" else "${(originalVol * 100).roundToInt()}%")
            Slider(originalVol, { originalVol = it }, valueRange = 0f..1.5f, modifier = Modifier.fillMaxWidth().systemGestureExclusion())
        },
        task = { _, uri, meta, progress ->
            val d = meta?.durationMs ?: error("Couldn't read this video")
            listOf(engine.export(uri, clips, d, if (originalVol <= 0.01f) 0f else originalVol, progress))
        },
    )
}

/**
 * The video with the mix playing alongside: a second player follows the video's
 * play, pause and seeks, and is pulled back whenever it drifts.
 */
@OptIn(UnstableApi::class)
@Composable
private fun MixPreview(uri: Uri, mix: File?, originalVol: Float, seek: Pair<Long, Int>?, onPosition: (Long) -> Unit) {
    val context = LocalContext.current
    val video = rememberPreviewPlayer(uri)
    PlaybackTuning(video, volume = originalVol)
    val audio = remember { ExoPlayer.Builder(context).build() }
    DisposableEffect(audio) { onDispose { audio.release() } }
    val report by rememberUpdatedState(onPosition)

    LaunchedEffect(mix) {
        if (mix == null) { audio.clearMediaItems(); return@LaunchedEffect }
        audio.setMediaItem(MediaItem.fromUri(Uri.fromFile(mix)))
        audio.prepare()
        audio.seekTo(video.currentPosition)
        audio.playWhenReady = video.isPlaying
    }
    LaunchedEffect(seek) { seek?.let { video.seekTo(it.first) } }
    DisposableEffect(video, audio) {
        val listener = object : Player.Listener {
            override fun onIsPlayingChanged(isPlaying: Boolean) {
                if (isPlaying) audio.seekTo(video.currentPosition)
                audio.playWhenReady = isPlaying
            }
            override fun onPositionDiscontinuity(old: Player.PositionInfo, new: Player.PositionInfo, reason: Int) {
                audio.seekTo(new.positionMs)
            }
        }
        video.addListener(listener)
        onDispose { video.removeListener(listener) }
    }
    LaunchedEffect(video, audio) {
        while (true) {
            val p = video.currentPosition
            report(p)
            if (video.isPlaying && audio.isPlaying && abs(audio.currentPosition - p) > 120) audio.seekTo(p)
            delay(100)
        }
    }
    AndroidView(
        factory = { PlayerView(it).apply { player = video } },
        update = { it.player = video },
        modifier = Modifier.fillMaxWidth().aspectRatio(16f / 9f).clip(RoundedCornerShape(16.dp)),
    )
}

/** One row per track on a bar as long as the video, with the playhead across all of them. */
@Composable
private fun MusicTimelineView(
    videoMs: Long,
    clips: List<MusicClip>,
    selectedId: Int,
    positionMs: Long,
    onSelect: (Int) -> Unit,
    onSeek: (Long) -> Unit,
    onMove: (id: Int, startMs: Long) -> Unit,
) {
    val rowDp = 26.dp
    val gapDp = 6.dp
    val rows = clips.size.coerceAtLeast(1)
    val density = LocalDensity.current
    val rowPx = with(density) { rowDp.toPx() }
    val gapPx = with(density) { gapDp.toPx() }
    val current by rememberUpdatedState(clips)
    val trackBg = MaterialTheme.colorScheme.surfaceVariant
    val playhead = MaterialTheme.colorScheme.onSurface
    val outline = MaterialTheme.colorScheme.onSurface

    fun clipAt(x: Float, y: Float, width: Float): MusicClip? {
        val row = (y / (rowPx + gapPx)).toInt()
        val c = current.getOrNull(row) ?: return null
        val ms = x / width * videoMs
        return c.takeIf { ms >= it.startMs && ms <= it.endMs }
    }

    Column {
        Canvas(
            Modifier
                .fillMaxWidth()
                .height(rowDp * rows + gapDp * (rows - 1))
                .systemGestureExclusion()
                .pointerInput(videoMs) {
                    detectTapGestures { o ->
                        val c = clipAt(o.x, o.y, size.width.toFloat())
                        if (c != null) onSelect(c.id)
                        onSeek((o.x / size.width * videoMs).toLong().coerceIn(0, videoMs))
                    }
                }
                .pointerInput(videoMs) {
                    var dragging: MusicClip? = null
                    var startMs = 0L
                    var dx = 0f
                    detectHorizontalDragGestures(
                        onDragStart = { o ->
                            dragging = clipAt(o.x, o.y, size.width.toFloat())
                            startMs = dragging?.startMs ?: 0L
                            dx = 0f
                            dragging?.let { onSelect(it.id) } ?: onSeek((o.x / size.width * videoMs).toLong().coerceIn(0, videoMs))
                        },
                        onDragEnd = { dragging?.let { onSeek(current.firstOrNull { c -> c.id == it.id }?.startMs ?: 0L) }; dragging = null },
                    ) { change, amount ->
                        change.consume()
                        dx += amount
                        val d = dragging
                        if (d != null) onMove(d.id, startMs + (dx / size.width * videoMs).toLong())
                        else onSeek((change.position.x / size.width * videoMs).toLong().coerceIn(0, videoMs))
                    }
                },
        ) {
            val w = size.width
            fun x(ms: Long) = ms.toFloat() / videoMs * w
            for (r in 0 until rows) {
                drawRoundRect(trackBg, Offset(0f, r * (rowPx + gapPx)), Size(w, rowPx), CornerRadius(6.dp.toPx()))
            }
            clips.forEachIndexed { i, c ->
                val top = i * (rowPx + gapPx)
                val color = trackColor(i)
                val left = x(c.startMs)
                // The full stretch faintly; the part that is actually heard solid.
                drawRoundRect(color.copy(alpha = 0.35f), Offset(left, top), Size(x(c.endMs) - left, rowPx), CornerRadius(6.dp.toPx()))
                drawRoundRect(color, Offset(left, top), Size(x(c.startMs + c.heardMs) - left, rowPx), CornerRadius(6.dp.toPx()))
                if (c.loop && c.passMs > 0) {
                    var t = c.startMs + c.passMs
                    while (t < c.endMs) {
                        drawLine(Color.Black.copy(alpha = 0.45f), Offset(x(t), top + 3), Offset(x(t), top + rowPx - 3), 2f)
                        t += c.passMs
                    }
                }
                if (c.id == selectedId) {
                    drawRoundRect(outline, Offset(left, top), Size(x(c.endMs) - left, rowPx), CornerRadius(6.dp.toPx()), style = Stroke(2.dp.toPx()))
                }
            }
            val px = x(positionMs.coerceIn(0, videoMs))
            drawLine(playhead, Offset(px, 0f), Offset(px, size.height), 2.dp.toPx())
        }
        Row(Modifier.fillMaxWidth()) {
            Text(formatDuration(positionMs), Modifier.weight(1f), style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.primary)
            Text(formatDuration(videoMs), style = MaterialTheme.typography.labelSmall)
        }
    }
}

@Composable
private fun ClipCard(
    index: Int,
    clip: MusicClip,
    videoMs: Long,
    positionMs: Long,
    expanded: Boolean,
    onSelect: () -> Unit,
    onChange: (MusicClip) -> Unit,
    onSeek: (Long) -> Unit,
    onRemove: () -> Unit,
    onDuplicate: () -> Unit,
) {
    val name = rememberDisplayName(Uri.parse(clip.uri)) ?: "Track ${index + 1}"
    val c = clip
    OutlinedCard(
        Modifier.fillMaxWidth(),
        border = if (expanded) CardDefaults.outlinedCardBorder().copy(width = 2.dp) else CardDefaults.outlinedCardBorder(),
    ) {
        Row(
            Modifier.fillMaxWidth().clickable(onClick = onSelect).padding(12.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            Box(Modifier.size(14.dp).clip(CircleShape).background(trackColor(index)))
            Column(Modifier.weight(1f)) {
                Text(name, style = MaterialTheme.typography.bodyMedium, maxLines = 1, overflow = TextOverflow.Ellipsis)
                Text(
                    "${formatDuration(c.startMs)}–${formatDuration(c.endMs)} on the video · " +
                        "${(c.volume * 100).roundToInt()}%" + (if (c.speed != 1f) " · ${speedLabel(c.speed)}" else "") + (if (c.loop) " · repeats" else ""),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }
        if (!expanded) return@OutlinedCard
        Column(Modifier.padding(start = 12.dp, end = 12.dp, bottom = 12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            ClipRangePicker(
                "Part of the audio",
                (c.fromMs.toFloat() / c.audioMs)..(c.toMs.toFloat() / c.audioMs),
                c.audioMs,
                onChange = { r, _ ->
                    val from = (r.start * c.audioMs).roundToLong()
                    val to = min((r.endInclusive * c.audioMs).roundToLong(), from + AudioCodec.MAX_MS)
                    if (to - from >= MusicTimeline.MIN_MS) onChange(MusicTimeline.setPart(c, from, to, videoMs))
                },
                summary = "${formatDuration(c.toMs - c.fromMs)} of ${formatDuration(c.audioMs)}",
            )
            ClipRangePicker(
                "Plays on the video",
                (c.startMs.toFloat() / videoMs)..(c.endMs.toFloat() / videoMs),
                videoMs,
                onChange = { r, seekMs ->
                    val s = (r.start * videoMs).roundToLong()
                    val e = (r.endInclusive * videoMs).roundToLong()
                    if (e - s >= MusicTimeline.MIN_MS) { onChange(c.copy(startMs = s, endMs = e)); onSeek(seekMs) }
                },
                summary = "${formatDuration(c.endMs - c.startMs)} long",
            )
            val stretch = c.endMs - c.startMs
            Note(
                when {
                    abs(stretch - c.passMs) < 50 -> "The part fills this stretch exactly."
                    stretch < c.passMs -> "The part lasts ${formatDuration(c.passMs)}, so it's cut off after ${formatDuration(stretch)}."
                    c.loop -> "The part lasts ${formatDuration(c.passMs)} and repeats to fill ${formatDuration(stretch)}."
                    else -> "The part lasts ${formatDuration(c.passMs)}; the last ${formatDuration(stretch - c.passMs)} of the stretch is silent."
                },
            )
            ChipRow {
                ToggleChip("Repeat to fill", c.loop) { onChange(c.copy(loop = it)) }
                ToggleChip("Fade in", c.fadeIn) { onChange(c.copy(fadeIn = it)) }
                ToggleChip("Fade out", c.fadeOut) { onChange(c.copy(fadeOut = it)) }
            }
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedButton(onClick = { onChange(MusicTimeline.moveTo(c, positionMs, videoMs)) }) { Text("Start at playhead") }
                OutlinedButton(onClick = { onChange(MusicTimeline.fitToAudio(c.copy(loop = false), videoMs)) }) { Text("Fit to part") }
            }

            SectionLabel("Volume: ${(c.volume * 100).roundToInt()}%")
            Slider(c.volume, { onChange(c.copy(volume = (it * 20).roundToInt() / 20f)) }, valueRange = 0f..2f, modifier = Modifier.fillMaxWidth().systemGestureExclusion())
            SectionLabel("Speed: ${speedLabel(c.speed)}")
            Slider(
                c.speed, { onChange(MusicTimeline.setSpeed(c, (it * 20).roundToInt() / 20f, videoMs)) },
                valueRange = MusicTimeline.SPEED_RANGE,
                modifier = Modifier.fillMaxWidth().systemGestureExclusion(),
            )
            if (c.speed != 1f) ToggleChip("Keep pitch", c.keepPitch) { onChange(c.copy(keepPitch = it)) }

            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.End) {
                TextButton(onClick = onDuplicate) {
                    Icon(Icons.Rounded.ContentCopy, contentDescription = null)
                    Text("Duplicate", Modifier.padding(start = 6.dp))
                }
                TextButton(onClick = onRemove) {
                    Icon(Icons.Rounded.Delete, contentDescription = null)
                    Text("Remove", Modifier.padding(start = 6.dp))
                }
            }
        }
    }
}
