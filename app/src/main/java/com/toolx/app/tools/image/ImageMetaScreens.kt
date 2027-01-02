package com.toolx.app.tools.image

import android.Manifest
import android.app.Activity
import android.content.ActivityNotFoundException
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.provider.DocumentsContract
import android.provider.MediaStore
import android.provider.Settings
import android.widget.Toast
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.AddPhotoAlternate
import androidx.compose.material.icons.rounded.Image
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.core.app.ActivityCompat
import androidx.core.content.ContextCompat
import androidx.exifinterface.media.ExifInterface
import androidx.lifecycle.viewmodel.compose.viewModel
import com.toolx.app.core.MediaKind
import com.toolx.app.core.MediaSaver
import com.toolx.app.core.ProcessingViewModel
import com.toolx.app.core.SavedMedia
import com.toolx.app.core.formatBytes
import com.toolx.app.tools.Tool
import com.toolx.app.ui.common.ExportButton
import com.toolx.app.ui.common.ImagePreview
import com.toolx.app.ui.common.Note
import com.toolx.app.ui.common.PickPrompt
import com.toolx.app.ui.common.PickType
import com.toolx.app.ui.common.ProcessingStatus
import com.toolx.app.ui.common.ResultCard
import com.toolx.app.ui.common.SelectedInfo
import com.toolx.app.ui.common.ToolScaffold
import com.toolx.app.ui.common.UriListSaver
import com.toolx.app.ui.common.fmt
import com.toolx.app.ui.common.rememberMediaPicker
import com.toolx.app.ui.common.rememberMultiMediaPicker
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import java.util.Locale

/** What a photo file says about itself, ready to show. */
internal class PhotoFacts(
    val sections: List<Pair<String, List<Pair<String, String>>>>,
    val location: Pair<Double, Double>?,
    /** Android blanks the GPS values of photos it hands to apps, but the (now empty) fields stay. */
    val locationHidden: Boolean,
    /** What Remove metadata would take out, or null for formats it can't clean. */
    val hidden: List<ImageMeta.Part>?,
)

internal object ImageMetaEngine {

    private fun bytes(context: Context, uri: Uri): ByteArray =
        (context.contentResolver.openInputStream(uri) ?: error("Couldn't open the photo")).use { it.readBytes() }

    fun canSeeLocation(context: Context) =
        ContextCompat.checkSelfPermission(context, Manifest.permission.ACCESS_MEDIA_LOCATION) == PackageManager.PERMISSION_GRANTED

    /**
     * The file with its GPS values intact. Needs ACCESS_MEDIA_LOCATION, and Android only hands it
     * over when asked for the original by its MediaStore address. Null when it can't be had.
     */
    private fun original(context: Context, uri: Uri): ByteArray? {
        if (!canSeeLocation(context)) return null
        return runCatching {
            val media = if (DocumentsContract.isDocumentUri(context, uri)) MediaStore.getMediaUri(context, uri) else uri
            media?.let { bytes(context, MediaStore.setRequireOriginal(it)) }
        }.getOrNull()
    }

    private fun position(x: ExifInterface?): Pair<Double, Double>? =
        x?.latLong?.takeIf { it.all(Double::isFinite) }?.let { it[0] to it[1] }

    private fun hasGpsFields(x: ExifInterface?) =
        x != null && (x.hasAttribute(ExifInterface.TAG_GPS_LATITUDE) || x.hasAttribute(ExifInterface.TAG_GPS_LATITUDE_REF))

    private fun exif(b: ByteArray): ExifInterface? = runCatching { ExifInterface(b.inputStream()) }.getOrNull()

    private fun orientation(b: ByteArray) = exif(b)?.getAttributeInt(ExifInterface.TAG_ORIENTATION, 1) ?: 1

    suspend fun hidden(context: Context, uri: Uri): List<ImageMeta.Part>? = withContext(Dispatchers.IO) {
        val b = bytes(context, uri)
        if (ImageMeta.kindOf(b) == null) null else ImageMeta.strip(b).removed
    }

