package ru.mesh.expressive.feature.cdz

import android.content.ContentValues
import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Color
import android.graphics.Paint
import android.graphics.RectF
import android.graphics.Typeface
import android.graphics.pdf.PdfDocument
import android.net.Uri
import android.os.Build
import android.os.Environment
import android.provider.MediaStore
import android.text.Layout
import android.text.StaticLayout
import android.text.TextPaint
import android.webkit.CookieManager
import androidx.core.content.FileProvider
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import okhttp3.Request
import org.json.JSONArray
import org.json.JSONObject
import ru.mesh.expressive.data.repository.DESKTOP_WEBVIEW_UA
import ru.mesh.expressive.ui.components.PreparedCdzImage
import java.io.File
import java.io.FileOutputStream
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.concurrent.TimeUnit

internal data class CdzMediaAttachment(
    val url: String,
    val type: String,
    val label: String,
)

internal data class CdzPdfExportResult(
    val pdfFileName: String,
    val shareUri: Uri,
    val savedToDownloads: Boolean,
    val imagesEmbedded: Int,
    val audioSaved: Int,
    val audioTotal: Int,
)

private val mediaHttpClient: OkHttpClient by lazy {
    OkHttpClient.Builder()
        .followRedirects(true)
        .followSslRedirects(true)
        .connectTimeout(15, TimeUnit.SECONDS)
        .readTimeout(30, TimeUnit.SECONDS)
        .build()
}

private val MEDIA_URL_REGEX = Regex(
    """https?://[^\s"'<>]+\.(?:mp3|wav|ogg|m4a|aac|flac|mp4|webm|pdf)(?:\?[^\s"'<>]*)?""",
    RegexOption.IGNORE_CASE,
)

internal fun sanitizePdfFileName(rawTitle: String, maxLen: Int = 52): String {
    val cleaned = rawTitle
        .replace(Regex("""[^\p{L}\p{N}_-]+"""), "_")
        .replace(Regex("""_+"""), "_")
        .trim('_')
    return cleaned.take(maxLen).ifBlank { "CDZ_export" }
}

internal fun collectCdzAudioAndMedia(tasks: List<CdzTask>): List<CdzMediaAttachment> {
    val seen = LinkedHashSet<String>()
    val result = mutableListOf<CdzMediaAttachment>()

    fun addUrl(url: String, type: String, label: String) {
        val clean = url.trim()
        if (!clean.startsWith("http://") && !clean.startsWith("https://")) return
        if (seen.add(clean)) {
            result += CdzMediaAttachment(url = clean, type = type, label = label)
        }
    }

    fun scanJson(node: Any?, taskLabel: String) {
        when (node) {
            is JSONObject -> {
                val atomic = node.optString("atomic_type").lowercase(Locale.ROOT)
                val url = node.optString("url").ifBlank { node.optString("src") }.trim()
                if (url.isNotBlank() && (atomic == "audio" || atomic == "video" || atomic == "file")) {
                    val desc = node.optString("description").trim().ifBlank { "$taskLabel ($atomic)" }
                    addUrl(url, atomic, desc)
                }
                val keys = node.keys()
                while (keys.hasNext()) {
                    val k = keys.next()
                    val v = node.opt(k)
                    if (v is String) {
                        MEDIA_URL_REGEX.findAll(v).forEach { m ->
                            val ext = m.value.substringBefore('?').substringAfterLast('.', "").lowercase(Locale.ROOT)
                            val mediaType = when (ext) {
                                "mp3", "wav", "ogg", "m4a", "aac", "flac" -> "audio"
                                "mp4", "webm" -> "video"
                                else -> "file"
                            }
                            addUrl(m.value, mediaType, "$taskLabel ($mediaType)")
                        }
                    } else {
                        scanJson(v, taskLabel)
                    }
                }
            }
            is JSONArray -> {
                for (i in 0 until node.length()) {
                    scanJson(node.opt(i), taskLabel)
                }
            }
        }
    }

    tasks.forEachIndexed { index, task ->
        val label = "Задание ${if (task.order > 0) task.order else index + 1}"
        scanJson(task.question, label)
        scanJson(task.answer, label)
    }
    return result
}

