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
        prepareCdzImagesForClipboard(context, extracted.imagesArray, referer)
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
            val mediaAttachments = collectCdzAudioAndMedia(tasks)
            val pdfResult = exportCdzToPdfAndMedia(
                context = context,
                title = title,
                formattedText = promptText,
                preparedImages = prepared,
                mediaAttachments = mediaAttachments,
                refererUrl = pageUrl,
            )
            withContext(Dispatchers.Main) {
                copyPlainText(context, promptText)
                shareOrOpenCdzPdf(context, pdfResult.shareUri, title)
            }
            buildString {
                append("PDF готов: ${pdfResult.pdfFileName}")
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