    suspend fun clean(context: Context, uris: List<Uri>, onProgress: (Float) -> Unit): List<SavedMedia> = withContext(Dispatchers.IO) {
        uris.mapIndexed { i, uri ->
            ensureActive()
            val b = bytes(context, uri)
            val format = when (ImageMeta.kindOf(b)) {
                ImageMeta.Kind.JPEG -> OutputFormat.JPEG
                ImageMeta.Kind.PNG -> OutputFormat.PNG
                ImageMeta.Kind.WEBP -> OutputFormat.WEBP
                null -> error("Only JPG, PNG and WebP photos can be cleaned this way.")
            }
            val out = ImageMeta.strip(b, orientation(b)).bytes
            onProgress((i + 1f) / uris.size)
            MediaSaver.write(context, MediaSaver.fileName(if (uris.size == 1) "clean" else "clean_${i + 1}", format.extension), format.mimeType, MediaKind.IMAGE) { it.write(out) }
        }
    }

    suspend fun read(context: Context, uri: Uri): PhotoFacts = withContext(Dispatchers.IO) {
        val b = bytes(context, uri)
        val given = exif(b)
        val x = if (position(given) == null && hasGpsFields(given)) original(context, uri)?.let(::exif) ?: given else given
        val size = ImageEngine.readSize(context, uri)
        fun s(tag: String): String? = x?.getAttribute(tag)?.trim { it <= ' ' }?.takeIf { it.isNotEmpty() }
        fun d(tag: String): Double? = x?.getAttributeDouble(tag, Double.NaN)?.takeIf { it.isFinite() && it != 0.0 }
        fun n(v: Double, decimals: Int = 1) = fmt(v, decimals)

        val file = listOfNotNull(
            MediaSaver.displayNameOf(context, uri)?.let { "Name" to it },
            "Size" to formatBytes(b.size.toLong()),
            context.contentResolver.getType(uri)?.let { "Type" to it.substringAfter('/').uppercase(Locale.US) },
            size?.let { "Dimensions" to "${it.width} × ${it.height} px" },
            size?.let { "Megapixels" to "%.1f MP".format(Locale.US, it.width * it.height.toDouble() / 1e6) },
        )
        val taken = s(ExifInterface.TAG_DATETIME_ORIGINAL) ?: s(ExifInterface.TAG_DATETIME)
        val camera = listOfNotNull(
            // EXIF dates are "2026:11:21 14:05:00".
            taken?.let { t -> "Taken" to t.replace(Regex("^(\\d{4}):(\\d{2}):(\\d{2})"), "$1-$2-$3") + (s(ExifInterface.TAG_OFFSET_TIME_ORIGINAL)?.let { " UTC$it" } ?: "") },
            s(ExifInterface.TAG_MAKE)?.let { "Maker" to it },
            s(ExifInterface.TAG_MODEL)?.let { "Camera" to it },
            s(ExifInterface.TAG_LENS_MODEL)?.let { "Lens" to it },
            s(ExifInterface.TAG_SOFTWARE)?.let { "Software" to it },
            d(ExifInterface.TAG_F_NUMBER)?.let { "Aperture" to "f/${n(it)}" },
            d(ExifInterface.TAG_EXPOSURE_TIME)?.let { "Shutter" to ImageMeta.shutter(it) },
            s(ExifInterface.TAG_PHOTOGRAPHIC_SENSITIVITY)?.let { "ISO" to it },
            d(ExifInterface.TAG_FOCAL_LENGTH)?.let { f ->
                val full = x?.getAttributeInt(ExifInterface.TAG_FOCAL_LENGTH_IN_35MM_FILM, 0) ?: 0
                "Focal length" to "${n(f)} mm" + if (full > 0) " (35 mm: $full)" else ""
            },
            d(ExifInterface.TAG_EXPOSURE_BIAS_VALUE)?.let { "Exposure bias" to "${if (it > 0) "+" else ""}${n(it, 2)} EV" },
            s(ExifInterface.TAG_FLASH)?.toIntOrNull()?.let { "Flash" to if (it and 1 == 1) "Fired" else "Off" },
        )
        val about = listOfNotNull(
            s(ExifInterface.TAG_ARTIST)?.let { "Author" to it },
            s(ExifInterface.TAG_CAMERA_OWNER_NAME)?.let { "Camera owner" to it },
            s(ExifInterface.TAG_BODY_SERIAL_NUMBER)?.let { "Camera serial number" to it },
            s(ExifInterface.TAG_COPYRIGHT)?.let { "Copyright" to it },
            s(ExifInterface.TAG_IMAGE_DESCRIPTION)?.let { "Description" to it },
            s(ExifInterface.TAG_USER_COMMENT)?.let { "Comment" to it },
        )
        val where = position(x)
        val gps = listOfNotNull(
            where?.let { "Position" to ImageMeta.coordinates(it.first, it.second) },
            where?.let { x?.getAltitude(Double.NaN)?.takeIf { a -> a.isFinite() } }?.let { "Altitude" to "${n(it)} m" },
        )
        PhotoFacts(
            listOf("File" to file, "Camera" to camera, "Location" to gps, "Author and notes" to about).filter { it.second.isNotEmpty() },
            where,
            where == null && hasGpsFields(x),
            if (ImageMeta.kindOf(b) == null) null else runCatching { ImageMeta.strip(b).removed }.getOrNull(),
        )
    }
}