internal suspend fun exportCdzToPdfAndMedia(
    context: Context,
    title: String,
    formattedText: String,
    preparedImages: List<PreparedCdzImage>,
    mediaAttachments: List<CdzMediaAttachment>,
    refererUrl: String,
): CdzPdfExportResult = withContext(Dispatchers.IO) {
    val safeBase = sanitizePdfFileName(title)
    val stamp = SimpleDateFormat("yyyyMMdd_HHmmss", Locale.US).format(Date())
    val pdfFileName = "${safeBase}_$stamp.pdf"

    // 1. Скачиваем аудио и медиафайлы в Downloads/MeshExpressive/CDZ/<safeBase>/
    val downloadedMediaNames = LinkedHashMap<String, String>()
    var audioSavedCount = 0
    if (mediaAttachments.isNotEmpty()) {
        val cookieHeader = runCatching {
            CookieManager.getInstance().getCookie(refererUrl).orEmpty()
        }.getOrDefault("")
        mediaAttachments.forEachIndexed { idx, media ->
            val savedName = downloadMediaToDownloads(
                context = context,
                media = media,
                index = idx + 1,
                folderSubName = safeBase,
                refererUrl = refererUrl,
                cookieHeader = cookieHeader,
            )
            if (savedName != null) {
                downloadedMediaNames[media.url] = savedName
                audioSavedCount++
            }
        }
    }

    // 2. Генерируем многостраничный A4 PDF со всем текстом, встроенными картинками и списком аудио
    val pdfDoc = PdfDocument()
    val pageWidth = 595
    val pageHeight = 842
    val margin = 36f
    val contentWidth = (pageWidth - margin * 2).toInt()

    val titlePaint = TextPaint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.BLACK
        textSize = 15.5f
        typeface = Typeface.create(Typeface.DEFAULT, Typeface.BOLD)
    }
    val metaPaint = TextPaint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.DKGRAY
        textSize = 9.5f
    }
    val sectionPaint = TextPaint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.rgb(18, 70, 160)
        textSize = 12.5f
        typeface = Typeface.create(Typeface.DEFAULT, Typeface.BOLD)
    }
    val bodyPaint = TextPaint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.BLACK
        textSize = 10.5f
    }
    val dividerPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.LTGRAY
        strokeWidth = 0.8f
    }

    var pageNumber = 1
    var page = pdfDoc.startPage(PdfDocument.PageInfo.Builder(pageWidth, pageHeight, pageNumber).create())
    var canvas = page.canvas
    var cursorY = margin

    fun startNewPage() {
        pdfDoc.finishPage(page)
        pageNumber++
        page = pdfDoc.startPage(PdfDocument.PageInfo.Builder(pageWidth, pageHeight, pageNumber).create())
        canvas = page.canvas
        cursorY = margin
    }

    fun ensureSpace(neededHeight: Float) {
        if (cursorY + neededHeight > pageHeight - margin && cursorY > margin + 4f) {
            startNewPage()
        }
    }

    fun drawTextBlock(text: String, paint: TextPaint, spacingAfter: Float = 6f) {
        if (text.isBlank()) return
        val paragraphs = text.split('\n')
        for (paragraph in paragraphs) {
            if (paragraph.isBlank()) {
                cursorY += 5f
                if (cursorY > pageHeight - margin) startNewPage()
                continue
            }
            val layout = StaticLayout.Builder
                .obtain(paragraph, 0, paragraph.length, paint, contentWidth)
                .setAlignment(Layout.Alignment.ALIGN_NORMAL)
                .setLineSpacing(2f, 1.05f)
                .build()

            if (layout.height <= (pageHeight - margin * 2)) {
                ensureSpace(layout.height.toFloat())
                canvas.save()
                canvas.translate(margin, cursorY)
                layout.draw(canvas)
                canvas.restore()
                cursorY += layout.height + 2f
            } else {
                // Очень длинный абзац — рисуем построчно с переносом страниц
                for (line in 0 until layout.lineCount) {
                    val lineStart = layout.getLineStart(line)
                    val lineEnd = layout.getLineEnd(line)
                    val lineText = paragraph.substring(lineStart, lineEnd)
                    val lineLayout = StaticLayout.Builder
                        .obtain(lineText, 0, lineText.length, paint, contentWidth)
                        .build()
                    ensureSpace(lineLayout.height.toFloat())
                    canvas.save()
                    canvas.translate(margin, cursorY)
                    lineLayout.draw(canvas)
                    canvas.restore()
                    cursorY += lineLayout.height
                }
                cursorY += 2f
            }
        }
        cursorY += spacingAfter
    }

    // Шапка документа
    drawTextBlock(title.ifBlank { "ЦДЗ" }, titlePaint, spacingAfter = 4f)
    val dateLabel = SimpleDateFormat("dd.MM.yyyy HH:mm", Locale.getDefault()).format(Date())
    drawTextBlock(
        "Mesh Expressive V2 • $dateLabel • Изображений: ${preparedImages.size} • Аудио/медиа: ${mediaAttachments.size}",
        metaPaint,
        spacingAfter = 8f,
    )
    canvas.drawLine(margin, cursorY, pageWidth - margin, cursorY, dividerPaint)
    cursorY += 10f

    // Полный текст заданий
    drawTextBlock(formattedText, bodyPaint, spacingAfter = 12f)

    // Встраиваем все изображения
    var embeddedImages = 0
    if (preparedImages.isNotEmpty()) {
        ensureSpace(32f)
        drawTextBlock("Изображения и схемы (${preparedImages.size} шт.)", sectionPaint, spacingAfter = 6f)
        preparedImages.forEachIndexed { idx, img ->
            val bitmap = decodeScaledBitmap(context, img.uri, maxDim = 1024)
            if (bitmap != null) {
                try {
                    val caption = "Изображение ${idx + 1} (${img.fileName})"
                    val maxImgW = contentWidth.toFloat()
                    val maxImgH = (pageHeight - margin * 2) * 0.65f
                    val scale = minOf(maxImgW / bitmap.width.toFloat(), maxImgH / bitmap.height.toFloat(), 1f)
                    val drawW = bitmap.width * scale
                    val drawH = bitmap.height * scale

                    ensureSpace(drawH + 26f)
                    drawTextBlock(caption, metaPaint, spacingAfter = 4f)
                    val dest = RectF(margin, cursorY, margin + drawW, cursorY + drawH)
                    canvas.drawBitmap(bitmap, null, dest, null)
                    cursorY += drawH + 12f
                    embeddedImages++
                } finally {
                    bitmap.recycle()
                }
            }
        }
    }

    // Блок аудио и медиафайлов
    if (mediaAttachments.isNotEmpty()) {
        ensureSpace(36f)
        drawTextBlock("Аудио и медиафайлы (${mediaAttachments.size} шт.)", sectionPaint, spacingAfter = 6f)
        mediaAttachments.forEachIndexed { idx, media ->
            val savedFile = downloadedMediaNames[media.url]
            val line = buildString {
                append("${idx + 1}. [${media.type.uppercase(Locale.ROOT)}] ${media.label}\n")
                if (savedFile != null) {
                    append("   Скачано: Downloads/MeshExpressive/CDZ/$safeBase/$savedFile\n")
                }
                append("   URL: ${media.url}")
            }
            drawTextBlock(line, bodyPaint, spacingAfter = 6f)
        }
    }

    pdfDoc.finishPage(page)

    // 3. Сохраняем PDF во внутренний кэш (для FileProvider) + в Downloads/MeshExpressive/
    val cacheDir = File(context.cacheDir, "cdz_pdf").apply { mkdirs() }
    val cachePdfFile = File(cacheDir, pdfFileName)
    try {
        FileOutputStream(cachePdfFile).use { out ->
            pdfDoc.writeTo(out)
        }
    } finally {
        pdfDoc.close()
    }

    val savedToDownloads = copyFileToDownloads(
        context = context,
        sourceFile = cachePdfFile,
        displayName = pdfFileName,
        mimeType = "application/pdf",
        relativeSubDir = "${Environment.DIRECTORY_DOWNLOADS}/MeshExpressive",
    )

    val shareUri = FileProvider.getUriForFile(
        context,
        "${context.packageName}.fileprovider",
        cachePdfFile,
    )

    CdzPdfExportResult(
        pdfFileName = pdfFileName,
        shareUri = shareUri,
        savedToDownloads = savedToDownloads,
        imagesEmbedded = embeddedImages,
        audioSaved = audioSavedCount,
        audioTotal = mediaAttachments.size,
    )
}

