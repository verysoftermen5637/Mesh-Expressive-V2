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

internal data class CdzPdfSection(
    val title: String,
    val bodyText: String = "",
    val images: List<PreparedCdzImage> = emptyList(),
    val media: List<CdzMediaAttachment> = emptyList(),
    val preferNewPage: Boolean = false,
)

internal data class CdzPdfExportResult(
    val pdfFileName: String,
    val shareUri: Uri,
    val savedToDownloads: Boolean,
    val imagesEmbedded: Int,
    val audioSaved: Int,
    val audioTotal: Int,
    val sectionsCount: Int = 1,
    val pagesCount: Int = 1,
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
): CdzPdfExportResult {
    val singleSection = CdzPdfSection(
        title = "",
        bodyText = formattedText,
        images = preparedImages,
        media = mediaAttachments,
        preferNewPage = false,
    )
    return exportStructuredCdzToPdfAndMedia(
        context = context,
        title = title,
        subtitleMeta = null,
        sections = listOf(singleSection),
        extraMediaAttachments = emptyList(),
        refererUrl = refererUrl,
    )
}

/**
 * Генерирует структурированный многостраничный A4 PDF, где текст, встроенные фото/скриншоты
 * и аудио/медиафайлы идут рядом внутри каждого задания/страницы ЦДЗ.
 */
