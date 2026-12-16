package ru.mesh.expressive.feature.cdz

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import ru.mesh.expressive.data.repository.CdzSolveClient
import ru.mesh.expressive.ui.components.PendingCdzExportData
import ru.mesh.expressive.ui.components.PreparedCdzImage
import ru.mesh.expressive.ui.components.copyCdzImagesAndTextToClipboard
import ru.mesh.expressive.ui.components.prepareCdzImagesForClipboard
import ru.mesh.expressive.ui.components.saveCdzImagesToGallery

internal enum class CdzImageDestination {
    GALLERY_AND_TEXT,
    CLIPBOARD_HISTORY,
    TEXT_ONLY,
    PDF_FULL,
}

internal data class CdzAiPreparedState(
    val extracted: CdzExtractedExport,
    val preparedImages: List<PreparedCdzImage>,
    val failedLinks: List<String>,
) {
    val totalFoundImages: Int get() = extracted.imagesArray.length()
}

/**
 * Скачивает и подготавливает все изображения из текущего набора заданий ЦДЗ.
 */
internal suspend fun prepareNativeCdzAiAssets(
    context: Context,
    pageUrl: String,
    tasks: List<CdzTask>,
): CdzAiPreparedState {
    val extracted = collectCdzImages(tasks)
    if (extracted.imagesArray.length() == 0) {
        return CdzAiPreparedState(
            extracted = extracted,
            preparedImages = emptyList(),
            failedLinks = emptyList(),
        )
    }
    val referer = pageUrl.ifBlank { CdzSolveClient.BASE }
    val result = withContext(Dispatchers.IO) {
        prepareCdzImagesForClipboard(
            context = context,
            imagesArray = extracted.imagesArray,
            refererUrl = referer,
            maxImages = MAX_PDF_IMAGES_PER_EXPORT,
        )
    }
    return CdzAiPreparedState(
        extracted = extracted,
        preparedImages = result.prepared,
        failedLinks = result.failedLinks.map { (tag, url) ->
            if (tag.isNotBlank()) "$tag — $url" else url
        },
    )
}

/**
 * Копирует промпт выбранного режима в буфер и при наличии изображений сохраняет
 * их согласно выбранному пользователем способу. Возвращает краткий текст статуса.
 */
internal suspend fun performCdzAiExport(
    context: Context,
    title: String,
    tasks: List<CdzTask>,
    mode: CdzPromptMode,
    assets: CdzAiPreparedState?,
    destination: CdzImageDestination,
    pageUrl: String = CdzSolveClient.BASE,
): String {
    val extracted = assets?.extracted ?: collectCdzImages(tasks)
    val prepared = assets?.preparedImages.orEmpty()
    val failed = assets?.failedLinks.orEmpty()

    val promptText = buildCdzPromptText(
        title = title,
        tasks = tasks,
        mode = mode,
        copiedImagesCount = if (destination == CdzImageDestination.TEXT_ONLY) 0 else prepared.size,
        failedImageLinks = if (destination == CdzImageDestination.TEXT_ONLY) {
            // Если пользователь выбрал только текст — приложим исходные ссылки, если фото были
            (0 until extracted.imagesArray.length()).mapNotNull { idx ->
                val obj = extracted.imagesArray.optJSONObject(idx) ?: return@mapNotNull null
                val tag = obj.optString("tag")
                val url = obj.optString("url")
                if (url.isBlank()) null else "$tag — $url"
            }
        } else {
            failed
        },
        imageTagsByTask = extracted.imageTagsByTask,
    )

    val modeLabel = if (mode == CdzPromptMode.SCRIPT) "Промпт со скриптом" else "Обычный промпт"

    return when {
        destination == CdzImageDestination.PDF_FULL -> {
            val sections = buildNativeCdzPdfSections(
                tasks = tasks,
                preparedImages = prepared,
                imageTagsByTask = extracted.imageTagsByTask,
            )
            val allMedia = collectCdzAudioAndMedia(tasks)
            val pdfResult = exportStructuredCdzToPdfAndMedia(
                context = context,
                title = title,
                subtitleMeta = "Нативное ЦДЗ • заданий: ${tasks.size}",
                sections = sections,
                extraMediaAttachments = allMedia,
                refererUrl = pageUrl,
            )
            withContext(Dispatchers.Main) {
                copyPlainText(context, promptText)
                shareOrOpenCdzPdf(context, pdfResult.shareUri, title)
            }
            buildString {
                append("PDF готов (${pdfResult.pagesCount} стр.): ${pdfResult.pdfFileName}")
                if (pdfResult.imagesEmbedded > 0) append(" • фото: ${pdfResult.imagesEmbedded}")
                if (pdfResult.audioTotal > 0) append(" • аудио: ${pdfResult.audioSaved}/${pdfResult.audioTotal}")
                if (pdfResult.savedToDownloads) append(" (Загрузки/MeshExpressive)")
            }
        }
        prepared.isEmpty() || destination == CdzImageDestination.TEXT_ONLY -> {
            withContext(Dispatchers.Main) {
                copyPlainText(context, promptText)
            }
            if (failed.isNotEmpty() && destination != CdzImageDestination.TEXT_ONLY) {
                "$modeLabel скопирован (фото не скачались: ${failed.size}, ссылки в тексте)"
            } else {
                "$modeLabel скопирован (${tasks.size} зад.)"
            }
        }
        destination == CdzImageDestination.GALLERY_AND_TEXT -> {
            val savedCount = withContext(Dispatchers.IO) {
                saveCdzImagesToGallery(context, prepared)
            }
            withContext(Dispatchers.Main) {
                copyPlainText(context, promptText)
            }
            if (savedCount > 0) {
                "$modeLabel в буфере, в галерее фото: $savedCount"
            } else {
                "$modeLabel скопирован (не удалось сохранить фото в галерею)"
            }
        }
        destination == CdzImageDestination.CLIPBOARD_HISTORY -> {
            withContext(Dispatchers.Main) {
                copyCdzImagesAndTextToClipboard(
                    context = context,
                    exportData = PendingCdzExportData(
                        formattedText = promptText,
                        taskCount = tasks.size,
                        preparedImages = prepared,
                        failedCount = failed.size,
                    ),
                )
            }
            "$modeLabel и фото (${prepared.size} шт.) отправлены в буфер"
        }
        else -> {
            withContext(Dispatchers.Main) {
                copyPlainText(context, promptText)
            }
            "$modeLabel скопирован"
        }
    }
}