internal fun shareOrOpenCdzPdf(context: Context, shareUri: Uri, title: String) {
    val shareIntent = Intent(Intent.ACTION_SEND).apply {
        type = "application/pdf"
        putExtra(Intent.EXTRA_STREAM, shareUri)
        putExtra(Intent.EXTRA_SUBJECT, title.ifBlank { "ЦДЗ PDF" })
        addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
    }
    val chooser = Intent.createChooser(shareIntent, "Открыть или отправить PDF").apply {
        addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
    }
    runCatching { context.startActivity(chooser) }
}

private fun decodeScaledBitmap(context: Context, uri: Uri, maxDim: Int): Bitmap? {
    return runCatching {
        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        context.contentResolver.openInputStream(uri)?.use { input ->
            BitmapFactory.decodeStream(input, null, bounds)
        }
        if (bounds.outWidth <= 0 || bounds.outHeight <= 0) return null
        var sample = 1
        while (bounds.outWidth / sample > maxDim || bounds.outHeight / sample > maxDim) {
            sample *= 2
        }
        val opts = BitmapFactory.Options().apply { inSampleSize = sample }
        context.contentResolver.openInputStream(uri)?.use { input ->
            BitmapFactory.decodeStream(input, null, opts)
        }
    }.getOrNull()
}

