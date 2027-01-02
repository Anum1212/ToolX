package com.toolx.app.tools.pdf

import android.content.Context
import com.tom_roush.pdfbox.cos.COSDictionary
import com.tom_roush.pdfbox.cos.COSName
import com.tom_roush.pdfbox.cos.COSStream
import com.tom_roush.pdfbox.pdmodel.PDDocument
import com.tom_roush.pdfbox.pdmodel.PDDocumentInformation
import com.tom_roush.pdfbox.text.PDFTextStripper
import com.toolx.app.core.MediaKind
import com.toolx.app.core.MediaSaver
import com.toolx.app.core.SavedMedia
import com.toolx.app.tools.image.ImageMeta
import com.toolx.app.tools.text.TextOps
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import java.text.DateFormat
import java.util.Calendar
import java.util.GregorianCalendar
import kotlin.math.roundToInt

/** The fields a person can edit. */
data class PdfFields(val title: String = "", val author: String = "", val subject: String = "", val keywords: String = "", val creator: String = "")

internal class PdfFacts(
    val fields: PdfFields,
    /** Label → value, for everything that isn't edited. */
    val facts: List<Pair<String, String>>,
    /** Label → value: what Remove PDF metadata would take out. */
    val hidden: List<Pair<String, String>>,
    val restricted: Boolean,
)

/** Metadata, word counts, HTML and password changes, built on [PdfEngine]. */
internal object PdfInfoEngine {

    private val PIECE_INFO = COSName.getPDFName("PieceInfo")
    private val LAST_MODIFIED = COSName.getPDFName("LastModified")

    private fun requireEditable(doc: PDDocument) {
        if (doc.isEncrypted) throw IllegalStateException("This PDF has restrictions. Remove them first with Unlock PDF, then come back.")
    }

    private fun date(c: Calendar?): String? = c?.let { DateFormat.getDateTimeInstance(DateFormat.MEDIUM, DateFormat.SHORT).format(it.time) }

    private fun dictionaries(doc: PDDocument): Sequence<COSDictionary> =
        doc.document.objects.asSequence().mapNotNull { it.`object` as? COSDictionary }

    /** Photos are often embedded as complete JPEG files, with their camera and location data. */
    private fun jpegOf(d: COSDictionary): ByteArray? {
        if (d !is COSStream || d.getCOSName(COSName.SUBTYPE) != COSName.IMAGE || d.filters != COSName.DCT_DECODE) return null
        return d.createRawInputStream().use { it.readBytes() }.takeIf { ImageMeta.kindOf(it) == ImageMeta.Kind.JPEG }
    }

    private fun cleaned(jpeg: ByteArray) = runCatching { ImageMeta.strip(jpeg) }.getOrNull()?.takeIf { it.removed.isNotEmpty() }

    suspend fun read(context: Context, file: java.io.File): PdfFacts = withContext(Dispatchers.IO) {
        PdfEngine.edit(context, file) { doc ->
            val i = doc.documentInformation
            val xmpBytes = doc.documentCatalog.metadata?.let { m -> runCatching { m.toByteArray() }.getOrNull() }
            val xmp = xmpBytes?.toString(Charsets.UTF_8).orEmpty()
            fun pick(value: String?, tag: String) = value?.trim()?.takeIf { it.isNotEmpty() } ?: PdfOps.xmpValue(xmp, tag).orEmpty()
            val fields = PdfFields(
                pick(i.title, "dc:title"), pick(i.author, "dc:creator"), pick(i.subject, "dc:description"),
                pick(i.keywords, "pdf:Keywords"), pick(i.creator, "xmp:CreatorTool"),
            )
            val producer = pick(i.producer, "pdf:Producer")
            val created = date(i.creationDate)
            val modified = date(i.modificationDate)
            val box = doc.getPage(0).let { p -> PdfOps.visualSize(p.cropBox.width, p.cropBox.height, p.rotation) }
            fun mm(pt: Float) = (pt / 72 * 25.4f).roundToInt()
            var extraXmp = 0
            var photos = 0
            for (d in dictionaries(doc)) {
                ensureActive()
                if (d.containsKey(COSName.METADATA)) extraXmp++
                if (jpegOf(d)?.let(::cleaned) != null) photos++
            }
            PdfFacts(
                fields,
                listOfNotNull(
                    "Pages" to "${doc.numberOfPages}",
                    "Page size" to "${mm(box.first)} × ${mm(box.second)} mm",
                    "PDF version" to "${doc.version}",
                    producer.takeIf { it.isNotEmpty() }?.let { "Made with" to it },
                    created?.let { "Created" to it },
                    modified?.let { "Changed" to it },
                ),
                listOfNotNull(
                    "Title" to fields.title, "Author" to fields.author, "Subject" to fields.subject, "Keywords" to fields.keywords,
                    "Created in" to fields.creator, "Made with" to producer, "Created" to created.orEmpty(), "Changed" to modified.orEmpty(),
                    "XMP blocks" to if (extraXmp > 0) "$extraXmp" else "",
                    "Photos with camera or location data" to if (photos > 0) "$photos" else "",
                ).filter { it.second.isNotEmpty() },
                restricted = doc.isEncrypted,
            )
        }
    }