private fun openMap(context: Context, at: Pair<Double, Double>) {
    val p = "%.6f,%.6f".format(Locale.US, at.first, at.second)
    try {
        context.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse("geo:$p?q=$p")))
    } catch (_: ActivityNotFoundException) {
        Toast.makeText(context, "No maps app found", Toast.LENGTH_SHORT).show()
    }
}

@Composable
fun ImageMetadataScreen(tool: Tool, onBack: () -> Unit) {
    val vm: ProcessingViewModel = viewModel()
    val state by vm.state.collectAsState()
    val context = LocalContext.current
    var uri by rememberSaveable { mutableStateOf<Uri?>(null) }
    val pick = rememberMediaPicker(PickType.IMAGE_FILE) { uri = it; vm.reset() }
    ToolScaffold(tool.title, onBack) {
        val u = uri
        if (u == null) {
            PickPrompt("Choose a photo", Icons.Rounded.Image, onClick = pick)
            Note("Shows what's stored inside the file: camera, settings, date and where it was taken.")
            return@ToolScaffold
        }
        ImagePreview(u)
        SelectedInfo(u, null, onChange = pick)
        var facts by remember(u) { mutableStateOf<PhotoFacts?>(null) }
        var error by remember(u) { mutableStateOf<String?>(null) }
        var canSee by remember { mutableStateOf(ImageMetaEngine.canSeeLocation(context)) }
        LaunchedEffect(u, canSee) {
            try { facts = ImageMetaEngine.read(context, u) }
            catch (e: CancellationException) { throw e }
            catch (e: Throwable) { error = e.message ?: "Couldn't read this photo" }
        }
        error?.let { Note(it, error = true) }
        val f = facts ?: return@ToolScaffold
        f.sections.forEach { (title, rows) -> ResultCard(rows, title = title) }
        f.location?.let { at -> OutlinedButton(onClick = { openMap(context, at) }, modifier = Modifier.fillMaxWidth()) { Text("Show on map") } }
        if (f.locationHidden) HiddenLocation(canSee) { canSee = true }
        if (f.sections.size == 1) Note("No camera, date or location details in this photo.")
        else Note("Tap a row to copy it.")
        if (!f.hidden.isNullOrEmpty()) {
            ResultCard(f.hidden.map { it.name to formatBytes(it.bytes.toLong()) }, title = "Hidden data in the file")
            ExportButton("Save a copy without it", state) { vm.runAll { ctx, p -> ImageMetaEngine.clean(ctx, listOf(u), p) } }
        }
        ProcessingStatus(state, onCancel = vm::cancel)
    }
}