private fun downloadMediaToDownloads(
    context: Context,
    media: CdzMediaAttachment,
    index: Int,
    folderSubName: String,
    refererUrl: String,
    cookieHeader: String,
): String? {
    return runCatching {
        val req = Request.Builder()
            .url(media.url)
            .get()
            .header("User-Agent", DESKTOP_WEBVIEW_UA)
            .apply {
                if (refererUrl.startsWith("http")) header("Referer", refererUrl)
                if (cookieHeader.isNotBlank()) header("Cookie", cookieHeader)
            }
            .build()
        mediaHttpClient.newCall(req).execute().use { resp ->
            if (!resp.isSuccessful) return null
            val bytes = resp.body?.bytes() ?: return null
            if (bytes.isEmpty()) return null
            val contentType = resp.header("Content-Type").orEmpty().substringBefore(';').trim()
            val extFromUrl = media.url.substringBefore('?').substringAfterLast('.', "").lowercase(Locale.ROOT)
                .takeIf { it.length in 2..5 && it.all { c -> c.isLetterOrDigit() } }
            val ext = extFromUrl ?: when {
                contentType.contains("mpeg") || contentType.contains("mp3") -> "mp3"
                contentType.contains("ogg") -> "ogg"
                contentType.contains("wav") -> "wav"
                contentType.contains("mp4") -> "mp4"
                contentType.contains("pdf") -> "pdf"
                media.type == "audio" -> "mp3"
                media.type == "video" -> "mp4"
                else -> "bin"
            }
            val mime = contentType.ifBlank {
                when (ext) {
                    "mp3" -> "audio/mpeg"
                    "ogg" -> "audio/ogg"
                    "wav" -> "audio/wav"
                    "m4a" -> "audio/mp4"
                    "mp4" -> "video/mp4"
                    "pdf" -> "application/pdf"
                    else -> "application/octet-stream"
                }
            }
            val fileName = "${media.type}_$index.$ext"
            val tmpFile = File(context.cacheDir, "tmp_$fileName")
            tmpFile.writeBytes(bytes)
            val saved = copyFileToDownloads(
                context = context,
                sourceFile = tmpFile,
                displayName = fileName,
                mimeType = mime,
                relativeSubDir = "${Environment.DIRECTORY_DOWNLOADS}/MeshExpressive/CDZ/$folderSubName",
            )
            tmpFile.delete()
            if (saved) fileName else null
        }
    }.getOrNull()
}

private fun copyFileToDownloads(
    context: Context,
    sourceFile: File,
    displayName: String,
    mimeType: String,
    relativeSubDir: String,
): Boolean {
    return runCatching {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            val resolver = context.contentResolver
            val values = ContentValues().apply {
                put(MediaStore.Downloads.DISPLAY_NAME, displayName)
                put(MediaStore.Downloads.MIME_TYPE, mimeType)
                put(MediaStore.Downloads.RELATIVE_PATH, relativeSubDir)
                put(MediaStore.Downloads.IS_PENDING, 1)
            }
            val uri = resolver.insert(MediaStore.Downloads.EXTERNAL_CONTENT_URI, values) ?: return false
            resolver.openOutputStream(uri)?.use { out ->
                sourceFile.inputStream().use { input -> input.copyTo(out) }
            }
            resolver.update(
                uri,
                ContentValues().apply { put(MediaStore.Downloads.IS_PENDING, 0) },
                null,
                null,
            )
            true
        } else {
            @Suppress("DEPRECATION")
            val downloadsDir = Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_DOWNLOADS)
            val sub = relativeSubDir.removePrefix(Environment.DIRECTORY_DOWNLOADS).trim('/')
            val targetDir = if (sub.isNotBlank()) File(downloadsDir, sub) else downloadsDir
            targetDir.mkdirs()
            sourceFile.copyTo(File(targetDir, displayName), overwrite = true)
            true
        }
    }.getOrDefault(false)
}