internal suspend fun exportStructuredCdzToPdfAndMedia(
    context: Context,
    title: String,
    subtitleMeta: String? = null,
    sections: List<CdzPdfSection>,
    extraMediaAttachments: List<CdzMediaAttachment> = emptyList(),
    refererUrl: String,
): CdzPdfExportResult = withContext(Dispatchers.IO) {
    val safeBase = sanitizePdfFileName(title)
    val stamp = SimpleDateFormat("yyyyMMdd_HHmmss", Locale.US).format(Date())
    val pdfFileName = "${safeBase}_$stamp.pdf"

    // 1. Собираем и дедуплицируем все аудио и медиафайлы по всем секциям
    val allMedia = LinkedHashMap<String, CdzMediaAttachment>()
    sections.forEach { sec ->
        sec.media.forEach { m -> allMedia.putIfAbsent(m.url, m) }
    }
    extraMediaAttachments.forEach { m -> allMedia.putIfAbsent(m.url, m) }
    val uniqueMedia = allMedia.values.toList()

    val downloadedMediaNames = LinkedHashMap<String, String>()
    var audioSavedCount = 0
    if (uniqueMedia.isNotEmpty()) {
        val cookieHeader = runCatching {
            CookieManager.getInstance().getCookie(refererUrl).orEmpty()
        }.getOrDefault("")
        uniqueMedia.forEachIndexed { idx, media ->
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

    val totalImagesPlanned = sections.sumOf { it.images.size }

    // 2. Генерируем многостраничный A4 PDF
    val pdfDoc = PdfDocument()
    val pageWidth = 595
    val pageHeight = 842
    val margin = 32f
    val footerReserve = 24f
    val usableBottom = pageHeight - margin - footerReserve
    val contentWidth = (pageWidth - margin * 2).toInt()

    val titlePaint = TextPaint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.rgb(18, 22, 32)
        textSize = 15.5f
        typeface = Typeface.create(Typeface.DEFAULT, Typeface.BOLD)
    }
    val metaPaint = TextPaint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.rgb(92, 99, 112)
        textSize = 9.2f
    }
    val sectionTitlePaint = TextPaint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.rgb(16, 66, 158)
        textSize = 12.2f
        typeface = Typeface.create(Typeface.DEFAULT, Typeface.BOLD)
    }
    val sectionBgPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.rgb(236, 242, 253)
        style = Paint.Style.FILL
    }
    val sectionAccentPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.rgb(26, 94, 212)
        style = Paint.Style.FILL
    }
    val bodyPaint = TextPaint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.rgb(24, 28, 36)
        textSize = 10.2f
    }
    val dividerPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.rgb(212, 218, 228)
        strokeWidth = 0.8f
    }
    val imageBorderPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.rgb(206, 212, 222)
        style = Paint.Style.STROKE
        strokeWidth = 0.9f
    }
    val footerPaint = TextPaint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.rgb(120, 126, 138)
        textSize = 8.5f
    }

    var pageNumber = 1
    var page = pdfDoc.startPage(PdfDocument.PageInfo.Builder(pageWidth, pageHeight, pageNumber).create())
    var canvas = page.canvas
    var cursorY = margin

    fun drawPageFooter() {
        val footerY = pageHeight - 18f
        canvas.drawLine(margin, footerY - 11f, pageWidth - margin, footerY - 11f, dividerPaint)
        canvas.drawText(
            "Mesh Expressive V2 • Стр. $pageNumber",
            margin,
            footerY,
            footerPaint,
        )
    }

    fun startNewPage() {
        drawPageFooter()
        pdfDoc.finishPage(page)
        pageNumber++
        page = pdfDoc.startPage(PdfDocument.PageInfo.Builder(pageWidth, pageHeight, pageNumber).create())
        canvas = page.canvas
        cursorY = margin
    }

    fun ensureSpace(neededHeight: Float) {
        if (cursorY + neededHeight > usableBottom && cursorY > margin + 6f) {
            startNewPage()
        }
    }

    fun drawTextBlock(text: String, paint: TextPaint, spacingAfter: Float = 5f) {
        if (text.isBlank()) return
        val paragraphs = text.split('\n')
        for (paragraph in paragraphs) {
            if (paragraph.isBlank()) {
                cursorY += 4.5f
                if (cursorY > usableBottom) startNewPage()
                continue
            }
            val layout = StaticLayout.Builder
                .obtain(paragraph, 0, paragraph.length, paint, contentWidth)
                .setAlignment(Layout.Alignment.ALIGN_NORMAL)
                .setLineSpacing(1.8f, 1.05f)
                .build()

            if (layout.height <= (usableBottom - margin)) {
                ensureSpace(layout.height.toFloat())
                canvas.save()
                canvas.translate(margin, cursorY)
                layout.draw(canvas)
                canvas.restore()
                cursorY += layout.height + 2f
            } else {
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

    fun drawSectionBanner(headerText: String) {
        if (headerText.isBlank()) return
        val bannerHeight = 26f
        ensureSpace(bannerHeight + 36f)
        val rect = RectF(margin, cursorY, pageWidth - margin, cursorY + bannerHeight)
        canvas.drawRoundRect(rect, 6f, 6f, sectionBgPaint)
        canvas.drawRoundRect(
            RectF(margin, cursorY, margin + 4f, cursorY + bannerHeight),
            2f,
            2f,
            sectionAccentPaint,
        )
        canvas.drawText(
            headerText.take(78),
            margin + 11f,
            cursorY + 17.5f,
            sectionTitlePaint,
        )
        cursorY += bannerHeight + 8f
    }

    // Шапка документа
    drawTextBlock(title.ifBlank { "ЦДЗ" }, titlePaint, spacingAfter = 3f)
    val dateLabel = SimpleDateFormat("dd.MM.yyyy HH:mm", Locale.getDefault()).format(Date())
    val metaLine = buildString {
        append("Mesh Expressive V2 • $dateLabel")
        if (!subtitleMeta.isNullOrBlank()) append(" • $subtitleMeta")
        if (sections.size > 1) append(" • Разделов: ${sections.size}")
        append(" • Изображений: $totalImagesPlanned")
        append(" • Аудио/медиа: ${uniqueMedia.size}")
    }
    drawTextBlock(metaLine, metaPaint, spacingAfter = 7f)
    canvas.drawLine(margin, cursorY, pageWidth - margin, cursorY, dividerPaint)
    cursorY += 10f

    var embeddedImages = 0
    val usableHeight = usableBottom - margin

    sections.forEachIndexed { secIdx, section ->
        if (section.preferNewPage && secIdx > 0 && cursorY > margin + 20f) {
            startNewPage()
        }
        if (section.title.isNotBlank()) {
            drawSectionBanner(section.title)
        }
        if (section.bodyText.isNotBlank()) {
            drawTextBlock(section.bodyText, bodyPaint, spacingAfter = 8f)
        }

        if (section.images.isNotEmpty()) {
            if (section.title.isBlank()) {
                ensureSpace(30f)
                drawTextBlock("Изображения и схемы (${section.images.size} шт.)", sectionTitlePaint, spacingAfter = 5f)
            }
            section.images.forEachIndexed { imgIdx, img ->
                val isStepCapture = img.fileName.startsWith("cdz_step_", ignoreCase = true) ||
                    img.fileName.startsWith("cdz_scroll_", ignoreCase = true)
                val decodeLimit = if (isStepCapture) 1600 else 1200
                val bitmap = decodeScaledBitmap(context, img.uri, maxDim = decodeLimit)
                if (bitmap != null) {
                    try {
                        val maxImgW = contentWidth.toFloat()
                        val maxImgH = if (isStepCapture) usableHeight * 0.86f else usableHeight * 0.65f
                        var scale = minOf(maxImgW / bitmap.width.toFloat(), maxImgH / bitmap.height.toFloat(), 1f)
                        var drawW = bitmap.width * scale
                        var drawH = bitmap.height * scale

                        val caption = if (isStepCapture) {
                            if (section.images.size > 1) "Экран ${imgIdx + 1} из ${section.images.size}" else ""
                        } else {
                            "Изображение ${imgIdx + 1} (${img.fileName})"
                        }
                        val captionHeight = if (caption.isNotBlank()) 16f else 0f
                        // Если на текущей странице осталось >= 52% рабочей высоты, аккуратно вписываем
                        // скриншот прямо под заголовком и текстом задания, не оставляя полупустой лист
                        val remainingH = usableBottom - cursorY - captionHeight - 10f
                        if (drawH > remainingH && remainingH >= usableHeight * 0.52f) {
                            scale = minOf(maxImgW / bitmap.width.toFloat(), remainingH / bitmap.height.toFloat(), 1f)
                            drawW = bitmap.width * scale
                            drawH = bitmap.height * scale
                        }
                        ensureSpace(drawH + captionHeight + 10f)
                        if (caption.isNotBlank()) {
                            drawTextBlock(caption, metaPaint, spacingAfter = 3f)
                        }
                        val left = margin + (maxImgW - drawW) / 2f
                        val dest = RectF(left, cursorY, left + drawW, cursorY + drawH)
                        canvas.drawBitmap(bitmap, null, dest, null)
                        canvas.drawRect(dest, imageBorderPaint)
                        cursorY += drawH + 10f
                        embeddedImages++
                    } finally {
                        bitmap.recycle()
                    }
                }
            }
        }

        if (section.media.isNotEmpty() && sections.size > 1) {
            ensureSpace(26f)
            section.media.forEachIndexed { mIdx, media ->
                val savedFile = downloadedMediaNames[media.url]
                val line = buildString {
                    append("[${media.type.uppercase(Locale.ROOT)} ${mIdx + 1}] ${media.label}")
                    if (savedFile != null) append(" -> Downloads/MeshExpressive/CDZ/$safeBase/$savedFile")
                    append("\n${media.url}")
                }
                drawTextBlock(line, metaPaint, spacingAfter = 4f)
            }
        }
    }

    // Итоговый блок аудио и медиафайлов в конце документа
    if (uniqueMedia.isNotEmpty()) {
        ensureSpace(40f)
        drawSectionBanner("Аудио и медиафайлы (${uniqueMedia.size} шт.)")
        uniqueMedia.forEachIndexed { idx, media ->
            val savedFile = downloadedMediaNames[media.url]
            val line = buildString {
                append("${idx + 1}. [${media.type.uppercase(Locale.ROOT)}] ${media.label}\n")
                if (savedFile != null) {
                    append("   Скачано: Downloads/MeshExpressive/CDZ/$safeBase/$savedFile\n")
                }
                append("   URL: ${media.url}")
            }
            drawTextBlock(line, bodyPaint, spacingAfter = 5f)
        }
    }

    drawPageFooter()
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
        audioTotal = uniqueMedia.size,
        sectionsCount = sections.size,
        pagesCount = pageNumber,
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