/** Explains a blanked location, and asks for Android's photo-location permission if that could help. */
@Composable
private fun HiddenLocation(allowed: Boolean, onAllowed: () -> Unit) {
    val context = LocalContext.current
    var refused by remember { mutableStateOf(false) }
    val ask = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { ok ->
        if (ok) onAllowed()
        else {
            // No dialog any more once Android treats the refusal as final: its settings are the only way.
            val final = (context as? Activity)?.let { !ActivityCompat.shouldShowRequestPermissionRationale(it, Manifest.permission.ACCESS_MEDIA_LOCATION) } ?: false
            if (refused && final) context.startActivity(Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.fromParts("package", context.packageName, null)))
            refused = true
        }
    }
    if (allowed) {
        Note("This photo has a location field, but no position could be read from it. Remove metadata takes it out all the same.", error = true)
        return
    }
    Note("This photo may have a location saved in it, but Android hides it until you allow it. Its question talks about all your photos, but ToolX only opens the ones you pick, and the location stays on your phone. Remove metadata takes it out either way.")
    OutlinedButton(onClick = { ask.launch(Manifest.permission.ACCESS_MEDIA_LOCATION) }, modifier = Modifier.fillMaxWidth()) { Text("Show the location") }
    if (refused) Note("Not allowed, so the location stays hidden. Tap again to ask once more or to open the app's settings.", error = true)
}

@Composable
fun RemoveMetadataScreen(tool: Tool, onBack: () -> Unit) {
    val vm: ProcessingViewModel = viewModel()
    val state by vm.state.collectAsState()
    val context = LocalContext.current
    var uris by rememberSaveable(stateSaver = UriListSaver) { mutableStateOf<List<Uri>>(emptyList()) }
    val pick = rememberMultiMediaPicker(PickType.IMAGE_FILE) { uris = it.distinct(); vm.reset() }
    // null inside the result = a format that can't be cleaned losslessly.
    val found = remember { mutableStateMapOf<Uri, Result<List<ImageMeta.Part>?>>() }
    LaunchedEffect(uris) {
        uris.filter { it !in found }.forEach { u ->
            found[u] = try { Result.success(ImageMetaEngine.hidden(context, u)) }
            catch (e: CancellationException) { throw e }
            catch (e: Throwable) { Result.failure(e) }
        }
    }
    ToolScaffold(tool.title, onBack) {
        if (uris.isEmpty()) {
            PickPrompt("Choose photos", Icons.Rounded.AddPhotoAlternate, onClick = pick)
            Note("Saves copies without location, camera, date or other hidden details. The picture isn't re-encoded, so quality stays identical.")
            return@ToolScaffold
        }
        if (uris.size == 1) ImagePreview(uris[0])
        if (uris.size == 1) SelectedInfo(uris[0], null, onChange = pick)
        else OutlinedButton(onClick = pick, modifier = Modifier.fillMaxWidth()) { Text("${uris.size} photos chosen · Change") }
        val results = uris.map { found[it] }
        if (results.any { it == null }) { Note("Looking inside…"); return@ToolScaffold }
        val cleanable = uris.filter { found[it]?.getOrNull() != null }
        val parts = cleanable.flatMap { found[it]?.getOrNull().orEmpty() }
            .groupBy { it.name }.map { (name, list) -> name to formatBytes(list.sumOf { it.bytes.toLong() }) }
        if (parts.isNotEmpty()) ResultCard(parts, title = "Will be removed")
        else if (cleanable.isNotEmpty()) Note("No hidden data found: ${if (cleanable.size == 1) "this photo is" else "these photos are"} already clean.")
        val broken = results.count { it?.isFailure == true }
        val unsupported = uris.size - cleanable.size - broken
        if (unsupported > 0) Note("$unsupported photo(s) aren't JPG, PNG or WebP (HEIC or GIF, for example). Compress & convert saves those as a new file without the details.", error = true)
        if (broken > 0) Note("$broken photo(s) couldn't be read.", error = true)
        ExportButton(if (cleanable.size <= 1) "Save clean copy" else "Save ${cleanable.size} clean copies", state, enabled = parts.isNotEmpty()) {
            vm.runAll { ctx, p -> ImageMetaEngine.clean(ctx, cleanable, p) }
        }
        Note("Your originals aren't changed. The turned-sideways flag is kept so photos still open upright. HDR photos from some phones will look like normal ones, because their extra brightness layer is removed too.")
        ProcessingStatus(state, onCancel = vm::cancel)
    }
}