    /**
     * Writes the fields. The XMP copy of them is dropped: readers such as Acrobat prefer it, so
     * an old one would hide the edits.
     */
    suspend fun saveFields(context: Context, file: java.io.File, f: PdfFields): SavedMedia = withContext(Dispatchers.IO) {
        PdfEngine.edit(context, file) { doc ->
            requireEditable(doc)
            fun v(s: String) = s.trim().takeIf { it.isNotEmpty() }
            doc.documentInformation.apply {
                title = v(f.title); author = v(f.author); subject = v(f.subject); keywords = v(f.keywords); creator = v(f.creator)
                modificationDate = GregorianCalendar()
            }
            doc.documentCatalog.metadata = null
            PdfEngine.saveDoc(context, doc, "details")
        }
    }

    /**
     * Drops the info list, every XMP block (document, pages and images), app-private data, the
     * file's ID and the camera data inside embedded photos. Saving rewrites the file, so older
     * versions kept inside it go too.
     */
    suspend fun removeAll(context: Context, file: java.io.File): SavedMedia = withContext(Dispatchers.IO) {
        PdfEngine.edit(context, file) { doc ->
            requireEditable(doc)
            doc.documentInformation = PDDocumentInformation()
            doc.document.trailer.removeItem(COSName.INFO)
            doc.document.trailer.removeItem(COSName.ID)
            for (d in dictionaries(doc)) {
                ensureActive()
                d.removeItem(COSName.METADATA)
                d.removeItem(PIECE_INFO)
                d.removeItem(LAST_MODIFIED)
                val clean = jpegOf(d)?.let(::cleaned) ?: continue
                (d as COSStream).createRawOutputStream().use { it.write(clean.bytes) }
            }
            PdfEngine.saveDoc(context, doc, "clean")
        }
    }

    /** Statistics for each page, in order. */
    suspend fun countWords(context: Context, file: java.io.File, onProgress: (Float) -> Unit): List<TextOps.Stats> = withContext(Dispatchers.IO) {
        PdfEngine.edit(context, file) { doc ->
            val n = doc.numberOfPages
            (1..n).map { p ->
                ensureActive()
                val text = PDFTextStripper().apply { sortByPosition = true; startPage = p; endPage = p }.getText(doc).trim()
                onProgress(p.toFloat() / n)
                TextOps.stats(PdfOps.joinHyphens(text))
            }
        }
    }

    suspend fun html(context: Context, file: java.io.File): String = withContext(Dispatchers.IO) {
        PdfEngine.edit(context, file) { doc -> PdfOps.toHtmlBody(PdfEngine.textLines(doc)) }
    }

    suspend fun saveHtml(context: Context, page: String): SavedMedia = withContext(Dispatchers.IO) {
        MediaSaver.write(context, MediaSaver.fileName("page", "html"), "text/html", MediaKind.DOCUMENT) { it.write(page.toByteArray()) }
    }

    /**
     * New password and permissions in one go. An empty [new] keeps [current]. Goes through an
     * unlocked copy in the app's private cache, which is deleted straight away.
     */
    suspend fun changePassword(context: Context, file: java.io.File, current: String, new: String, allowPrint: Boolean, allowCopy: Boolean): SavedMedia =
        withContext(Dispatchers.IO) {
            val tmp = PdfEngine.tempFile(context, "open")
            try {
                PdfEngine.load(context, file, current).use { doc -> doc.isAllSecurityToBeRemoved = true; doc.save(tmp) }
                PdfEngine.edit(context, tmp) { doc ->
                    PdfEngine.encrypt(doc, new.ifEmpty { current }, allowPrint, allowCopy)
                    PdfEngine.saveDoc(context, doc, "protected")
                }
            } finally {
                tmp.delete()
            }
        }
}