private fun copyPlainText(context: Context, text: String) {
    val clipboard = context.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
    clipboard.setPrimaryClip(ClipData.newPlainText("ЦДЗ промпт", text))
}

/**
 * Раскладывает нативное ЦДЗ по секциям: для каждого задания его формулировка,
 * варианты, привязанные изображения и аудиофайлы идут рядом.
 */
internal fun buildNativeCdzPdfSections(
    tasks: List<CdzTask>,
    preparedImages: List<PreparedCdzImage>,
    imageTagsByTask: Map<Int, List<String>>,
): List<CdzPdfSection> {
    if (tasks.isEmpty()) return emptyList()
    val bySourceUrl = preparedImages
        .filter { it.sourceUrl.isNotBlank() }
        .associateBy { it.sourceUrl }
    val assignedUrls = LinkedHashSet<String>()

    val sections = mutableListOf<CdzPdfSection>()
    tasks.forEachIndexed { idx, task ->
        val taskNumber = idx + 1
        val taskTags = imageTagsByTask[taskNumber].orEmpty()
        val taskImages = mutableListOf<PreparedCdzImage>()
        taskTags.forEach { tagEntry ->
            val url = tagEntry.substringAfterLast("(", "").substringBeforeLast(")", "").trim()
            val img = bySourceUrl[url]
            if (img != null && assignedUrls.add(url)) {
                taskImages += img
            }
        }
        val singleTaskPrompt = buildCdzPromptText(
            title = "",
            tasks = listOf(task),
            mode = CdzPromptMode.NORMAL,
            copiedImagesCount = 0,
            failedImageLinks = emptyList(),
            imageTagsByTask = emptyMap(),
        ).substringAfter("=== ЗАДАНИЯ ===").trim()

        val taskMedia = collectCdzAudioAndMedia(listOf(task))
        sections += CdzPdfSection(
            title = "Задание $taskNumber из ${tasks.size}",
            bodyText = singleTaskPrompt,
            images = taskImages,
            media = taskMedia,
            preferNewPage = false,
        )
    }

    val unassigned = preparedImages.filter { img ->
        img.sourceUrl.isBlank() || img.sourceUrl !in assignedUrls
    }
    if (unassigned.isNotEmpty()) {
        sections += CdzPdfSection(
            title = "Дополнительные изображения (${unassigned.size})",
            bodyText = "",
            images = unassigned,
            preferNewPage = false,
        )
    }
    return sections
}
